<?php
/**
 * GET /api/budget/list.php
 * Every monthly budget of the logged-in user: { budgets: [ { month, amount } ] }, oldest month first.
 * The app uses it to bring its local copy of the budgets up to date (see docs/SYNC.md).
 */
require __DIR__ . '/../../core/bootstrap.php';
require_method('GET');
$user = authenticate();

$stmt = db()->prepare('SELECT month, amount FROM budgets WHERE user_id = ? ORDER BY month');
$stmt->execute([(int)$user['id']]);

json_success([
    'budgets' => array_map(
        fn($r) => ['month' => $r['month'], 'amount' => (float)$r['amount']],
        $stmt->fetchAll()
    ),
]);
