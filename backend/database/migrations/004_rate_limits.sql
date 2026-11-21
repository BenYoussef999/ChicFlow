-- =====================================================================
-- Migration 004: rate limits (login throttling, AI limit, registration limit).
-- Run ONCE on a database created before this stage.
-- phpMyAdmin: select the chicflow database -> SQL tab -> paste -> Go.
-- (A database created with the NEW schema.sql already has it: harmless.)
-- =====================================================================

CREATE TABLE IF NOT EXISTS rate_events (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  bucket     VARCHAR(120) NOT NULL,                   -- what is limited, e.g. "login_fail_pair:<hash>" (emails/IPs are hashed)
  created_at DATETIME NOT NULL,
  KEY idx_rate_bucket (bucket, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
