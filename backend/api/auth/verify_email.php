<?php
/**
 * POST /api/auth/verify_email.php
 * Body: { "email", "code" }          (no token needed: the user cannot log in yet)
 * Right code -> the account is verified and the user is logged in: { token, expires_at, user }.
 * Wrong code -> 422. After too many wrong guesses the code stops working: ask for a new one.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('POST');

$body = get_json_body();
require_fields($body, ['email', 'code']);

$email = strtolower(clean_string($body['email'], 150));
$code  = is_string($body['code']) || is_int($body['code']) ? trim((string)$body['code']) : '';

if (!valid_email($email))        json_error('Invalid email address.', 422);
if (!otp_valid_format($code))    json_error('The code has 6 digits.', 422);

// Code guesses per IP address (on top of the 5 guesses per code)
$verifyBucket = rate_bucket('verify_ip', client_ip());
rate_enforce($verifyBucket, limits_config()['verify_per_ip'], 900, 'Too many attempts');
rate_record($verifyBucket);

$stmt = db()->prepare('SELECT id, name, email, role, style_preference, email_verified_at FROM users WHERE email = ?');
$stmt->execute([$email]);
$user = $stmt->fetch();

// Unknown email, or already verified: same answer as a wrong code (nothing to learn here)
if (!$user || $user['email_verified_at'] !== null) {
    json_error('Invalid code.', 422);
}

switch (otp_check((int)$user['id'], $code)) {
    case 'ok':
        break;
    case 'expired':
        json_error('This code has expired. Request a new one.', 422);
    case 'locked':
        json_error('Too many wrong codes. Request a new one.', 422);
    default:
        json_error('Invalid code.', 422);
}

db()->prepare('UPDATE users SET email_verified_at = ? WHERE id = ?')->execute([date('Y-m-d H:i:s'), (int)$user['id']]);
[$token, $expiresAt] = create_token((int)$user['id']);

json_success([
    'token'      => $token,
    'expires_at' => $expiresAt,
    'user'       => public_user($user),
]);
