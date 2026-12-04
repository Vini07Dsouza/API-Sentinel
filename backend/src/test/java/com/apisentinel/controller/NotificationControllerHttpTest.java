package com.apisentinel.controller;

import com.apisentinel.dto.ApiErrorResponse;
import com.apisentinel.dto.NotificationResponse;
import com.apisentinel.entity.Notification;
import com.apisentinel.repository.NotificationRepository;
import com.apisentinel.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HTTP coverage for the notification endpoints: empty state, per-notification read, bulk read,
 * delete, and not-found/type-mismatch error contracts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mysql-test")
@DisplayName("Notification HTTP API against MySQL")
class NotificationControllerHttpTest {

    private static final String BASE = "/api/notifications";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private NotificationRepository repository;

    @BeforeEach
    void clearNotifications() {
        repository.deleteAll();
    }

    @Test
    @DisplayName("empty notification list is 200 with an empty array")
    void emptyList() {
        ResponseEntity<NotificationResponse[]> response =
                rest.getForEntity(BASE, NotificationResponse[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEmpty();
    }

    @Test
    @DisplayName("mark one notification as read persists the flag and unknown ids return 404")
    void markRead() {
        notificationService.system("first", "body one");
        notificationService.system("second", "body two");
        Notification first = notificationByTitle("first");
        assertThat(repository.countByReadFalse()).isEqualTo(2);

        ResponseEntity<NotificationResponse> marked = rest.exchange(
                BASE + "/" + first.getId() + "/read",
                HttpMethod.PATCH, null, NotificationResponse.class
        );
        assertThat(marked.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(marked.getBody()).isNotNull();
        assertThat(marked.getBody().id()).isEqualTo(first.getId());
        assertThat(marked.getBody().read()).isTrue();
        assertThat(repository.countByReadFalse()).isEqualTo(1);

        ResponseEntity<ApiErrorResponse> missing = rest.exchange(
                BASE + "/" + UUID.randomUUID() + "/read",
                HttpMethod.PATCH, null, ApiErrorResponse.class
        );
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().message()).isEqualTo("Notification not found");

        ResponseEntity<ApiErrorResponse> invalid = rest.exchange(
                BASE + "/not-a-uuid/read",
                HttpMethod.PATCH, null, ApiErrorResponse.class
        );
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalid.getBody()).isNotNull();
        assertThat(invalid.getBody().message()).contains("'id'");
    }

    @Test
    @DisplayName("read-all marks every notification and returns 204")
    void markAllRead() {
        notificationService.system("one", "body one");
        notificationService.system("two", "body two");
        notificationService.system("three", "body three");
        assertThat(repository.countByReadFalse()).isEqualTo(3);

        ResponseEntity<Void> response = rest.postForEntity(BASE + "/read-all", null, Void.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(repository.countByReadFalse()).isZero();

        List<Notification> notifications = repository.findAll();
        assertThat(notifications).hasSize(3).allMatch(Notification::isRead);
    }

    @Test
    @DisplayName("delete removes a notification once and returns 404 on the second attempt")
    void deleteNotification() {
        notificationService.system("dismiss", "body");
        Notification notification = notificationByTitle("dismiss");

        ResponseEntity<Void> deleted = rest.exchange(
                BASE + "/" + notification.getId(), HttpMethod.DELETE, null, Void.class);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(repository.count()).isZero();

        ResponseEntity<ApiErrorResponse> missing = rest.exchange(
                BASE + "/" + notification.getId(), HttpMethod.DELETE, null, ApiErrorResponse.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().message()).isEqualTo("Notification not found");
    }

    @Test
    @DisplayName("listed notifications expose persisted fields and unread state")
    void listExposesPersistedFields() {
        notificationService.system("System notice", "Body");
        notificationService.system("Second notice", "Body two");

        ResponseEntity<NotificationResponse[]> response =
                rest.getForEntity(BASE, NotificationResponse[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(2);
        assertThat(response.getBody()).allSatisfy(notification -> {
            assertThat(notification.id()).isNotNull();
            assertThat(notification.title()).isNotBlank();
            assertThat(notification.body()).isNotBlank();
            assertThat(notification.read()).isFalse();
            assertThat(notification.createdAt()).isNotNull();
        });
    }

    private Notification notificationByTitle(String title) {
        return repository.findAllByOrderByCreatedAtDesc().stream()
                .filter(notification -> notification.getTitle().equals(title))
                .findFirst()
                .orElseThrow();
    }
}
