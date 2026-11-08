package com.chicflow.tunisia.db;

/**
 * All the SQL of the local "budgets" table: one row per (user, month), month = "2026-10".
 * Plain Java, testable on a computer.
 *
 * sync_status: synced | pending_set (the amount was set on the phone and the server does not have it yet).
 * "version" goes up at every change made on the phone, to notice a change made while a sync is running.
 */
public final class BudgetSql {

    private BudgetSql() { }

    public static final String TABLE = "budgets";

    // ---------------------------------------------------------------- schema
    public static final String CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS budgets ("
            + " user_id INTEGER NOT NULL,"
            + " month TEXT NOT NULL,"
            + " amount REAL NOT NULL,"
            + " sync_status TEXT NOT NULL DEFAULT 'pending_set',"
            + " version INTEGER NOT NULL DEFAULT 1,"
            + " PRIMARY KEY (user_id, month))";

    // ---------------------------------------------------------------- queries
    /** args: user_id */
    public static final String SELECT_ALL_ROWS =
            "SELECT month, amount, sync_status, version FROM budgets WHERE user_id = ? ORDER BY month";

    /** args: user_id, month */
    public static final String SELECT_AMOUNT =
            "SELECT amount FROM budgets WHERE user_id = ? AND month = ?";

    /** args: user_id */
    public static final String COUNT_PENDING =
            "SELECT COUNT(*) FROM budgets WHERE user_id = ? AND sync_status <> 'synced'";

    // ---------------------------------------------------------------- changes made by the user
    /**
     * Sets the budget of a month (new month or replacing the amount). Works on old SQLite versions too.
     * args: user_id, month, amount, user_id, month
     */
    public static final String SET_AMOUNT =
            "INSERT OR REPLACE INTO budgets (user_id, month, amount, sync_status, version)"
            + " VALUES (?, ?, ?, 'pending_set',"
            + " COALESCE((SELECT version FROM budgets WHERE user_id = ? AND month = ?), 0) + 1)";

    // ---------------------------------------------------------------- changes made by the sync
    /** The server has this amount. Synced, unless the budget was changed meanwhile. args: user_id, month, expected_version */
    public static final String MARK_SYNCED =
            "UPDATE budgets SET sync_status = 'synced'"
            + " WHERE user_id = ? AND month = ? AND version = ? AND sync_status = 'pending_set'";

    /** args: user_id, month, amount */
    public static final String INSERT_FROM_REMOTE =
            "INSERT INTO budgets (user_id, month, amount, sync_status, version) VALUES (?, ?, ?, 'synced', 1)";

    /** Replace a synced amount by the server's one (does nothing if changed meanwhile). args: amount, user_id, month, expected_version */
    public static final String OVERWRITE_FROM_REMOTE =
            "UPDATE budgets SET amount = ? WHERE user_id = ? AND month = ? AND version = ? AND sync_status = 'synced'";

    /** Removes a SYNCED month the server no longer has (a pending one is never removed). args: user_id, month */
    public static final String DELETE_SYNCED_ROW =
            "DELETE FROM budgets WHERE user_id = ? AND month = ? AND sync_status = 'synced'";
}
