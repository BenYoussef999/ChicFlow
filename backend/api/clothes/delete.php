<?php
/**
 * POST /api/clothes/delete.php   Body: { id }
 * Outfits that are left without any clothes are deleted too (like in the app).
 */
require __DIR__ . '/../../core/bootstrap.php';
require_once __DIR__ . '/../../core/photos.php';
require_method('POST');
$user = authenticate();
$body = get_json_body();

$id = parse_id($body['id'] ?? null);
if ($id === null) json_error('A valid id is required.', 422);

$photo = db()->prepare('SELECT photo_url FROM clothing_items WHERE id = ? AND user_id = ?');
$photo->execute([$id, $user['id']]);
$photoPath = $photo->fetchColumn();

db()->beginTransaction();
try {
    $stmt = db()->prepare('DELETE FROM clothing_items WHERE id = ? AND user_id = ?');
    $stmt->execute([$id, $user['id']]);
    if ($stmt->rowCount() === 0) {
        db()->rollBack();
        json_error('Item not found.', 404);
    }
    delete_empty_outfits((int)$user['id']);
    db()->commit();
} catch (Throwable $e) {
    if (db()->inTransaction()) db()->rollBack();
    throw $e;
}

if (is_string($photoPath)) photo_delete_file($photoPath, (int)$user['id']);     // the picture goes with the item

json_success(['deleted' => true]);
