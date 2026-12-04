-- Final database-level guard against concurrent duplicate monitor creation.
-- A failure here means the existing database already contains duplicate active monitors;
-- no data is deleted. Remove or archive the duplicates, run Flyway repair, then migrate again.
CREATE UNIQUE INDEX `uq_active_endpoint_url_method`
  ON `api_endpoints` (`active_url_method_hash`);
