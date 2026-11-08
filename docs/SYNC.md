# Offline storage and synchronisation (design)

Status: **clothes, outfits and the weekly plan** are synchronised. Purchases/budget follow in the next
increment, using the same engine.

## Goal
The app must work without a connection, and the data on the phone (SQLite) must end up identical
to the data on the server (MySQL). Nothing the user did offline may be lost.

## Where the data lives
| Layer | Role |
|---|---|
| SQLite (`clothing_items`, `outfits`, `week_plan`, `budgets`, `purchases` on the phone) | what the screens read and write. Always available. |
| MySQL (server, through the PHP API) | the shared truth, reachable from every device |
| `WardrobeRepository` | the only door for the screens. Saves locally first, then asks for a sync. |
| `SyncManager` | runs the sync on a background thread; triggers; status for the UI |
| `SyncEngine` | the algorithm (plain Java, tested) |

## Each local row knows what is left to do
`sync_status`: `synced` · `pending_create` · `pending_update` · `pending_delete`
plus `remote_id` (the server's id, empty until the server knows the row), `client_uuid`
(generated on the phone) and `version` (+1 at every local change).

* A deleted item is only **hidden** (`pending_delete`) until the server has been told.
* `client_uuid` makes "create" safe to repeat: if the answer is lost and the app resends,
  the server recognises the uuid and returns the existing item instead of creating a duplicate.
* `version` protects edits made *while* a sync is running: the row only becomes `synced`
  if its version is still the one that was sent; otherwise it stays pending and is sent again.

## One synchronisation
1. **Push**: creates, then updates, then deletes (only rows that are pending).
2. **Pull**: download the server's list and make the phone match it:
   * new on the server -> inserted
   * changed on the server and not pending locally -> overwritten
   * gone from the server -> removed locally
   * pending local changes are **never** overwritten
   * rows deleted on the phone before their server id was known are looked up by `client_uuid` and deleted on the server

## Outfits and the weekly plan: the id problem
An outfit is made of clothes, and a plan day points to an outfit. The phone and the server number these
records differently, so every reference has to be translated, and in the right order:

1. **Clothes** are synchronised first (push, then pull).
2. **Outfits** next. A new outfit is sent with the SERVER ids of its clothes, so it **waits** until all its
   clothes exist on the server. When an outfit comes from the server, its item ids are translated back
   to this phone's own ids.
3. **The weekly plan** last (a day points to an outfit; it waits until that outfit is on the server).

* Deleting the last clothing item of an outfit hides the outfit (and its plan day) at once; at the next sync it is deleted.
* In an existing outfit only the "favorite" flag can change; it is synchronised like any other edit.
* A plan day is either `synced`, `pending_set` (the user picked an outfit) or `pending_remove` (the user cleared the day).
* Setting a day again replaces its outfit (one outfit per day, like the UNIQUE key on the server).

## Budgets and purchases (increment 3)
These need **no id translation**: a budget is identified by its month (`2026-10`), and a purchase is only
linked to the user, so the sync order is simply clothes, outfits, plan, **budgets, purchases**.

* **Budget** (`budgets` table, one row per user and month): `synced` or `pending_set`, plus `version`.
  Setting a month again replaces the amount (and raises `version`). Push = `budget/set.php`; pull = the new
  `budget/list.php`. A pending amount is never overwritten by the server's; the last one to sync wins.
* **Purchase** (`purchases` table): `synced`, `pending_create` or `pending_delete`. A purchase is never edited,
  so there is no `pending_update`. Create is safe to repeat thanks to `client_uuid`. A deleted purchase is hidden
  at once (it leaves the list *and* the total) until the server has been told.
* **The totals are never stored.** Spent, remaining and percentage are calculated from the purchases, on the
  phone (so they also work offline) and on the server (`budget/get.php`). Both round to cents and use
  `BudgetMath.percent()` / PHP `round()` with half-up rounding, so they always show the same number
  (a test found that plain decimals gave 14% on the phone and 15% on the server for 58 of 400; the phone now
  calculates with whole cents).

## Local Style catalog (increment 4)
The brand catalog is shared by every user and changed only by administrators, so it is the simplest phase:
**pull only**. The phone's `brands` table is a copy of `brands/list.php`: new brands are added, edited ones are
replaced (same server id), and brands the server no longer has are removed. There is no `sync_status` because
nothing waits to be pushed. An administrator's add or remove goes **directly to the server** (it needs a
connection) and the local copy is updated when the server accepts it. The catalog starts empty on purpose.

## When it runs
After every local change · when the main screen opens (login) · when the network comes back ·
when the user taps the status line on Home. Simultaneous requests are merged into one run.

## Failure handling
| Situation | Behaviour |
|---|---|
| No connection / timeout / server error | the sync stops, everything stays pending, status "Offline - N changes waiting" |
| Answer lost after the server saved an item | retry is idempotent (`client_uuid`): no duplicate |
| Server refuses one change (validation 422) | that change stays pending and is counted; the others still go through |
| Login token expired (401) | sync stops, the app returns to the login screen |
| Item deleted on another device | local row removed (server wins); updating a deleted item -> 404 -> removed |
| Same item edited on two devices | last one to sync wins; both phones end identical |

## Limits (on purpose, to stay simple)
* No automatic merge of two edits of the same item: last write wins.
* The pull downloads the whole list (small data), so no "changes since" and no tombstones are needed.
* Photos are not synchronised yet (bonus feature).

## How it is tested
`tests/sync/` : 155 checks run the exact SQL in SQLite; 198 checks run the real engine against the real
PHP API and MySQL (offline, lost responses, edits during a sync, refused changes, two devices with different
local ids, clothes deleted from outfits, plan conflicts, expired login, privacy between users, budget totals
equal to the server's summary, a purchase deleted before its server id was known).
Deliberately breaking the engine makes these tests fail (checked with 14 deliberate breaks for increments 1-2
and 14 more for the budget and purchases code: 13 are caught, the 14th changes nothing visible because the pull repeats that cleanup).
