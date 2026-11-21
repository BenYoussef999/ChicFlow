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
        'pass'    => '',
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

    // Email verification at registration: the user must type the 6-digit code that is emailed to them.
    // false = accounts work right away (handy for quick tests).
    'require_email_verification' => true,
    'otp' => [
        'ttl_minutes'      => 10,   // the code stops working after this
        'max_attempts'     => 5,    // wrong guesses allowed per code
        'cooldown_seconds' => 60,   // minimum time between two emails to the same user
        'max_per_hour'     => 5,    // emails per user per hour
    ],

    // Limits against password guessing, spam and a drained AI quota. A blocked request gets HTTP 429 with
    // "retry_after" (seconds). Events are stored in the rate_events table.
    'limits' => [
        'enabled'                 => true,
        'login_fail_pair'         => 5,    // failed logins per 15 min for the same email FROM THE SAME IP
        'login_fail_ip'           => 30,   // failed logins per 15 min from one IP (any email)
        'login_fail_email'        => 25,   // failed logins per 15 min for one email (any IP: slows a distributed guesser)
        'register_per_ip_hour'    => 30,   // registrations per hour from one IP (a whole class may share one IP)
        'verify_per_ip'           => 40,   // code attempts per 15 min from one IP
        'resend_per_ip_hour'      => 15,   // "resend code" requests per hour from one IP
        'forgot_per_ip_hour'      => 10,   // "forgot password" requests per hour from one IP
        'reset_per_ip'            => 40,   // reset-code attempts per 15 min from one IP
        'photo_per_user_hour'     => 60,   // photo uploads per user per hour
        'ai_per_user_hour'        => 10,   // AI suggestions per user per hour
        'ai_per_user_day'         => 40,   // AI suggestions per user per day
        'trust_proxy'             => false, // true ONLY behind your own reverse proxy: then X-Forwarded-For gives the visitor's IP
    ],

    // How the emails are sent.
    //  'log'  = DEVELOPMENT ONLY: nothing is sent, the email is written to backend/logs/mail.log (needs debug = true).
    //  'smtp' = really sent. Example with Gmail (a normal Google account password does NOT work):
    //           1) turn on 2-Step Verification in your Google account,
    //           2) create an "App password" (Google account -> Security -> App passwords),
    //           3) put your address in username and the 16-letter app password in password.
    //           Gmail: host smtp.gmail.com, port 465, encryption 'ssl'   (or port 587 with 'starttls').
    'mail' => [
        'mode'       => 'log',
        'host'       => 'smtp.gmail.com',
        'port'       => 465,
        'encryption' => 'ssl',            // 'ssl' | 'starttls'
        'username'   => '',               // e.g. yourname@gmail.com
        'password'   => '',               // the app password, never your normal password
        'from_email' => '',               // empty = same as username
        'from_name'  => 'ChicFlow Tunisia',
    ],

    // true  = error details are included in JSON responses (development only!)
    // false = generic message only (use this on the deployed server)
    'debug' => true,
];
