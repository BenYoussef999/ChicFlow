<?php
/** POST /api/clothes/photo_delete.php   Body: { id }  -> removes the photo of one of your items. 200 { deleted: true } (also when it had none). */
require __DIR__ . '/../../core/bootstrap.php';
require_once __DIR__ . '/../../core/photos.php';
require_method('POST');
$user   = authenticate();
$userId = (int)$user['id'];
$body   = get_json_body();

$id = parse_id($body['id'] ?? null);
if ($id === null) json_error('A valid id is required.', 422);

$stmt = db()->prepare('SELECT photo_url FROM clothing_items WHERE id = ? AND user_id = ?');
$stmt->execute([$id, $userId]);
$row = $stmt->fetch();
if (!$row) json_error('Item not found.', 404);

db()->prepare('UPDATE clothing_items SET photo_url = NULL WHERE id = ? AND user_id = ?')->execute([$id, $userId]);
photo_delete_file($row['photo_url'], $userId);

json_success(['deleted' => true]);
