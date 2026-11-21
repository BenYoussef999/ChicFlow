package com.chicflow.tunisia.db;

import android.database.Cursor;

import com.chicflow.tunisia.models.PhotoRow;
import com.chicflow.tunisia.sync.PhotoStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reads and writes the photo rows (table "item_photos") and knows the private folder of the picture files.
 * Used by the screens (through PhotoRepository) and by the sync engine (as its PhotoStore).
 */
public class PhotoDao implements PhotoStore {

    private final DatabaseHelper helper;
    private final File dir;

    public PhotoDao(DatabaseHelper helper, File dir) {
        this.helper = helper;
        this.dir = dir;
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    @Override
    public List<PhotoRow> getRows(int userId) {
        List<PhotoRow> rows = new ArrayList<>();
        Cursor c = helper.getReadableDatabase().rawQuery(PhotoSql.SELECT_ALL, new String[]{String.valueOf(userId)});
        try {
            while (c.moveToNext()) rows.add(read(c));
        } finally {
            c.close();
        }
        return rows;
    }

    /** The row of one item, or null. */
    public PhotoRow get(int userId, int localId) {
        Cursor c = helper.getReadableDatabase().rawQuery(PhotoSql.SELECT_ONE,
                new String[]{String.valueOf(userId), String.valueOf(localId)});
        try {
            return c.moveToFirst() ? read(c) : null;
        } finally {
            c.close();
        }
    }

    @Override
    public void upsert(int userId, int localId, String file, String state, String syncedUrl) {
        helper.getWritableDatabase().execSQL(PhotoSql.UPSERT, new Object[]{userId, localId, file, state, syncedUrl});
    }

    @Override
    public void delete(int userId, int localId) {
        helper.getWritableDatabase().execSQL(PhotoSql.DELETE, new Object[]{userId, localId});
    }

    public int countPending(int userId) {
        Cursor c = helper.getReadableDatabase().rawQuery(PhotoSql.COUNT_PENDING, new String[]{String.valueOf(userId)});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    @Override
    public File fileFor(String name) {
        return new File(dir, name);
    }

    @Override
    public String newFileName(int userId) {
        return "p" + userId + "_" + UUID.randomUUID().toString().replace("-", "") + ".jpg";
    }

    private static PhotoRow read(Cursor c) {
        return new PhotoRow(c.getInt(0), c.getInt(1), c.getString(2), c.getString(3), c.isNull(4) ? null : c.getString(4));
    }
}
