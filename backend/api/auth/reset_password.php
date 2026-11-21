<?php
/**
 * POST /api/auth/reset_password.php
 * Body: { "email", "code", "new_password" }
 * Right code -> the password is changed, every login of that account is ended (all tokens deleted)
 * and { reset: true } is returned. NO token: the user logs in again with the new password.
 * Wrong code -> 422. After too many wrong guesses the code stops working: ask for a new one.
 * Only a code from forgot_password.php works here (a registration code does not).
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('POST');

$body = get_json_body();
require_fields($body, ['email', 'code', 'new_password']);

$email = strtolower(clean_string($body['email'], 150));
$code  = is_string($body['code']) || is_int($body['code']) ? trim((string)$body['code']) : '';
$new   = is_string($body['new_password']) ? $body['new_password'] : '';

if (!valid_email($email))     json_error('Invalid email address.', 422);
if (!otp_valid_format($code)) json_error('The code has 6 digits.', 422);
if (!valid_password($new))    json_error('Password must have between 8 and 72 characters.', 422);

// Code guesses per IP address (on top of the 5 guesses per code)
$resetBucket = rate_bucket('reset_ip', client_ip());
rate_enforce($resetBucket, limits_config()['reset_per_ip'], 900, 'Too many attempts');
rate_record($resetBucket);

$stmt = db()->prepare('SELECT id, email_verified_at FROM users WHERE email = ?');
$stmt->execute([$email]);
$user = $stmt->fetch();

// Unknown email: same answer as a wrong code (nothing to learn here)
if (!$user) json_error('Invalid code.', 422);

switch (otp_check((int)$user['id'], $code, 'reset')) {
    case 'ok':
        break;
    case 'expired':
        json_error('This code has expired. Request a new one.', 422);
    case 'locked':
        json_error('Too many wrong codes. Request a new one.', 422);
    default:
        json_error('Invalid code.', 422);
}

$userId = (int)$user['id'];
db()->prepare('UPDATE users SET password_hash = ? WHERE id = ?')
    ->execute([password_hash($new, PASSWORD_DEFAULT), $userId]);

// Whoever was logged in with the old password (a thief, for example) is logged out everywhere
db()->prepare('DELETE FROM auth_tokens WHERE user_id = ?')->execute([$userId]);

// Reading the mailbox proves the email address too
if ($user['email_verified_at'] === null) {
    db()->prepare('UPDATE users SET email_verified_at = ? WHERE id = ?')->execute([date('Y-m-d H:i:s'), $userId]);
}
// Any other pending code (registration or reset) is now useless
db()->prepare('UPDATE email_otps SET consumed = 1 WHERE user_id = ?')->execute([$userId]);

// The owner of the mailbox may have been locked out by failed logins: let them in
$ip = client_ip();
rate_clear(rate_bucket('login_fail_pair', $email, $ip));
rate_clear(rate_bucket('login_fail_email', $email));

json_success(['reset' => true]);
