package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.PhotoRow;

import java.io.File;
import java.util.List;

/**
 * What PhotoSync needs from the phone: the photo rows and the folder where the picture files live.
 * The real implementation is PhotoDao (SQLite). Plain Java, so the sync rules are tested on a computer.
 */
public interface PhotoStore {

    List<PhotoRow> getRows(int userId);

    /** Creates or replaces the row of one item. */
    void upsert(int userId, int localId, String file, String state, String syncedUrl);

    void delete(int userId, int localId);

    /** The file of a picture name (it may not exist). */
    File fileFor(String name);

    /** A new, unused file name for a picture downloaded from the server. */
    String newFileName(int userId);
}
