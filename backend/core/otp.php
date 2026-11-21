<?php
declare(strict_types=1);
/**
 * One-time codes (OTP) sent by email, for two purposes (email_otps.purpose):
 *   'verify' = confirm the email address at registration
 *   'reset'  = forgot password (a code that proves the user can read the mailbox)
 * A code only works for the purpose it was issued for: a verification code cannot reset a password,
 * and a reset code cannot verify an account. Cooldown and hourly limits are counted per purpose.
 *
 *  - register: the account is created "not verified" and a 6-digit code is emailed. No token yet.
 *  - verify_email: email + code -> the account is verified and the user is logged in.
 *  - The code is stored only as a bcrypt hash, expires after a few minutes, and allows a few wrong guesses.
 *  - A new code cannot be requested too often (cooldown + a maximum per hour).
 *  - The code is NEVER sent back in an API answer: the only way to get it is the mailbox.
 */

/** The "otp" part of config.php, with defaults. */
function otp_config(): array
{
    $c = config()['otp'] ?? [];
    return [
        'ttl_minutes'      => max(1, (int)($c['ttl_minutes'] ?? 10)),
        'max_attempts'     => max(1, min(10, (int)($c['max_attempts'] ?? 5))),
        'cooldown_seconds' => max(0, (int)($c['cooldown_seconds'] ?? 60)),
        'max_per_hour'     => max(1, (int)($c['max_per_hour'] ?? 5)),
    ];
}

/** Is email verification switched on in config.php? (default: yes) */
function email_verification_required(): bool
{
    return (config()['require_email_verification'] ?? true) !== false;
}

/** The purposes a code can have. Anything else is a programming error. */
function otp_purpose(string $purpose): string
{
    if ($purpose !== 'verify' && $purpose !== 'reset') {
        throw new InvalidArgumentException('Unknown OTP purpose.');
    }
    return $purpose;
}

/** The format of a code: exactly 6 digits. */
function otp_valid_format(string $code): bool
{
    return (bool)preg_match('/^[0-9]{6}$/', $code);
}

/**
 * Can this user get a new code now?
 * Returns ['ok' => true] or ['ok' => false, 'reason' => 'cooldown'|'hourly', 'retry_after' => seconds].
 */
function otp_can_send(int $userId, string $purpose = 'verify'): array
{
    $o       = otp_config();
    $now     = time();
    $purpose = otp_purpose($purpose);

    $last = db()->prepare('SELECT created_at FROM email_otps WHERE user_id = ? AND purpose = ? ORDER BY id DESC LIMIT 1');
    $last->execute([$userId, $purpose]);
    $row = $last->fetch();
    if ($row) {
        $wait = strtotime($row['created_at']) + $o['cooldown_seconds'] - $now;
        if ($wait > 0) return ['ok' => false, 'reason' => 'cooldown', 'retry_after' => $wait];
    }

    $count = db()->prepare('SELECT COUNT(*), MIN(created_at) FROM email_otps WHERE user_id = ? AND purpose = ? AND created_at > ?');
    $count->execute([$userId, $purpose, date('Y-m-d H:i:s', $now - 3600)]);
    [$n, $oldest] = array_values($count->fetch());
    if ((int)$n >= $o['max_per_hour']) {
        return ['ok' => false, 'reason' => 'hourly', 'retry_after' => max(1, strtotime((string)$oldest) + 3600 - $now)];
    }
    return ['ok' => true];
}

/** Text of the email. $name comes from the user: line breaks are removed. */
function otp_email_body(string $name, string $code, int $minutes): string
{
    $name = trim(preg_replace('/[\r\n\x00-\x1F]+/', ' ', $name) ?? '');
    return "Hello $name,\n\n"
        . "Your ChicFlow Tunisia verification code is:\n\n    $code\n\n"
        . "It expires in $minutes minutes. If you did not create an account, you can ignore this email.\n";
}

/** Text of the "forgot password" email. $name comes from the user: line breaks are removed. */
function otp_reset_email_body(string $name, string $code, int $minutes): string
{
    $name = trim(preg_replace('/[\r\n\x00-\x1F]+/', ' ', $name) ?? '');
    return "Hello $name,\n\n"
        . "Your ChicFlow Tunisia password reset code is:\n\n    $code\n\n"
        . "It expires in $minutes minutes. If you did not ask to reset your password, you can ignore this email: your password has not changed.\n";
}

/**
 * Creates a new code for the user and emails it. Older codes of the SAME purpose stop working.
 * Returns ['sent' => bool, 'reason' => null|'cooldown'|'hourly'|'mail', 'retry_after' => seconds].
 */
function otp_issue(int $userId, string $name, string $email, string $purpose = 'verify'): array
{
    $purpose = otp_purpose($purpose);
    $allowed = otp_can_send($userId, $purpose);
    if (!$allowed['ok']) {
        return ['sent' => false, 'reason' => $allowed['reason'], 'retry_after' => $allowed['retry_after']];
    }

    $o    = otp_config();
    $code = str_pad((string)random_int(0, 999999), 6, '0', STR_PAD_LEFT);
    $now  = date('Y-m-d H:i:s');

    db()->prepare('UPDATE email_otps SET consumed = 1 WHERE user_id = ? AND purpose = ? AND consumed = 0')->execute([$userId, $purpose]);
    db()->prepare('INSERT INTO email_otps (user_id, purpose, code_hash, expires_at, created_at) VALUES (?, ?, ?, ?, ?)')
        ->execute([$userId, $purpose, password_hash($code, PASSWORD_DEFAULT), date('Y-m-d H:i:s', time() + $o['ttl_minutes'] * 60), $now]);
    db()->prepare('DELETE FROM email_otps WHERE created_at < ?')->execute([date('Y-m-d H:i:s', time() - 86400)]);   // housekeeping

    $sent = $purpose === 'reset'
        ? send_mail($email, 'Your ChicFlow password reset code', otp_reset_email_body($name, $code, $o['ttl_minutes']))
        : send_mail($email, 'Your ChicFlow verification code', otp_email_body($name, $code, $o['ttl_minutes']));
    return ['sent' => $sent, 'reason' => $sent ? null : 'mail', 'retry_after' => $o['cooldown_seconds']];
}

/**
 * Checks a code. Returns 'ok', 'invalid', 'expired' or 'locked' (too many wrong guesses: ask for a new code).
 * The attempt is counted BEFORE the code is compared, so guesses sent in parallel cannot exceed the limit.
 */
function otp_check(int $userId, string $code, string $purpose = 'verify'): string
{
    $o       = otp_config();
    $purpose = otp_purpose($purpose);

    $stmt = db()->prepare('SELECT id, code_hash, expires_at, attempts FROM email_otps WHERE user_id = ? AND purpose = ? AND consumed = 0 ORDER BY id DESC LIMIT 1');
    $stmt->execute([$userId, $purpose]);
    $row = $stmt->fetch();
    if (!$row) return 'invalid';
    if (strtotime($row['expires_at']) < time()) return 'expired';

    $count = db()->prepare('UPDATE email_otps SET attempts = attempts + 1 WHERE id = ? AND consumed = 0 AND attempts < ?');
    $count->execute([(int)$row['id'], $o['max_attempts']]);
    if ($count->rowCount() === 0) return 'locked';

    if (password_verify($code, $row['code_hash'])) {
        // consumed = 0 in the condition: two requests with the right code cannot both succeed
        $use = db()->prepare('UPDATE email_otps SET consumed = 1 WHERE id = ? AND consumed = 0');
        $use->execute([(int)$row['id']]);
        return $use->rowCount() === 1 ? 'ok' : 'invalid';
    }

    if ((int)$row['attempts'] + 1 >= $o['max_attempts']) {
        db()->prepare('UPDATE email_otps SET consumed = 1 WHERE id = ?')->execute([(int)$row['id']]);
        return 'locked';
    }
    return 'invalid';
}
