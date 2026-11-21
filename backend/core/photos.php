<?php
declare(strict_types=1);
/**
 * Photos of clothing items. Private: the files live in backend/uploads/photos/<user id>/ under a random name,
 * are NEVER given out by their path (the API only gives an opaque "version" in photo_url), and are sent
 * only to their owner by api/clothes/photo.php (GET).
 * Every uploaded picture is decoded and written again as a small JPEG: whatever the file really was
 * (a renamed script, a huge image, GPS data in the metadata) only a clean picture is kept.
 */

const PHOTO_MAX_BYTES  = 5 * 1024 * 1024;     // size of the uploaded file
const PHOTO_MAX_PIXELS = 40000000;            // 40 megapixels: bigger images could use all the server memory when decoded
const PHOTO_MAX_SIDE   = 1024;                // the saved picture is at most 1024 px wide or high
const PHOTO_QUALITY    = 85;

function photos_dir(): string
{
    return realpath(__DIR__ . '/..') . DIRECTORY_SEPARATOR . 'uploads' . DIRECTORY_SEPARATOR . 'photos';
}

/** The opaque value the API shows in photo_url (changes when the picture changes, reveals no path). */
function photo_token(?string $stored): ?string
{
    return $stored === null || $stored === '' ? null : substr(hash('sha256', $stored), 0, 16);
}

/** "photos/<user id>/<32 hex>.jpg" for the right user only. */
function photo_valid_path(?string $stored, int $userId): bool
{
    return $stored !== null && preg_match('#^photos/(\d+)/[a-f0-9]{32}\.jpg$#', $stored, $m) === 1 && (int)$m[1] === $userId;
}

/** Full path of a stored photo, or null when the path is not one of ours or the file is gone. */
function photo_file(?string $stored, int $userId): ?string
{
    if (!photo_valid_path($stored, $userId)) return null;
    $file = photos_dir() . DIRECTORY_SEPARATOR . $userId . DIRECTORY_SEPARATOR . basename((string)$stored);
    return is_file($file) ? $file : null;
}

function photo_delete_file(?string $stored, int $userId): void
{
    $file = photo_file($stored, $userId);
    if ($file !== null) @unlink($file);
}

/** Why an upload failed, in words, for PHP's upload error codes. */
function photo_upload_error_text(int $code): string
{
    switch ($code) {
        case UPLOAD_ERR_INI_SIZE:
        case UPLOAD_ERR_FORM_SIZE:
            return 'The photo is too large.';
        case UPLOAD_ERR_PARTIAL:
            return 'The upload was interrupted. Try again.';
        case UPLOAD_ERR_NO_FILE:
            return 'No photo was sent.';
        default:
            return 'The photo could not be received.';
    }
}

/**
 * Decodes the picture at $path and returns it as clean JPEG bytes (at most PHOTO_MAX_SIDE px), or
 * [null, "reason for the user", HTTP status] when it is not a picture we accept (JPEG, PNG or WebP).
 * @return array{0: ?string, 1: string, 2: int}
 */
function photo_reencode(string $path): array
{
    if (!function_exists('imagecreatefromstring') || !function_exists('imagejpeg')) {
        return [null, 'The server cannot process photos (PHP extension "gd" is missing).', 500];
    }
    $info = @getimagesize($path);
    if ($info === false) return [null, 'This file is not a picture.', 422];
    [$w, $h, $type] = [$info[0], $info[1], $info[2]];
    if (!in_array($type, [IMAGETYPE_JPEG, IMAGETYPE_PNG, IMAGETYPE_WEBP], true)) {
        return [null, 'Only JPEG, PNG and WebP pictures are accepted.', 422];
    }
    if ($w < 1 || $h < 1 || $w * $h > PHOTO_MAX_PIXELS) return [null, 'The picture is too large.', 413];

    $raw = @file_get_contents($path);
    $src = $raw === false ? false : @imagecreatefromstring($raw);
    if ($src === false) return [null, 'This picture could not be read.', 422];

    $scale = min(1.0, PHOTO_MAX_SIDE / max($w, $h));
    $nw = max(1, (int)round($w * $scale));
    $nh = max(1, (int)round($h * $scale));
    $dst = imagecreatetruecolor($nw, $nh);
    imagefill($dst, 0, 0, imagecolorallocate($dst, 255, 255, 255));        // transparent PNG -> white background
    imagecopyresampled($dst, $src, 0, 0, 0, 0, $nw, $nh, $w, $h);

    ob_start();
    imagejpeg($dst, null, PHOTO_QUALITY);
    $bytes = (string)ob_get_clean();
    if (PHP_VERSION_ID < 80000) { imagedestroy($src); imagedestroy($dst); }
    return $bytes === '' ? [null, 'This picture could not be processed.', 422] : [$bytes, '', 200];
}
