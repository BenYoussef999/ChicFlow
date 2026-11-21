<?php
/**
 * Photo of a clothing item (private: only its owner can get it).
 *
 * GET  /api/clothes/photo.php?id=<server item id>
 *      -> the JPEG (not JSON). 404 when the item has no photo or is not yours.
 * POST /api/clothes/photo.php      multipart/form-data: id=<server item id>, photo=<JPEG, PNG or WebP file>
 *      -> 200 { photo_url }  (an opaque value that changes whenever the picture changes). The picture is
 *         decoded and saved again as a JPEG of at most 1024 px; the previous photo of the item is deleted.
 *         413 too large, 422 not a picture / bad id, 429 too many uploads.
 * Remove a photo with POST clothes/photo_delete.php.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_once __DIR__ . '/../../core/photos.php';

$method = $_SERVER['REQUEST_METHOD'] ?? '';
if ($method !== 'GET' && $method !== 'POST') json_error('Method not allowed.', 405);
$user   = authenticate();
$userId = (int)$user['id'];

// ------------------------------------------------------------------ download
if ($method === 'GET') {
    $id = parse_id($_GET['id'] ?? null);
    if ($id === null) json_error('A valid id is required.', 422);

    $stmt = db()->prepare('SELECT photo_url FROM clothing_items WHERE id = ? AND user_id = ?');
    $stmt->execute([$id, $userId]);
    $row  = $stmt->fetch();
    $file = $row ? photo_file($row['photo_url'], $userId) : null;
    if ($file === null) json_error('Photo not found.', 404);

    $etag = '"' . photo_token($row['photo_url']) . '"';
    header_remove('Content-Type');
    header('Content-Type: image/jpeg');
    header('X-Content-Type-Options: nosniff');
    header('Cache-Control: private, max-age=86400');
    header('ETag: ' . $etag);
    if (($_SERVER['HTTP_IF_NONE_MATCH'] ?? '') === $etag) {
        http_response_code(304);
        exit;
    }
    header('Content-Length: ' . filesize($file));
    readfile($file);
    exit;
}

// ------------------------------------------------------------------ upload
$id = parse_id($_POST['id'] ?? null);
if ($id === null) {
    // A file larger than post_max_size arrives with an EMPTY $_POST and $_FILES
    if ((int)($_SERVER['CONTENT_LENGTH'] ?? 0) > 0 && empty($_POST) && empty($_FILES)) json_error('The photo is too large.', 413);
    json_error('A valid id is required.', 422);
}

$bucket = rate_bucket('photo_user', (string)$userId);
rate_enforce($bucket, limits_config()['photo_per_user_hour'], 3600, 'Too many photo uploads');

$stmt = db()->prepare('SELECT id, photo_url FROM clothing_items WHERE id = ? AND user_id = ?');
$stmt->execute([$id, $userId]);
$item = $stmt->fetch();
if (!$item) json_error('Item not found.', 404);

$up = $_FILES['photo'] ?? null;
if (!is_array($up) || is_array($up['error'] ?? null)) json_error('No photo was sent.', 422);
if ((int)$up['error'] !== UPLOAD_ERR_OK) {
    $tooBig = in_array((int)$up['error'], [UPLOAD_ERR_INI_SIZE, UPLOAD_ERR_FORM_SIZE], true);
    json_error(photo_upload_error_text((int)$up['error']), $tooBig ? 413 : 422);
}
if (!is_uploaded_file($up['tmp_name'])) json_error('The photo could not be received.', 422);
if ((int)$up['size'] > PHOTO_MAX_BYTES) json_error('The photo is too large (5 MB at most).', 413);

[$bytes, $why, $whyStatus] = photo_reencode($up['tmp_name']);
if ($bytes === null) json_error($why, $whyStatus);

$dir = photos_dir() . DIRECTORY_SEPARATOR . $userId;
if (!is_dir($dir) && !@mkdir($dir, 0775, true) && !is_dir($dir)) json_error('The photo could not be saved.', 500);
$name   = bin2hex(random_bytes(16)) . '.jpg';
$stored = "photos/$userId/$name";
if (@file_put_contents($dir . DIRECTORY_SEPARATOR . $name, $bytes) === false) json_error('The photo could not be saved.', 500);

db()->prepare('UPDATE clothing_items SET photo_url = ? WHERE id = ? AND user_id = ?')->execute([$stored, $id, $userId]);
rate_record($bucket);
photo_delete_file($item['photo_url'], $userId);          // the previous picture of this item

json_success(['photo_url' => photo_token($stored)]);
