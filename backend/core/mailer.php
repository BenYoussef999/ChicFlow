<?php
declare(strict_types=1);
/**
 * Sending an email, without any external library.
 *
 *   mode "smtp": a small SMTP client (works with Gmail, Brevo, any SMTP server; see config.sample.php)
 *   mode "log" : nothing is sent, the email is written to backend/logs/mail.log. DEVELOPMENT ONLY:
 *                it only works when "debug" is true, so a production server can never "send" mails to a file.
 *
 * Nothing secret is ever logged: not the SMTP password, and (outside log mode) not the content of the mail.
 */

/** The "mail" part of config.php, with defaults. */
function mail_config(): array
{
    $c = config()['mail'] ?? [];
    $enc = strtolower((string)($c['encryption'] ?? 'ssl'));
    return [
        'mode'       => strtolower((string)($c['mode'] ?? 'log')),
        'host'       => trim((string)($c['host'] ?? '')),
        'port'       => (int)($c['port'] ?? 465),
        'encryption' => in_array($enc, ['ssl', 'starttls', 'none'], true) ? $enc : 'ssl',
        'username'   => (string)($c['username'] ?? ''),
        'password'   => (string)($c['password'] ?? ''),
        'from_email' => trim((string)($c['from_email'] ?? ($c['username'] ?? ''))),
        'from_name'  => trim((string)($c['from_name'] ?? 'ChicFlow Tunisia')),
        'verify_tls' => ($c['verify_tls'] ?? true) !== false,   // only the automatic tests turn this off
        'timeout'    => max(3, min(60, (int)($c['timeout'] ?? 10))),
        'log_file'   => (string)($c['log_file'] ?? (__DIR__ . '/../logs/mail.log')),
    ];
}

/** A plain address: no line breaks (header injection), no angle brackets, no spaces, no comma. */
function mail_valid_address(string $address): bool
{
    return $address !== ''
        && strlen($address) <= 254
        && !preg_match('/[\r\n<>,;"\s]/', $address)
        && filter_var($address, FILTER_VALIDATE_EMAIL) !== false;
}

/** A header text is one line; non-ASCII text is encoded (RFC 2047). */
function mail_header_text(string $text): string
{
    $text = trim(preg_replace('/[\r\n\x00-\x1F\x7F]+/', ' ', $text) ?? '');
    return preg_match('/[^\x20-\x7E]/', $text) ? '=?UTF-8?B?' . base64_encode($text) . '?=' : $text;
}

/** The complete email (headers + body), lines separated by CRLF. */
function mail_build_message(string $fromEmail, string $fromName, string $to, string $subject, string $body): string
{
    $headers = [
        'Date: ' . date('r'),
        'From: ' . ($fromName !== '' ? mail_header_text($fromName) . " <$fromEmail>" : $fromEmail),
        "To: <$to>",
        'Subject: ' . mail_header_text($subject),
        'Message-ID: <' . bin2hex(random_bytes(12)) . '@chicflow.local>',
        'MIME-Version: 1.0',
        'Content-Type: text/plain; charset=UTF-8',
        'Content-Transfer-Encoding: base64',
    ];
    return implode("\r\n", $headers) . "\r\n\r\n" . chunk_split(base64_encode($body), 76, "\r\n");
}

/**
 * Sends one email with SMTP. Returns [true, ''] or [false, 'what went wrong'] (never contains the password).
 */
function smtp_send(array $c, string $to, string $subject, string $body): array
{
    if (!mail_valid_address($to) || !mail_valid_address($c['from_email'])) {
        return [false, 'invalid sender or recipient address'];
    }
    if ($c['host'] === '') {
        return [false, 'mail.host is empty in config.php'];
    }

    $context = stream_context_create(['ssl' => [
        'verify_peer'       => $c['verify_tls'],
        'verify_peer_name'  => $c['verify_tls'],
        'allow_self_signed' => !$c['verify_tls'],
    ]]);
    if ($c['encryption'] !== 'none' && !extension_loaded('openssl')) {
        return [false, "the PHP openssl extension is not enabled (php.ini: remove the ; before extension=openssl)"];
    }
    $scheme = $c['encryption'] === 'ssl' ? 'ssl' : 'tcp';
    $fp = @stream_socket_client("$scheme://{$c['host']}:{$c['port']}", $errno, $errstr, $c['timeout'], STREAM_CLIENT_CONNECT, $context);
    if (!$fp) {
        $hint = (stripos($errstr, 'certificate') !== false || stripos($errstr, 'SSL') !== false)
            ? ' | Windows PHP often has no list of trusted certificate authorities: set curl.cainfo and openssl.cafile in php.ini (README: SSL certificate error)' : '';
        return [false, "cannot connect to {$c['host']}:{$c['port']} ($errstr)" . $hint];
    }
    stream_set_timeout($fp, $c['timeout']);

    // reads one (possibly multi-line) answer: returns [code, text]
    $read = function () use ($fp): array {
        $text = '';
        while (($line = fgets($fp, 1024)) !== false) {
            $text .= $line;
            if (strlen($line) < 4 || $line[3] !== '-') break;      // "250-more" continues, "250 last" ends
        }
        return [(int)substr($text, 0, 3), trim($text)];
    };
    $send = function (string $line) use ($fp): void { fwrite($fp, $line . "\r\n"); };
    $expect = function (array $codes, string $step) use ($read, $fp): ?string {
        [$code, $text] = $read();
        if (in_array($code, $codes, true)) return null;
        return "SMTP $step: unexpected answer " . ($code ?: 'none (timeout or closed)') . ' ' . substr($text, 0, 120);
    };
    $fail = function (string $why) use ($fp): array {
        @fwrite($fp, "QUIT\r\n");
        @fclose($fp);
        return [false, $why];
    };

    if ($e = $expect([220], 'greeting')) return $fail($e);
    $send('EHLO chicflow.local');
    if ($e = $expect([250], 'EHLO')) return $fail($e);

    if ($c['encryption'] === 'starttls') {
        $send('STARTTLS');
        if ($e = $expect([220], 'STARTTLS')) return $fail($e);
        if (!@stream_socket_enable_crypto($fp, true, STREAM_CRYPTO_METHOD_TLS_CLIENT)) {
            return $fail('SMTP: the TLS handshake failed | Windows PHP often has no list of trusted certificate authorities: set curl.cainfo and openssl.cafile in php.ini (README: SSL certificate error)');
        }
        $send('EHLO chicflow.local');
        if ($e = $expect([250], 'EHLO after STARTTLS')) return $fail($e);
    }

    if ($c['username'] !== '') {
        $send('AUTH LOGIN');
        if ($e = $expect([334], 'AUTH')) return $fail($e);
        $send(base64_encode($c['username']));
        if ($e = $expect([334], 'AUTH user')) return $fail($e);
        $send(base64_encode($c['password']));
        if ($e = $expect([235], 'AUTH password (check the username and the app password)')) return $fail($e);
    }

    $send('MAIL FROM:<' . $c['from_email'] . '>');
    if ($e = $expect([250], 'MAIL FROM')) return $fail($e);
    $send("RCPT TO:<$to>");
    if ($e = $expect([250, 251], 'RCPT TO')) return $fail($e);
    $send('DATA');
    if ($e = $expect([354], 'DATA')) return $fail($e);

    $message = mail_build_message($c['from_email'], $c['from_name'], $to, $subject, $body);
    $message = preg_replace('/^\./m', '..', $message);          // a line that is just "." would end the mail
    fwrite($fp, $message . "\r\n.\r\n");
    if ($e = $expect([250], 'end of message')) return $fail($e);

    $send('QUIT');
    @fclose($fp);
    return [true, ''];
}

/**
 * Sends an email. Returns true when it was sent (or, in "log" mode, written to the log file).
 * On failure returns false and writes the reason to the PHP error log.
 */
function send_mail(string $to, string $subject, string $body): bool
{
    $c = mail_config();

    if ($c['mode'] === 'log') {
        if ((config()['debug'] ?? false) !== true) {
            error_log('[ChicFlow mail] mode "log" is only allowed with debug = true. Set up SMTP in config.php.');
            return false;
        }
        if (!mail_valid_address($to)) return false;
        $dir = dirname($c['log_file']);
        if (!is_dir($dir)) @mkdir($dir, 0775, true);
        $entry = '[' . date('Y-m-d H:i:s') . "] To: $to\nSubject: " . mail_header_text($subject) . "\n$body\n----------------------------------------\n";
        return @file_put_contents($c['log_file'], $entry, FILE_APPEND | LOCK_EX) !== false;
    }

    if ($c['mode'] !== 'smtp') {
        error_log('[ChicFlow mail] unknown mail.mode (use "smtp" or "log")');
        return false;
    }
    [$ok, $error] = smtp_send($c, $to, $subject, $body);
    if (!$ok) error_log('[ChicFlow mail] ' . $error);
    return $ok;
}
