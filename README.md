# ChicFlow Tunisia: Le dressing intelligent

Android (Java/XML) + PHP REST API + MySQL (+ SQLite locally, AI via PHP).

```
ChicFlowTunisia/
├── backend/     PHP API + MySQL schema   (goes on the web server)
└── android/     Android Studio project   (open THIS folder in Android Studio)
```

## Stage 1: what is included

| Part | Files |
|---|---|
| MySQL schema (9 tables) | `backend/database/schema.sql` |
| PHP foundation | `backend/core/` (`bootstrap`, `db`, `response`, `auth`) |
| Health-check endpoint | `backend/api/ping.php` |
| Android project, theme, networking | `android/` (`ApiConfig`, `ApiClient`, `SessionManager`, Splash + connection-test screen) |

## Run it locally (PHP + MySQL installed on your PC, Android emulator)

### A. Backend
1. MySQL running. Create the database (utf8mb4) and import the schema:
   `CREATE DATABASE chicflow CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;`
   then `mysql -u root -p chicflow < backend/database/schema.sql` (9 tables).
2. In `backend/config/`, copy `config.sample.php` to **`config.php`** and set host `127.0.0.1`,
   your MySQL user and password (keep `debug` true for now). `config.php` is never committed.
3. Start the API (leave the window open): `cd backend` then `php -S 127.0.0.1:8000`
4. Open http://127.0.0.1:8000/api/ping.php. Expected:
   `{"success":true,"data":{... "table_count":9,"migrated":true,"schema_ok":true}}`

### B. Android app
1. Android Studio -> **Open** -> select the `android` folder. Wait for Gradle sync.
2. Run on an emulator (Device Manager -> create a Pixel device).
3. `ApiConfig.BASE_URL` is `http://10.0.2.2:8000/api/`
   (`10.0.2.2` is how the emulator reaches your PC's `127.0.0.1`).
4. Tap **Test connection**. You should see "Schema OK".

### Real phone on the same Wi-Fi (optional, local test)
- Start the server on all interfaces: `php -S 0.0.0.0:8000` (allow it through the Windows firewall).
- Find your PC's IP (`ipconfig`, e.g. `192.168.1.20`), set `BASE_URL = "http://192.168.1.20:8000/api/"`
  and add that IP in `res/xml/network_security_config.xml`.
- Remove the IP again for the final (https) build.

## Git
```
git init
git add .
git commit -m "Stage 1: backend foundation and Android skeleton"
```
`config.php` is in `.gitignore`: your passwords and API keys never go to GitHub.


## Status

| Part | Content | Backend connected? |
|---|---|---|
| Stage 1 | MySQL schema, PHP core, `ping.php`, Android skeleton | yes |
| Stage 2 | Register / login / logout / profile (token auth, roles) | yes |
| Frontend 1 | Navigation, Home, Wardrobe (search, filter, sort, add/edit/delete) | no (in memory) |
| Frontend 2 | Smart Outfit (rule-based), saved outfits, 60 s challenge, Budget + ProgressBar | no (in memory) |
| Frontend 3 | My Week planner, Profile (connected), Local Style, dashboard | Profile only |
| Backend 3 | Full REST API: wardrobe, outfits, budget, purchases, weekly plan, brands, sync snapshot | API ready, tested (148 checks) |
| Increment 1 | **SQLite + sync for the wardrobe** (offline use, background sync, status line on Home) | yes, tested (47 + 60 checks) |
| Increment 2 | **SQLite + sync for outfits and the weekly plan** (id translation, offline, conflicts) | yes, tested |
| Increment 3 | **SQLite + sync for the monthly budgets and the purchases** (no demo data any more) | yes, tested |
| Increment 4 | **Local Style catalog on the API** (SQLite copy refreshed by the sync; administrators add and remove brands on the server) | yes, tested (170 API, 155 SQL, 198 sync checks) |
| Increment 5 | **AI outfit assistant**: Gemini called from PHP (`ai/suggest.php`), answer checked by the server and by the app, rule-based fallback, honest labels | backend + app logic tested (100 + 23 checks); the live Gemini call is checked on your PC with `ai_live_test.php` |
| Increment 6 | **Email verification (OTP) at registration**: 6-digit code emailed through SMTP, code screen with a resend countdown, login gate for unverified accounts | backend 95 checks (fake mail server) + app logic 12 checks; the real email (Gmail) is checked on your PC |
| Increment 7 | **Rate limits**: login throttling (per email + IP, so nobody can lock you out), per-IP limits on registration / code / resend, per-user limit on AI calls | yes (29 checks + 7 in the AI test) |
| Increment 8 | **Buying adds to the wardrobe** (checkbox in the purchase dialog) and the Smart Outfit screen **says why** the AI was not used | yes (9 + 5 app-side checks, 5 end-to-end) |
| Next | deployment (HTTPS host, hosted MySQL, production config, APK) | |

"In memory" screens read their data through the `repository/` classes. Those classes are the
only files that change when SQLite + the PHP API are plugged in.

## Demo data
- The wardrobe is stored in SQLite and synchronised. A new account starts empty: use **Add sample items**
  on the empty Wardrobe screen to get 7 examples (they are normal items, they sync and can be deleted).
- Outfits, the weekly plan, the monthly budgets and the purchases are stored in SQLite and synchronised too.
  A new account has no budget and no purchases (the old 300 / 180 TND demo data is gone).
  The total spent and the percentage are calculated from the purchases, on the phone and on the server.
- The Local Style catalog is a copy of the server's brand list kept in SQLite (so it shows offline) and refreshed by
  the sync. It starts EMPTY on purpose: only an administrator adds REAL brands, directly on the server (needs a
  connection). Normal users can read it and open the websites.
- The Local Style catalog is empty on purpose: brands, prices and links must be real.
  Make yourself an administrator to add some:
  `UPDATE users SET role='admin' WHERE email='you@example.com';` then log out and in again.

## Troubleshooting (Windows)
- **"SSL certificate ... unable to get local issuer certificate"** (the AI call or Gmail fails): PHP on Windows has no
  list of trusted certificate authorities. Download https://curl.se/ca/cacert.pem, save it (for example as
  `C:\php\extras\ssl\cacert.pem`), run `php --ini` to find your `php.ini`, and set
  `curl.cainfo = "C:\php\extras\ssl\cacert.pem"` and `openssl.cafile = "C:\php\extras\ssl\cacert.pem"`.
  Open a NEW terminal and restart `php -S`. Do not switch certificate checking off.
- **Gmail sending needs** `extension=openssl` enabled in `php.ini` (remove the `;`).
- **A test says "Could not start the test server"**: it also prints the server's own error and the command it tried.
  Usual causes: PHP not on the PATH of that terminal, or something already using the port.
- **`bash` in PowerShell opens WSL**: run the sync tests from **Git Bash** instead.
- **The sync test cannot get org.json**: it needs internet (GitHub, or Maven Central as a fallback). Delete the folder
  `%TEMP%\chicflow_sync_tests` and run it again.

## Limits (login throttling and more)
All in `config.php` under `'limits'` (defaults are fine). A blocked request gets HTTP 429 with `retry_after` seconds.
- **Login:** 5 failed attempts per 15 minutes for the same email *from the same IP*, 30 per IP, 25 per email from
  anywhere. Because the main counter includes the IP, a stranger cannot lock you out of your own account.
  A right login clears the typos of that IP. Unknown emails are throttled the same way.
- **Registration** 30 per hour per IP, **code guesses** 40 per 15 min per IP, **resend code** 15 per hour per IP.
- **AI:** 10 suggestions per user per hour and 40 per day (every call that reaches Gemini counts).
- The table `rate_events` stores hashed names only (no email or IP in clear text). `'enabled' => false` switches
  everything off. `X-Forwarded-For` is ignored unless `'trust_proxy' => true` (only behind your own proxy).
- Tests: `php backend/tests/ratelimit_test.php` -> `ALL 29 RATE LIMIT CHECKS PASSED`. The tests clear
  `rate_events` first, so **never run them against a live server**.

## Email verification (OTP)
At registration the server emails a 6-digit code; the account works only after the code is typed in the app.
1. **Existing database:** run `backend/database/migrations/003_email_otp.sql` once (adds `users.email_verified_at` and the
   `email_otps` table; accounts that already exist are marked verified, so nobody is locked out). A new database
   from `schema.sql` already has them. `ping.php` shows `"schema_ok":true` only when it is done.
2. **Sending the email.** In `backend/config/config.php` set the `mail` section. Quick way with Gmail:
   turn on 2-Step Verification in your Google account, create an **App password** (Google account -> Security),
   then `'mode' => 'smtp', 'host' => 'smtp.gmail.com', 'port' => 465, 'encryption' => 'ssl',
   'username' => 'you@gmail.com', 'password' => 'the 16-letter app password'`.
   (Your normal Google password does NOT work.) PHP needs the `openssl` extension enabled in `php.ini`
   (`extension=openssl`, remove the `;`).
3. **Without SMTP (development only):** keep `'mode' => 'log'`. Nothing is sent: the email, with the code, is written
   to `backend/logs/mail.log` (git-ignored) and only when `debug` is true. A deployed server must use SMTP.
4. `'require_email_verification' => false` switches the feature off (accounts work at once).
5. Safety rules: the code is stored only as a hash, expires after 10 minutes, allows 5 wrong guesses, a new
   email can be requested every 60 seconds and at most 5 times per hour, and the code is never in an API answer.
6. Automatic test (never sends a real email; starts a fake mail server): `php backend/tests/otp_test.php`
   -> `ALL 95 OTP CHECKS PASSED` (takes about a minute). The other tests still work when verification is on:
   they confirm their own test users in the database.

## Forgot password
Reuses the email-code system. On the login screen, **Forgot password?** asks for the email, the server emails a
6-digit code, and the user types the code with a new password.
1. **Existing database:** run `backend/database/migrations/005_otp_purpose.sql` once (adds `email_otps.purpose`, so a
   registration code can never reset a password and the other way round). `ping.php` shows `"schema_ok":true` only when
   it is done.
2. Endpoints: `auth/forgot_password.php` (always answers the same, so nobody can find out which emails exist) and
   `auth/reset_password.php`. Same code rules as registration (10 minutes, 5 wrong guesses, 60 s between emails).
   Limits: 10 requests per hour per IP, 40 code attempts per 15 min per IP (`forgot_per_ip_hour`, `reset_per_ip`).
3. A successful reset ends every login of that account (all tokens are deleted), marks the email as verified, and
   lifts a login pause caused by failed attempts. The user then logs in with the new password.
4. Accounts whose email was never verified get no reset code (they finish their verification first), unless
   `require_email_verification` is false.
5. Automatic test (fake mail server, never sends a real email): `php backend/tests/password_reset_test.php`
   (takes about 15 seconds).

## Photos of the clothes (camera or gallery)
In the add/edit item screen: **Take photo**, **Gallery**, **Remove photo**. Nothing is saved until **Save**.
- **Phone:** the picture is made small and upright (1024 px, JPEG) and kept in the app's private folder, in the
  table `item_photos` (SQLite version 5: created automatically on update, nothing to do). The wardrobe cards show it
  instead of the colour and icon. No camera or storage permission is needed (the system camera and the system photo picker do the work).
- **Sync:** photos go last in the sync (`PhotoSync`), after the clothes. A picture chosen offline waits and is sent
  once the item exists on the server; a photo added on another phone is downloaded; a photo removed on one phone
  disappears on the others; if both change, the last change wins. A picture the server refuses is dropped (it is not retried for ever).
- **Server:** `clothes/photo.php` (GET download, POST upload) and `clothes/photo_delete.php`. Needs the PHP extension
  **gd** (php.ini: `extension=gd`). Uploads are decoded and written again as clean JPEGs (max 1024 px, 5 MB in, metadata
  removed), 60 per user per hour (`photo_per_user_hour`). **No database change.**
- **Private:** files are in `backend/uploads/photos/<user id>/` under random names, `uploads/.htaccess` blocks direct
  access, and the API never shows a path (`photo_url` is an opaque value, null = no photo). Only the owner can download a photo.
- Tests: `php backend/tests/photo_test.php` (server) and `bash tests/sync/run_sync_tests.sh http://127.0.0.1:8000/api/`
  (the sync rules: `PhotoSyncTest`, no network needed for them).

## Outfit reminders (notifications)
**Profile > Outfit reminders:** a switch and a time (default 20:00). Every day at that time the phone shows
"Tomorrow (Tuesday): your outfit" with the outfit planned for the next day of the weekly plan (nothing planned = no notification).
- Local notifications: no Firebase, no account, they work offline (the plan is in SQLite).
- Android 13+ asks for the notification permission when the switch is turned on. If the user refuses (or blocks
  notifications in the phone settings) the switch stays off.
- The alarm is "inexact" (a few minutes late at most) so it needs no special permission. It is re-armed after a restart,
  a time or time-zone change, an app update, and at every app start. Logging out cancels it. The settings are per user.
- Test of the date maths (no Android needed): `ReminderTimeTest`, run with `tests/sync/run_sync_tests.sh`.
- To try it quickly on the emulator: plan an outfit for tomorrow's weekday, switch reminders on, set the time two minutes ahead.

## AI outfit assistant (Gemini)
1. Create a free key in **Google AI Studio**. Put it ONLY in `backend/config/config.php`:
   `'ai' => ['provider' => 'gemini', 'api_key' => 'YOUR_KEY', 'model' => 'gemini-3.1-flash-lite']`
   The key never goes in the app, in this chat, or on GitHub (`config.php` is git-ignored).
2. **Model names are retired from time to time** (`gemini-2.0-flash`, the old sample value, no longer works).
   Run `php backend/tests/ai_live_test.php`: it lists the models your key can use, checks the one in
   `config.php`, and makes ONE real call. Put a name from its list in `config.php` if needed.
3. In the app, Smart Outfit asks the AI (through the server) and labels the result **AI suggestion**.
   Offline, or if the AI fails, the app builds an outfit with its own rules and labels it
   **Rule-based suggestion**, with a note saying why. Only clothes already synced can be sent to the AI.
4. The server never trusts the answer: every item id must be one of the user's clothes, 2 to 6 items,
   at most one pair of trousers and one pair of shoes, text cleaned. Otherwise the app uses its rules.
5. Automatic test (never calls Google, never uses your key; starts a fake Gemini):
   `php backend/tests/ai_test.php` -> `ALL 107 AI CHECKS PASSED`.

## Backend: install / update
1. **Existing database** created before stage 3: run `backend/database/migrations/002_add_client_uuid.sql` once,
   then `003_email_otp.sql` (email verification), `004_rate_limits.sql` (limits) and `005_otp_purpose.sql`
   (forgot password). A new database from `schema.sql` has everything.
   **New database:** just import `backend/database/schema.sql` (it already includes the change).
2. Restart `php -S 127.0.0.1:8000` from the `backend` folder. Your `config/config.php` stays as it is.
3. Open http://127.0.0.1:8000/api/ping.php -> must show `"migrated":true,"schema_ok":true`.
4. Run the automatic test (needs PHP with the `curl` extension):
   `php backend/tests/api_test.php http://127.0.0.1:8000/api` -> `ALL 170 CHECKS PASSED`.
Full endpoint list: `backend/API.md`.

## Offline and sync
Design: `docs/SYNC.md`. Tests: `tests/sync/README.md`
(`bash tests/sync/run_sync_tests.sh http://127.0.0.1:8000/api/` in Git Bash, against a throw-away database).
