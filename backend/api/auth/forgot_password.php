<?php
/**
 * POST /api/auth/forgot_password.php
 * Body: { "email" }
 * Emails a 6-digit reset code (valid a few minutes) to a registered, verified account.
 * The answer is ALWAYS the same { sent: true, retry_after, expires_in_minutes }, whether or not the email exists,
 * whether the email could be sent or whether the user asked too soon: the API does not tell which emails are
 * registered. (The code is NEVER in the answer: the only way to get it is the mailbox.)
 * 429 only when this IP address asks too often.
 * Next step: auth/reset_password.php.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('POST');

$body = get_json_body();
require_fields($body, ['email']);
$email = strtolower(clean_string($body['email'], 150));
if (!valid_email($email)) json_error('Invalid email address.', 422);

// Requests per IP address (stops emails being sent to many different people)
$forgotBucket = rate_bucket('forgot_ip', client_ip());
rate_enforce($forgotBucket, limits_config()['forgot_per_ip_hour'], 3600, 'Too many requests');
rate_record($forgotBucket);

$stmt = db()->prepare('SELECT id, name, email_verified_at FROM users WHERE email = ?');
$stmt->execute([$email]);
$user = $stmt->fetch();

// An account whose email was never confirmed gets no reset code: it still has to finish its verification
// (logging in sends a verification code). With verification switched off, every account can reset.
if ($user && ($user['email_verified_at'] !== null || !email_verification_required())) {
    $issued = otp_issue((int)$user['id'], $user['name'], $email, 'reset');
    if (!$issued['sent'] && $issued['reason'] === 'mail') {
        error_log('[ChicFlow] password reset email could not be sent (see the mail error above).');
    }
    // cooldown / hourly limit / mail failure: the same answer as success, on purpose
}

json_success([
    'sent'               => true,
    'retry_after'        => otp_config()['cooldown_seconds'],
    'expires_in_minutes' => otp_config()['ttl_minutes'],
]);
