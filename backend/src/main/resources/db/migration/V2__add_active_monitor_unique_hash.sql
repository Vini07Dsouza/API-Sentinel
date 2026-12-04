-- Active monitors are unique by URL + HTTP method, but archived monitors must not conflict.
-- A generated hash keeps the unique key inside InnoDB's index-length limit (URL is 2048 chars).
-- Archived rows produce NULL, and MySQL allows multiple NULL values in a unique index.
ALTER TABLE `api_endpoints`
  ADD COLUMN `active_url_method_hash` BINARY(32)
  GENERATED ALWAYS AS (
    CASE
      WHEN `deleted_at` IS NULL
        THEN UNHEX(SHA2(CONCAT(LOWER(TRIM(`url`)), '|', `http_method`), 256))
      ELSE NULL
    END
  ) STORED;
