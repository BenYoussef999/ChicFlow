<?php
declare(strict_types=1);
/**
 * MANUAL check of your REAL Gemini key. Not part of the automatic tests (it calls Google).
 *
 *     php backend/tests/ai_live_test.php
 *
 * It (1) lists the Gemini models your key can use, (2) says whether the model in config.php is one of them,
 * (3) makes ONE real call with a small sample wardrobe and shows what the server would answer.
 * It never prints your key. One call is a tiny part of the free quota.
 */
$file = getenv('CHICFLOW_CONFIG') ?: __DIR__ . '/../config/config.php';
if (!is_file($file)) { echo "Missing backend/config/config.php\n"; exit(1); }
$GLOBALS['CFG'] = require $file;
function config(): array { return $GLOBALS['CFG']; }
require_once __DIR__ . '/../core/response.php';
require_once __DIR__ . '/../core/ai.php';

$cfg = ai_config();
if ($cfg['api_key'] === '') { echo "No API key: fill 'ai' => ['api_key' => '...'] in backend/config/config.php\n"; exit(1); }
echo "Model in config.php: {$cfg['model']}\n\n";

// 1. which models can this key use?
$ch = curl_init($cfg['endpoint'] . '?pageSize=200');
curl_setopt_array($ch, [CURLOPT_HTTPHEADER => ['x-goog-api-key: ' . $cfg['api_key']], CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 20]);
$raw = curl_exec($ch);
$status = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
$err = curl_error($ch);
curl_close($ch);
$list = $raw === false ? null : json_decode((string)$raw, true);
$usable = [];
if ($status === 200 && isset($list['models'])) {
    foreach ($list['models'] as $m) {
        if (in_array('generateContent', $m['supportedGenerationMethods'] ?? [], true)) {
            $usable[] = preg_replace('#^models/#', '', (string)$m['name']);
        }
    }
    $flash = array_values(array_filter($usable, fn($n) => stripos($n, 'flash') !== false && stripos($n, 'preview') === false
        && !preg_match('/tts|image|live|audio|embedding|robotics|computer/i', $n)));
    echo "Models that support generateContent and look suitable (flash, not preview):\n";
    foreach (array_slice($flash, 0, 15) as $n) echo "  - $n" . ($n === $cfg['model'] ? "   <== your config.php" : '') . "\n";
    if (!in_array($cfg['model'], $usable, true)) {
        echo "\nWARNING: '{$cfg['model']}' is NOT in the list your key can use. Put one of the names above in config.php ('model').\n";
    }
} elseif ($status === 400 || $status === 401 || $status === 403) {
    echo "Google refused the key (HTTP $status). Check 'api_key' in config.php (a key from Google AI Studio, no spaces or quotes).\n";
    exit(1);
} else {
    echo "Could not list the models (" . ($err !== "" ? $err : "HTTP $status, unexpected answer") . "). Check your internet connection.\n";
}

// 2. one real suggestion
echo "\nOne real call with a sample wardrobe...\n";
$items = [
    ['id' => 1, 'name' => 'White Oxford Shirt', 'category' => 'shirt', 'color' => 'White'],
    ['id' => 2, 'name' => 'Navy Chinos', 'category' => 'trousers', 'color' => 'Navy'],
    ['id' => 3, 'name' => 'Brown Leather Shoes', 'category' => 'shoes', 'color' => 'Brown'],
    ['id' => 4, 'name' => 'Black Hoodie', 'category' => 'shirt', 'color' => 'Black'],
    ['id' => 5, 'name' => 'White Sneakers', 'category' => 'shoes', 'color' => 'White'],
];
$t0 = microtime(true);
$r = ai_suggest($cfg, $items, 'work', 'classic');
printf("Answered in %.1f s\n\n", microtime(true) - $t0);
if ($r['ok']) {
    $s = $r['suggestion'];
    echo "SUCCESS. The assistant would suggest:\n  name: {$s['name']}\n  items: " . implode(', ', $s['item_ids']) . "\n  why: {$s['explanation']}\n";
    exit(0);
}
echo "FAILED (HTTP {$r['status']}): {$r['message']}\n";
echo "Look at the PHP error log / the terminal running 'php -S' for the line starting with [ChicFlow AI].\n";
exit(1);
