package com.apisentinel.service;

import com.apisentinel.dto.SettingsDto;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.exception.BadRequestException;
import com.apisentinel.repository.AppSettingsRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettingsService {

    private final AppSettingsRepository repository;
    private final TransactionTemplate requiresNew;
    private final Object settingsLock = new Object();

    public SettingsService(AppSettingsRepository repository, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Returns the single settings row, creating it exactly once. Concurrent scheduled checks on a
     * fresh database must not race on the primary key: the synchronized block serializes local
     * creation, and the unique key plus a re-read handles another instance winning the insert.
     *
     * <p>When called inside a transaction we always read/create in a new transaction. Reading the
     * row first in the caller's transaction would establish a snapshot that cannot see the row
     * created here, and the caller's subsequent {@code save()} would try to insert id 1 again.
     */
    public AppSettings getEntity() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            AppSettings existing = repository.findById(1L).orElse(null);
            if (existing != null) {
                return existing;
            }
        }
        synchronized (settingsLock) {
            try {
                return requiresNew.execute(status -> {
                    AppSettings existing = repository.findById(1L).orElse(null);
                    if (existing != null) {
                        return existing;
                    }
                    return repository.saveAndFlush(new AppSettings());
                });
            } catch (DataIntegrityViolationException ex) {
                AppSettings concurrent = readInNewTransaction();
                if (concurrent != null) {
                    return concurrent;
                }
                throw ex;
            }
        }
    }

    @Transactional(readOnly = true)
    public SettingsDto get() {
        AppSettings settings = repository.findById(1L).orElseGet(AppSettings::new);
        return toDto(settings);
    }

    @Transactional
    public SettingsDto update(SettingsDto request) {
        validate(request);
        AppSettings settings = getEntity();
        settings.setId(1L);
        settings.setAccountName(request.account().name().trim());
        settings.setAccountEmail(request.account().email().trim());
        settings.setAccountCompany(request.account().company() == null ? "" : request.account().company().trim());
        settings.setAccountTimezone(request.account().timezone().trim());

        settings.setNotifyEmail(request.notifications().email());
        settings.setNotifySlack(request.notifications().slack());
        settings.setSlackWebhook(request.notifications().slackWebhook() == null ? "" : request.notifications().slackWebhook().trim());
        settings.setNotifySms(request.notifications().sms());
        settings.setPhone(request.notifications().phone() == null ? "" : request.notifications().phone().trim());
        settings.setOnIncidentOpened(request.notifications().onIncidentOpened());
        settings.setOnIncidentResolved(request.notifications().onIncidentResolved());
        settings.setOnDegraded(request.notifications().onDegraded());
        settings.setWeeklyReport(request.notifications().weeklyReport());

        settings.setLatencyWarningMs(request.thresholds().latencyWarningMs());
        settings.setLatencyCriticalMs(request.thresholds().latencyCriticalMs());
        settings.setConsecutiveFailures(request.thresholds().consecutiveFailures());
        settings.setUptimeTarget(request.thresholds().uptimeTarget());

        settings.setDefaultIntervalSeconds(request.monitoring().defaultIntervalSeconds());
        settings.setDefaultTimeoutMs(request.monitoring().defaultTimeoutMs());
        settings.setFollowRedirects(request.monitoring().followRedirects());
        settings.setRegion(request.monitoring().region().trim());
        return toDto(repository.save(settings));
    }

    private AppSettings readInNewTransaction() {
        return requiresNew.execute(status -> repository.findById(1L).orElse(null));
    }

    private void validate(SettingsDto request) {
        if (request.thresholds().latencyCriticalMs() <= request.thresholds().latencyWarningMs()) {
            throw new BadRequestException("Critical latency threshold must be higher than the warning threshold");
        }
        if (request.notifications().slack()
                && (request.notifications().slackWebhook() == null
                || !request.notifications().slackWebhook().trim().startsWith("https://hooks.slack.com/"))) {
            throw new BadRequestException("Slack webhook must start with https://hooks.slack.com/");
        }
        if (request.notifications().sms()
                && (request.notifications().phone() == null
                || !request.notifications().phone().trim().matches("\\+?[0-9 ()-]{7,20}"))) {
            throw new BadRequestException("A valid phone number is required when SMS notifications are enabled");
        }
    }

    public SettingsDto toDto(AppSettings settings) {
        return new SettingsDto(
                new SettingsDto.Account(
                        settings.getAccountName(),
                        settings.getAccountEmail(),
                        settings.getAccountCompany(),
                        settings.getAccountTimezone()
                ),
                new SettingsDto.Notifications(
                        settings.isNotifyEmail(),
                        settings.isNotifySlack(),
                        settings.getSlackWebhook(),
                        settings.isNotifySms(),
                        settings.getPhone(),
                        settings.isOnIncidentOpened(),
                        settings.isOnIncidentResolved(),
                        settings.isOnDegraded(),
                        settings.isWeeklyReport()
                ),
                new SettingsDto.Thresholds(
                        settings.getLatencyWarningMs(),
                        settings.getLatencyCriticalMs(),
                        settings.getConsecutiveFailures(),
                        settings.getUptimeTarget()
                ),
                new SettingsDto.Monitoring(
                        settings.getDefaultIntervalSeconds(),
                        settings.getDefaultTimeoutMs(),
                        settings.isFollowRedirects(),
                        settings.getRegion()
                )
        );
    }
}
