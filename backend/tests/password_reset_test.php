<?php
declare(strict_types=1);

require_once __DIR__ . '/servers_helper.php';
/**
 * Automatic test of "forgot password" (auth/forgot_password.php and auth/reset_password.php).
 * It NEVER sends a real email: it starts a FAKE mail server and a second copy of the API that uses it.
 *
 * Run (from the project folder, MySQL running, backend/config/config.php filled in,
 * migration 005 applied: ping.php must say "schema_ok":true):
 *     php backend/tests/password_reset_test.php
 * Takes about 15 seconds (waits for the "ask again in N seconds" delay). Creates temporary users, like the other tests.
 */

$passed = 0;
$failed = 0;
function check(bool $ok, string $label): void
{
    global $passed, $failed;
    if ($ok) { $passed++; echo "  PASS  $label\n"; } else { $failed++; echo "  FAIL  $label\n"; }
}
function section(string $t): void { echo "\n== $t ==\n"; }

date_default_timezone_set('Africa/Tunis');
ini_set('error_log', NULL_DEVICE);

$work = sys_get_temp_dir() . '/chicflow_reset_test_' . bin2hex(random_bytes(3));
@mkdir($work, 0777, true);
register_shutdown_function(function () use ($work) {
    foreach (glob("$work/*/inbox/*") ?: [] as $f) @unlink($f);
    foreach (glob("$work/*/*") ?: [] as $f) { if (is_file($f)) @unlink($f); }
});

// ============================================================================ helpers
function start_smtp(string $name): array
{
    global $work;
    $dir  = "$work/$name";
    $port = free_port();
    @mkdir($dir, 0777, true);
    file_put_contents("$dir/mode", 'ok');
    start_process([PHP_BINARY, __DIR__ . '/fake_smtp.php', (string)$port, $dir, 'plain'], __DIR__, [], $port, "smtp_$name");
    return ['port' => $port, 'dir' => $dir];
}
function inbox(array $smtp): array
{
    $files = glob($smtp['dir'] . '/inbox/*.eml') ?: [];
    natsort($files);
    $mails = [];
    foreach ($files as $f) {
        $raw = (string)file_get_contents($f);
        [$envelope, $data] = explode("\n\n", $raw, 2);
        preg_match('/X-Envelope-To: (.*)/', $envelope, $mt);
        [$headers, $body] = array_pad(explode("\r\n\r\n", $data, 2), 2, '');
        $mails[] = ['to' => trim($mt[1] ?? ''), 'headers' => $headers, 'body' => (string)base64_decode(str_replace("\r\n", '', $body))];
    }
    return $mails;
}
function mails_to(array $smtp, string $email): array { return array_values(array_filter(inbox($smtp), fn($m) => $m['to'] === $email)); }
/** The 6-digit code of the LAST email to $email whose subject contains $subject. */
function last_code(array $smtp, string $email, string $subject): ?string
{
    $m = array_values(array_filter(mails_to($smtp, $email), fn($x) => strpos($x['headers'], $subject) !== false));
    if (!$m) return null;
    return preg_match('/\b(\d{6})\b/', end($m)['body'], $x) ? $x[1] : null;
}
function wrong_code(string $right): string { return $right === '000000' ? '111111' : '000000'; }

$realCfgFile = __DIR__ . '/../config/config.php';
if (!is_file($realCfgFile)) { echo "backend/config/config.php is missing: cannot run the API tests\n"; exit(1); }
$real    = require $realCfgFile;
$tmpCfg  = "$work/config.php";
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
    $pdo = new PDO('mysql:host=' . $real['db']['host'] . ';dbname=' . $real['db']['name'] . ';charset=utf8mb4', $real['db']['user'], $real['db']['pass'],
        [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC]);
} catch (Throwable $e) { echo "Cannot connect to the database: " . $e->getMessage() . "\n"; exit(1); }

function call(string $method, string $endpoint, ?array $body = null, ?string $token = null): array
{
    global $baseUrl;
    $ch = curl_init($baseUrl . $endpoint);
    $headers = ['Content-Type: application/json'];
    if ($token !== null) $headers[] = 'Authorization: Bearer ' . $token;
    curl_setopt_array($ch, [CURLOPT_CUSTOMREQUEST => $method, CURLOPT_HTTPHEADER => $headers, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 30]);
    if ($body !== null) curl_setopt($ch, CURLOPT_POSTFIELDS, json_encode($body));
    $resp   = curl_exec($ch);
    $status = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
    curl_close($ch);
    return [$status, json_decode((string)$resp, true), (string)$resp];
}
function new_email(): string { return 'reset_' . bin2hex(random_bytes(5)) . '@example.com'; }
function login(string $email, string $pw): array { return call('POST', 'auth/login.php', ['email' => $email, 'password' => $pw]); }
function forgot(string $email): array { return call('POST', 'auth/forgot_password.php', ['email' => $email]); }
function reset_pw(string $email, $code, string $new): array { return call('POST', 'auth/reset_password.php', ['email' => $email, 'code' => $code, 'new_password' => $new]); }
function user_row(string $email): array { global $pdo; $s = $pdo->prepare('SELECT * FROM users WHERE email = ?'); $s->execute([$email]); return $s->fetch() ?: []; }
function otp_rows(string $email, string $purpose): array
{
    global $pdo;
    $s = $pdo->prepare('SELECT o.* FROM email_otps o JOIN users u ON u.id = o.user_id WHERE u.email = ? AND o.purpose = ? ORDER BY o.id');
    $s->execute([$email, $purpose]);
    return $s->fetchAll();
}
function token_count(string $email): int
{
    global $pdo;
    $s = $pdo->prepare('SELECT COUNT(*) FROM auth_tokens t JOIN users u ON u.id = t.user_id WHERE u.email = ?');
    $s->execute([$email]);
    return (int)$s->fetchColumn();
}
/** A verified account with a known password. Returns the email. */
function verified_user(string $pw = 'oldpass123'): string
{
    global $smtpApi;
    $email = new_email();
    call('POST', 'auth/register.php', ['name' => 'Rita Reset', 'email' => $email, 'password' => $pw]);
    call('POST', 'auth/verify_email.php', ['email' => $email, 'code' => last_code($smtpApi, $email, 'verification code')]);
    return $email;
}
function pause(int $seconds): void { echo "        (waiting $seconds s for the cooldown)\n"; sleep($seconds); }

const RESET_SUBJECT = 'password reset code';

section('Schema');
[$s, $r] = call('GET', 'ping.php');
check($s === 200 && $r['data']['schema_ok'] === true, 'ping: the schema is complete (email_otps.purpose exists: run migration 005 if not)');

// ============================================================================ happy path
section('Forgot password, then reset');
$pw1 = 'oldpass123';
$e1  = verified_user($pw1);
[$s, $r] = login($e1, $pw1);
$tokenBefore = $r['data']['token'] ?? '';
[$sp] = call('GET', 'auth/profile.php', null, $tokenBefore);
check($s === 200 && $sp === 200, 'setup: a verified user, logged in with a working token');

[$s, $r, $raw] = forgot($e1);
check($s === 200 && $r['data']['sent'] === true && $r['data']['retry_after'] === 3 && $r['data']['expires_in_minutes'] === 10, 'forgot: 200 { sent, retry_after, expires_in_minutes }');
$code1 = last_code($smtpApi, $e1, RESET_SUBJECT);
$mail  = array_values(array_filter(mails_to($smtpApi, $e1), fn($m) => strpos($m['headers'], RESET_SUBJECT) !== false));
check($code1 !== null && preg_match('/^\d{6}$/', $code1) === 1 && count($mail) === 1, 'exactly one reset email arrived, with a 6-digit code');
check(strpos($mail[0]['body'], 'Hello Rita Reset') !== false && strpos($mail[0]['body'], 'password reset code') !== false && strpos($mail[0]['body'], '10 minutes') !== false,
    'the email greets the user by name and says it is a PASSWORD RESET code with its expiry');
check(strpos($raw, $code1) === false, 'the code is NOT in the API answer');
$o = otp_rows($e1, 'reset');
check(count($o) === 1 && strpos($o[0]['code_hash'], '$2y$') === 0 && $o[0]['code_hash'] !== $code1 && (int)$o[0]['consumed'] === 0, 'database: one code with purpose "reset", stored only as a bcrypt hash');

$bad = wrong_code($code1);
[$s, $r] = reset_pw($e1, $bad, 'newpass456');
check($s === 422 && $r['message'] === 'Invalid code.' && (int)otp_rows($e1, 'reset')[0]['attempts'] === 1, 'a wrong code: 422, one attempt counted');
[$s] = login($e1, 'newpass456');
check($s === 401, '...and the password did not change');

[$s, $r] = reset_pw($e1, $code1, 'newpass456');
check($s === 200 && $r['data']['reset'] === true && !isset($r['data']['token']), 'the right code: 200 { reset: true }, NO token (the user logs in again)');
[$s] = login($e1, $pw1);
check($s === 401, 'the OLD password no longer works');
[$s, $r] = login($e1, 'newpass456');
check($s === 200 && strlen($r['data']['token'] ?? '') === 64, 'the NEW password logs in');
[$sp] = call('GET', 'auth/profile.php', null, $tokenBefore);
check($sp === 401, 'the token from BEFORE the reset is dead (every old login is ended)');
[$s, $r] = reset_pw($e1, $code1, 'another789');
check($s === 422 && $r['message'] === 'Invalid code.', 'the same code cannot be used twice');
[$s] = login($e1, 'newpass456');
check($s === 200, '...the password is still the one set the first time');

// ============================================================================ nobody can learn which emails exist
section('The API does not reveal which emails are registered');
$before = count(inbox($smtpApi));
[$s1, $r1, $raw1] = forgot(new_email());
check($s1 === 200 && $r1['data']['sent'] === true && count(inbox($smtpApi)) === $before, 'an UNKNOWN email: the same 200 "sent" answer, and nothing is sent');
$eu = new_email();
call('POST', 'auth/register.php', ['name' => 'Una Unverified', 'email' => $eu, 'password' => 'secret123']);
$mailsBefore = count(mails_to($smtpApi, $eu));
[$s2, $r2, $raw2] = forgot($eu);
check($s2 === 200 && $r2['data']['sent'] === true && count(mails_to($smtpApi, $eu)) === $mailsBefore && count(otp_rows($eu, 'reset')) === 0,
    'an account whose email was never verified: the same answer, but NO reset code (it must finish its verification first)');
check(array_keys($r1['data']) === array_keys($r2['data']), 'the answers for known and unknown emails have the same fields');
[$s, $r] = reset_pw(new_email(), '123456', 'newpass456');
check($s === 422 && $r['message'] === 'Invalid code.', 'reset with an unknown email: the same answer as a wrong code');

// ============================================================================ cooldown
section('Asking again');
$e2 = verified_user();
forgot($e2);
$first = last_code($smtpApi, $e2, RESET_SUBJECT);
$n = count(mails_to($smtpApi, $e2));
[$s, $r] = forgot($e2);
check($s === 200 && $r['data']['sent'] === true && count(mails_to($smtpApi, $e2)) === $n, 'asking again inside the cooldown: the same answer, but no new email');
pause(4);
forgot($e2);
$second = last_code($smtpApi, $e2, RESET_SUBJECT);
check(count(mails_to($smtpApi, $e2)) === $n + 1, 'after the cooldown a new email is sent');
if ($first !== $second) {
    [$s] = reset_pw($e2, $first, 'newpass456');
    check($s === 422, 'the OLD code stops working when a new one is sent');
} else {
    check(true, 'the old code stops working when a new one is sent (the two random codes were equal: 1 chance in a million, check skipped)');
}
[$s] = reset_pw($e2, $second, 'newpass456');
check($s === 200, 'the new code works');

// ============================================================================ attempts and expiry
section('Wrong guesses and expiry');
$e3 = verified_user();
forgot($e3);
$c3 = last_code($smtpApi, $e3, RESET_SUBJECT);
$bad3 = wrong_code($c3);
for ($i = 1; $i <= 4; $i++) reset_pw($e3, $bad3, 'newpass456');
[$s, $r] = reset_pw($e3, $bad3, 'newpass456');
check($s === 422 && strpos($r['message'], 'Too many wrong codes') !== false, 'the 5th wrong guess locks the code');
[$s, $r] = reset_pw($e3, $c3, 'newpass456');
check($s === 422 && (int)otp_rows($e3, 'reset')[0]['consumed'] === 1, '...even the RIGHT code is refused afterwards (ask for a new one)');
[$s] = login($e3, 'newpass456');
check($s === 401, '...and the password did not change');

$e4 = verified_user();
forgot($e4);
$c4 = last_code($smtpApi, $e4, RESET_SUBJECT);
$pdo->prepare('UPDATE email_otps o JOIN users u ON u.id = o.user_id SET o.expires_at = ? WHERE u.email = ? AND o.purpose = \'reset\'')
    ->execute([date('Y-m-d H:i:s', time() - 5), $e4]);
[$s, $r] = reset_pw($e4, $c4, 'newpass456');
check($s === 422 && strpos($r['message'], 'expired') !== false, 'an expired code: 422 "expired"');

// ============================================================================ a code only works for its own purpose
section('A code works only for its own purpose');
$known = '123456';
$e5 = verified_user();
$ins = $pdo->prepare('INSERT INTO email_otps (user_id, purpose, code_hash, expires_at, created_at) VALUES (?, ?, ?, ?, ?)');
$ins->execute([(int)user_row($e5)['id'], 'verify', password_hash($known, PASSWORD_DEFAULT), date('Y-m-d H:i:s', time() + 600), date('Y-m-d H:i:s')]);
[$s, $r] = reset_pw($e5, $known, 'hacked12345');
[$sl] = login($e5, 'hacked12345');
check($s === 422 && $sl === 401, 'a VERIFICATION code cannot reset a password');

$e6 = new_email();
call('POST', 'auth/register.php', ['name' => 'Vera Verify', 'email' => $e6, 'password' => 'secret123']);
$ins->execute([(int)user_row($e6)['id'], 'reset', password_hash($known, PASSWORD_DEFAULT), date('Y-m-d H:i:s', time() + 600), date('Y-m-d H:i:s')]);
[$s] = call('POST', 'auth/verify_email.php', ['email' => $e6, 'code' => $known]);
check($s === 422 && user_row($e6)['email_verified_at'] === null, 'a RESET code cannot verify an account');
[$s] = call('POST', 'auth/verify_email.php', ['email' => $e6, 'code' => last_code($smtpApi, $e6, 'verification code')]);
check($s === 200, '...while the real verification code still works');

$e7 = verified_user();
forgot($e7);
$n = count(otp_rows($e7, 'verify'));
$verifyRowsConsumed = array_sum(array_map(fn($x) => (int)$x['consumed'], otp_rows($e7, 'verify')));
check($n >= 1 && $verifyRowsConsumed === $n, 'asking for a reset code does not touch verification codes (they were already used) and creates a "reset" one');
check(count(otp_rows($e7, 'reset')) === 1, '...exactly one "reset" code');

// ============================================================================ validation
section('Validation');
[$s] = call('GET', 'auth/forgot_password.php');
check($s === 405, 'GET on forgot_password -> 405');
[$s] = call('GET', 'auth/reset_password.php');
check($s === 405, 'GET on reset_password -> 405');
[$s] = call('POST', 'auth/forgot_password.php', []);
check($s === 422, 'forgot without an email -> 422');
[$s] = forgot('not-an-email');
check($s === 422, 'forgot with an invalid email -> 422');
$e8 = verified_user();
forgot($e8);
$c8 = last_code($smtpApi, $e8, RESET_SUBJECT);
[$s] = reset_pw($e8, $c8, 'short');
check($s === 422, 'a new password shorter than 8 characters -> 422');
[$s] = reset_pw($e8, $c8, str_repeat('a', 73));
check($s === 422, 'a new password longer than 72 characters -> 422');
foreach (['12345', '1234567', 'abcdef', '12 456', ' ', ['123456']] as $fmt) {
    [$s] = call('POST', 'auth/reset_password.php', ['email' => $e8, 'code' => $fmt, 'new_password' => 'newpass456']);
    if ($s !== 422) check(false, 'bad code format ' . json_encode($fmt) . ' -> 422');
}
[$s] = call('POST', 'auth/reset_password.php', ['email' => $e8, 'code' => $c8]);
check($s === 422, 'no new password -> 422');
check((int)otp_rows($e8, 'reset')[0]['attempts'] === 0, 'refused requests did not use any of the 5 guesses');
[$s] = reset_pw($e8, $c8, 'newpass456');
check($s === 200, 'after all that, the right code with a good password still works');

// ============================================================================ switches
section('Switches and side effects');
$e9 = new_email();
call('POST', 'auth/register.php', ['name' => 'Ula Unverified', 'email' => $e9, 'password' => 'secret123']);
write_cfg(['require_email_verification' => false]);
forgot($e9);
$c9 = last_code($smtpApi, $e9, RESET_SUBJECT);
check($c9 !== null, 'verification switched OFF: an account left unverified can ask for a reset code');
[$s] = reset_pw($e9, (string)$c9, 'newpass456');
check($s === 200 && user_row($e9)['email_verified_at'] !== null, '...and a reset also marks the email as verified (the code came from the mailbox)');
write_cfg();
[$s] = login($e9, 'newpass456');
check($s === 200, '...so it logs in even when verification is switched back on');

$e10 = verified_user();
forgot($e10);
$c10 = last_code($smtpApi, $e10, RESET_SUBJECT);
login($e10, 'oldpass123');
login($e10, 'oldpass123');
check(token_count($e10) >= 2, 'setup: two logins = two tokens');
reset_pw($e10, $c10, 'newpass456');
check(token_count($e10) === 0, 'after a reset, no token of that user is left');

// login throttling (limits ON for a moment): the owner of the mailbox is let in after a reset
write_cfg(['limits' => ['enabled' => true, 'login_fail_pair' => 3]]);
$e11 = verified_user();
for ($i = 0; $i < 3; $i++) login($e11, 'wrong-password');
[$s] = login($e11, 'oldpass123');
check($s === 429, 'setup: 3 wrong passwords -> the account is paused (429)');
forgot($e11);
$c11 = last_code($smtpApi, $e11, RESET_SUBJECT);
[$s] = reset_pw($e11, $c11, 'newpass456');
[$sl] = login($e11, 'newpass456');
check($s === 200 && $sl === 200, 'after a reset the login pause of that email is lifted and the new password works');
write_cfg();

echo "\n" . ($failed === 0 ? "ALL $passed PASSWORD RESET CHECKS PASSED" : "$failed FAILED, $passed passed") . "\n";
exit($failed === 0 ? 0 : 1);
