package com.chicflow.tunisia.db;

/**
 * SQL of the local "item_photos" table: which picture file belongs to which clothing item (LOCAL id) and
 * what the server knows about it (see PhotoRow). Free of Android classes, like the other *Sql files.
 */
public final class PhotoSql {

    private PhotoSql() { }

    public static final String TABLE = "item_photos";

    public static final String CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS item_photos ("
            + " user_id INTEGER NOT NULL,"
            + " local_id INTEGER NOT NULL,"
            + " file TEXT NOT NULL DEFAULT '',"
            + " state TEXT NOT NULL,"
            + " synced_url TEXT,"
            + " PRIMARY KEY (user_id, local_id))";

    /** args: user_id, local_id, file, state, synced_url */
    public static final String UPSERT =
            "INSERT OR REPLACE INTO item_photos (user_id, local_id, file, state, synced_url) VALUES (?, ?, ?, ?, ?)";

    /** args: user_id, local_id */
    public static final String DELETE = "DELETE FROM item_photos WHERE user_id = ? AND local_id = ?";

    /** args: user_id */
    public static final String SELECT_ALL =
            "SELECT user_id, local_id, file, state, synced_url FROM item_photos WHERE user_id = ? ORDER BY local_id";

    /** args: user_id, local_id */
    public static final String SELECT_ONE =
            "SELECT user_id, local_id, file, state, synced_url FROM item_photos WHERE user_id = ? AND local_id = ?";

    /** args: user_id */
    public static final String COUNT_PENDING =
            "SELECT COUNT(*) FROM item_photos WHERE user_id = ? AND state <> 'synced'";
}
