-- Baseline schema matching the Hibernate model at the start of Workstream 10.
-- CREATE TABLE IF NOT EXISTS makes this safe to apply to an existing database without
-- dropping or rewriting tables; Hibernate then validates the migrated schema.

CREATE TABLE IF NOT EXISTS `api_endpoints` (
  `consecutive_failures` int NOT NULL,
  `enabled` bit(1) NOT NULL,
  `expected_status_code` int NOT NULL,
  `last_status_code` int DEFAULT NULL,
  `monitoring_interval_seconds` int NOT NULL,
  `timeout_ms` int NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `deleted_at` datetime(6) DEFAULT NULL,
  `last_checked_at` datetime(6) DEFAULT NULL,
  `last_response_ms` bigint DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  `version` bigint DEFAULT NULL,
  `id` char(36) NOT NULL,
  `name` varchar(120) NOT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `url` varchar(2048) NOT NULL,
  `api_key_value` varchar(4096) DEFAULT NULL,
  `auth_secret` varchar(4096) DEFAULT NULL,
  `api_key_header` varchar(255) DEFAULT NULL,
  `auth_username` varchar(255) DEFAULT NULL,
  `headers_json` text,
  `auth_type` enum('API_KEY','BASIC','BEARER','NONE') NOT NULL,
  `http_method` enum('DELETE','GET','HEAD','OPTIONS','PATCH','POST','PUT') NOT NULL,
  `last_status` enum('DEGRADED','DOWN','OPERATIONAL','PAUSED','PENDING') NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_endpoint_enabled_deleted` (`enabled`,`deleted_at`),
  KEY `idx_endpoint_last_checked` (`last_checked_at`),
  KEY `idx_endpoint_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `app_settings` (
  `consecutive_failures` int NOT NULL,
  `default_interval_seconds` int NOT NULL,
  `default_timeout_ms` int NOT NULL,
  `follow_redirects` bit(1) NOT NULL,
  `latency_critical_ms` int NOT NULL,
  `latency_warning_ms` int NOT NULL,
  `notify_email` bit(1) NOT NULL,
  `notify_slack` bit(1) NOT NULL,
  `notify_sms` bit(1) NOT NULL,
  `on_degraded` bit(1) NOT NULL,
  `on_incident_opened` bit(1) NOT NULL,
  `on_incident_resolved` bit(1) NOT NULL,
  `uptime_target` double NOT NULL,
  `weekly_report` bit(1) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `phone` varchar(32) NOT NULL,
  `region` varchar(32) NOT NULL,
  `account_timezone` varchar(64) NOT NULL,
  `account_company` varchar(120) NOT NULL,
  `account_name` varchar(120) NOT NULL,
  `slack_webhook` varchar(512) NOT NULL,
  `account_email` varchar(255) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `incidents` (
  `failure_count` int NOT NULL,
  `acknowledged_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `last_failure_at` datetime(6) DEFAULT NULL,
  `resolved_at` datetime(6) DEFAULT NULL,
  `started_at` datetime(6) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `version` bigint DEFAULT NULL,
  `endpoint_id` char(36) NOT NULL,
  `id` char(36) NOT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `description` varchar(2000) DEFAULT NULL,
  `title` varchar(255) NOT NULL,
  `resolution_type` enum('AUTOMATIC','MANUAL') DEFAULT NULL,
  `severity` enum('CRITICAL','MAJOR','MINOR') NOT NULL,
  `status` enum('ACKNOWLEDGED','OPEN','RESOLVED') NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_incident_endpoint_status` (`endpoint_id`,`status`),
  KEY `idx_incident_status` (`status`),
  KEY `idx_incident_started` (`started_at`),
  CONSTRAINT `FK202orn3xnb30vjug9j83qv4bv` FOREIGN KEY (`endpoint_id`) REFERENCES `api_endpoints` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `incident_events` (
  `created_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `incident_id` char(36) NOT NULL,
  `message` varchar(2000) NOT NULL,
  `event_type` enum('ACKNOWLEDGED','FAILURE','NOTE','OPENED','RESOLVED','UPDATE') NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_event_incident_created` (`incident_id`,`created_at`),
  CONSTRAINT `FKpir4jn87a7oqoqysn9q4nxdnb` FOREIGN KEY (`incident_id`) REFERENCES `incidents` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `monitoring_results` (
  `attempt_count` int NOT NULL,
  `status_code` int DEFAULT NULL,
  `success` bit(1) NOT NULL,
  `checked_at` datetime(6) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `id` bigint NOT NULL AUTO_INCREMENT,
  `response_time_ms` bigint DEFAULT NULL,
  `endpoint_id` char(36) NOT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `failure_kind` enum('CIRCUIT_OPEN','CONNECT','DNS','HTTP_STATUS','INVALID_URL','NONE','REDIRECT','TIMEOUT','TLS','UNKNOWN') NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_result_endpoint_checked` (`endpoint_id`,`checked_at`),
  KEY `idx_result_checked` (`checked_at`),
  KEY `idx_result_success` (`success`),
  CONSTRAINT `FK4ylajtyqxwcm8vpjmu4pd5h5j` FOREIGN KEY (`endpoint_id`) REFERENCES `api_endpoints` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `notifications` (
  `is_read` bit(1) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `endpoint_id` char(36) DEFAULT NULL,
  `id` char(36) NOT NULL,
  `incident_id` char(36) DEFAULT NULL,
  `body` varchar(2000) NOT NULL,
  `title` varchar(255) NOT NULL,
  `kind` enum('DEGRADED','INCIDENT','RECOVERY','SYSTEM') NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_notification_created` (`created_at`),
  KEY `idx_notification_read` (`is_read`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
