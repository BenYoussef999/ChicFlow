package com.chicflow.tunisia.db;

/**
 * All the SQL of the local "outfits" and "outfit_items" tables (plain Java, testable on a computer).
 *
 * An outfit is VISIBLE on the screens when it is not being deleted AND it still has at least one
 * clothing item that is not being deleted. (So deleting the last item of an outfit hides the outfit at once.)
 */
public final class OutfitSql {

    private OutfitSql() { }

    public static final String TABLE = "outfits";
    public static final String COLUMNS =
            "local_id, user_id, remote_id, client_uuid, name, occasion, explanation, source, is_favorite, sync_status, version";

    // ---------------------------------------------------------------- schema
    public static final String CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS outfits ("
            + " local_id INTEGER PRIMARY KEY AUTOINCREMENT,"
            + " user_id INTEGER NOT NULL,"
            + " remote_id INTEGER,"
            + " client_uuid TEXT NOT NULL,"
            + " name TEXT NOT NULL,"
            + " occasion TEXT NOT NULL,"
            + " explanation TEXT,"
            + " source TEXT NOT NULL DEFAULT 'manual',"
            + " is_favorite INTEGER NOT NULL DEFAULT 0,"
            + " sync_status TEXT NOT NULL DEFAULT 'pending_create',"
            + " version INTEGER NOT NULL DEFAULT 1)";

    public static final String CREATE_INDEX_UUID =
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_outfits_uuid ON outfits (user_id, client_uuid)";

    public static final String CREATE_INDEX_REMOTE =
            "CREATE INDEX IF NOT EXISTS idx_outfits_remote ON outfits (user_id, remote_id)";

    public static final String CREATE_LINKS =
            "CREATE TABLE IF NOT EXISTS outfit_items ("
            + " outfit_local_id INTEGER NOT NULL,"
            + " item_local_id INTEGER NOT NULL,"
            + " PRIMARY KEY (outfit_local_id, item_local_id))";

    public static final String CREATE_INDEX_LINKS_ITEM =
            "CREATE INDEX IF NOT EXISTS idx_outfit_items_item ON outfit_items (item_local_id)";

    // ---------------------------------------------------------------- "visible" building block (alias o = outfits)
    public static final String HAS_VISIBLE_ITEM =
            "EXISTS (SELECT 1 FROM outfit_items oi JOIN clothing_items c ON c.local_id = oi.item_local_id"
            + " WHERE oi.outfit_local_id = o.local_id AND c.sync_status <> 'pending_delete')";

    // ---------------------------------------------------------------- queries
    /** arg: user_id.  Newest first. */
    public static final String SELECT_VISIBLE =
            "SELECT " + COLUMNS + " FROM outfits o WHERE o.user_id = ? AND o.sync_status <> 'pending_delete'"
            + " AND " + HAS_VISIBLE_ITEM + " ORDER BY o.local_id DESC";

    public static final String SELECT_VISIBLE_FAVORITES =
            "SELECT " + COLUMNS + " FROM outfits o WHERE o.user_id = ? AND o.sync_status <> 'pending_delete'"
            + " AND o.is_favorite = 1 AND " + HAS_VISIBLE_ITEM + " ORDER BY o.local_id DESC";

    /** args: local_id, user_id */
    public static final String SELECT_VISIBLE_ONE =
            "SELECT " + COLUMNS + " FROM outfits o WHERE o.local_id = ? AND o.user_id = ?"
            + " AND o.sync_status <> 'pending_delete' AND " + HAS_VISIBLE_ITEM;

    /** arg: user_id. Every row, even the ones being deleted (the sync engine needs them). */
    public static final String SELECT_ALL_ROWS =
            "SELECT " + COLUMNS + " FROM outfits WHERE user_id = ? ORDER BY local_id";

    /** arg: user_id. (outfit, item) pairs of the clothes that still exist and are not being deleted. */
    public static final String SELECT_LINKS =
            "SELECT oi.outfit_local_id, oi.item_local_id FROM outfit_items oi"
            + " JOIN outfits o ON o.local_id = oi.outfit_local_id"
            + " JOIN clothing_items c ON c.local_id = oi.item_local_id"
            + " WHERE o.user_id = ? AND c.sync_status <> 'pending_delete'"
            + " ORDER BY oi.outfit_local_id, oi.item_local_id";

    public static final String COUNT_PENDING =
            "SELECT COUNT(*) FROM outfits WHERE user_id = ? AND sync_status <> 'synced'";

    // ---------------------------------------------------------------- changes made by the user
    /** args: is_favorite (0/1), local_id, user_id */
    public static final String UPDATE_FAVORITE =
            "UPDATE outfits SET is_favorite = ?, version = version + 1,"
            + " sync_status = CASE WHEN sync_status = 'pending_create' THEN 'pending_create' ELSE 'pending_update' END"
            + " WHERE local_id = ? AND user_id = ? AND sync_status <> 'pending_delete'";

    /** args: local_id, user_id.  Used when the user deletes an outfit, and by the sync for outfits without clothes. */
    public static final String MARK_DELETED =
            "UPDATE outfits SET sync_status = 'pending_delete', version = version + 1"
            + " WHERE local_id = ? AND user_id = ? AND sync_status <> 'pending_delete'";

    // ---------------------------------------------------------------- changes made by the sync
    /** args: remote_id, expected_version, local_id */
    public static final String MARK_CREATED =
            "UPDATE outfits SET remote_id = ?,"
            + " sync_status = CASE"
            + "   WHEN version = ? THEN 'synced'"
            + "   WHEN sync_status = 'pending_create' THEN 'pending_update'"
            + "   ELSE sync_status END"
            + " WHERE local_id = ?";

    /** args: local_id, expected_version */
    public static final String MARK_UPDATED =
            "UPDATE outfits SET sync_status = 'synced'"
            + " WHERE local_id = ? AND version = ? AND sync_status = 'pending_update'";

    /** args: remote_id, local_id */
    public static final String LINK_REMOTE =
            "UPDATE outfits SET remote_id = ?,"
            + " sync_status = CASE WHEN sync_status = 'pending_create' THEN 'pending_update' ELSE sync_status END"
            + " WHERE local_id = ?";

    /** WHERE part of the "replace by the server's version" update. args: local_id, expected_version */
    public static final String OVERWRITE_WHERE =
            "local_id = ? AND version = ? AND sync_status = 'synced'";

    // ---------------------------------------------------------------- links and deletion
    /** args: outfit_local_id, item_local_id */
    public static final String INSERT_LINK =
            "INSERT OR IGNORE INTO outfit_items (outfit_local_id, item_local_id) VALUES (?, ?)";

    public static final String DELETE_LINKS_OF_OUTFIT = "DELETE FROM outfit_items WHERE outfit_local_id = ?";
    public static final String DELETE_LINKS_OF_ITEM = "DELETE FROM outfit_items WHERE item_local_id = ?";
    public static final String DELETE_ROW = "DELETE FROM outfits WHERE local_id = ?";
}
