<?php
declare(strict_types=1);

require_once __DIR__ . '/servers_helper.php';
/**
 * Automatic test of the email verification (OTP) and of the mail sender. It NEVER sends a real email:
 * it starts a FAKE mail server and a second copy of the API that uses it.
 *
 * Run (from the project folder, MySQL running, backend/config/config.php filled in):
 *     php backend/tests/otp_test.php
 * Needs the PHP curl extension (and openssl for the encryption checks). Takes about a minute (it waits for the
 * "ask again in N seconds" delays). Creates temporary users, like api_test.php does.
 */

$passed = 0;
$failed = 0;
function check(bool $ok, string $label): void
{
    global $passed, $failed;
    if ($ok) { $passed++; echo "  PASS  $label\n"; } else { $failed++; echo "  FAIL  $label\n"; }
}
function section(string $t): void { echo "\n== $t ==\n"; }

date_default_timezone_set('Africa/Tunis');      // the same time zone as core/bootstrap.php: dates written by the server are compared here
ini_set('error_log', NULL_DEVICE);       // the mailer logs every failure: expected here, not worth printing
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => ['mode' => 'log']];
function config(): array { return $GLOBALS['TEST_CFG']; }
require_once __DIR__ . '/../core/response.php';
require_once __DIR__ . '/../core/mailer.php';

// ============================================================================ helpers

$work = sys_get_temp_dir() . '/chicflow_otp_test_' . bin2hex(random_bytes(3));
@mkdir($work, 0777, true);
register_shutdown_function(function () use ($work) {
    foreach (glob("$work/*/inbox/*") ?: [] as $f) @unlink($f);
    foreach (glob("$work/*/*") ?: [] as $f) { if (is_file($f)) @unlink($f); }
});

function start_smtp(string $name, string $security = 'plain', ?string $cert = null): array
{
    global $work;
    $dir  = "$work/$name";
    $port = free_port();
    @mkdir($dir, 0777, true);
    file_put_contents("$dir/mode", 'ok');
    $cmd = [PHP_BINARY, __DIR__ . '/fake_smtp.php', (string)$port, $dir, $security];
    if ($cert !== null) $cmd[] = $cert;
    start_process($cmd, __DIR__, [], $port, $name === 'api' ? 'smtp_api' : "smtp_$name");
    return ['port' => $port, 'dir' => $dir];
}
function smtp_mode(array $smtp, string $mode): void { file_put_contents($smtp['dir'] . '/mode', $mode); }
function inbox(array $smtp): array
{
    $files = glob($smtp['dir'] . '/inbox/*.eml') ?: [];
    natsort($files);
    $mails = [];
    foreach ($files as $f) {
        $raw = (string)file_get_contents($f);
        [$envelope, $data] = explode("\n\n", $raw, 2);
        preg_match('/X-Envelope-From: (.*)/', $envelope, $mf);
        preg_match('/X-Envelope-To: (.*)/', $envelope, $mt);
        [$headers, $body] = array_pad(explode("\r\n\r\n", $data, 2), 2, '');
        $mails[] = ['from' => trim($mf[1] ?? ''), 'to' => trim($mt[1] ?? ''), 'headers' => $headers,
            'body' => (string)base64_decode(str_replace("\r\n", '', $body))];
    }
    return $mails;
}
function mails_to(array $smtp, string $email): array { return array_values(array_filter(inbox($smtp), fn($m) => $m['to'] === $email)); }
function last_code(array $smtp, string $email): ?string
{
    $m = mails_to($smtp, $email);
    if (!$m) return null;
    return preg_match('/\b(\d{6})\b/', end($m)['body'], $x) ? $x[1] : null;
}
function wrong_code(string $right): string { return $right === '000000' ? '111111' : '000000'; }

// ============================================================================ 1. the mail functions (no network)
section('Mail functions');
foreach (['a@b.co', 'first.last+tag@example.com'] as $good) check(mail_valid_address($good), "valid address: $good");
foreach (["a@b.co\r\nBcc: x@y.z", "a@b.co\nX: y", 'a b@c.de', '<a@b.co>', 'a@b.co,c@d.ef', '"a"@b.co', '', 'no-at-sign', str_repeat('a', 250) . '@b.co'] as $bad) {
    check(!mail_valid_address($bad), 'refused address: ' . json_encode($bad));
}
check(mail_header_text("Hello\r\nBcc: spy@evil.com") === 'Hello Bcc: spy@evil.com', 'a header text is one single line');
check(strpos(mail_header_text('Vérification café'), '=?UTF-8?B?') === 0, 'a non-ASCII subject is encoded');
$msg = mail_build_message('from@x.tn', 'Chic Flow', 'to@y.tn', 'Hi', "Line 1\nLine é");
[$h, $b] = explode("\r\n\r\n", $msg, 2);
check(strpos($h, 'To: <to@y.tn>') !== false && strpos($h, 'From: Chic Flow <from@x.tn>') !== false && strpos($h, 'Content-Transfer-Encoding: base64') !== false, 'the message has the expected headers');
check(base64_decode(str_replace("\r\n", '', $b)) === "Line 1\nLine é" && !preg_match('/(?<!\r)\n/', $msg), 'the body is base64 and every line ends with CRLF');
check(mail_config()['mode'] === 'log' && mail_config()['encryption'] === 'ssl' && mail_config()['verify_tls'] === true && mail_config()['port'] === 465, 'config defaults (log mode, ssl, port 465, certificate checked)');
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => ['mode' => 'smtp', 'encryption' => 'weird', 'timeout' => 1, 'verify_tls' => false]];
check(mail_config()['encryption'] === 'ssl' && mail_config()['timeout'] === 3 && mail_config()['verify_tls'] === false, 'config: an unknown encryption becomes ssl, timeout at least 3');

$logFile = "$work/mail.log";
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => ['mode' => 'log', 'log_file' => $logFile]];
check(send_mail('log@user.tn', 'Code', "Your code: 123456") === true && strpos((string)file_get_contents($logFile), "To: log@user.tn") !== false
    && strpos((string)file_get_contents($logFile), '123456') !== false, 'log mode (debug on): the email is written to the log file');
@unlink($logFile);
$GLOBALS['TEST_CFG'] = ['debug' => false, 'mail' => ['mode' => 'log', 'log_file' => $logFile]];
check(send_mail('log@user.tn', 'Code', 'x') === false && !file_exists($logFile), 'log mode is REFUSED when debug is off (a real server must use SMTP)');
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => ['mode' => 'log', 'log_file' => $logFile]];
check(send_mail("bad@user.tn\r\nBcc: x@y.z", 'Code', 'x') === false && !file_exists($logFile), 'log mode refuses a bad address');
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => ['mode' => 'pigeon']];
check(send_mail('a@b.co', 'x', 'y') === false, 'an unknown mail mode -> false');
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => ['mode' => 'smtp', 'host' => '']];
check(send_mail('a@b.co', 'x', 'y') === false, 'smtp mode without a host -> false');

// ============================================================================ 2. the SMTP client against a fake server
section('SMTP client (against a fake mail server)');
$smtp = start_smtp('plain');
$base = ['mode' => 'smtp', 'host' => '127.0.0.1', 'port' => $smtp['port'], 'encryption' => 'none', 'username' => 'mailer@example.com',
    'password' => 'app-pass-123', 'from_email' => 'noreply@chicflow.test', 'from_name' => 'ChicFlow Test', 'timeout' => 3, 'verify_tls' => false];
$GLOBALS['TEST_CFG'] = ['debug' => true, 'mail' => $base];
$body = "Hello é\n.\n..two dots\nlast line";
check(send_mail('rcpt@user.tn', 'Subject é', $body) === true, 'a mail is sent');
$m = mails_to($smtp, 'rcpt@user.tn');
check(count($m) === 1 && $m[0]['from'] === 'noreply@chicflow.test' && str_replace("\r\n", "\n", $m[0]['body']) === $body, 'the server received the same text (lines made of dots included)');
check(strpos($m[0]['headers'], 'Subject: =?UTF-8?B?') !== false && strpos($m[0]['headers'], 'To: <rcpt@user.tn>') !== false, 'subject encoded, recipient in the headers');
check(file_get_contents($smtp['dir'] . '/auth_user') === 'mailer@example.com' && file_get_contents($smtp['dir'] . '/auth_pass') === 'app-pass-123', 'the login (AUTH LOGIN) used the configured username and password');

foreach ([['auth_fail', '535'], ['rcpt_reject', '550'], ['data_reject', '554'], ['bad_greeting', '554']] as [$mode, $code]) {
    smtp_mode($smtp, $mode);
    [$ok, $err] = smtp_send(mail_config(), 'rcpt@user.tn', 'S', 'B');
    check($ok === false && strpos($err, $code) !== false && strpos($err, 'app-pass-123') === false, "server answer $mode -> failure ($code), the password is not in the error text");
}
smtp_mode($smtp, 'hang');
$t0 = microtime(true);
[$ok] = smtp_send(mail_config(), 'rcpt@user.tn', 'S', 'B');
check($ok === false && microtime(true) - $t0 < 6.5, sprintf('a server that never answers: given up after the timeout (%.1f s)', microtime(true) - $t0));
smtp_mode($smtp, 'ok');
$GLOBALS['TEST_CFG']['mail']['port'] = free_port();
check(smtp_send(mail_config(), 'rcpt@user.tn', 'S', 'B')[0] === false, 'nothing listening on the port -> failure');
$GLOBALS['TEST_CFG']['mail'] = $base;
check(smtp_send(mail_config(), "x@y.tn\r\nRCPT TO:<z@y.tn>", 'S', 'B')[0] === false && smtp_send(array_merge(mail_config(), ['from_email' => '']), 'x@y.tn', 'S', 'B')[0] === false,
    'a recipient with a line break, or an empty sender -> refused before connecting');

// encryption: needs a certificate
$cert = "$work/test.pem";
$certOk = false;
if (extension_loaded('openssl')) {
    $key = @openssl_pkey_new(['private_key_bits' => 2048, 'private_key_type' => OPENSSL_KEYTYPE_RSA]);
    $csr = $key ? @openssl_csr_new(['commonName' => 'localhost'], $key, ['digest_alg' => 'sha256']) : false;
    $x509 = $csr ? @openssl_csr_sign($csr, null, $key, 1) : false;
    if ($x509 && openssl_x509_export($x509, $c1) && openssl_pkey_export($key, $c2)) { file_put_contents($cert, $c1 . $c2); $certOk = true; }
}
if (!$certOk) {
    echo "  SKIP  encryption checks (PHP could not create a test certificate here: openssl extension or openssl.cnf missing)\n";
} else {
    foreach (['ssl', 'starttls'] as $mode) {
        $secure = start_smtp("tls_$mode", $mode, $cert);
        $cfg = array_merge($base, ['port' => $secure['port'], 'encryption' => $mode]);
        $GLOBALS['TEST_CFG']['mail'] = array_merge($cfg, ['verify_tls' => false]);
        check(smtp_send(mail_config(), "tls_$mode@user.tn", 'S', 'Secret code 424242')[0] === true && count(mails_to($secure, "tls_$mode@user.tn")) === 1,
            "encryption $mode: the mail goes through (self-signed certificate accepted only because verify_tls is off in this test)");
        $GLOBALS['TEST_CFG']['mail'] = array_merge($cfg, ['verify_tls' => true]);
        check(smtp_send(mail_config(), "tls_$mode@user.tn", 'S', 'B')[0] === false && count(mails_to($secure, "tls_$mode@user.tn")) === 1,
            "encryption $mode: with the default verify_tls the self-signed certificate is REFUSED (nothing sent)");
    }
    $GLOBALS['TEST_CFG']['mail'] = array_merge($base, ['encryption' => 'ssl']);       // ssl against a server that speaks plain text
    check(smtp_send(mail_config(), 'x@user.tn', 'S', 'B')[0] === false, 'encryption ssl against a plain server -> failure, no hang');
}

// ============================================================================ 3. the API (second server -> fake mail server)
section('Registration with the emailed code (second API server -> fake mail server)');
$realCfgFile = __DIR__ . '/../config/config.php';
if (!is_file($realCfgFile)) { echo "backend/config/config.php is missing: cannot run the API tests\n"; exit(1); }
$real = require $realCfgFile;
$tmpCfg = "$work/config.php";
$smtpApi = start_smtp('api');
function write_cfg(array $overrides = []): void
{
    global $tmpCfg, $real, $smtpApi;
    $cfg = array_replace_recursive([
        'db' => $real['db'], 'token_ttl_days' => 1, 'ai' => ['api_key' => ''], 'debug' => true,
        'require_email_verification' => true,
        'limits' => ['enabled' => false],        // many users from one IP: the limits are tested by ratelimit_test.php
        'otp' => ['ttl_minutes' => 10, 'max_attempts' => 5, 'cooldown_seconds' => 3, 'max_per_hour' => 5],
        'mail' => ['mode' => 'smtp', 'host' => '127.0.0.1', 'port' => $smtpApi['port'], 'encryption' => 'none', 'username' => 'mailer@example.com',
            'password' => 'app-pass-123', 'from_email' => 'noreply@chicflow.test', 'from_name' => 'ChicFlow Test', 'timeout' => 3, 'verify_tls' => false],
    ], $overrides);
    file_put_contents($tmpCfg, '<?php return ' . var_export($cfg, true) . ';');
}
write_cfg();
$apiPort = free_port();
start_process([PHP_BINARY, '-d', 'opcache.enable=0', '-S', "127.0.0.1:$apiPort", '-t', realpath(__DIR__ . '/..')], realpath(__DIR__ . '/..'), ['CHICFLOW_CONFIG' => $tmpCfg], $apiPort, 'api');
$baseUrl = "http://127.0.0.1:$apiPort/api/";

try {
    $pdo = new PDO('mysql:host=' . $real['db']['host'] . ';dbname=' . $real['db']['name'] . ';charset=utf8mb4', $real['db']['user'], $real['db']['pass'], [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC]);
} catch (Throwable $e) { echo "Cannot connect to the database: " . $e->getMessage() . "\n"; exit(1); }

function call(string $method, string $endpoint, ?array $body = null, ?string $token = null): array
{
    global $baseUrl;
    $ch = curl_init($baseUrl . $endpoint);
    $headers = ['Content-Type: application/json'];
    if ($token !== null) $headers[] = 'Authorization: Bearer ' . $token;
    curl_setopt_array($ch, [CURLOPT_CUSTOMREQUEST => $method, CURLOPT_HTTPHEADER => $headers, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 30]);
    if ($body !== null) curl_setopt($ch, CURLOPT_POSTFIELDS, json_encode($body));
    $resp = curl_exec($ch);
    $status = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
    curl_close($ch);
    return [$status, json_decode((string)$resp, true), (string)$resp];
}
function new_email(): string { return 'otp_' . bin2hex(random_bytes(5)) . '@example.com'; }
function reg(string $email, string $name = 'Otto Test', string $pw = 'secret123'): array { return call('POST', 'auth/register.php', ['name' => $name, 'email' => $email, 'password' => $pw]); }
function login(string $email, string $pw = 'secret123'): array { return call('POST', 'auth/login.php', ['email' => $email, 'password' => $pw]); }
function verify(string $email, $code): array { return call('POST', 'auth/verify_email.php', ['email' => $email, 'code' => $code]); }
function resend(string $email): array { return call('POST', 'auth/resend_otp.php', ['email' => $email]); }
function user_row(string $email): array { global $pdo; $s = $pdo->prepare('SELECT * FROM users WHERE email = ?'); $s->execute([$email]); return $s->fetch() ?: []; }
function otp_rows(string $email): array
{
    global $pdo;
    $s = $pdo->prepare('SELECT o.* FROM email_otps o JOIN users u ON u.id = o.user_id WHERE u.email = ? ORDER BY o.id');
    $s->execute([$email]);
    return $s->fetchAll();
}
function pause(int $seconds): void { echo "        (waiting $seconds s for the cooldown)\n"; sleep($seconds); }

[$s, $r] = call('GET', 'ping.php');
check($s === 200 && $r['data']['schema_ok'] === true && $r['data']['migrated'] === true, 'ping: the schema is complete (users.email_verified_at and email_otps exist)');

// ------------------------------------------------------------------ happy path
$e1 = new_email();
[$s, $r, $raw] = reg($e1);
check($s === 201 && $r['data']['verification_required'] === true && !isset($r['data']['token']) && !isset($r['data']['user'])
    && $r['data']['email_sent'] === true && $r['data']['email'] === $e1 && $r['data']['expires_in_minutes'] === 10, 'register: 201, "verification required", NO token and no user, email sent');
$mails = mails_to($smtpApi, $e1);
$code1 = last_code($smtpApi, $e1);
check(count($mails) === 1 && $code1 !== null && preg_match('/^\d{6}$/', $code1) === 1, 'exactly one email arrived, with a 6-digit code');
check(strpos($mails[0]['headers'], 'Subject: Your ChicFlow verification code') !== false && $mails[0]['from'] === 'noreply@chicflow.test'
    && strpos($mails[0]['body'], 'Hello Otto Test') !== false && strpos($mails[0]['body'], '10 minutes') !== false, 'the email: subject, sender, greeting with the name, expiry');
check(file_get_contents($smtpApi['dir'] . '/auth_user') === 'mailer@example.com', 'the server logged in to the mail server with the configured account');
check(strpos($raw, $code1) === false, 'the code is NOT in the API answer');
$u = user_row($e1); $o = otp_rows($e1);
check($u['email_verified_at'] === null && count($o) === 1 && $o[0]['code_hash'] !== $code1 && strpos($o[0]['code_hash'], '$2y$') === 0 && (int)$o[0]['attempts'] === 0 && (int)$o[0]['consumed'] === 0
    && strtotime($o[0]['expires_at']) - time() > 580 && strtotime($o[0]['expires_at']) - time() <= 600, 'database: not verified, the code is stored only as a bcrypt hash, expires in 10 minutes');

[$s, $r, $raw] = login($e1);
check($s === 403 && $r['verification_required'] === true && $r['email'] === $e1 && !isset($r['data']) && strpos($raw, $code1) === false, 'login before verifying: 403 "verification required", no token');
check(count(mails_to($smtpApi, $e1)) === 1 && strpos($r['message'], 'Use the code we sent') !== false, '...no new email inside the cooldown');
[$s] = login($e1, 'wrong-password');
check($s === 401, 'login with a wrong password is still 401 (and sends nothing)');
check(count(mails_to($smtpApi, $e1)) === 1, '...nothing sent');

$bad = wrong_code($code1);
[$s, $r] = verify($e1, $bad);
check($s === 422 && $r['message'] === 'Invalid code.' && (int)otp_rows($e1)[0]['attempts'] === 1, 'a wrong code: 422, one attempt counted');
foreach (['12345', '1234567', 'abcdef', '12 456', ' ', '12345a', 12345, ['123456']] as $fmt) {
    [$s] = call('POST', 'auth/verify_email.php', ['email' => $e1, 'code' => $fmt]);
    if ($s !== 422) { check(false, 'bad code format ' . json_encode($fmt) . ' -> 422'); }
}
check((int)otp_rows($e1)[0]['attempts'] === 1, 'codes with the wrong format are refused with 422 and do not use an attempt');
[$s, $r] = verify(new_email(), $bad);
check($s === 422 && $r['message'] === 'Invalid code.', 'an unknown email gets the same answer as a wrong code');
[$s] = call('GET', 'auth/verify_email.php');
check($s === 405, 'GET on verify_email -> 405');
[$s] = call('POST', 'auth/verify_email.php', ['email' => $e1]);
check($s === 422, 'no code -> 422');

[$s, $r] = verify($e1, $code1);
$token1 = $r['data']['token'] ?? '';
check($s === 200 && strlen($token1) === 64 && $r['data']['user']['email'] === $e1 && $r['data']['user']['role'] === 'user', 'the right code: 200, the user is logged in (token + user)');
check(user_row($e1)['email_verified_at'] !== null, 'database: the account is now verified');
[$s] = call('GET', 'clothes/list.php', null, $token1);
check($s === 200, 'the token works on the other endpoints');
[$s] = verify($e1, $code1);
check($s === 422, 'the same code cannot be used twice');
[$s, $r] = login($e1);
check($s === 200 && strlen($r['data']['token']) === 64, 'after verification, login works');
[$s] = reg($e1, 'Other Person', 'differentpw99');
check($s === 409, 'registering a verified email again -> 409');
[$s, $r] = resend($e1);
check($s === 200 && count(mails_to($smtpApi, $e1)) === 1, 'resend for an already verified account: same "sent" answer, nothing is sent');

// ------------------------------------------------------------------ wrong guesses lock the code
section('Wrong guesses, expiry, resend');
$e2 = new_email();
reg($e2);
$code2 = last_code($smtpApi, $e2);
$bad = wrong_code($code2);
$messages = [];
for ($i = 0; $i < 5; $i++) { [$s, $r] = verify($e2, $bad); $messages[] = $r['message']; }
check($messages[3] === 'Invalid code.' && strpos($messages[4], 'Too many wrong codes') !== false, 'five wrong guesses: the fifth says the code is locked');
[$s, $r] = verify($e2, $code2);
check($s === 422 && user_row($e2)['email_verified_at'] === null, 'after that, even the RIGHT code is refused');
pause(4);
[$s, $r] = resend($e2);
$code2b = last_code($smtpApi, $e2);
check($s === 200 && $code2b !== null && count(mails_to($smtpApi, $e2)) === 2, 'a new code can be requested after the cooldown');
[$s] = verify($e2, $code2b);
check($s === 200, 'the new code works');

$e3 = new_email();
reg($e3);
$code3 = last_code($smtpApi, $e3);
$pdo->prepare('UPDATE email_otps SET expires_at = ? WHERE user_id = ?')->execute([date('Y-m-d H:i:s', time() - 60), (int)user_row($e3)['id']]);
[$s, $r] = verify($e3, $code3);
check($s === 422 && strpos($r['message'], 'expired') !== false && user_row($e3)['email_verified_at'] === null, 'an expired code is refused, and says so');
pause(4);
resend($e3);
[$s] = verify($e3, last_code($smtpApi, $e3));
check($s === 200, 'after asking again, the new code works');

$e4 = new_email();
reg($e4);
$code4 = last_code($smtpApi, $e4);
[$s, $r, $raw] = resend($e4);
check($s === 429 && $r['retry_after'] >= 1 && $r['retry_after'] <= 3 && count(mails_to($smtpApi, $e4)) === 1 && strpos($raw, $code4) === false, 'asking again at once: 429 with retry_after, nothing sent');
pause(4);
[$s, $r, $raw] = resend($e4);
$code4b = last_code($smtpApi, $e4);
check($s === 200 && $r['data']['sent'] === true && count(mails_to($smtpApi, $e4)) === 2 && strpos($raw, $code4b) === false, 'after the cooldown a new email is sent (code not in the answer)');
if ($code4 !== $code4b) {
    [$s] = verify($e4, $code4);
    check($s === 422, 'the OLD code stopped working when the new one was sent');
}
[$s] = verify($e4, $code4b);
check($s === 200, 'the new code works');
$before = count(inbox($smtpApi));
[$s, $r] = resend(new_email());
check($s === 200 && $r['data']['sent'] === true && count(inbox($smtpApi)) === $before, 'resend for an unknown email: same answer, nothing sent (the API does not reveal which emails exist)');
[$s] = resend('not-an-email');
check($s === 422, 'resend with an invalid email -> 422');

$e5 = new_email();
reg($e5);
pause(4);
[$s, $r, $raw] = login($e5);
$code5 = last_code($smtpApi, $e5);
check($s === 403 && count(mails_to($smtpApi, $e5)) === 2 && strpos($raw, $code5) === false && strpos($r['message'], 'We sent you a new code') !== false, 'login with the right password and an unverified email sends a NEW code (after the cooldown)');
[$s] = verify($e5, $code5);
check($s === 200, '...and that code verifies the account');

// ------------------------------------------------------------------ limits
write_cfg(['otp' => ['cooldown_seconds' => 1, 'max_per_hour' => 2]]);
$e6 = new_email();
reg($e6);
pause(2);
resend($e6);
pause(2);
[$s, $r] = resend($e6);
check($s === 429 && strpos($r['message'], 'Too many codes') !== false && $r['retry_after'] > 1000 && count(mails_to($smtpApi, $e6)) === 2, 'at most max_per_hour emails per account: the third request is refused (retry_after in seconds)');
write_cfg();

// ------------------------------------------------------------------ registering again before verifying
section('Registering again, mail problems, switches');
write_cfg(['otp' => ['cooldown_seconds' => 8]]);     // long enough that the second registration is always inside the cooldown
$e7 = new_email();
reg($e7, 'First Name', 'firstpass123');
$code7 = last_code($smtpApi, $e7);
[$s, $r] = reg($e7, 'Second Name', 'secondpass123');
check($s === 201 && $r['data']['verification_required'] === true && $r['data']['email_sent'] === false && $r['data']['retry_after'] >= 1 && count(mails_to($smtpApi, $e7)) === 1,
    'registering the same unverified email again: replaces the account, but no new email inside the cooldown');
[$s] = verify($e7, $code7);
check($s === 422, 'the code of the OLD registration no longer works');
[$s] = login($e7, 'firstpass123');
check($s === 401, 'the old password no longer works');
[$s] = login($e7, 'secondpass123');
check($s === 403, 'the new password is accepted, but the email is still unverified (403)');
pause(9);
write_cfg();
[$s] = resend($e7);
[$s, $r] = verify($e7, last_code($smtpApi, $e7));
check($s === 200 && $r['data']['user']['name'] === 'Second Name', 'after a new code, the account has the NEW name');
[$s] = login($e7, 'secondpass123');
check($s === 200, '...and the new password');

// the mail server fails
$e8 = new_email();
smtp_mode($smtpApi, 'rcpt_reject');
[$s, $r, $raw] = reg($e8);
check($s === 201 && $r['data']['email_sent'] === false && user_row($e8) !== [] && strpos($raw, '550') === false, 'mail server refuses the recipient: the account exists, email_sent = false, the server error is not shown');
pause(4);
[$s, $r] = resend($e8);
check($s === 502 && strpos($r['message'], 'could not be sent') !== false, 'resend while the mail server is failing: 502');
smtp_mode($smtpApi, 'ok');
pause(4);
[$s] = resend($e8);
[$s] = verify($e8, (string)last_code($smtpApi, $e8));
check($s === 200, 'when the mail server works again, the user can get the code and verify');

$e9 = new_email();
smtp_mode($smtpApi, 'auth_fail');
[$s, $r, $raw] = reg($e9);
check($s === 201 && $r['data']['email_sent'] === false && strpos($raw, 'app-pass-123') === false && strpos($raw, '535') === false, 'wrong mail password: email_sent = false, nothing secret in the answer');
smtp_mode($smtpApi, 'hang');
$t0 = microtime(true);
[$s, $r] = reg(new_email());
check($s === 201 && $r['data']['email_sent'] === false && microtime(true) - $t0 < 8, sprintf('a mail server that hangs does not block registration (%.1f s)', microtime(true) - $t0));
smtp_mode($smtpApi, 'ok');
pause(6);                                   // the fake mail server is single-threaded: let it finish the hanging connection
write_cfg(['mail' => ['port' => free_port()]]);
[$s, $r] = reg(new_email());
check($s === 201 && $r['data']['email_sent'] === false, 'mail server unreachable: registration still answers (email_sent = false)');
write_cfg();

// injection
[$s] = call('POST', 'auth/register.php', ['name' => 'Eve Test', 'email' => "eve_" . bin2hex(random_bytes(3)) . "@example.com\r\nBcc: spy@evil.com", 'password' => 'secret123']);
check($s === 422, 'an email address with a line break is refused (no header injection)');
$e10 = new_email();
reg($e10, "Evil\r\nBcc: spy@evil.com", 'secret123');
$m = mails_to($smtpApi, $e10);
check(count($m) === 1 && !preg_match('/^Bcc:/mi', $m[0]['headers']) && substr_count($m[0]['headers'], 'To:') === 1 && strpos(explode("\n", $m[0]['body'])[0], 'Hello Evil Bcc: spy@evil.com') === 0,
    'a name with a line break cannot add a header: it stays on one line of the greeting');
$e11 = 'Mixed_' . bin2hex(random_bytes(3)) . '@Example.COM';
reg($e11);
$lower = strtolower($e11);
[$s] = verify(strtoupper($e11), (string)last_code($smtpApi, $lower));
check(count(mails_to($smtpApi, $lower)) === 1 && $s === 200, 'email addresses are case-insensitive (mail sent to the lowercase address, code accepted with any case)');

// switches
write_cfg(['require_email_verification' => false]);
$before = count(inbox($smtpApi));
$e12 = new_email();
[$s, $r] = reg($e12);
check($s === 201 && strlen($r['data']['token'] ?? '') === 64 && $r['data']['user']['email'] === $e12 && count(inbox($smtpApi)) === $before && user_row($e12)['email_verified_at'] !== null,
    'verification switched OFF: registration logs in at once, no email, the account counts as verified');
[$s] = login($e7, 'secondpass123');
[$s2] = login($e1);
check($s === 200 && $s2 === 200, 'verified accounts log in as usual');
write_cfg();
[$s] = login($e12);
check($s === 200, 'an account created while verification was off keeps working when it is switched on');
$e13 = new_email();
reg($e13);
write_cfg(['require_email_verification' => false]);
[$s] = login($e13);
check($s === 200, 'an account left unverified can log in if the administrator switches verification off');
write_cfg();

echo "\n" . ($failed === 0 ? "ALL $passed OTP CHECKS PASSED" : "$failed FAILED, $passed passed") . "\n";
exit($failed === 0 ? 0 : 1);
