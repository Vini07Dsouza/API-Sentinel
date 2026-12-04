package com.apisentinel.service;

import com.apisentinel.dto.SettingsDto;
import com.apisentinel.entity.AppSettings;
import com.apisentinel.repository.AppSettingsRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression coverage for the singleton settings row on a fresh database. The first PUT must
 * create the row without a duplicate-key conflict, even though the service creates it in a
 * separate transaction.
 */
@SpringBootTest(properties = "app.monitoring.scheduler-enabled=false")
@ActiveProfiles("mysql-test")
@DisplayName("Settings first-save on MySQL")
class SettingsServiceIntegrationTest {

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private AppSettingsRepository repository;

    @Test
    @DisplayName("first update on an empty database creates the row and persists values")
    void firstUpdateCreatesRow() {
        AppSettings previous = repository.findById(1L).orElse(null);
        repository.deleteAll();
        try {
            SettingsDto request = new SettingsDto(
                    new SettingsDto.Account("Phase 8 Operator", "operator@api-sentinel.local", "Phase 8 QA", "UTC"),
                    new SettingsDto.Notifications(true, false, "", false, "", true, true, true, false),
                    new SettingsDto.Thresholds(850, 2500, 1, 99.9),
                    new SettingsDto.Monitoring(60, 10000, true, "eu-west")
            );

            SettingsDto saved = settingsService.update(request);

            assertThat(saved.account().name()).isEqualTo("Phase 8 Operator");
            assertThat(saved.thresholds().uptimeTarget()).isEqualTo(99.9);
            assertThat(repository.findById(1L))
                    .isPresent()
                    .get()
                    .extracting(AppSettings::getAccountName, AppSettings::getAccountCompany)
                    .containsExactly("Phase 8 Operator", "Phase 8 QA");
        } finally {
            repository.deleteAll();
            if (previous != null) {
                previous.setId(1L);
                repository.save(previous);
            }
        }
    }
}
