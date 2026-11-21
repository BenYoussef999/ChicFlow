-- =====================================================================
-- Migration 003: email verification with a one-time code (OTP).
-- Run ONCE on a database created before this stage.
-- phpMyAdmin: select the chicflow database -> SQL tab -> paste -> Go.
-- (A database created with the NEW schema.sql already has these:
--  running this on it fails with "Duplicate column name", which is harmless.)
-- Accounts that already exist are marked as verified, so nobody is locked out.
-- =====================================================================

ALTER TABLE users
  ADD COLUMN email_verified_at DATETIME NULL AFTER style_preference;

UPDATE users SET email_verified_at = created_at WHERE email_verified_at IS NULL;

CREATE TABLE IF NOT EXISTS email_otps (
  id         INT AUTO_INCREMENT PRIMARY KEY,
  user_id    INT NOT NULL,
  code_hash  VARCHAR(255) NOT NULL,                   -- bcrypt hash of the 6-digit code (the code itself is never stored)
  expires_at DATETIME NOT NULL,
  attempts   TINYINT NOT NULL DEFAULT 0,              -- wrong guesses so far
  consumed   TINYINT(1) NOT NULL DEFAULT 0,           -- 1 = used, replaced by a newer code, or locked
  created_at DATETIME NOT NULL,
  KEY idx_otp_user (user_id, created_at),
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
