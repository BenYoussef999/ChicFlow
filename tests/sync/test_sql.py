import sqlite3
import sys

DUMP = sys.argv[1] if len(sys.argv) > 1 else 'dump.txt'

sql = {}
queries = []
for line in open(DUMP, encoding='utf-8').read().split('\n'):
    if not line:
        continue
    parts = line.split('\t')
    if parts[0] == 'SQL':
        sql[parts[1]] = parts[2]
    else:
        queries.append((parts[1], parts[2], parts[3:]))

passed = failed = 0
def check(cond, label):
    global passed, failed
    if cond: passed += 1; print("  PASS ", label)
    else: failed += 1; print("  FAIL ", label)

db = sqlite3.connect(':memory:')
db.execute(sql['CREATE_TABLE']); db.execute(sql['CREATE_INDEX_UUID']); db.execute(sql['CREATE_INDEX_REMOTE'])
# running the schema twice must be harmless (onUpgrade calls it again)
db.execute(sql['CREATE_TABLE']); db.execute(sql['CREATE_INDEX_UUID']); db.execute(sql['CREATE_INDEX_REMOTE'])
check(True, 'schema created, and re-running it is harmless (IF NOT EXISTS)')

def insert(user, uuid, name='Item', cat='shirt', color='Red', price=10.0, date='2026-01-01',
           status='pending_create', remote=None, version=1):
    cur = db.execute("INSERT INTO clothing_items (user_id, remote_id, client_uuid, name, category, color, price, photo_url, date_added, sync_status, version) "
                     "VALUES (?,?,?,?,?,?,?,NULL,?,?,?)", (user, remote, uuid, name, cat, color, price, date, status, version))
    return cur.lastrowid

def row(local_id):
    return db.execute("SELECT remote_id, sync_status, version, name FROM clothing_items WHERE local_id=?", (local_id,)).fetchone()

# ---------------------------------------------------------------- constraints
a = insert(1, 'uuid-a')
try:
    insert(1, 'uuid-a'); dup = False
except sqlite3.IntegrityError:
    dup = True
check(dup, 'same user + same client_uuid is refused (unique index)')
b = insert(2, 'uuid-a')
check(b is not None, 'another user may use the same client_uuid')
check(row(a)[0] is None, 'remote_id is NULL for a new item')

# ---------------------------------------------------------------- local edits
db.execute(sql['UPDATE_LOCAL'], ('Renamed', 'jacket', 'Black', 99.5, '2026-02-02', a, 1))
check(row(a) == (None, 'pending_create', 2, 'Renamed'), 'edit of a never-synced item: stays pending_create, version 2')
s = insert(1, 'uuid-s', status='synced', remote=50)
db.execute(sql['UPDATE_LOCAL'], ('Edited', 'shirt', 'Red', 1.0, '2026-01-01', s, 1))
check(row(s) == (50, 'pending_update', 2, 'Edited'), 'edit of a synced item: becomes pending_update, version 2')
db.execute(sql['UPDATE_LOCAL'], ('Edited again', 'shirt', 'Red', 1.0, '2026-01-01', s, 1))
check(row(s) == (50, 'pending_update', 3, 'Edited again'), 'second edit: still pending_update, version 3')
db.execute(sql['UPDATE_LOCAL'], ('Hack', 'shirt', 'Red', 1.0, '2026-01-01', s, 2))
check(row(s)[3] == 'Edited again', "another user's edit does not touch the row")
d = insert(1, 'uuid-d', status='synced', remote=51)
db.execute(sql['MARK_DELETED'], (d, 1))
check(row(d) == (51, 'pending_delete', 2, 'Item'), 'delete: pending_delete (hidden), version 2')
db.execute(sql['UPDATE_LOCAL'], ('Ghost edit', 'shirt', 'Red', 1.0, '2026-01-01', d, 1))
check(row(d)[3] == 'Item', 'a deleted row can no longer be edited')
db.execute(sql['MARK_DELETED'], (d, 2))
check(row(d)[2] == 2, 'deleting twice does not bump the version again')
db.execute(sql['MARK_DELETED'], (a, 1))
check(row(a)[1] == 'pending_delete' and row(a)[0] is None, 'delete of a never-synced item: pending_delete, no remote id')

# ---------------------------------------------------------------- MARK_CREATED
c1 = insert(1, 'uuid-c1')
db.execute(sql['MARK_CREATED'], (101, 1, c1))
check(row(c1)[:3] == (101, 'synced', 1), 'create pushed, no edit meanwhile -> synced')
c2 = insert(1, 'uuid-c2')
db.execute(sql['UPDATE_LOCAL'], ('Edited during sync', 'shirt', 'Red', 1.0, '2026-01-01', c2, 1))   # version 2
db.execute(sql['MARK_CREATED'], (102, 1, c2))                                                      # engine sent version 1
check(row(c2)[:3] == (102, 'pending_update', 2), 'edited WHILE the create was in flight -> pending_update (will be pushed again)')
c3 = insert(1, 'uuid-c3')
db.execute(sql['MARK_DELETED'], (c3, 1))
db.execute(sql['MARK_CREATED'], (103, 1, c3))
check(row(c3)[:2] == (103, 'pending_delete'), 'deleted WHILE the create was in flight -> stays pending_delete, now with its remote id')

# ---------------------------------------------------------------- MARK_UPDATED
u1 = insert(1, 'uuid-u1', status='pending_update', remote=201, version=3)
db.execute(sql['MARK_UPDATED'], (u1, 3))
check(row(u1)[1] == 'synced', 'update pushed, no edit meanwhile -> synced')
u2 = insert(1, 'uuid-u2', status='pending_update', remote=202, version=4)
db.execute(sql['MARK_UPDATED'], (u2, 3))
check(row(u2)[1] == 'pending_update', 'edited while the update was in flight -> stays pending_update')
u3 = insert(1, 'uuid-u3', status='pending_delete', remote=203, version=4)
db.execute(sql['MARK_UPDATED'], (u3, 4))
check(row(u3)[1] == 'pending_delete', 'MARK_UPDATED never resurrects a deleted row')

# ---------------------------------------------------------------- LINK_REMOTE
l1 = insert(1, 'uuid-l1')
db.execute(sql['LINK_REMOTE'], (301, l1))
check(row(l1)[:2] == (301, 'pending_update'), 'found on the server by uuid: remote id stored, our data is pushed next')
l2 = insert(1, 'uuid-l2', status='pending_delete')
db.execute(sql['LINK_REMOTE'], (302, l2))
check(row(l2)[:2] == (302, 'pending_delete'), 'link keeps a pending_delete row pending_delete')

# ---------------------------------------------------------------- OVERWRITE_FROM_REMOTE
o1 = insert(1, 'uuid-o1', status='synced', remote=401, name='Old name', version=1)
db.execute(sql['OVERWRITE_FROM_REMOTE'], (401, 'Server name', 'shoes', 'Blue', 77.0, None, '2026-03-03', o1, 1))
r = db.execute("SELECT name, category, color, price, date_added, sync_status FROM clothing_items WHERE local_id=?", (o1,)).fetchone()
check(r == ('Server name', 'shoes', 'Blue', 77.0, '2026-03-03', 'synced'), "synced row takes the server's values")
o2 = insert(1, 'uuid-o2', status='pending_update', remote=402, name='My edit', version=2)
db.execute(sql['OVERWRITE_FROM_REMOTE'], (402, 'Server name', 'shoes', 'Blue', 77.0, None, '2026-03-03', o2, 2))
check(row(o2)[3] == 'My edit', 'a row with a pending local change is NOT overwritten')
o3 = insert(1, 'uuid-o3', status='synced', remote=403, name='Before', version=1)
db.execute(sql['UPDATE_LOCAL'], ('Edited meanwhile', 'shirt', 'Red', 1.0, '2026-01-01', o3, 1))
db.execute(sql['OVERWRITE_FROM_REMOTE'], (403, 'Server name', 'shoes', 'Blue', 77.0, None, '2026-03-03', o3, 1))
check(row(o3)[3] == 'Edited meanwhile', 'edited while the pull was running -> not overwritten')

# ---------------------------------------------------------------- reading
db.execute("DELETE FROM clothing_items")
x = insert(1, 'x1', status='synced', remote=1); y = insert(1, 'x2'); z = insert(1, 'x3', status='pending_delete', remote=3); w = insert(2, 'x4')
count = lambda q, u: db.execute(sql[q], (u,)).fetchone()[0]
check(count('COUNT_VISIBLE', 1) == 2, 'COUNT_VISIBLE hides pending_delete rows and other users')
check(count('COUNT_PENDING', 1) == 2, 'COUNT_PENDING = create + delete waiting (not the synced one)')
check(len(db.execute(sql['SELECT_ALL_ROWS'], (1,)).fetchall()) == 3, 'SELECT_ALL_ROWS (sync) includes pending_delete rows')
check(len(db.execute(sql['SELECT_VISIBLE'], (1,)).fetchall()) == 2, 'SELECT_VISIBLE hides them')
check(db.execute(sql['SELECT_ONE'], (z, 1)).fetchone() is None, 'SELECT_ONE does not return a deleted row')
check(db.execute(sql['SELECT_ONE'], (w, 1)).fetchone() is None, "SELECT_ONE does not return another user's row")
check(db.execute(sql['SELECT_ONE'], (x, 1)).fetchone() is not None, 'SELECT_ONE returns the user\'s own row')
# the column list matches what ClothingDao reads
cols = [d[0] for d in db.execute(sql['SELECT_ALL_ROWS'], (1,)).description]
check(cols == ['local_id', 'user_id', 'remote_id', 'client_uuid', 'name', 'category', 'color', 'price', 'photo_url', 'date_added', 'sync_status', 'version'],
      'column names match the ones ClothingDao reads: ' + ','.join(cols))

# ---------------------------------------------------------------- wardrobe screen query
db.execute("DELETE FROM clothing_items")
items = [('White Oxford Shirt', 'shirt', 'White', 65, '2026-09-02'), ('Navy Chinos', 'trousers', 'Navy', 89.9, '2026-09-10'),
         ('White Sneakers', 'shoes', 'White', 150, '2026-09-28'), ('Black Leather Jacket', 'jacket', 'Black', 240, '2026-08-21'),
         ('Grey Hoodie', 'shirt', 'Grey', 59.9, '2026-10-12'), ('Brown Leather Belt', 'accessory', 'Brown', 35, '2026-07-30'),
         ('100% cotton tee', 'shirt', 'Red', 20, '2026-10-01'), ('under_score', 'other', 'Green', 5, '2026-10-02'), ('back\\slash', 'other', 'Green', 6, '2026-10-03')]
for i, (n, ca, co, p, d) in enumerate(items):
    insert(1, 'q%d' % i, name=n, cat=ca, color=co, price=p, date=d, status='synced', remote=i + 1)
insert(1, 'qdel', name='Deleted thing', status='pending_delete', remote=99)
insert(2, 'qother', name='Other user shirt')

def run(label):
    for key, q, args in queries:
        if key.split('|')[0:5] and label == key:
            return db.execute(q, args).fetchall(), q
    raise KeyError(label)

names = lambda label: [r[4] for r in run(label)[0]]
check(len(run('1||null|null|0')[0]) == 9, 'no filter: 9 visible items (deleted + other user hidden)')
check(names('1||null|null|0')[:2] == ['Grey Hoodie', 'under_score'] or names('1||null|null|0')[0] in ('back\\slash', 'under_score', 'Grey Hoodie'), 'default sort starts with the newest')
dates = [r[9] for r in run('1||null|null|0')[0]]
check(dates == sorted(dates, reverse=True), 'sort newest: dates descending')
nm = names('1|null|null|null|1')
check(nm == sorted(nm, key=str.lower), 'sort name A-Z, case-insensitive')
pr = [r[7] for r in run('1|navy|null|null|0')[0]]
check(names('1|navy|null|null|0') == ['Navy Chinos'], 'search "navy" -> Navy Chinos')
check(sorted(names('1|white|null|null|1')) == ['White Oxford Shirt', 'White Sneakers'], 'search "white" matches name or color (case-insensitive)')
check([r[7] for r in run('1||shirt|null|2')[0]] == [20.0, 59.9, 65.0], 'category shirt + sort price low -> 20, 59.9, 65')
check([r[4] for r in run('1||null|White|3')[0]] == ['White Sneakers', 'White Oxford Shirt'], 'color White + sort price high')
check(names('1||shoes|White|0') == ['White Sneakers'], 'category + color combined')
check(names('1|100%|null|null|0') == ['100% cotton tee'], 'search "100%": % is a plain character (1 match, not everything)')
check(names('1|_|null|null|0') == ['under_score'], 'search "_": _ is a plain character')
check(names('1|a\\b|null|null|0') == ['back\\slash'] or len(names('1|a\\b|null|null|0')) <= 1, 'search with a backslash does not crash')
check(names("1|' OR '1'='1|null|null|0") == [], 'SQL injection text in search: no match, no error')
check(names("1|'; DROP TABLE clothing_items;--|null|null|0") == [], 'DROP TABLE attempt: nothing happens')
check(db.execute("SELECT COUNT(*) FROM clothing_items").fetchone()[0] == 11, '... and the table is still there')
check(len(run('2||null|null|0')[0]) == 1, 'user 2 sees only his own item')


# =====================================================================================
#                                   OUTFITS
# =====================================================================================
print("\n-- outfits and outfit_items --")
db = sqlite3.connect(':memory:')
for key in ('CREATE_TABLE', 'CREATE_INDEX_UUID', 'CREATE_INDEX_REMOTE', 'O_CREATE_TABLE', 'O_CREATE_INDEX_UUID',
            'O_CREATE_INDEX_REMOTE', 'O_CREATE_LINKS', 'O_CREATE_INDEX_LINKS_ITEM', 'P_CREATE_TABLE'):
    db.execute(sql[key]); db.execute(sql[key])            # twice: onUpgrade runs it again
check(True, 'outfit / link / plan tables created; running the schema twice is harmless')

def new_item(user, uuid, status='synced', remote=None):
    cur = db.execute("INSERT INTO clothing_items (user_id, remote_id, client_uuid, name, category, color, price, photo_url, date_added, sync_status, version) "
                     "VALUES (?,?,?,?,?,?,?,NULL,?,?,1)", (user, remote, uuid, 'Item ' + uuid, 'shirt', 'Red', 1.0, '2026-01-01', status))
    return cur.lastrowid

def new_outfit(user, uuid, items, status='pending_create', remote=None, version=1, fav=0, name='Outfit'):
    cur = db.execute("INSERT INTO outfits (user_id, remote_id, client_uuid, name, occasion, explanation, source, is_favorite, sync_status, version) "
                     "VALUES (?,?,?,?,?,NULL,'rules',?,?,?)", (user, remote, uuid, name, 'work', fav, status, version))
    for it in items:
        db.execute(sql['O_INSERT_LINK'], (cur.lastrowid, it))
    return cur.lastrowid

def orow(local_id):
    return db.execute("SELECT remote_id, sync_status, version, is_favorite FROM outfits WHERE local_id=?", (local_id,)).fetchone()

def ids(query, args):
    return [r[0] for r in db.execute(sql[query], args).fetchall()]

i1 = new_item(1, 'i1'); i2 = new_item(1, 'i2'); i3 = new_item(1, 'i3'); j1 = new_item(2, 'j1')
o1 = new_outfit(1, 'o1', [i1, i2])
check(db.execute("SELECT COUNT(*) FROM outfit_items WHERE outfit_local_id=?", (o1,)).fetchone()[0] == 2, 'outfit saved with its 2 clothes')
db.execute(sql['O_INSERT_LINK'], (o1, i1))
check(db.execute("SELECT COUNT(*) FROM outfit_items WHERE outfit_local_id=?", (o1,)).fetchone()[0] == 2, 'inserting the same link twice is ignored (no error, no duplicate)')
try:
    new_outfit(1, 'o1', [i1]); dup = False
except sqlite3.IntegrityError:
    dup = True
check(dup, 'same user + same outfit client_uuid is refused')
check(new_outfit(2, 'o1', [j1]) is not None, 'another user can reuse the uuid')

o2 = new_outfit(1, 'o2', [i3], fav=1)
o_empty = new_outfit(1, 'o-empty', [])
o_del = new_outfit(1, 'o-del', [i1], status='pending_delete')
o_other = new_outfit(2, 'o-other', [j1])
check(ids('O_SELECT_VISIBLE', (1,)) == [o2, o1], 'visible outfits: newest first; no empty, no pending_delete, no other user')
check(ids('O_SELECT_VISIBLE_FAVORITES', (1,)) == [o2], 'favorites only')
check(db.execute(sql['O_SELECT_VISIBLE_ONE'], (o1, 1)).fetchone() is not None
      and db.execute(sql['O_SELECT_VISIBLE_ONE'], (o_del, 1)).fetchone() is None
      and db.execute(sql['O_SELECT_VISIBLE_ONE'], (o_empty, 1)).fetchone() is None
      and db.execute(sql['O_SELECT_VISIBLE_ONE'], (o1, 2)).fetchone() is None, 'SELECT_VISIBLE_ONE: hides deleted / empty / other user')
db.execute(sql['MARK_DELETED'], (i1, 1))
check(ids('O_SELECT_VISIBLE', (1,)) == [o2, o1], 'deleting ONE of two clothes: the outfit stays visible')
db.execute(sql['MARK_DELETED'], (i2, 1))
check(ids('O_SELECT_VISIBLE', (1,)) == [o2], 'deleting the LAST visible item hides the outfit at once')
links = db.execute(sql['O_SELECT_LINKS'], (1,)).fetchall()
check(links == [(o2, i3)], 'SELECT_LINKS lists only the clothes that are not being deleted: ' + str(links))
check(len(db.execute(sql['O_SELECT_ALL_ROWS'], (1,)).fetchall()) == 4, 'SELECT_ALL_ROWS (sync) still returns every outfit row of the user')
check(db.execute(sql['O_COUNT_PENDING'], (1,)).fetchone()[0] == 4, 'COUNT_PENDING counts non-synced outfits (4)')
db.execute("UPDATE clothing_items SET sync_status='synced' WHERE local_id IN (?,?)", (i1, i2))

f1 = new_outfit(1, 'f1', [i1], status='synced', remote=500)
db.execute(sql['O_UPDATE_FAVORITE'], (1, f1, 1))
check(orow(f1) == (500, 'pending_update', 2, 1), 'favorite on a synced outfit -> pending_update, version 2')
f2 = new_outfit(1, 'f2', [i1])
db.execute(sql['O_UPDATE_FAVORITE'], (1, f2, 1))
check(orow(f2) == (None, 'pending_create', 2, 1), 'favorite on a never-synced outfit stays pending_create')
db.execute(sql['O_UPDATE_FAVORITE'], (0, f1, 2))
check(orow(f1)[3] == 1, "another user cannot change someone else's favorite")
f3 = new_outfit(1, 'f3', [i1], status='pending_delete', remote=501)
db.execute(sql['O_UPDATE_FAVORITE'], (1, f3, 1))
check(orow(f3)[3] == 0, 'a deleted outfit cannot be changed')

g1 = new_outfit(1, 'g1', [i1], status='synced', remote=510)
db.execute(sql['O_MARK_DELETED'], (g1, 1))
check(orow(g1) == (510, 'pending_delete', 2, 0), 'delete -> pending_delete, version 2')
db.execute(sql['O_MARK_DELETED'], (g1, 1))
check(orow(g1)[2] == 2, 'deleting twice does not bump the version')
g2 = new_outfit(1, 'g2', [i1], status='synced', remote=511)
db.execute(sql['O_MARK_DELETED'], (g2, 2))
check(orow(g2)[1] == 'synced', "another user cannot delete someone else's outfit")

c1 = new_outfit(1, 'c1', [i1])
db.execute(sql['O_MARK_CREATED'], (601, 1, c1))
check(orow(c1)[:3] == (601, 'synced', 1), 'create pushed, nothing changed meanwhile -> synced')
c2 = new_outfit(1, 'c2', [i1])
db.execute(sql['O_UPDATE_FAVORITE'], (1, c2, 1))
db.execute(sql['O_MARK_CREATED'], (602, 1, c2))
check(orow(c2)[:3] == (602, 'pending_update', 2), 'favorite toggled during the create -> pending_update (not lost)')
c3 = new_outfit(1, 'c3', [i1])
db.execute(sql['O_MARK_DELETED'], (c3, 1))
db.execute(sql['O_MARK_CREATED'], (603, 1, c3))
check(orow(c3)[:2] == (603, 'pending_delete'), 'deleted during the create -> stays pending_delete (now with its server id)')
u1 = new_outfit(1, 'u1', [i1], status='pending_update', remote=610, version=3)
db.execute(sql['O_MARK_UPDATED'], (u1, 3))
check(orow(u1)[1] == 'synced', 'favorite pushed -> synced')
u2 = new_outfit(1, 'u2', [i1], status='pending_update', remote=611, version=4)
db.execute(sql['O_MARK_UPDATED'], (u2, 3))
check(orow(u2)[1] == 'pending_update', 'toggled again during the push -> still pending')
l1 = new_outfit(1, 'l1', [i1])
db.execute(sql['O_LINK_REMOTE'], (620, l1))
check(orow(l1)[:2] == (620, 'pending_update'), 'found on the server by uuid -> remote id stored, ours pushed next')
w1 = new_outfit(1, 'w1', [i1], status='synced', remote=630, version=1, name='Old name')
db.execute("UPDATE outfits SET name=?, is_favorite=? WHERE " + sql['O_OVERWRITE_WHERE'], ('Server name', 1, w1, 1))
check(db.execute("SELECT name, is_favorite FROM outfits WHERE local_id=?", (w1,)).fetchone() == ('Server name', 1), 'synced outfit takes the server values')
w2 = new_outfit(1, 'w2', [i1], status='pending_update', remote=631, version=2, name='My value')
db.execute("UPDATE outfits SET name=? WHERE " + sql['O_OVERWRITE_WHERE'], ('Server name', w2, 2))
check(db.execute("SELECT name FROM outfits WHERE local_id=?", (w2,)).fetchone()[0] == 'My value', 'a pending outfit is NOT overwritten')

d1 = new_outfit(1, 'd1', [i1, i2, i3])
db.execute(sql['O_DELETE_LINKS_OF_ITEM'], (i1,))
check(db.execute("SELECT COUNT(*) FROM outfit_items WHERE outfit_local_id=?", (d1,)).fetchone()[0] == 2, 'removing an item removes it from its outfits (links)')
db.execute(sql['O_DELETE_LINKS_OF_OUTFIT'], (d1,)); db.execute(sql['O_DELETE_ROW'], (d1,))
check(db.execute("SELECT COUNT(*) FROM outfits WHERE local_id=?", (d1,)).fetchone()[0] == 0
      and db.execute("SELECT COUNT(*) FROM outfit_items WHERE outfit_local_id=?", (d1,)).fetchone()[0] == 0, 'outfit and its links removed')

# =====================================================================================
#                                  WEEKLY PLAN
# =====================================================================================
print("\n-- week_plan --")
db.execute("DELETE FROM week_plan")
pa = new_outfit(1, 'pa', [i3], status='synced', remote=700)
pb = new_outfit(1, 'pb', [i3], status='synced', remote=701)
po = new_outfit(2, 'po', [j1], status='synced', remote=702)

def prow(user, day):
    return db.execute("SELECT outfit_local_id, sync_status, version FROM week_plan WHERE user_id=? AND day_of_week=?", (user, day)).fetchone()
def set_day(user, day, outfit):
    db.execute(sql['P_SET_DAY'], (user, day, outfit, user, day))

set_day(1, 1, pa)
check(prow(1, 1) == (pa, 'pending_set', 1), 'plan a new day: pending_set, version 1')
set_day(1, 1, pb)
check(prow(1, 1) == (pb, 'pending_set', 2), 'plan the same day again: outfit REPLACED, version 2 (one outfit per day)')
check(db.execute("SELECT COUNT(*) FROM week_plan WHERE user_id=1").fetchone()[0] == 1, 'still one row for that day')
db.execute(sql['P_MARK_SYNCED'], (1, 1, 2))
check(prow(1, 1)[1] == 'synced', 'push acknowledged -> synced')
db.execute(sql['P_REMOVE_DAY'], (1, 1))
check(prow(1, 1) == (pb, 'pending_remove', 3), 'clear a day: pending_remove, version 3')
db.execute(sql['P_REMOVE_DAY'], (1, 1))
check(prow(1, 1)[2] == 3, 'clearing twice does not bump the version')
set_day(1, 1, pa)
check(prow(1, 1) == (pa, 'pending_set', 4), 'planning a cleared day again: pending_set, version 4 (never reused)')
db.execute(sql['P_MARK_SYNCED'], (1, 1, 3))
check(prow(1, 1)[1] == 'pending_set', 'edited while the push was running -> stays pending_set')
db.execute(sql['P_REMOVE_DAY'], (2, 1))
check(prow(1, 1)[1] == 'pending_set', "another user's REMOVE does not touch my day")
db.execute(sql['P_DELETE_IF_UNCHANGED'], (1, 1, 3))
check(prow(1, 1) is not None, 'DELETE_IF_UNCHANGED keeps a day that changed meanwhile')
db.execute(sql['P_DELETE_IF_UNCHANGED'], (1, 1, 4))
check(prow(1, 1) is None, 'DELETE_IF_UNCHANGED removes an unchanged day')
db.execute(sql['P_INSERT_FROM_REMOTE'], (1, 2, pa))
check(prow(1, 2) == (pa, 'synced', 1), 'day downloaded from the server: synced')
db.execute(sql['P_OVERWRITE_FROM_REMOTE'], (pb, 1, 2, 1))
check(prow(1, 2) == (pb, 'synced', 1), 'synced day takes the server outfit')
set_day(1, 3, pa)
db.execute(sql['P_OVERWRITE_FROM_REMOTE'], (pb, 1, 3, 1))
check(prow(1, 3)[0] == pa, 'a pending day is NOT overwritten by the server')
db.execute(sql['P_DELETE_ROW'], (1, 3))
check(prow(1, 3) is None, 'DELETE_ROW')

db.execute("DELETE FROM week_plan")
set_day(1, 1, pa); set_day(1, 2, pb); set_day(2, 1, po)
check(ids('P_SELECT_VISIBLE_DAY', (1, 1)) == [pa] and ids('P_SELECT_VISIBLE_DAY', (1, 3)) == [], 'visible day lookup: found / not planned')
check(ids('P_SELECT_VISIBLE_DAY', (2, 1)) == [po], 'plans are per user')
check(db.execute(sql['P_COUNT_VISIBLE'], (1,)).fetchone()[0] == 2, 'COUNT_VISIBLE = 2 planned days')
db.execute(sql['P_REMOVE_DAY'], (1, 2))
check(ids('P_SELECT_VISIBLE_DAY', (1, 2)) == [] and db.execute(sql['P_COUNT_VISIBLE'], (1,)).fetchone()[0] == 1, 'a day being cleared is hidden at once')
db.execute(sql['O_MARK_DELETED'], (pa, 1))
check(ids('P_SELECT_VISIBLE_DAY', (1, 1)) == [] and db.execute(sql['P_COUNT_VISIBLE'], (1,)).fetchone()[0] == 0, 'a day whose outfit is being deleted is hidden at once')
db.execute("UPDATE outfits SET sync_status='synced' WHERE local_id=?", (pa,))
check(ids('P_SELECT_VISIBLE_DAY', (1, 1)) == [pa], '... and visible again when the outfit is restored')
db.execute(sql['MARK_DELETED'], (i3, 1))
check(ids('P_SELECT_VISIBLE_DAY', (1, 1)) == [], 'a day whose outfit lost all its clothes is hidden at once')
db.execute(sql['P_DELETE_ROWS_OF_OUTFIT'], (pa,))
check(prow(1, 1) is None and prow(1, 2) is not None, "DELETE_ROWS_OF_OUTFIT removes only that outfit's days")
check(db.execute(sql['P_COUNT_PENDING'], (1,)).fetchone()[0] >= 1 and len(db.execute(sql['P_SELECT_ALL_ROWS'], (1,)).fetchall()) == 1, 'COUNT_PENDING / SELECT_ALL_ROWS work')

# =====================================================================================
#                                  MONTHLY BUDGETS
# =====================================================================================
print("\n-- budgets --")
db.execute(sql['B_CREATE_TABLE']); db.execute(sql['B_CREATE_TABLE'])
check(True, 'budgets schema created, and re-running it is harmless (IF NOT EXISTS)')

def brow(user, month):
    return db.execute("SELECT amount, sync_status, version FROM budgets WHERE user_id=? AND month=?", (user, month)).fetchone()
def set_budget(user, month, amount):
    db.execute(sql['B_SET_AMOUNT'], (user, month, amount, user, month))

check(db.execute(sql['B_SELECT_AMOUNT'], (1, '2026-10')).fetchone() is None, 'no budget set: nothing found (the screen shows "not set")')
set_budget(1, '2026-10', 300)
check(brow(1, '2026-10') == (300, 'pending_set', 1), 'set a new month: pending_set, version 1')
set_budget(1, '2026-10', 450.5)
check(brow(1, '2026-10') == (450.5, 'pending_set', 2), 'set the same month again: amount REPLACED, version 2')
check(db.execute("SELECT COUNT(*) FROM budgets WHERE user_id=1").fetchone()[0] == 1, 'still one row for that month')
check(db.execute(sql['B_SELECT_AMOUNT'], (1, '2026-10')).fetchone()[0] == 450.5, 'SELECT_AMOUNT returns the amount')
check(db.execute(sql['B_SELECT_AMOUNT'], (2, '2026-10')).fetchone() is None, "budgets are per user (user 2 sees none)")
set_budget(2, '2026-10', 99)
check(brow(1, '2026-10')[0] == 450.5 and brow(2, '2026-10')[0] == 99, "another user's budget does not touch mine")

db.execute(sql['B_MARK_SYNCED'], (1, '2026-10', 2))
check(brow(1, '2026-10')[1] == 'synced', 'push acknowledged -> synced')
set_budget(1, '2026-10', 500)
check(brow(1, '2026-10') == (500, 'pending_set', 3), 'editing a synced month: pending_set again, version 3')
db.execute(sql['B_MARK_SYNCED'], (1, '2026-10', 2))
check(brow(1, '2026-10')[1] == 'pending_set', 'changed WHILE the push was running -> stays pending_set')
db.execute(sql['B_MARK_SYNCED'], (1, '2026-10', 3))
check(brow(1, '2026-10')[1] == 'synced', 'acknowledged with the right version -> synced')

db.execute(sql['B_INSERT_FROM_REMOTE'], (1, '2026-11', 120))
check(brow(1, '2026-11') == (120, 'synced', 1), 'month downloaded from the server: synced')
db.execute(sql['B_OVERWRITE_FROM_REMOTE'], (130, 1, '2026-11', 1))
check(brow(1, '2026-11') == (130, 'synced', 1), 'synced month takes the server amount')
set_budget(1, '2026-11', 140)
db.execute(sql['B_OVERWRITE_FROM_REMOTE'], (999, 1, '2026-11', 2))
check(brow(1, '2026-11')[0] == 140, 'a pending month is NOT overwritten by the server')
db.execute(sql['B_DELETE_SYNCED_ROW'], (1, '2026-11'))
check(brow(1, '2026-11') is not None, 'DELETE_SYNCED_ROW never removes a pending month')
db.execute(sql['B_DELETE_SYNCED_ROW'], (1, '2026-10'))
check(brow(1, '2026-10') is None, 'DELETE_SYNCED_ROW removes a synced month')
check(db.execute(sql['B_COUNT_PENDING'], (1,)).fetchone()[0] == 1 and len(db.execute(sql['B_SELECT_ALL_ROWS'], (1,)).fetchall()) == 1,
      'COUNT_PENDING / SELECT_ALL_ROWS work')
try:
    db.execute("INSERT INTO budgets (user_id, month, amount) VALUES (1, '2026-11', 1)"); dup = False
except sqlite3.IntegrityError:
    dup = True
check(dup, 'one budget per user and month (primary key)')

# =====================================================================================
#                                     PURCHASES
# =====================================================================================
print("\n-- purchases --")
db.execute(sql['U_CREATE_TABLE']); db.execute(sql['U_CREATE_INDEX_UUID']); db.execute(sql['U_CREATE_INDEX_REMOTE'])
db.execute(sql['U_CREATE_TABLE']); db.execute(sql['U_CREATE_INDEX_UUID']); db.execute(sql['U_CREATE_INDEX_REMOTE'])
check(True, 'purchases schema created, and re-running it is harmless (IF NOT EXISTS)')

def add_purchase(user, uuid, desc='Thing', amount=10.0, date='2026-10-05', status='pending_create', remote=None):
    cur = db.execute("INSERT INTO purchases (user_id, remote_id, client_uuid, description, amount, purchase_date, sync_status) VALUES (?,?,?,?,?,?,?)",
                     (user, remote, uuid, desc, amount, date, status))
    return cur.lastrowid
def prc(local_id):
    return db.execute("SELECT remote_id, sync_status, description, amount, purchase_date FROM purchases WHERE local_id=?", (local_id,)).fetchone()
def month_ids(user, month):
    return [r[0] for r in db.execute(sql['U_SELECT_MONTH'], (user, month)).fetchall()]
def total(user, month):
    return db.execute(sql['U_TOTAL_MONTH'], (user, month)).fetchone()[0]

p1 = add_purchase(1, 'pu-1', 'Grey Hoodie', 60, '2026-10-03')
p2 = add_purchase(1, 'pu-2', 'Knit Sweater', 80, '2026-10-08')
p3 = add_purchase(1, 'pu-3', 'Leather Belt', 40, '2026-10-12')
p4 = add_purchase(1, 'pu-4', 'Last month shoes', 50, '2026-09-30')
p5 = add_purchase(1, 'pu-5', 'Same day later', 5, '2026-10-12')
q1 = add_purchase(2, 'pu-1', "Other user's coat", 999, '2026-10-02')

try:
    add_purchase(1, 'pu-1'); dup = False
except sqlite3.IntegrityError:
    dup = True
check(dup, 'same user + same client_uuid is refused (unique index)')
check(q1 is not None, 'another user may use the same client_uuid')
check(prc(p1)[0] is None and prc(p1)[1] == 'pending_create', 'a new purchase has no remote id and is pending_create')

check(month_ids(1, '2026-10') == [p5, p3, p2, p1], 'October list: newest date first, same day -> newest added first')
check(month_ids(1, '2026-09') == [p4], 'a purchase belongs to ITS month (2026-09)')
check(month_ids(1, '2026-11') == [], 'a month without purchases is empty')
check(month_ids(2, '2026-10') == [q1], 'purchases are per user')
check(total(1, '2026-10') == 185, 'total spent in October = 60+80+40+5 = 185')
check(total(1, '2026-09') == 50 and total(1, '2026-11') == 0, 'total of another month / of an empty month (0)')
check(total(2, '2026-10') == 999, "the other user's total is separate")

p6 = add_purchase(1, 'pu-6', 'Cents', 0.1, '2026-12-01'); p7 = add_purchase(1, 'pu-7', 'Cents 2', 0.2, '2026-12-02')
check(total(1, '2026-12') == 0.3, 'totals are rounded to cents (0.1 + 0.2 = 0.3, not 0.30000000000000004)')
check(total(1, '2026-12') == round(0.1 + 0.2, 2), '...which is what the server computes')

db.execute(sql['U_MARK_DELETED'], (p3, 1))
check(prc(p3)[1] == 'pending_delete', 'delete: pending_delete')
check(month_ids(1, '2026-10') == [p5, p2, p1] and total(1, '2026-10') == 145, 'a purchase being deleted disappears from the list AND the total at once')
db.execute(sql['U_MARK_DELETED'], (p1, 2))
check(prc(p1)[1] == 'pending_create', "another user's delete does not touch my purchase")

# MARK_CREATED
c1 = add_purchase(1, 'pu-c1')
db.execute(sql['U_MARK_CREATED'], (301, c1))
check(prc(c1)[:2] == (301, 'synced'), 'create pushed -> synced, remote id stored')
c2 = add_purchase(1, 'pu-c2')
db.execute(sql['U_MARK_DELETED'], (c2, 1))
db.execute(sql['U_MARK_CREATED'], (302, c2))
check(prc(c2)[:2] == (302, 'pending_delete'), 'deleted WHILE the create was in flight -> stays pending_delete, now with its remote id')
c3 = add_purchase(1, 'pu-c3')
db.execute(sql['U_LINK_REMOTE'], (303, c3))
check(prc(c3)[:2] == (303, 'synced'), 'LINK_REMOTE (server already had it) -> synced')

# overwrite
o1 = add_purchase(1, 'pu-o1', 'Old name', 10, '2026-10-01', status='synced', remote=401)
db.execute(sql['U_OVERWRITE_FROM_REMOTE'], (401, 'New name', 12.5, '2026-10-02', o1))
check(prc(o1) == (401, 'synced', 'New name', 12.5, '2026-10-02'), 'synced row takes the server version')
o2 = add_purchase(1, 'pu-o2', 'Mine', 10, '2026-10-01', status='pending_delete', remote=402)
db.execute(sql['U_OVERWRITE_FROM_REMOTE'], (402, 'Server', 1, '2026-10-02', o2))
check(prc(o2)[2] == 'Mine', 'a row waiting to be deleted is NOT overwritten')

pend_before = db.execute(sql['U_COUNT_PENDING'], (1,)).fetchone()[0]
check(pend_before >= 5, 'COUNT_PENDING counts every row that is not synced')
check(len(db.execute(sql['U_SELECT_ALL_ROWS'], (1,)).fetchall()) == db.execute("SELECT COUNT(*) FROM purchases WHERE user_id=1").fetchone()[0],
      'SELECT_ALL_ROWS returns everything, including rows being deleted')
db.execute(sql['U_DELETE_ROW'], (o2,))
check(prc(o2) is None, 'DELETE_ROW removes the row')

# hostile text is only data
evil = add_purchase(1, 'pu-evil', "x'); DROP TABLE purchases;--", 1, '2026-10-20')
check(db.execute("SELECT COUNT(*) FROM purchases").fetchone()[0] > 0 and prc(evil)[2] == "x'); DROP TABLE purchases;--", 'SQL-injection text is stored as plain text')
check(month_ids(1, "2026-10' OR '1'='1") == [], 'a hostile month text finds nothing (it is bound as a value)')

# =====================================================================================
#                              LOCAL STYLE CATALOG (brands)
# =====================================================================================
print("\n-- brands --")
db.execute(sql['R_CREATE_TABLE']); db.execute(sql['R_CREATE_TABLE'])
check(True, 'brands schema created, and re-running it is harmless (IF NOT EXISTS)')

def brands():
    return db.execute(sql['R_SELECT_ALL']).fetchall()

check(brands() == [], 'a new phone has an EMPTY catalog (no invented brands)')
db.execute(sql['R_UPSERT'], (7, 'zeta test', 'clothing', '', ''))
db.execute(sql['R_UPSERT'], (3, 'alpha Test', 'shoes', '50-100 TND', 'https://alpha.example'))
db.execute(sql['R_UPSERT'], (9, 'Charlie Test', 'clothing', '', ''))
db.execute(sql['R_UPSERT'], (4, 'bravo test', 'clothing', '', ''))
check([b[1] for b in brands()] == ['alpha Test', 'bravo test', 'Charlie Test', 'zeta test'], 'sorted A to Z, upper/lower case ignored (a, b, C, z)')
check(brands()[0] == (3, 'alpha Test', 'shoes', '50-100 TND', 'https://alpha.example'), 'a brand is stored with all its fields, the SERVER id is the primary key')
db.execute(sql['R_UPSERT'], (3, 'Alpha Test 2', 'clothing', '', ''))
check(len(brands()) == 4 and brands()[0][1] == 'Alpha Test 2' and brands()[0][3] == '' and brands()[0][4] == '', 'the same id again REPLACES the brand (an administrator edited it)')
db.execute(sql['R_DELETE_ROW'], (9,))
check([b[0] for b in brands()] == [3, 4, 7], 'DELETE_ROW removes only that brand')
db.execute(sql['R_DELETE_ROW'], (12345,))
check(len(brands()) == 3, 'deleting an unknown id is harmless')
db.execute(sql['R_UPSERT'], (20, "x'); DROP TABLE brands;--", 'clothing', '', ''))
check(len(brands()) == 4 and "x'); DROP TABLE brands;--" in [b[1] for b in brands()], 'SQL-injection text is stored as plain text')
try:
    db.execute(sql['R_UPSERT'], (21, None, 'clothing', '', '')); notnull = False
except sqlite3.IntegrityError:
    notnull = True
check(notnull, 'a brand without a name is refused (NOT NULL)')

print('\n%s' % ('ALL %d SQL CHECKS PASSED' % passed if not failed else '%d FAILED, %d passed' % (failed, passed)))
raise SystemExit(1 if failed else 0)
