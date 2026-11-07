package com.chicflow.tunisia.db;

import android.database.Cursor;

import com.chicflow.tunisia.models.PlanRow;
import com.chicflow.tunisia.sync.PlanStore;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the weekly plan (table "week_plan") in SQLite.
 * Used by the screens (through WeekRepository) and by the sync engine (as its PlanStore).
 * The SQL itself is in PlanSql.
 */
public class PlanDao implements PlanStore {

    private final DatabaseHelper helper;

    public PlanDao(DatabaseHelper helper) {
        this.helper = helper;
    }

    // ================================================================= used by the screens

    /** Plans an outfit (LOCAL id) for a day, replacing what was planned. */
    public void setDay(int userId, int day, int outfitLocalId) {
        helper.getWritableDatabase().execSQL(PlanSql.SET_DAY,
                new Object[]{userId, day, outfitLocalId, userId, day});
    }

    public void removeDay(int userId, int day) {
        helper.getWritableDatabase().execSQL(PlanSql.REMOVE_DAY, new Object[]{userId, day});
    }

    /** Local id of the outfit planned for the day, or 0 when nothing (visible) is planned. */
    public int getVisibleOutfitId(int userId, int day) {
        Cursor c = helper.getReadableDatabase().rawQuery(PlanSql.SELECT_VISIBLE_DAY,
                new String[]{String.valueOf(userId), String.valueOf(day)});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    public int countVisible(int userId) {
        return scalar(PlanSql.COUNT_VISIBLE, userId);
    }

    public int countPending(int userId) {
        return scalar(PlanSql.COUNT_PENDING, userId);
    }

    // ================================================================= used by the sync engine

    @Override
    public List<PlanRow> getAllRows(int userId) {
        List<PlanRow> rows = new ArrayList<>();
        Cursor c = helper.getReadableDatabase().rawQuery(PlanSql.SELECT_ALL_ROWS, new String[]{String.valueOf(userId)});
        try {
            while (c.moveToNext()) {
                rows.add(new PlanRow(c.getInt(0), c.getInt(1), c.getString(2), c.getInt(3)));
            }
        } finally {
            c.close();
        }
        return rows;
    }

    @Override
    public void markSynced(int userId, int day, int expectedVersion) {
        helper.getWritableDatabase().execSQL(PlanSql.MARK_SYNCED, new Object[]{userId, day, expectedVersion});
    }

    @Override
    public void deleteIfUnchanged(int userId, int day, int expectedVersion) {
        helper.getWritableDatabase().execSQL(PlanSql.DELETE_IF_UNCHANGED, new Object[]{userId, day, expectedVersion});
    }

    @Override
    public void deleteRow(int userId, int day) {
        helper.getWritableDatabase().execSQL(PlanSql.DELETE_ROW, new Object[]{userId, day});
    }

    @Override
    public void insertFromRemote(int userId, int day, int outfitLocalId) {
        helper.getWritableDatabase().execSQL(PlanSql.INSERT_FROM_REMOTE, new Object[]{userId, day, outfitLocalId});
    }

    @Override
    public void overwriteFromRemote(int userId, int day, int expectedVersion, int outfitLocalId) {
        helper.getWritableDatabase().execSQL(PlanSql.OVERWRITE_FROM_REMOTE,
                new Object[]{outfitLocalId, userId, day, expectedVersion});
    }

    private int scalar(String sql, int userId) {
        Cursor c = helper.getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(userId)});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }
}
