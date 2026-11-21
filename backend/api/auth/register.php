<?php
/**
 * POST /api/auth/register.php
 * Body: { "name", "email", "password", "style_preference"? }
 * Creates a normal user (role is ALWAYS 'user', whatever the client sends).
 *
 * With email verification ON (default, see config.php):
 *   the account is created "not verified", a 6-digit code is emailed, and the answer has NO token:
 *   { verification_required: true, email, email_sent, retry_after }. The app then asks for the code
 *   (auth/verify_email.php). Registering again with the same, still unverified email replaces the name and
 *   password and sends a new code (the latest registration wins, the old code stops working).
 * With verification OFF: the user is logged in right away, like before.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('POST');

$body = get_json_body();
require_fields($body, ['name', 'email', 'password']);

$name     = clean_string($body['name'], 100);
$email    = strtolower(clean_string($body['email'], 150));
$password = (string)$body['password'];
$style    = normalize_style($body['style_preference'] ?? null);

if (!valid_name($name))         json_error('Name must have at least 2 characters.', 422);
if (!valid_email($email))       json_error('Invalid email address.', 422);
if (!valid_password($password)) json_error('Password must have between 8 and 72 characters.', 422);

// Registrations per IP address (stops spam accounts and emails sent to strangers)
$regBucket = rate_bucket('register_ip', client_ip());
rate_enforce($regBucket, limits_config()['register_per_ip_hour'], 3600, 'Too many registrations from this connection');
rate_record($regBucket);

$verify = email_verification_required();
$hash   = password_hash($password, PASSWORD_DEFAULT);

$check = db()->prepare('SELECT id, email_verified_at FROM users WHERE email = ?');
$check->execute([$email]);
$existing = $check->fetch();

if ($existing && ($existing['email_verified_at'] !== null || !$verify)) {
    json_error('This email is already registered.', 409);
}

if ($existing) {
    // Registered before but never confirmed: the new registration replaces the old one
    db()->prepare('UPDATE users SET name = ?, password_hash = ?, style_preference = ? WHERE id = ?')
        ->execute([$name, $hash, $style, (int)$existing['id']]);
    $userId = (int)$existing['id'];
    // The old code belongs to the OLD registration: it must not verify the new one
    db()->prepare('UPDATE email_otps SET consumed = 1 WHERE user_id = ?')->execute([$userId]);
} else {
    try {
        $insert = db()->prepare(
            'INSERT INTO users (name, email, password_hash, style_preference, email_verified_at) VALUES (?, ?, ?, ?, ?)'
        );
        $insert->execute([$name, $email, $hash, $style, $verify ? null : date('Y-m-d H:i:s')]);
    } catch (PDOException $e) {
        // Two registrations with the same email at the same moment
        if ($e->getCode() === '23000') {
            json_error('This email is already registered.', 409);
        }
        throw $e;
    }
    $userId = (int)db()->lastInsertId();
}

if ($verify) {
    $issued = otp_issue($userId, $name, $email);
    json_success([
        'verification_required' => true,
        'email'                 => $email,
        'email_sent'            => $issued['sent'],
        'retry_after'           => $issued['retry_after'],
        'expires_in_minutes'    => otp_config()['ttl_minutes'],
    ], 201);
}

[$token, $expiresAt] = create_token($userId);

$row = db()->prepare('SELECT id, name, email, role, style_preference FROM users WHERE id = ?');
$row->execute([$userId]);

json_success([
    'token'      => $token,
    'expires_at' => $expiresAt,
    'user'       => public_user($row->fetch()),
], 201);
