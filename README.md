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
| Next | AI endpoint, login throttling, deployment | |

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

## Backend: install / update
1. **Existing database** created before stage 3: run `backend/database/migrations/002_add_client_uuid.sql` once.
   **New database:** just import `backend/database/schema.sql` (it already includes the change).
2. Restart `php -S 127.0.0.1:8000` from the `backend` folder. Your `config/config.php` stays as it is.
3. Open http://127.0.0.1:8000/api/ping.php -> must show `"migrated":true,"schema_ok":true`.
4. Run the automatic test (needs PHP with the `curl` extension):
   `php backend/tests/api_test.php http://127.0.0.1:8000/api` -> `ALL 170 CHECKS PASSED`.
Full endpoint list: `backend/API.md`.

## Offline and sync
Design: `docs/SYNC.md`. Tests: `tests/sync/README.md`
(`bash tests/sync/run_sync_tests.sh http://127.0.0.1:8000/api/` in Git Bash, against a throw-away database).
