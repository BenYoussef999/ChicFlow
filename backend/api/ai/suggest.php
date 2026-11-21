<?php
/**
 * POST /api/ai/suggest.php        any logged-in user
 * Body: { "occasion": "university" | "work" | "casual" | "event" }
 *
 * The server reads the user's clothes and style itself (the app cannot make it use somebody else's),
 * asks Gemini, CHECKS the answer, and returns it. Nothing is saved: the app saves the outfit with
 * outfits/create.php (source = "ai") if the user likes it.
 *
 * Answer: { suggestion: { name, occasion, item_ids[], explanation, source: "ai" } }
 * Errors: 422 bad occasion / not enough clothes, 503 AI not configured, 429 busy or this user's limit reached
 *         (limits.ai_per_user_hour / _day in config.php), 502 AI failed or unusable.
 * On any 429/502/503 the app falls back to its own rule-based suggestion.
 */
require __DIR__ . '/../../core/bootstrap.php';
require_once __DIR__ . '/../../core/ai.php';
require_method('POST');
$user = authenticate();
$body = get_json_body();

require_fields($body, ['occasion']);
$occasion = $body['occasion'];
if (!is_string($occasion) || !in_array($occasion, OCCASIONS, true)) {
    json_error('Unknown occasion. Allowed: ' . implode(', ', OCCASIONS) . '.', 422);
}

$cfg = ai_config();
if ($cfg['api_key'] === '') {
    json_error('The AI assistant is not configured on the server.', 503);
}

$stmt = db()->prepare(
    'SELECT id, name, category, color FROM clothing_items WHERE user_id = ? ORDER BY date_added DESC, id DESC LIMIT ' . AI_MAX_WARDROBE
);
$stmt->execute([(int)$user['id']]);
$items = $stmt->fetchAll();
if (count($items) < AI_MIN_ITEMS) {
    json_error('Add at least ' . AI_MIN_ITEMS . ' clothing items to your wardrobe first.', 422);
}

// Each user may ask the AI only so many times (the free quota is shared by everybody)
$L = limits_config();
$aiBucket = rate_bucket('ai_user', (string)$user['id']);
$waitHour = rate_blocked($aiBucket, $L['ai_per_user_hour'], 3600);
$waitDay  = rate_blocked($aiBucket, $L['ai_per_user_day'], 86400);
$wait = max($waitHour ?? 0, $waitDay ?? 0);
if ($wait > 0) {
    json_error('You have used your AI suggestions for now. Try again in ' . rate_wait_text($wait) . '.', 429, ['retry_after' => $wait, 'limit' => true]);
}
rate_record($aiBucket);

$style  = in_array($user['style_preference'] ?? '', ALLOWED_STYLES, true) ? $user['style_preference'] : 'casual';
$result = ai_suggest($cfg, $items, $occasion, $style);
if (!$result['ok']) {
    json_error($result['message'], $result['status']);
}
json_success(['suggestion' => $result['suggestion']]);
