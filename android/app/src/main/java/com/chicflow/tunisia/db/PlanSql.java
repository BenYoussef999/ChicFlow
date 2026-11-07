package com.chicflow.tunisia.db;

/**
 * All the SQL of the local "week_plan" table: one row per (user, day), day 1 = Monday ... 7 = Sunday.
 * Plain Java, testable on a computer.
 *
 * sync_status: synced | pending_set (the user picked an outfit) | pending_remove (the user cleared the day).
 */
public final class PlanSql {

    private PlanSql() { }

    public static final String TABLE = "week_plan";

    // ---------------------------------------------------------------- schema
    public static final String CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS week_plan ("
            + " user_id INTEGER NOT NULL,"
            + " day_of_week INTEGER NOT NULL,"
            + " outfit_local_id INTEGER NOT NULL,"
            + " sync_status TEXT NOT NULL DEFAULT 'pending_set',"
            + " version INTEGER NOT NULL DEFAULT 1,"
            + " PRIMARY KEY (user_id, day_of_week))";

    // ---------------------------------------------------------------- queries
    public static final String SELECT_ALL_ROWS =
            "SELECT day_of_week, outfit_local_id, sync_status, version FROM week_plan WHERE user_id = ? ORDER BY day_of_week";

    /** The plan row of a day only counts if its outfit is visible (alias o, see OutfitSql). args: user_id, day */
    public static final String SELECT_VISIBLE_DAY =
            "SELECT p.outfit_local_id FROM week_plan p JOIN outfits o ON o.local_id = p.outfit_local_id"
            + " WHERE p.user_id = ? AND p.day_of_week = ? AND p.sync_status <> 'pending_remove'"
            + " AND o.sync_status <> 'pending_delete' AND " + OutfitSql.HAS_VISIBLE_ITEM;

    /** arg: user_id */
    public static final String COUNT_VISIBLE =
            "SELECT COUNT(*) FROM week_plan p JOIN outfits o ON o.local_id = p.outfit_local_id"
            + " WHERE p.user_id = ? AND p.sync_status <> 'pending_remove'"
            + " AND o.sync_status <> 'pending_delete' AND " + OutfitSql.HAS_VISIBLE_ITEM;

    public static final String COUNT_PENDING =
            "SELECT COUNT(*) FROM week_plan WHERE user_id = ? AND sync_status <> 'synced'";

    // ---------------------------------------------------------------- changes made by the user
    /**
     * Plan an outfit for a day (new day or replacing the outfit). Works on old SQLite versions too.
     * args: user_id, day, outfit_local_id, user_id, day
     */
    public static final String SET_DAY =
            "INSERT OR REPLACE INTO week_plan (user_id, day_of_week, outfit_local_id, sync_status, version)"
            + " VALUES (?, ?, ?, 'pending_set',"
            + " COALESCE((SELECT version FROM week_plan WHERE user_id = ? AND day_of_week = ?), 0) + 1)";

    /** args: user_id, day */
    public static final String REMOVE_DAY =
            "UPDATE week_plan SET sync_status = 'pending_remove', version = version + 1"
            + " WHERE user_id = ? AND day_of_week = ? AND sync_status <> 'pending_remove'";

    // ---------------------------------------------------------------- changes made by the sync
    /** args: user_id, day, expected_version */
    public static final String MARK_SYNCED =
            "UPDATE week_plan SET sync_status = 'synced'"
            + " WHERE user_id = ? AND day_of_week = ? AND version = ? AND sync_status = 'pending_set'";

    /** args: user_id, day, expected_version */
    public static final String DELETE_IF_UNCHANGED =
            "DELETE FROM week_plan WHERE user_id = ? AND day_of_week = ? AND version = ?";

    /** args: user_id, day */
    public static final String DELETE_ROW =
            "DELETE FROM week_plan WHERE user_id = ? AND day_of_week = ?";

    /** args: user_id, day, outfit_local_id */
    public static final String INSERT_FROM_REMOTE =
            "INSERT INTO week_plan (user_id, day_of_week, outfit_local_id, sync_status, version)"
            + " VALUES (?, ?, ?, 'synced', 1)";

    /** args: outfit_local_id, user_id, day, expected_version */
    public static final String OVERWRITE_FROM_REMOTE =
            "UPDATE week_plan SET outfit_local_id = ?"
            + " WHERE user_id = ? AND day_of_week = ? AND version = ? AND sync_status = 'synced'";

    /** args: outfit_local_id. When an outfit really disappears, so do its plan rows. */
    public static final String DELETE_ROWS_OF_OUTFIT =
            "DELETE FROM week_plan WHERE outfit_local_id = ?";
}
