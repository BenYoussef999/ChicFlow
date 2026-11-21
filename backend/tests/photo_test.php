<?php
declare(strict_types=1);

require_once __DIR__ . '/servers_helper.php';
/**
 * Automatic test of the photos of clothing items (api/clothes/photo.php and photo_delete.php).
 * Starts a second copy of the API (with its own settings), creates temporary users and pictures.
 *
 * Run (from the project folder, MySQL running, backend/config/config.php filled in, PHP extensions gd + curl):
 *     php backend/tests/photo_test.php
 * It writes (and then deletes) a few small files in backend/uploads/photos/.
 */

$passed = 0;
$failed = 0;
function check(bool $ok, string $label): void
{
    global $passed, $failed;
    if ($ok) { $passed++; echo "  PASS  $label\n"; } else { $failed++; echo "  FAIL  $label\n"; }
}
function section(string $t): void { echo "\n== $t ==\n"; }

if (!extension_loaded('gd') || !extension_loaded('curl')) {
    echo "This test needs the PHP extensions gd and curl (php.ini: remove the ; before extension=gd and extension=curl).\n";
    exit(1);
}
date_default_timezone_set('Africa/Tunis');
ini_set('error_log', NULL_DEVICE);

$realCfgFile = __DIR__ . '/../config/config.php';
if (!is_file($realCfgFile)) { echo "backend/config/config.php is missing: cannot run the API tests\n"; exit(1); }
$real   = require $realCfgFile;
$work   = sys_get_temp_dir() . '/chicflow_photo_test_' . bin2hex(random_bytes(3));
@mkdir($work, 0777, true);
$tmpCfg = "$work/config.php";
file_put_contents($tmpCfg, '<?php return ' . var_export([
    'db' => $real['db'], 'token_ttl_days' => 1, 'ai' => ['api_key' => ''], 'debug' => true,
    'require_email_verification' => false,
    'limits' => ['enabled' => true, 'photo_per_user_hour' => 12],
    'mail' => ['mode' => 'log', 'log_file' => "$work/mail.log"],
], true) . ';');
$apiPort = free_port();
$root = realpath(__DIR__ . '/..');
start_process([PHP_BINARY, '-d', 'opcache.enable=0', '-d', 'upload_max_filesize=8M', '-d', 'post_max_size=16M', '-S', "127.0.0.1:$apiPort", '-t', $root], $root, ['CHICFLOW_CONFIG' => $tmpCfg], $apiPort, 'api');
$baseUrl = "http://127.0.0.1:$apiPort/api/";

try {
    $pdo = new PDO('mysql:host=' . $real['db']['host'] . ';dbname=' . $real['db']['name'] . ';charset=utf8mb4', $real['db']['user'], $real['db']['pass'],
        [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC]);
} catch (Throwable $e) { echo "Cannot connect to the database: " . $e->getMessage() . "\n"; exit(1); }

/** JSON call, or any call with $multipart (an array with a CURLFile) -> [status, json, raw body, headers text] */
function call(string $method, string $endpoint, ?array $body = null, ?string $token = null, ?array $multipart = null, array $extraHeaders = []): array
{
    global $baseUrl;
    $ch = curl_init($baseUrl . $endpoint);
    $headers = $extraHeaders;
    if ($multipart === null) $headers[] = 'Content-Type: application/json';
    if ($token !== null) $headers[] = 'Authorization: Bearer ' . $token;
    curl_setopt_array($ch, [CURLOPT_CUSTOMREQUEST => $method, CURLOPT_HTTPHEADER => $headers, CURLOPT_RETURNTRANSFER => true, CURLOPT_HEADER => true, CURLOPT_TIMEOUT => 60]);
    if ($multipart !== null) curl_setopt($ch, CURLOPT_POSTFIELDS, $multipart);
    elseif ($body !== null) curl_setopt($ch, CURLOPT_POSTFIELDS, json_encode($body));
    $resp = (string)curl_exec($ch);
    $status = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
    $hsize = (int)curl_getinfo($ch, CURLINFO_HEADER_SIZE);
    curl_close($ch);
    $raw = substr($resp, $hsize);
    return [$status, json_decode($raw, true), $raw, substr($resp, 0, $hsize)];
}
function new_user(): array
{
    $email = 'photo_' . bin2hex(random_bytes(5)) . '@example.com';
    [, $r] = call('POST', 'auth/register.php', ['name' => 'Photo Tester', 'email' => $email, 'password' => 'secret123']);
    return ['token' => $r['data']['token'], 'id' => (int)$r['data']['user']['id']];
}
function new_item(string $token): int
{
    [, $r] = call('POST', 'clothes/create.php', ['name' => 'Shirt', 'category' => 'shirt', 'color' => 'Blue', 'price' => 10, 'date_added' => date('Y-m-d'), 'client_uuid' => sprintf('%08x-%04x-4%03x-8%03x-%012x', random_int(0, 0xffffffff), random_int(0, 0xffff), random_int(0, 0xfff), random_int(0, 0xfff), random_int(0, 0xffffffffffff))], $token);
    return (int)$r['data']['item']['id'];
}
function make_image(string $type, int $w, int $h, bool $transparent = false): string
{
    global $work;
    $im = imagecreatetruecolor($w, $h);
    if ($transparent) { imagealphablending($im, false); imagesavealpha($im, true); imagefill($im, 0, 0, imagecolorallocatealpha($im, 0, 0, 0, 127)); }
    else imagefill($im, 0, 0, imagecolorallocate($im, 30, 90, 200));
    $file = "$work/img_" . bin2hex(random_bytes(3)) . ".$type";
    if ($type === 'jpg') imagejpeg($im, $file);
    elseif ($type === 'png') imagepng($im, $file);
    elseif ($type === 'gif') imagegif($im, $file);
    elseif ($type === 'webp' && function_exists('imagewebp')) imagewebp($im, $file);
    return $file;
}
function upload(string $token, $itemId, ?string $file, string $mime = 'image/jpeg'): array
{
    $fields = ['id' => (string)$itemId];
    if ($file !== null) $fields['photo'] = new CURLFile($file, $mime, basename($file));
    return call('POST', 'clothes/photo.php', null, $token, $fields);
}
function stored_path(int $itemId): ?string { global $pdo; $s = $pdo->prepare('SELECT photo_url FROM clothing_items WHERE id = ?'); $s->execute([$itemId]); $v = $s->fetchColumn(); return $v === false ? null : $v; }
function photo_files(int $userId): array { return glob(realpath(__DIR__ . '/..') . "/uploads/photos/$userId/*") ?: []; }

[$s, $r] = call('GET', 'ping.php');
check($s === 200 && $r['data']['schema_ok'] === true, 'ping: the schema is complete');

section('Upload and download');
$u1 = new_user(); $item1 = new_item($u1['token']);
$big = make_image('jpg', 2400, 1200);
[$s, $r, $raw] = upload($u1['token'], $item1, $big);
check($s === 200 && preg_match('/^[a-f0-9]{16}$/', (string)($r['data']['photo_url'] ?? '')) === 1, 'upload: 200 and an opaque 16-character photo_url');
$tok1 = (string)($r['data']['photo_url'] ?? '');
$stored = stored_path($item1);
check($stored !== null && preg_match('#^photos/' . $u1['id'] . '/[a-f0-9]{32}\.jpg$#', $stored) === 1 && strpos($raw, $stored) === false && strpos($raw, 'photos/') === false, 'the file path is stored in the database but never shown by the API');
[$s, $r] = call('GET', 'clothes/list.php', null, $u1['token']);
$listed = array_values(array_filter($r['data']['items'] ?? [], fn($i) => (int)$i['id'] === $item1))[0] ?? [];
check($s === 200 && ($listed['photo_url'] ?? null) === $tok1, 'list.php shows the same opaque photo_url');
[$s, , $img, $hdr] = call('GET', "clothes/photo.php?id=$item1", null, $u1['token']);
$size = @getimagesizefromstring($img);
check($s === 200 && stripos($hdr, 'Content-Type: image/jpeg') !== false && $size !== false && $size[2] === IMAGETYPE_JPEG, 'GET: the JPEG comes back with the right content type');
check($size !== false && max($size[0], $size[1]) === 1024 && $size[0] === 1024 && $size[1] === 512, 'a 2400x1200 picture was shrunk to 1024x512 (ratio kept)');
check(stripos($hdr, 'Cache-Control: private') !== false && stripos($hdr, 'X-Content-Type-Options: nosniff') !== false, 'the answer is marked private and nosniff');
preg_match('/ETag: (".*?")/i', $hdr, $m);
[$s] = call('GET', "clothes/photo.php?id=$item1", null, $u1['token'], null, ['If-None-Match: ' . ($m[1] ?? '')]);
check($s === 304, 'the same ETag again: 304 (nothing is sent twice)');

section('Replacing and removing');
$png = make_image('png', 300, 300, true);
[$s, $r2] = upload($u1['token'], $item1, $png, 'image/png');
check($s === 200 && ($r2['data']['photo_url'] ?? '') !== $tok1, 'a new picture (transparent PNG) replaces the first: the photo_url changes');
check(count(photo_files($u1['id'])) === 1, 'only one file is kept on the server for the item (the old one was deleted)');
[, , $img2] = call('GET', "clothes/photo.php?id=$item1", null, $u1['token']);
$im = @imagecreatefromstring($img2);
$px = $im ? imagecolorat($im, 5, 5) : -1;
check($im !== false && (($px >> 16) & 255) > 240 && (($px >> 8) & 255) > 240 && ($px & 255) > 240, 'transparent areas became white');
[$s, $r3] = call('POST', 'clothes/photo_delete.php', ['id' => $item1], $u1['token']);
check($s === 200 && $r3['data']['deleted'] === true && stored_path($item1) === null && count(photo_files($u1['id'])) === 0, 'photo_delete: the column is empty and the file is gone');
[$s] = call('GET', "clothes/photo.php?id=$item1", null, $u1['token']);
check($s === 404, 'GET after the delete: 404');
[$s] = call('POST', 'clothes/photo_delete.php', ['id' => $item1], $u1['token']);
check($s === 200, 'deleting again is harmless (200)');

section('The item goes, the picture goes');
upload($u1['token'], $item1, make_image('jpg', 200, 200));
check(count(photo_files($u1['id'])) === 1, 'setup: one photo on disk');
[$s] = call('POST', 'clothes/delete.php', ['id' => $item1], $u1['token']);
check($s === 200 && count(photo_files($u1['id'])) === 0, 'deleting the item deletes its picture file');

section('Privacy');
$u2 = new_user(); $item2 = new_item($u2['token']);
$item1b = new_item($u1['token']);
upload($u1['token'], $item1b, make_image('jpg', 200, 200));
[$s] = call('GET', "clothes/photo.php?id=$item1b", null, $u2['token']);
check($s === 404, 'another user cannot download my photo (404)');
[$s] = upload($u2['token'], $item1b, make_image('jpg', 100, 100));
check($s === 404 && count(photo_files($u1['id'])) === 1, 'another user cannot upload to my item (404), my photo is untouched');
[$s] = call('POST', 'clothes/photo_delete.php', ['id' => $item1b], $u2['token']);
check($s === 404 && stored_path($item1b) !== null, 'another user cannot delete my photo (404)');
[$s] = call('GET', "clothes/photo.php?id=$item1b");
check($s === 401, 'no login: 401');
[$s] = upload('0000', $item1b, make_image('jpg', 50, 50));
check($s === 401, 'a wrong token: 401 (upload)');
// the stored path pointing to somebody else's file is never followed
$pdo->prepare('UPDATE clothing_items SET photo_url = ? WHERE id = ?')->execute([stored_path($item1b), $item2]);
[$s] = call('GET', "clothes/photo.php?id=$item2", null, $u2['token']);
check($s === 404, "a path that belongs to another user's folder is refused");
$pdo->prepare('UPDATE clothing_items SET photo_url = ? WHERE id = ?')->execute(['../config/config.php', $item2]);
[$s] = call('GET', "clothes/photo.php?id=$item2", null, $u2['token']);
check($s === 404, 'a path with ../ is refused');

section('What is refused');
$bad = [];
file_put_contents($bad['text'] = "$work/a.jpg", 'this is not a picture');
file_put_contents($bad['php'] = "$work/b.jpg", '<?php echo 1; ?>');
file_put_contents($bad['empty'] = "$work/c.jpg", '');
$bad['gif'] = make_image('gif', 50, 50);
$u3 = new_user(); $item3 = new_item($u3['token']);
foreach (['text' => 'a text file called .jpg', 'php' => 'PHP code called .jpg', 'empty' => 'an empty file', 'gif' => 'a GIF (not accepted)'] as $k => $label) {
    [$s, $r] = upload($u3['token'], $item3, $bad[$k]);
    check($s === 422 && stored_path($item3) === null && count(photo_files($u3['id'])) === 0, "$label -> 422 and nothing saved");
}
[$s] = upload($u3['token'], $item3, null);
check($s === 422, 'no file -> 422');
[$s] = upload($u3['token'], 'abc', make_image('jpg', 20, 20));
check($s === 422, 'a bad id -> 422');
[$s] = upload($u3['token'], 999999999, make_image('jpg', 20, 20));
check($s === 404, 'an unknown item -> 404');
[$s] = call('GET', 'clothes/photo.php?id=abc', null, $u3['token']);
check($s === 422, 'GET with a bad id -> 422');
[$s] = call('PUT', 'clothes/photo.php', null, $u3['token']);
check($s === 405, 'PUT -> 405');
$huge = "$work/huge.jpg";
$fh = fopen($huge, 'wb'); fwrite($fh, "\xFF\xD8\xFF\xE0"); fwrite($fh, random_bytes(6 * 1024 * 1024)); fclose($fh);
[$s] = upload($u3['token'], $item3, $huge);
check($s === 413 && stored_path($item3) === null, 'a file over 5 MB -> 413');
if (function_exists('imagewebp')) {
    [$s] = upload($u3['token'], $item3, make_image('webp', 64, 64), 'image/webp');
    check($s === 200, 'WebP is accepted');
}

section('Limit');
$u4 = new_user(); $item4 = new_item($u4['token']);
$img = make_image('jpg', 30, 30);
$last = 0;
for ($i = 0; $i < 13; $i++) { [$last, $rr] = upload($u4['token'], $item4, $img); if ($last === 429) break; }
check($last === 429 && isset($rr['retry_after']) && $i === 12, 'the 13th upload within the hour is refused (limit 12 in this test): 429 + retry_after');

foreach ([$u1, $u2, $u3, $u4] as $u) { foreach (photo_files($u['id']) as $f) @unlink($f); }
foreach (glob("$work/*") ?: [] as $f) { if (is_file($f)) @unlink($f); }
echo "\n" . ($failed === 0 ? "ALL $passed PHOTO CHECKS PASSED" : "$failed FAILED, $passed passed") . "\n";
exit($failed === 0 ? 0 : 1);
