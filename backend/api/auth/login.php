<?php
/**
 * POST /api/auth/login.php
 * Body: { "email", "password" }
 * Answers with a token the app must send as "Authorization: Bearer <token>".
 * 403 = the password is right but the email is not verified yet (see register.php / verify_email.php).
 * 429 = too many failed attempts (see core/ratelimit.php): { retry_after: seconds }.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('POST');

// A valid bcrypt hash of a random string. Used when the email does not exist, so
// the answer takes the same time and does not reveal which emails are registered.
const DUMMY_HASH = '$2y$10$t.4b3mhy.U8UQElU.v.ODOcNvf2RtcMRqtTP8seYW2v9gklPxgxc2';

$body = get_json_body();
require_fields($body, ['email', 'password']);

$email    = strtolower(clean_string($body['email'], 150));
$password = (string)$body['password'];

// Too many failed attempts? Refuse BEFORE looking at the password (a right password does not help during the pause)
$L          = limits_config();
$ip         = client_ip();
$pairBucket = rate_bucket('login_fail_pair', $email, $ip);
$ipBucket   = rate_bucket('login_fail_ip', $ip);
$mailBucket = rate_bucket('login_fail_email', $email);
$wait = max(
    rate_blocked($pairBucket, $L['login_fail_pair'], 900) ?? 0,
    rate_blocked($ipBucket, $L['login_fail_ip'], 900) ?? 0,
    rate_blocked($mailBucket, $L['login_fail_email'], 900) ?? 0
);
if ($wait > 0) {
    json_error('Too many failed attempts. Try again in ' . rate_wait_text($wait) . '.', 429, ['retry_after' => $wait]);
}

$stmt = db()->prepare(
    'SELECT id, name, email, role, style_preference, password_hash, email_verified_at FROM users WHERE email = ?'
);
$stmt->execute([$email]);
$user = $stmt->fetch();

$ok = password_verify($password, $user ? $user['password_hash'] : DUMMY_HASH);
if (!$user || !$ok) {
    rate_record($pairBucket);
    rate_record($ipBucket);
    rate_record($mailBucket);
    json_error('Invalid email or password.', 401);
}
rate_clear($pairBucket);          // a successful login forgives the earlier typos from this IP

// Right password, but the email was never confirmed: no token. A new code is emailed (if allowed) and the
// app opens its code screen. 403 on this endpoint ALWAYS means "verify your email".
if ($user['email_verified_at'] === null && email_verification_required()) {
    $issued = otp_issue((int)$user['id'], $user['name'], $user['email']);
    json_error('Please verify your email. ' . ($issued['sent'] ? 'We sent you a new code.' : 'Use the code we sent you, or request a new one.'),
        403, ['verification_required' => true, 'email' => $user['email'], 'retry_after' => $issued['retry_after']]);
}

// Housekeeping: remove expired tokens
db()->prepare('DELETE FROM auth_tokens WHERE expires_at < ?')->execute([date('Y-m-d H:i:s')]);

[$token, $expiresAt] = create_token((int)$user['id']);

json_success([
    'token'      => $token,
    'expires_at' => $expiresAt,
    'user'       => public_user($user),
]);
