package com.chicflow.tunisia.db;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.sync.OutfitStore;
import com.chicflow.tunisia.sync.SyncStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads and writes outfits (table "outfits") and their clothes (table "outfit_items") in SQLite.
 * Used by the screens (through OutfitRepository) and by the sync engine (as its OutfitStore).
 * The SQL itself is in OutfitSql.
 */
public class OutfitDao implements OutfitStore {

    private final DatabaseHelper helper;

    public OutfitDao(DatabaseHelper helper) {
        this.helper = helper;
    }

    // ================================================================= used by the screens

    /** Saves a new outfit and its clothes (status pending_create). Returns its local id. */
    public int insert(int userId, Outfit outfit) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("user_id", userId);
            values.put("client_uuid", outfit.getClientUuid());
            values.put("name", outfit.getName());
            values.put("occasion", outfit.getOccasion());
            values.put("explanation", outfit.getExplanation());
            values.put("source", outfit.getSource());
            values.put("is_favorite", outfit.isFavorite() ? 1 : 0);
            values.put("sync_status", SyncStatus.PENDING_CREATE);
            values.put("version", 1);
            long id = db.insertOrThrow(OutfitSql.TABLE, null, values);

            for (int itemId : outfit.getItemIds()) {
                db.execSQL(OutfitSql.INSERT_LINK, new Object[]{id, itemId});
            }
            db.setTransactionSuccessful();
            return (int) id;
        } finally {
            db.endTransaction();
        }
    }

    /** Outfits shown on the screens: newest first, not being deleted, with at least one clothing item left. */
    public List<Outfit> getVisible(int userId, boolean favoritesOnly) {
        List<Outfit> outfits = read(favoritesOnly ? OutfitSql.SELECT_VISIBLE_FAVORITES : OutfitSql.SELECT_VISIBLE,
                new String[]{String.valueOf(userId)});
        attachItems(userId, outfits);
        return outfits;
    }

    public Outfit getById(int userId, int localId) {
        List<Outfit> outfits = read(OutfitSql.SELECT_VISIBLE_ONE,
                new String[]{String.valueOf(localId), String.valueOf(userId)});
        attachItems(userId, outfits);
        return outfits.isEmpty() ? null : outfits.get(0);
    }

    public void setFavorite(int userId, int localId, boolean favorite) {
        helper.getWritableDatabase().execSQL(OutfitSql.UPDATE_FAVORITE,
                new Object[]{favorite ? 1 : 0, localId, userId});
    }

    /** Hides the outfit; the server is told at the next sync. (Also part of the OutfitStore contract.) */
    @Override
    public void markDeleted(int userId, int localId) {
        helper.getWritableDatabase().execSQL(OutfitSql.MARK_DELETED, new Object[]{localId, userId});
    }

    /** Outfits with something still to send to the server. */
    public int countPending(int userId) {
        Cursor c = helper.getReadableDatabase().rawQuery(OutfitSql.COUNT_PENDING, new String[]{String.valueOf(userId)});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    // ================================================================= used by the sync engine

    @Override
    public List<Outfit> getAllRows(int userId) {
        List<Outfit> outfits = read(OutfitSql.SELECT_ALL_ROWS, new String[]{String.valueOf(userId)});
        attachItems(userId, outfits);
        return outfits;
    }

    @Override
    public void markCreated(int localId, int expectedVersion, int remoteId) {
        helper.getWritableDatabase().execSQL(OutfitSql.MARK_CREATED, new Object[]{remoteId, expectedVersion, localId});
    }

    @Override
    public void markUpdated(int localId, int expectedVersion) {
        helper.getWritableDatabase().execSQL(OutfitSql.MARK_UPDATED, new Object[]{localId, expectedVersion});
    }

    @Override
    public void linkToRemote(int localId, int remoteId) {
        helper.getWritableDatabase().execSQL(OutfitSql.LINK_REMOTE, new Object[]{remoteId, localId});
    }

    @Override
    public void overwriteFromRemote(int localId, int expectedVersion, Outfit remote, List<Integer> localItemIds) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("remote_id", remote.getRemoteId());
            values.put("name", remote.getName());
            values.put("occasion", remote.getOccasion());
            values.put("explanation", remote.getExplanation());
            values.put("source", remote.getSource());
            values.put("is_favorite", remote.isFavorite() ? 1 : 0);
            values.put("sync_status", SyncStatus.SYNCED);
            int changed = db.update(OutfitSql.TABLE, values, OutfitSql.OVERWRITE_WHERE,
                    new String[]{String.valueOf(localId), String.valueOf(expectedVersion)});

            if (changed > 0) {                                  // the row was not edited meanwhile
                db.execSQL(OutfitSql.DELETE_LINKS_OF_OUTFIT, new Object[]{localId});
                for (int itemId : localItemIds) {
                    db.execSQL(OutfitSql.INSERT_LINK, new Object[]{localId, itemId});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public void insertFromRemote(int userId, Outfit remote, List<Integer> localItemIds) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            String uuid = remote.getClientUuid() != null ? remote.getClientUuid() : UUID.randomUUID().toString();
            ContentValues values = new ContentValues();
            values.put("user_id", userId);
            values.put("remote_id", remote.getRemoteId());
            values.put("client_uuid", uuid);
            values.put("name", remote.getName());
            values.put("occasion", remote.getOccasion());
            values.put("explanation", remote.getExplanation());
            values.put("source", remote.getSource());
            values.put("is_favorite", remote.isFavorite() ? 1 : 0);
            values.put("sync_status", SyncStatus.SYNCED);
            values.put("version", 1);
            long id = db.insertOrThrow(OutfitSql.TABLE, null, values);

            for (int itemId : localItemIds) {
                db.execSQL(OutfitSql.INSERT_LINK, new Object[]{id, itemId});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Removes the outfit, its clothes links and the days of the weekly plan that used it. */
    @Override
    public void deleteRow(int localId) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL(PlanSql.DELETE_ROWS_OF_OUTFIT, new Object[]{localId});
            db.execSQL(OutfitSql.DELETE_LINKS_OF_OUTFIT, new Object[]{localId});
            db.execSQL(OutfitSql.DELETE_ROW, new Object[]{localId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ================================================================= helpers

    private List<Outfit> read(String sql, String[] args) {
        List<Outfit> result = new ArrayList<>();
        Cursor c = helper.getReadableDatabase().rawQuery(sql, args);
        try {
            int iLocal = c.getColumnIndexOrThrow("local_id");
            int iRemote = c.getColumnIndexOrThrow("remote_id");
            int iUuid = c.getColumnIndexOrThrow("client_uuid");
            int iName = c.getColumnIndexOrThrow("name");
            int iOccasion = c.getColumnIndexOrThrow("occasion");
            int iExplanation = c.getColumnIndexOrThrow("explanation");
            int iSource = c.getColumnIndexOrThrow("source");
            int iFavorite = c.getColumnIndexOrThrow("is_favorite");
            int iStatus = c.getColumnIndexOrThrow("sync_status");
            int iVersion = c.getColumnIndexOrThrow("version");

            while (c.moveToNext()) {
                Outfit outfit = new Outfit(c.getInt(iLocal), c.getString(iName), c.getString(iOccasion),
                        c.isNull(iExplanation) ? null : c.getString(iExplanation),
                        c.getString(iSource), c.getInt(iFavorite) != 0, new ArrayList<Integer>());
                outfit.setRemoteId(c.isNull(iRemote) ? 0 : c.getInt(iRemote));
                outfit.setClientUuid(c.getString(iUuid));
                outfit.setSyncStatus(c.getString(iStatus));
                outfit.setVersion(c.getInt(iVersion));
                result.add(outfit);
            }
        } finally {
            c.close();
        }
        return result;
    }

    /** Fills Outfit.getItemIds() with the LOCAL ids of the clothes that still exist and are not being deleted. */
    private void attachItems(int userId, List<Outfit> outfits) {
        if (outfits.isEmpty()) return;

        Map<Integer, List<Integer>> itemsByOutfit = new HashMap<>();
        Cursor c = helper.getReadableDatabase().rawQuery(OutfitSql.SELECT_LINKS, new String[]{String.valueOf(userId)});
        try {
            while (c.moveToNext()) {
                int outfitId = c.getInt(0);
                List<Integer> list = itemsByOutfit.get(outfitId);
                if (list == null) {
                    list = new ArrayList<>();
                    itemsByOutfit.put(outfitId, list);
                }
                list.add(c.getInt(1));
            }
        } finally {
            c.close();
        }
        for (Outfit outfit : outfits) {
            List<Integer> items = itemsByOutfit.get(outfit.getId());
            if (items != null) {
                outfit.getItemIds().addAll(items);
            }
        }
    }
}
