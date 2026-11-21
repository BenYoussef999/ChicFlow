<?php
declare(strict_types=1);
/**
 * Rate limits: "no more than N of these in the last W seconds".
 *
 * Every event (a failed login, a registration, an AI call...) is a row in rate_events with a bucket name.
 * Emails and IP addresses are stored hashed, never in clear text.
 *
 * Login throttling uses THREE buckets, so a stranger cannot lock you out of your own account:
 *   pair  = this email from this IP     (5 per 15 min)   <- the one that stops password guessing
 *   ip    = any email from this IP      (30 per 15 min)  <- stops one machine trying many accounts
 *   email = this email from anywhere    (25 per 15 min)  <- slows guessing spread over many IPs
 * Someone failing 5 times from THEIR IP is blocked only for THEIR IP: you can still log in from yours.
 */

/** The "limits" part of config.php with defaults. */
function limits_config(): array
{
    $c = config()['limits'] ?? [];
    $n = fn(string $key, int $default): int => max(1, (int)($c[$key] ?? $default));
    return [
        'enabled'              => ($c['enabled'] ?? true) !== false,
        'login_fail_pair'      => $n('login_fail_pair', 5),
        'login_fail_ip'        => $n('login_fail_ip', 30),
        'login_fail_email'     => $n('login_fail_email', 25),
        'register_per_ip_hour' => $n('register_per_ip_hour', 30),
        'verify_per_ip'        => $n('verify_per_ip', 40),
        'resend_per_ip_hour'   => $n('resend_per_ip_hour', 15),
        'forgot_per_ip_hour'   => $n('forgot_per_ip_hour', 10),
        'reset_per_ip'         => $n('reset_per_ip', 40),
        'photo_per_user_hour'  => $n('photo_per_user_hour', 60),
        'ai_per_user_hour'     => $n('ai_per_user_hour', 10),
        'ai_per_user_day'      => $n('ai_per_user_day', 40),
        'trust_proxy'          => ($c['trust_proxy'] ?? false) === true,
    ];
}

/**
 * The visitor's IP address. X-Forwarded-For can be written by anybody, so it is used ONLY when
 * config.php says the server is behind your own reverse proxy (limits.trust_proxy).
 */
function client_ip(): string
{
    $ip = (string)($_SERVER['REMOTE_ADDR'] ?? '0.0.0.0');
    if (limits_config()['trust_proxy'] && !empty($_SERVER['HTTP_X_FORWARDED_FOR'])) {
        $first = trim(explode(',', (string)$_SERVER['HTTP_X_FORWARDED_FOR'])[0]);
        if (filter_var($first, FILTER_VALIDATE_IP) !== false) $ip = $first;
    }
    return $ip;
}

/** "kind:hash" - a bucket name that does not contain the email or IP in clear text. */
function rate_bucket(string $kind, string ...$parts): string
{
    return $kind . ':' . substr(hash('sha256', implode('|', array_map('strtolower', $parts))), 0, 32);
}

/** Seconds to wait when more than $max events happened in the last $window seconds, otherwise null. */
function rate_blocked(string $bucket, int $max, int $window): ?int
{
    if (!limits_config()['enabled']) return null;

    $stmt = db()->prepare('SELECT COUNT(*), MIN(created_at) FROM rate_events WHERE bucket = ? AND created_at > ?');
    $stmt->execute([$bucket, date('Y-m-d H:i:s', time() - $window)]);
    [$count, $oldest] = array_values($stmt->fetch());
    if ((int)$count < $max) return null;

    // Blocked until enough old events have left the window
    $stmt = db()->prepare('SELECT created_at FROM rate_events WHERE bucket = ? AND created_at > ? ORDER BY created_at DESC LIMIT 1 OFFSET ' . ($max - 1));
    $stmt->execute([$bucket, date('Y-m-d H:i:s', time() - $window)]);
    $nth = $stmt->fetchColumn();
    return max(1, strtotime((string)($nth ?: $oldest)) + $window - time());
}

function rate_record(string $bucket): void
{
    if (!limits_config()['enabled']) return;
    db()->prepare('INSERT INTO rate_events (bucket, created_at) VALUES (?, ?)')->execute([$bucket, date('Y-m-d H:i:s')]);
    if (random_int(1, 100) === 1) {                                  // housekeeping: nothing is kept longer than 2 days
        db()->prepare('DELETE FROM rate_events WHERE created_at < ?')->execute([date('Y-m-d H:i:s', time() - 172800)]);
    }
}

function rate_clear(string $bucket): void
{
    db()->prepare('DELETE FROM rate_events WHERE bucket = ?')->execute([$bucket]);
}

/** Answers 429 and stops when the bucket is full. $what = the sentence start, e.g. "Too many failed attempts". */
function rate_enforce(string $bucket, int $max, int $window, string $what): void
{
    $wait = rate_blocked($bucket, $max, $window);
    if ($wait !== null) {
        json_error($what . '. Try again in ' . rate_wait_text($wait) . '.', 429, ['retry_after' => $wait]);
    }
}

/** 45 -> "45 seconds", 600 -> "10 minutes", 5400 -> "2 hours" */
function rate_wait_text(int $seconds): string
{
    if ($seconds < 90)   return $seconds . ' second' . ($seconds === 1 ? '' : 's');
    if ($seconds < 5400) { $m = (int)ceil($seconds / 60); return $m . ' minute' . ($m === 1 ? '' : 's'); }
    $h = (int)ceil($seconds / 3600);
    return $h . ' hour' . ($h === 1 ? '' : 's');
}
