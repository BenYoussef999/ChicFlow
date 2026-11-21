# Sync tests

These tests check the part of the app that is hardest to get right: working offline and
synchronising SQLite (phone) with MySQL (server).

| Step | What it checks |
|---|---|
| SQL (`test_sql.py`) | the exact SQL strings of `ItemSql`, `OutfitSql`, `PlanSql`, `BudgetSql`, `PurchaseSql` and `BrandSql`, executed in SQLite: schema, unique keys, local edits, the "edited while syncing" rules, which outfits and plan days are visible, search / filter / sort, SQL-injection text |
| Sync engine (`E2E.java`) | the real `SyncEngine` (clothes, outfits, weekly plan, budgets, purchases, Local Style catalog) + `RestRemoteApi` + JSON mapping talking to the **real PHP API and MySQL**: first sync, edit, delete, a second device (local/server id translation), offline, lost responses (no duplicates), edits during a sync, refused changes, clothes deleted from outfits, conflicts, expired login, privacy between users |

(The phone's database is replaced by a small in-memory copy that follows the same rules as the SQL.)

## Run
1. Backend running (`php -S 127.0.0.1:8000` in the `backend` folder + MySQL), database freshly imported from `backend/database/schema.sql`.
2. In **Git Bash**, from the project folder:
   ```
   bash tests/sync/run_sync_tests.sh http://127.0.0.1:8000/api/
   ```
   Needs a JDK (8 or newer) and Python 3 on the PATH, and internet once (it downloads the small
   `org.json` library from GitHub). Use a **throw-away database**: the test creates users and items.
   If the `mysql` command is not on the PATH, one optional check is skipped (it says `SKIP`).

Expected end of the output:
```
ALL 155 SQL CHECKS PASSED
ALL 203 SYNC CHECKS PASSED
ALL 29 AI CLIENT CHECKS PASSED
ALL 12 OTP CLIENT CHECKS PASSED
ALL 9 PURCHASE-TO-ITEM CHECKS PASSED
```

## MySQL password for the legacy-row check
One check inserts an old-style row with the `mysql` command. If your root user has a password, set it first
(Git Bash): `export MYSQL_PWD=yourpassword` (and `export MYSQL_USER=...` if the user is not root).
Without it the check is skipped (the catalog and legacy-row checks are skipped) and everything else still runs.
