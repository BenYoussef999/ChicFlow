package com.chicflow.tunisia.models;

/**
 * The photo of one clothing item, as the phone keeps it (table "item_photos").
 * The picture itself is a file in the app's private folder; this row says which file and what the server knows.
 */
public class PhotoRow {

    /** The user chose this picture; the server does not have it yet. */
    public static final String PENDING_UPLOAD = "pending_upload";
    /** The user removed the photo; the server still has to be told. */
    public static final String PENDING_REMOVE = "pending_remove";
    /** Phone and server agree. */
    public static final String SYNCED = "synced";

    private final int userId;
    private final int localId;          // the item's LOCAL id
    private final String file;          // file name inside the photos folder ("" when removed)
    private final String state;
    private final String syncedUrl;     // the server's opaque photo_url at the last sync (null = unknown)

    public PhotoRow(int userId, int localId, String file, String state, String syncedUrl) {
        this.userId = userId;
        this.localId = localId;
        this.file = file == null ? "" : file;
        this.state = state;
        this.syncedUrl = syncedUrl;
    }

    public int getUserId() { return userId; }
    public int getLocalId() { return localId; }
    public String getFile() { return file; }
    public String getState() { return state; }
    public String getSyncedUrl() { return syncedUrl; }
}
