<?php
/**
 * GET /api/ping.php
 * Health check: PHP runs, the database is reachable, the schema is imported AND migrated.
 */
require __DIR__ . '/../core/bootstrap.php';
require_method('GET');

$tables = (int)db()->query(
    'SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()'
)->fetchColumn();

$hasUuid = (int)db()->query(
    "SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'clothing_items' AND column_name = 'client_uuid'"
)->fetchColumn() === 1;

$hasOtp = (int)db()->query(
    "SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'email_verified_at'"
)->fetchColumn() === 1;

$hasPurpose = (int)db()->query(
    "SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'email_otps' AND column_name = 'purpose'"
)->fetchColumn() === 1;

json_success([
    'app'         => 'ChicFlow Tunisia API',
    'php_version' => PHP_VERSION,
    'server_time' => date('Y-m-d H:i:s'),
    'database'    => 'connected',
    'table_count' => $tables,
    'migrated'    => $hasUuid && $hasOtp && $hasPurpose && $tables >= 11,   // false -> run database/migrations/002 to 005
    'schema_ok'   => $tables >= 11 && $hasUuid && $hasOtp && $hasPurpose,
]);
