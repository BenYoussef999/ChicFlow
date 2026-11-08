package com.chicflow.tunisia.db;

/**
 * All the SQL of the local "brands" table: the Local Style catalog.
 * It is a COPY of the server's catalog (shared by all users, so there is no user_id):
 * "id" is the server's id, and the sync keeps the copy equal to the server's list.
 * Only an administrator changes the catalog, directly on the server, so nothing is ever "pending".
 * Plain Java, testable on a computer.
 */
public final class BrandSql {

    private BrandSql() { }

    public static final String TABLE = "brands";

    public static final String CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS brands ("
            + " id INTEGER PRIMARY KEY,"
            + " name TEXT NOT NULL,"
            + " category TEXT NOT NULL,"
            + " price_range TEXT NOT NULL DEFAULT '',"
            + " website_url TEXT NOT NULL DEFAULT '')";

    /** The whole catalog, A to Z (upper/lower case ignored). */
    public static final String SELECT_ALL =
            "SELECT id, name, category, price_range, website_url FROM brands ORDER BY name COLLATE NOCASE, id";

    /** New brand, or a brand that changed on the server. args: id, name, category, price_range, website_url */
    public static final String UPSERT =
            "INSERT OR REPLACE INTO brands (id, name, category, price_range, website_url) VALUES (?, ?, ?, ?, ?)";

    /** args: id */
    public static final String DELETE_ROW = "DELETE FROM brands WHERE id = ?";
}
