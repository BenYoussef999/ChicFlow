-- =====================================================================
-- Migration 005: "forgot password". A one-time code now has a purpose:
--   'verify' = confirm the email at registration (what every existing code is)
--   'reset'  = reset a forgotten password
-- Run ONCE on a database created before this stage.
-- phpMyAdmin: select the chicflow database -> SQL tab -> paste -> Go.
-- (A database created with the NEW schema.sql already has it:
--  running this on it fails with "Duplicate column name", which is harmless.)
-- =====================================================================

ALTER TABLE email_otps
  ADD COLUMN purpose ENUM('verify','reset') NOT NULL DEFAULT 'verify' AFTER user_id;
