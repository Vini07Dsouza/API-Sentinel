package com.apisentinel.security;

import com.apisentinel.config.MonitoringProperties;
import com.apisentinel.exception.DnsResolutionException;
import com.apisentinel.exception.SsrfBlockedException;
import okhttp3.Dns;
import org.springframework.stereotype.Component;

import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * SSRF guard used both when an endpoint is registered and again for every outbound connection.
 *
 * <p>OkHttp resolves hosts through {@link SafeDns}, which validates the exact addresses that will
 * be connected to. This closes the usual DNS-rebinding window between an initial URL check and
 * the actual connection. Redirects are resolved and revalidated one hop at a time by the HTTP
 * client.</p>
 */
@Component
public class UrlSafetyValidator implements Dns {

    private static final Set<String> BLOCKED_HOSTS = Set.of(
            "localhost",
            "localhost.localdomain",
            "metadata",
            "metadata.google.internal",
            "metadata.google.internal.",
            "instance-data",
            "instance-data.ec2.internal",
            "metadata.azure.com",
            "metadata.azure.internal"
    );

    private static final Set<String> BLOCKED_SUFFIXES = Set.of(
            ".localhost",
            ".local",
            ".internal",
            ".home.arpa"
    );

    private final MonitoringProperties properties;

    public UrlSafetyValidator(MonitoringProperties properties) {
        this.properties = properties;
    }

    /** Validates syntax, host allow-list rules, and every DNS answer. Returns the normalized URI. */
    public URI validate(String rawUrl) {
        URI uri = parse(rawUrl);
        String host = normalizedHost(uri);
        assertHostNameSafe(host);
        resolveSafe(host);
        return uri;
    }

    public URI validateRedirect(URI current, String location) {
        if (location == null || location.isBlank()) {
            throw new SsrfBlockedException("Redirect response did not include a Location header");
        }
        URI next;
        try {
            next = current.resolve(location.trim());
        } catch (IllegalArgumentException ex) {
            throw new SsrfBlockedException("Redirect target is not a valid URL");
        }
        return validate(next.toString());
    }

    private URI parse(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new SsrfBlockedException("URL is required");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new SsrfBlockedException("URL is not valid");
        }
        if (uri.getScheme() == null || !(uri.getScheme().equalsIgnoreCase("http") || uri.getScheme().equalsIgnoreCase("https"))) {
            throw new SsrfBlockedException("Only http and https URLs can be monitored");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new SsrfBlockedException("URL must include a host");
        }
        if (uri.getUserInfo() != null) {
            throw new SsrfBlockedException("URLs with embedded credentials are not allowed");
        }
        if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
            throw new SsrfBlockedException("URL port is invalid");
        }
        if (uri.toString().length() > 2048) {
            throw new SsrfBlockedException("URL is too long");
        }
        return uri;
    }

    private String normalizedHost(URI uri) {
        String host = uri.getHost();
        if (host == null) {
            throw new SsrfBlockedException("URL must include a host");
        }
        host = host.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        try {
            if (!host.contains(":")) {
                host = IDN.toASCII(host).toLowerCase(Locale.ROOT);
            }
        } catch (IllegalArgumentException ex) {
            throw new SsrfBlockedException("URL host is not valid");
        }
        return host;
    }

    private void assertHostNameSafe(String host) {
        if (host.isBlank() || BLOCKED_HOSTS.contains(host)) {
            throw new SsrfBlockedException("Monitoring this host is not allowed");
        }
        for (String suffix : BLOCKED_SUFFIXES) {
            if (host.endsWith(suffix)) {
                throw new SsrfBlockedException("Monitoring this host is not allowed");
            }
        }
        if (host.equals("169.254.169.254") || host.equals("100.100.100.200")
                || host.equals("169.254.170.2") || host.equals("fd00:ec2::254")) {
            throw new SsrfBlockedException("Cloud metadata endpoints are blocked");
        }
    }

    /** Resolves now and validates every address. Also called by OkHttp immediately before connecting. */
    public List<InetAddress> resolveSafe(String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw new DnsResolutionException("Host could not be resolved: " + host, ex);
        }
        if (addresses.length == 0) {
            throw new DnsResolutionException("Host did not resolve to any address: " + host);
        }
        for (InetAddress address : addresses) {
            if (isUnsafe(address)) {
                throw new SsrfBlockedException("Monitoring private, local, or metadata network addresses is blocked");
            }
        }
        return Arrays.asList(addresses);
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        try {
            assertHostNameSafe(hostname.toLowerCase(Locale.ROOT));
            return resolveSafe(hostname);
        } catch (SsrfBlockedException ex) {
            throw new UnknownHostException(ex.getMessage());
        }
    }

    public boolean isUnsafe(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()) {
            return true;
        }
        if (address instanceof Inet4Address) {
            return isUnsafeIpv4(address.getAddress());
        }
        if (address instanceof Inet6Address) {
            byte[] b = address.getAddress();
            if (isIpv4Mapped(b)) {
                return isUnsafeIpv4(Arrays.copyOfRange(b, 12, 16));
            }
            if (isCloudMetadataV6(b) || isUniqueLocal(b) || isDocumentationV6(b) || isNat64(b) || isSixToFour(b)) {
                return true;
            }
            if (!properties.isAllowPrivateNetworks() && (address.isSiteLocalAddress() || address.isLoopbackAddress())) {
                return true;
            }
        }
        return false;
    }

    private boolean isUnsafeIpv4(byte[] b) {
        int a = b[0] & 0xff;
        int second = b[1] & 0xff;
        int third = b[2] & 0xff;
        int fourth = b[3] & 0xff;

        // Metadata and special-purpose ranges are blocked even when private networks are enabled.
        if (a == 0) return true;
        if (a == 169 && second == 254) return true;
        if (a == 100 && second == 100 && third == 100 && fourth == 200) return true;
        if (a == 255 && second == 255 && third == 255 && fourth == 255) return true;

        if (!properties.isAllowPrivateNetworks()) {
            if (a == 10 || a == 127) return true;
            if (a == 100 && second >= 64 && second <= 127) return true;
            if (a == 172 && second >= 16 && second <= 31) return true;
            if (a == 192 && second == 0 && (third == 0 || third == 2)) return true;
            if (a == 192 && second == 168) return true;
            if (a == 198 && (second == 18 || second == 19)) return true;
            if (a == 198 && second == 51 && third == 100) return true;
            if (a == 203 && second == 0 && third == 113) return true;
            if (a >= 224) return true;
        }
        return false;
    }

    private boolean isCloudMetadataV6(byte[] b) {
        return (b[0] & 0xff) == 0xfd && (b[1] & 0xff) == 0x00
                && (b[2] & 0xff) == 0x0e && (b[3] & 0xff) == 0xc2;
    }

    private boolean isIpv4Mapped(byte[] b) {
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) return false;
        }
        return (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff;
    }

    private boolean isUniqueLocal(byte[] b) {
        return (b[0] & 0xfe) == 0xfc;
    }

    private boolean isDocumentationV6(byte[] b) {
        return (b[0] & 0xff) == 0x20 && (b[1] & 0xff) == 0x01 && (b[2] & 0xff) == 0x0d && (b[3] & 0xff) == 0xb8;
    }

    private boolean isNat64(byte[] b) {
        return (b[0] & 0xff) == 0x00 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b;
    }

    private boolean isSixToFour(byte[] b) {
        return (b[0] & 0xff) == 0x20 && (b[1] & 0xff) == 0x02;
    }
}
