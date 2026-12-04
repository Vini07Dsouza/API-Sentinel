package com.apisentinel.service;

import com.apisentinel.dto.DtoMapper;
import com.apisentinel.dto.NotificationResponse;
import com.apisentinel.entity.ApiEndpoint;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.entity.Incident;
import com.apisentinel.entity.Notification;
import com.apisentinel.enums.NotificationKind;
import com.apisentinel.enums.ResolutionType;
import com.apisentinel.exception.ResourceNotFoundException;
import com.apisentinel.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository repository;
    private final SettingsService settingsService;
    private final DtoMapper mapper;

    @Transactional(readOnly = true)
    public List<NotificationResponse> list() {
        return repository.findAllByOrderByCreatedAtDesc().stream().map(mapper::toNotification).toList();
    }

    @Transactional
    public NotificationResponse markRead(UUID id) {
        Notification notification = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found"));
        notification.setRead(true);
        return mapper.toNotification(repository.save(notification));
    }

    @Transactional
    public void markAllRead() {
        List<Notification> notifications = repository.findAllByOrderByCreatedAtDesc();
        notifications.forEach(n -> n.setRead(true));
        repository.saveAll(notifications);
    }

    @Transactional
    public void delete(UUID id) {
        if (!repository.existsById(id)) {
            throw new ResourceNotFoundException("Notification not found");
        }
        repository.deleteById(id);
    }

    @Transactional
    public void incidentOpened(Incident incident) {
        AppSettings settings = settingsService.getEntity();
        if (!settings.isOnIncidentOpened()) {
            return;
        }
        create(
                NotificationKind.INCIDENT,
                "Incident opened: " + incident.getEndpoint().getName(),
                incident.getTitle() + ". " + safe(incident.getLastError()),
                incident.getId(),
                incident.getEndpoint().getId()
        );
    }

    @Transactional
    public void incidentAcknowledged(Incident incident) {
        create(
                NotificationKind.SYSTEM,
                "Incident acknowledged: " + incident.getEndpoint().getName(),
                incident.getTitle() + " was acknowledged by an operator.",
                incident.getId(),
                incident.getEndpoint().getId()
        );
    }

    @Transactional
    public void incidentResolved(Incident incident) {
        AppSettings settings = settingsService.getEntity();
        if (!settings.isOnIncidentResolved()) {
            return;
        }
        boolean manual = incident.getResolutionType() == ResolutionType.MANUAL;
        create(
                NotificationKind.RECOVERY,
                manual ? "Incident resolved: " + incident.getEndpoint().getName()
                        : "Recovered: " + incident.getEndpoint().getName(),
                incident.getEndpoint().getName()
                        + (manual ? ". Incident resolved manually."
                        : " recovered. Incident resolved automatically."),
                incident.getId(),
                incident.getEndpoint().getId()
        );
    }

    @Transactional
    public void incidentArchived(Incident incident) {
        create(
                NotificationKind.SYSTEM,
                "Incident closed after archive: " + incident.getEndpoint().getName(),
                incident.getTitle() + " was closed because the endpoint was archived. Incident history is retained.",
                incident.getId(),
                incident.getEndpoint().getId()
        );
    }

    @Transactional
    public void degraded(ApiEndpoint endpoint, long responseTimeMs, int warningMs) {
        AppSettings settings = settingsService.getEntity();
        if (!settings.isOnDegraded()) {
            return;
        }
        create(
                NotificationKind.DEGRADED,
                "Degraded: " + endpoint.getName(),
                "Response time was " + responseTimeMs + " ms, above the " + warningMs + " ms warning threshold.",
                null,
                endpoint.getId()
        );
    }

    @Transactional
    public void system(String title, String body) {
        create(NotificationKind.SYSTEM, title, body, null, null);
    }

    private void create(NotificationKind kind, String title, String body, UUID incidentId, UUID endpointId) {
        Notification notification = new Notification();
        notification.setKind(kind);
        notification.setTitle(title.length() > 255 ? title.substring(0, 255) : title);
        notification.setBody(body == null || body.isBlank() ? title : (body.length() > 2000 ? body.substring(0, 2000) : body));
        notification.setIncidentId(incidentId);
        notification.setEndpointId(endpointId);
        notification.setRead(false);
        repository.save(notification);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
