<?php
declare(strict_types=1);

require_once __DIR__ . '/servers_helper.php';
/**
 * Automatic test of the rate limits: login throttling, registration / code / resend limits per IP.
 * (The AI limit is tested in ai_test.php.) It starts a second copy of the API with its own settings and
 * pretends to be several visitors with the X-Forwarded-For header, which that copy is told to trust.
 *
 * Run (from the project folder, MySQL running, backend/config/config.php filled in):
 *     php backend/tests/ratelimit_test.php
 * Creates temporary users and clears the rate_events table of YOUR database (never run it on a live server).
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
$GLOBALS['TEST_CFG'] = ['limits' => []];
function config(): array { return $GLOBALS['TEST_CFG']; }
require_once __DIR__ . '/../core/response.php';
require_once __DIR__ . '/../core/ratelimit.php';

// ============================================================================ 1. the small functions (no server)
section('Helper functions');
$L = limits_config();
check($L['enabled'] === true && $L['login_fail_pair'] === 5 && $L['login_fail_ip'] === 30 && $L['login_fail_email'] === 25 && $L['register_per_ip_hour'] === 30
    && $L['ai_per_user_hour'] === 10 && $L['ai_per_user_day'] === 40 && $L['trust_proxy'] === false, 'defaults: 5 failed logins per email+IP, 30 per IP, AI 10/hour and 40/day, proxy not trusted');
$GLOBALS['TEST_CFG'] = ['limits' => ['enabled' => false, 'login_fail_pair' => 0, 'ai_per_user_hour' => '7', 'trust_proxy' => 'yes']];
$L = limits_config();
check($L['enabled'] === false && $L['login_fail_pair'] === 1 && $L['ai_per_user_hour'] === 7 && $L['trust_proxy'] === false, 'a limit is at least 1, text numbers are read, "enabled" can be switched off, trust_proxy only with a real true');
check(rate_bucket('x', 'A@B.com') === rate_bucket('x', 'a@b.com') && rate_bucket('x', 'a@b.com') !== rate_bucket('y', 'a@b.com')
    && rate_bucket('x', 'a@b.com', '1.2.3.4') !== rate_bucket('x', 'a@b.com', '1.2.3.5') && strpos(rate_bucket('x', 'a@b.com'), 'a@b.com') === false, 'bucket names: same email in any case = same bucket, different kind/IP = different bucket, no clear text');
check(rate_wait_text(1) === '1 second' && rate_wait_text(45) === '45 seconds' && rate_wait_text(600) === '10 minutes' && rate_wait_text(60 * 61) === '61 minutes' && rate_wait_text(3 * 3600) === '3 hours' && rate_wait_text(5400) === '2 hours', 'waiting times are written for humans');
$_SERVER['REMOTE_ADDR'] = '203.0.113.9';
$_SERVER['HTTP_X_FORWARDED_FOR'] = '198.51.100.7, 10.0.0.1';
$GLOBALS['TEST_CFG'] = ['limits' => ['trust_proxy' => false]];
check(client_ip() === '203.0.113.9', 'X-Forwarded-For is IGNORED by default (anybody can write it)');
$GLOBALS['TEST_CFG'] = ['limits' => ['trust_proxy' => true]];
check(client_ip() === '198.51.100.7', 'behind a trusted proxy: the first address of X-Forwarded-For');
$_SERVER['HTTP_X_FORWARDED_FOR'] = 'not-an-ip';
check(client_ip() === '203.0.113.9', '...but only if it is a real IP address');

// ============================================================================ 2. servers
$realCfgFile = __DIR__ . '/../config/config.php';
if (!is_file($realCfgFile)) { echo "backend/config/config.php is missing: cannot run the API tests\n"; exit(1); }
$real = require $realCfgFile;
$work = sys_get_temp_dir() . '/chicflow_rate_test_' . bin2hex(random_bytes(3));
@mkdir($work, 0777, true);
$tmpCfg = "$work/config.php";
register_shutdown_function(function () use ($work, $tmpCfg) { @unlink($tmpCfg); @unlink("$work/mail.log"); @rmdir($work); });

function write_cfg(array $overrides = []): void
{
    global $tmpCfg, $real, $work;
    $cfg = array_replace_recursive([
        'db' => $real['db'], 'token_ttl_days' => 1, 'ai' => ['api_key' => ''], 'debug' => true,
        'require_email_verification' => false,
        'otp' => ['ttl_minutes' => 10, 'max_attempts' => 5, 'cooldown_seconds' => 1, 'max_per_hour' => 50],
        'mail' => ['mode' => 'log', 'log_file' => "$work/mail.log"],
        'limits' => ['enabled' => true, 'trust_proxy' => true, 'login_fail_pair' => 3, 'login_fail_ip' => 6, 'login_fail_email' => 5,
            'register_per_ip_hour' => 4, 'verify_per_ip' => 3, 'resend_per_ip_hour' => 3],
    ], $overrides);
    file_put_contents($tmpCfg, '<?php return ' . var_export($cfg, true) . ';');
}
write_cfg();
$port = free_port();
start_process([PHP_BINARY, '-d', 'opcache.enable=0', '-S', "127.0.0.1:$port", '-t', realpath(__DIR__ . '/..')], realpath(__DIR__ . '/..'), ['CHICFLOW_CONFIG' => $tmpCfg], $port, 'api');
$baseUrl = "http://127.0.0.1:$port/api/";

try {
    $pdo = new PDO('mysql:host=' . $real['db']['host'] . ';dbname=' . $real['db']['name'] . ';charset=utf8mb4', $real['db']['user'], $real['db']['pass'], [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC]);
} catch (Throwable $e) { echo "Cannot connect to the database: " . $e->getMessage() . "\n"; exit(1); }

function call(string $method, string $endpoint, ?array $body = null, string $ip = '198.51.100.1'): array
{
    global $baseUrl;
    $ch = curl_init($baseUrl . $endpoint);
    $headers = ['Content-Type: application/json', 'X-Forwarded-For: ' . $ip];
    curl_setopt_array($ch, [CURLOPT_CUSTOMREQUEST => $method, CURLOPT_HTTPHEADER => $headers, CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 30]);
    if ($body !== null) curl_setopt($ch, CURLOPT_POSTFIELDS, json_encode($body));
    $resp = curl_exec($ch);
    $status = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
    curl_close($ch);
    return [$status, json_decode((string)$resp, true), (string)$resp];
}
function clear_events(): void { global $pdo; $pdo->exec('DELETE FROM rate_events'); }
function new_email(): string { return 'rate_' . bin2hex(random_bytes(5)) . '@example.com'; }
function make_user(string $ip = '198.51.100.250'): string
{
    $email = new_email();
    [$s] = call('POST', 'auth/register.php', ['name' => 'Rate Test', 'email' => $email, 'password' => 'secret123'], $ip);
    if ($s !== 201) { echo "Cannot create a test user (HTTP $s)\n"; exit(1); }
    return $email;
}
function login(string $email, string $pw, string $ip): array { return call('POST', 'auth/login.php', ['email' => $email, 'password' => $pw], $ip); }
function age_events(int $seconds): void { global $pdo; $pdo->exec('UPDATE rate_events SET created_at = DATE_SUB(created_at, INTERVAL ' . $seconds . ' SECOND)'); }

[$s, $r] = call('GET', 'ping.php');
check($s === 200 && $r['data']['schema_ok'] === true, 'ping: the schema is complete (rate_events exists)');

// ============================================================================ 3. login throttling
section('Login throttling');
write_cfg(['limits' => ['register_per_ip_hour' => 1000]]);
clear_events();
$u = make_user();
$A = '10.1.1.1'; $B = '10.1.1.2';
$codes = [];
for ($i = 0; $i < 3; $i++) { [$s] = login($u, 'wrong-password', $A); $codes[] = $s; }
check($codes === [401, 401, 401], 'the first 3 wrong passwords are answered 401');
[$s, $r, $raw] = login($u, 'wrong-password', $A);
check($s === 429 && is_int($r['retry_after']) && $r['retry_after'] >= 880 && $r['retry_after'] <= 900 && strpos($r['message'], 'Too many failed attempts') !== false && strpos($r['message'], 'minutes') !== false, 'the 4th: 429 "Too many failed attempts", retry_after = about 15 minutes (the time until the oldest failure leaves the window)');
[$s] = login($u, 'secret123', $A);
check($s === 429, 'during the pause even the RIGHT password is refused from that IP');
[$s, $r] = login($u, 'secret123', $B);
check($s === 200 && strlen($r['data']['token']) === 64, 'the real owner, from ANOTHER IP, can still log in (a stranger cannot lock you out)');
[$s] = login(new_email(), 'whatever1', $A);
check($s === 401, 'the same IP is not blocked for a different email yet (the IP limit is higher)');

clear_events();
$v2 = make_user();
$codes = [];
for ($i = 0; $i < 6; $i++) { [$s] = login(new_email(), 'wrong-password', '10.2.2.2'); $codes[] = $s; }       // 6 DIFFERENT emails: no pair reaches its own limit
[$s, $r] = login($v2, 'secret123', '10.2.2.2');
check($codes === [401, 401, 401, 401, 401, 401] && $s === 429, 'one IP trying 6 different emails is blocked on the 7th, even with a right password');
[$s] = login($v2, 'secret123', '10.2.2.3');
check($s === 200, '...other IPs are not affected');

clear_events();
$w = make_user();
$codes = [];
foreach (['10.3.0.1', '10.3.0.2', '10.3.0.3', '10.3.0.4', '10.3.0.5'] as $ip) { [$s] = login($w, 'wrong-password', $ip); $codes[] = $s; }
[$s] = login($w, 'secret123', '10.3.0.99');
check($codes === [401, 401, 401, 401, 401] && $s === 429, 'failures spread over 5 different IPs still block that email for everybody (distributed guessing)');

clear_events();
$x = make_user();
$D = '10.4.0.1';
login($x, 'wrong-password', $D); login($x, 'wrong-password', $D);
[$s] = login($x, 'secret123', $D);
check($s === 200, '2 typos, then the right password: logged in');
$codes = [];
for ($i = 0; $i < 3; $i++) { [$s] = login($x, 'wrong-password', $D); $codes[] = $s; }
[$s] = login($x, 'wrong-password', $D);
check($codes === [401, 401, 401] && $s === 429, 'a successful login forgives the earlier typos: the counter starts again from zero');

age_events(901);
[$s] = login($x, 'secret123', $D);
check($s === 200, 'after 15 minutes the pause is over');

clear_events();
$unknown = 'nobody_' . bin2hex(random_bytes(4)) . '@example.com';
$codes = [];
for ($i = 0; $i < 3; $i++) { [$s] = login($unknown, 'wrong-password', '10.5.0.1'); $codes[] = $s; }
[$s, $r] = login($unknown, 'wrong-password', '10.5.0.1');
check($codes === [401, 401, 401] && $s === 429, 'an email that does not exist is throttled exactly like a real one (nothing to learn from it)');

$rows = $pdo->query('SELECT bucket FROM rate_events')->fetchAll(PDO::FETCH_COLUMN);
$leak = false;
foreach ($rows as $b) { if (strpos($b, '@') !== false || strpos($b, '10.5.0.1') !== false || strpos($b, 'nobody') !== false) $leak = true; }
check(count($rows) > 0 && !$leak, 'the table holds hashed bucket names only: no email or IP in clear text');

clear_events();
write_cfg(['limits' => ['trust_proxy' => false, 'register_per_ip_hour' => 1000]]);
$y = make_user();
$codes = [];
foreach (['9.9.9.1', '9.9.9.2', '9.9.9.3'] as $fake) { [$s] = login($y, 'wrong-password', $fake); $codes[] = $s; }
[$s] = login($y, 'secret123', '9.9.9.4');
check($codes === [401, 401, 401] && $s === 429, 'with trust_proxy off, a spoofed X-Forwarded-For does not give a fresh allowance');

clear_events();
write_cfg(['limits' => ['enabled' => false, 'register_per_ip_hour' => 1000]]);
$z = make_user();
$all = [];
for ($i = 0; $i < 12; $i++) { [$s] = login($z, 'wrong-password', '10.6.0.1'); $all[] = $s; }
[$s] = login($z, 'secret123', '10.6.0.1');
check(count(array_unique($all)) === 1 && $all[0] === 401 && $s === 200 && (int)$pdo->query('SELECT COUNT(*) FROM rate_events')->fetchColumn() === 0, 'with limits.enabled = false nothing is blocked and nothing is recorded');

// ============================================================================ 4. registration, code and resend limits
section('Limits per IP: registration, codes, resend');
write_cfg();
clear_events();
$codes = [];
for ($i = 0; $i < 5; $i++) { [$s] = call('POST', 'auth/register.php', ['name' => 'Spam Test', 'email' => new_email(), 'password' => 'secret123'], '10.7.0.1'); $codes[] = $s; }
check($codes === [201, 201, 201, 201, 429], '4 registrations per hour from one IP, the 5th is refused (429)');
[$s] = call('POST', 'auth/register.php', ['name' => 'Spam Test', 'email' => new_email(), 'password' => 'secret123'], '10.7.0.2');
check($s === 201, '...another IP can register');
[$s] = call('POST', 'auth/register.php', ['name' => '', 'email' => 'bad', 'password' => 'x'], '10.7.0.1');
check($s === 422, 'invalid data is still answered 422: only real registration attempts count against the limit');

write_cfg(['require_email_verification' => true, 'limits' => ['register_per_ip_hour' => 1000]]);
clear_events();
$pending = make_user();
$codes = [];
for ($i = 0; $i < 3; $i++) { [$s] = call('POST', 'auth/verify_email.php', ['email' => $pending, 'code' => '000000'], '10.8.0.1'); $codes[] = $s; }
[$s, $r] = call('POST', 'auth/verify_email.php', ['email' => $pending, 'code' => '000000'], '10.8.0.1');
check($codes === [422, 422, 422] && $s === 429 && strpos($r['message'], 'Too many attempts') !== false, 'code guesses: 3 per 15 minutes per IP, the 4th is 429');
[$s] = call('POST', 'auth/verify_email.php', ['email' => $pending, 'code' => '111111'], '10.8.0.2');
check($s === 422, '...another IP is not affected');

clear_events();
$codes = [];
for ($i = 0; $i < 3; $i++) { [$s] = call('POST', 'auth/resend_otp.php', ['email' => new_email()], '10.9.0.1'); $codes[] = $s; }
[$s, $r] = call('POST', 'auth/resend_otp.php', ['email' => new_email()], '10.9.0.1');
check($codes === [200, 200, 200] && $s === 429 && $r['retry_after'] >= 1, '"Resend code": 3 per hour per IP, the 4th is 429');

write_cfg();
clear_events();
echo "\n" . ($failed === 0 ? "ALL $passed RATE LIMIT CHECKS PASSED" : "$failed FAILED, $passed passed") . "\n";
exit($failed === 0 ? 0 : 1);
