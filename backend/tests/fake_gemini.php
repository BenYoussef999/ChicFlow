<?php
/**
 * A FAKE Gemini server, only for the automatic tests (ai_test.php starts it with php -S).
 * It never talks to Google. The test chooses how it behaves by writing a "mode" file, and reads back
 * what the server received (last_request.json, count).
 */
$dir  = sys_get_temp_dir() . '/chicflow_fake_gemini';
$mode = trim((string)@file_get_contents($dir . '/mode')) ?: 'ok';
$raw  = (string)file_get_contents('php://input');
file_put_contents($dir . '/last_request.json', json_encode([
    'uri' => $_SERVER['REQUEST_URI'] ?? '',
    'key' => $_SERVER['HTTP_X_GOOG_API_KEY'] ?? null,
    'body' => $raw,
]));
file_put_contents($dir . '/count', (string)(((int)@file_get_contents($dir . '/count')) + 1));

header('Content-Type: application/json');

function reply(array $candidateText): void
{
    echo json_encode(['candidates' => [['content' => ['parts' => $candidateText], 'finishReason' => 'STOP']]]);
    exit;
}

// the wardrobe the app sent (a JSON line after "Wardrobe (JSON):")
$request  = json_decode($raw, true) ?: [];
$prompt   = $request['contents'][0]['parts'][0]['text'] ?? '';
$pos      = strpos($prompt, "Wardrobe (JSON):\n");
$wardrobe = $pos === false ? [] : (json_decode(trim(substr($prompt, $pos + 17)), true) ?: []);
$first = function (string $category) use ($wardrobe) {
    foreach ($wardrobe as $w) if ($w['category'] === $category) return $w['id'];
    return null;
};
$good = array_values(array_filter([$first('shirt'), $first('trousers'), $first('shoes')]));
$suggest = function (array $ids, string $name = 'Fake outfit', string $why = 'Because the colors match.') {
    return json_encode(['name' => $name, 'item_ids' => $ids, 'explanation' => $why]);
};
$foreign = array_map('intval', array_filter(explode(',', (string)@file_get_contents($dir . '/foreign_ids'))));

switch ($mode) {
    case 'ok':            reply([['text' => $suggest($good)]]);
    case 'fenced':        reply([['text' => "```json\n" . $suggest($good) . "\n```"]]);
    case 'string_ids':    reply([['text' => $suggest(array_map('strval', $good))]]);
    case 'thought_part':  reply([['text' => 'let me think about colors...', 'thought' => true], ['text' => $suggest($good)]]);
    case 'duplicate_ids': reply([['text' => $suggest(array_merge($good, $good))]]);
    case 'foreign_mixed': reply([['text' => $suggest([$good[0], $foreign[0] ?? 999999999])]]);
    case 'only_foreign':  reply([['text' => $suggest($foreign ?: [999999999, 999999998])]]);
    case 'unknown_ids':   reply([['text' => $suggest([$good[0], 987654321])]]);
    case 'one_item':      reply([['text' => $suggest([$good[0]])]]);
    case 'too_many': {              // 7 items, but only one trousers and one pair of shoes: only the COUNT is wrong
        $ids = []; $seen = [];
        foreach ($wardrobe as $w) {
            if (in_array($w['category'], ['shoes', 'trousers'], true)) { if (isset($seen[$w['category']])) continue; $seen[$w['category']] = true; }
            $ids[] = $w['id'];
        }
        reply([['text' => $suggest(array_slice($ids, 0, 7))]]);
    }
    case 'two_shoes': {
        $shoes = array_values(array_filter($wardrobe, fn($w) => $w['category'] === 'shoes'));
        reply([['text' => $suggest([$first('shirt'), $shoes[0]['id'], $shoes[1]['id']])]]);
    }
    case 'two_trousers': {
        $tr = array_values(array_filter($wardrobe, fn($w) => $w['category'] === 'trousers'));
        reply([['text' => $suggest([$first('shirt'), $tr[0]['id'], $tr[1]['id']])]]);
    }
    case 'float_ids':     reply([['text' => '{"name":"x","item_ids":[' . $good[0] . '.5,' . $good[1] . '],"explanation":"y"}']]);
    case 'not_a_list':    reply([['text' => '{"name":"x","item_ids":"1,2","explanation":"y"}']]);
    case 'bad_json':      reply([['text' => 'I think you should wear something blue.']]);
    case 'empty':         echo json_encode(['candidates' => []]); exit;
    case 'blocked':       echo json_encode(['promptFeedback' => ['blockReason' => 'SAFETY']]); exit;
    case 'html_body':     header('Content-Type: text/html'); echo '<html>Bad gateway</html>'; exit;
    case 'no_name':       reply([['text' => json_encode(['item_ids' => $good, 'explanation' => 'ok'])]]);
    case 'evil_text':     reply([['text' => $suggest($good, "<script>alert(1)</script>Smart\nLook " . str_repeat('N', 300), "<b>Nice</b>\r\n\r\n" . str_repeat('very long ', 100))]]);
    case 'schema_400':
        if (isset($request['generationConfig']['responseSchema'])) {
            http_response_code(400);
            echo json_encode(['error' => ['code' => 400, 'message' => 'Unknown field responseSchema']]);
            exit;
        }
        reply([['text' => $suggest($good)]]);
    case 'always_400':    http_response_code(400); echo json_encode(['error' => ['message' => 'bad request']]); exit;
    case '401':           http_response_code(401); echo json_encode(['error' => ['message' => 'API key not valid']]); exit;
    case '404':           http_response_code(404); echo json_encode(['error' => ['message' => 'model not found']]); exit;
    case '429':           http_response_code(429); echo json_encode(['error' => ['message' => 'quota']]); exit;
    case '500':           http_response_code(500); echo json_encode(['error' => ['message' => 'internal']]); exit;
    case 'slow':          sleep(7); reply([['text' => $suggest($good)]]);
}
http_response_code(500);
echo json_encode(['error' => ['message' => "unknown fake mode $mode"]]);
