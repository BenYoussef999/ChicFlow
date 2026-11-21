<?php
/**
 * POST /api/auth/resend_otp.php
 * Body: { "email" }
 * Sends a new code to an account that is not verified yet. The old code stops working.
 * Unknown or already verified emails get the same "sent" answer (the API does not tell which emails exist).
 * 429 when asked too often: { retry_after: seconds }.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('POST');

$body = get_json_body();
require_fields($body, ['email']);
$email = strtolower(clean_string($body['email'], 150));
if (!valid_email($email)) json_error('Invalid email address.', 422);

// "Resend" requests per IP address (stops emails being sent to many different people)
$resendBucket = rate_bucket('resend_ip', client_ip());
rate_enforce($resendBucket, limits_config()['resend_per_ip_hour'], 3600, 'Too many requests');
rate_record($resendBucket);

$stmt = db()->prepare('SELECT id, name, email_verified_at FROM users WHERE email = ?');
$stmt->execute([$email]);
$user = $stmt->fetch();

if ($user && $user['email_verified_at'] === null) {
    $issued = otp_issue((int)$user['id'], $user['name'], $email);
    if ($issued['reason'] === 'cooldown') {
        json_error('Please wait ' . $issued['retry_after'] . ' seconds before asking for another code.', 429, ['retry_after' => $issued['retry_after']]);
    }
    if ($issued['reason'] === 'hourly') {
        json_error('Too many codes requested. Try again later.', 429, ['retry_after' => $issued['retry_after']]);
    }
    if (!$issued['sent']) {
        json_error('The email could not be sent. Try again in a moment.', 502);
    }
    json_success(['sent' => true, 'retry_after' => $issued['retry_after']]);
}

json_success(['sent' => true, 'retry_after' => otp_config()['cooldown_seconds']]);
