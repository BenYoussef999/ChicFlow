package com.chicflow.tunisia.db;

/**
 * All the SQL of the local "purchases" table. Plain Java, testable on a computer.
 *
 * Columns: local_id  = id on the phone (what the screens use)
 *          remote_id = id on the server (NULL until the server knows the purchase)
 *          sync_status: synced | pending_create | pending_delete (hidden from the screens until the server was told)
 * A purchase is never edited, so there is no "pending_update".
 *
 * The total spent in a month is CALCULATED here from the purchases, never stored.
 */
public final class PurchaseSql {

    private PurchaseSql() { }

    public static final String TABLE = "purchases";

    public static final String COLUMNS =
            "local_id, user_id, remote_id, client_uuid, description, amount, purchase_date, sync_status";

    // ---------------------------------------------------------------- schema
    public static final String CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS purchases ("
            + " local_id INTEGER PRIMARY KEY AUTOINCREMENT,"
            + " user_id INTEGER NOT NULL,"
            + " remote_id INTEGER,"
            + " client_uuid TEXT NOT NULL,"
            + " description TEXT NOT NULL,"
            + " amount REAL NOT NULL,"
            + " purchase_date TEXT NOT NULL,"
            + " sync_status TEXT NOT NULL DEFAULT 'pending_create')";

    public static final String CREATE_INDEX_UUID =
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_purchases_uuid ON purchases (user_id, client_uuid)";

    public static final String CREATE_INDEX_REMOTE =
            "CREATE INDEX IF NOT EXISTS idx_purchases_remote ON purchases (user_id, remote_id)";

    // ---------------------------------------------------------------- queries for the screens
    /** Purchases of a month, newest first, without the ones being deleted. args: user_id, month ("2026-10") */
    public static final String SELECT_MONTH =
            "SELECT " + COLUMNS + " FROM purchases"
            + " WHERE user_id = ? AND substr(purchase_date, 1, 7) = ? AND sync_status <> 'pending_delete'"
            + " ORDER BY purchase_date DESC, local_id DESC";

    /** Total spent in a month (rounded to cents, like the server). args: user_id, month */
    public static final String TOTAL_MONTH =
            "SELECT ROUND(COALESCE(SUM(amount), 0), 2) FROM purchases"
            + " WHERE user_id = ? AND substr(purchase_date, 1, 7) = ? AND sync_status <> 'pending_delete'";

    // ---------------------------------------------------------------- queries for the sync
    /** Every row of this user, whatever its status. args: user_id */
    public static final String SELECT_ALL_ROWS =
            "SELECT " + COLUMNS + " FROM purchases WHERE user_id = ? ORDER BY local_id";

    /** args: user_id */
    public static final String COUNT_PENDING =
            "SELECT COUNT(*) FROM purchases WHERE user_id = ? AND sync_status <> 'synced'";

    // ---------------------------------------------------------------- changes made by the user
    /** The row stays (hidden) until the server has been told. args: local_id, user_id */
    public static final String MARK_DELETED =
            "UPDATE purchases SET sync_status = 'pending_delete'"
            + " WHERE local_id = ? AND user_id = ? AND sync_status <> 'pending_delete'";

    // ---------------------------------------------------------------- changes made by the sync
    /**
     * The server created the purchase: remember its id. Synced, unless the user deleted it meanwhile
     * (then it stays pending_delete, and the delete is sent at the next sync). args: remote_id, local_id
     */
    public static final String MARK_CREATED =
            "UPDATE purchases SET remote_id = ?,"
            + " sync_status = CASE WHEN sync_status = 'pending_create' THEN 'synced' ELSE sync_status END"
            + " WHERE local_id = ?";

    /** The server already had this purchase (found by client_uuid): same as MARK_CREATED. args: remote_id, local_id */
    public static final String LINK_REMOTE = MARK_CREATED;

    /** Replace a synced row by the server's version. args: remote_id, description, amount, date, local_id */
    public static final String OVERWRITE_FROM_REMOTE =
            "UPDATE purchases SET remote_id = ?, description = ?, amount = ?, purchase_date = ?"
            + " WHERE local_id = ? AND sync_status = 'synced'";

    /** Really removes the row. args: local_id */
    public static final String DELETE_ROW =
            "DELETE FROM purchases WHERE local_id = ?";
}
