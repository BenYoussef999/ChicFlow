<?php
/**
 * COPY this file to config.php and fill in your real values.
 * config.php is listed in .gitignore: NEVER commit it to GitHub.
 */
return [
    'db' => [
        'host'    => 'localhost',
        'name'    => 'chicflow',
        'user'    => 'root',
        'pass'    => 'root',
        'charset' => 'utf8mb4',
    ],

    // How long a login token stays valid (days)
    'token_ttl_days' => 30,

    // The AI outfit assistant (Google Gemini). The key stays HERE, on the server: never in the app, never on GitHub.
    // Get a free key in Google AI Studio. "model" is the model name used for the calls; model names are
    // retired from time to time (gemini-2.0-flash is gone), so if the AI stops working run
    //     php backend/tests/ai_live_test.php
    // which lists the models your key can use.
    'ai' => [
        'provider' => 'gemini',
        'api_key'  => '',
        'model'    => 'gemini-3.1-flash-lite',
    ],

    // true  = error details are included in JSON responses (development only!)
    // false = generic message only (use this on the deployed server)
    'debug' => true,
];
