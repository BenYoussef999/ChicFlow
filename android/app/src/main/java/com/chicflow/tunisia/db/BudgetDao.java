package com.chicflow.tunisia.db;

import android.database.Cursor;

import com.chicflow.tunisia.models.BudgetRow;
import com.chicflow.tunisia.sync.BudgetStore;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the monthly budgets (table "budgets") in SQLite.
 * Used by the screens (through BudgetRepository) and by the sync engine (as its BudgetStore).
 * The SQL itself is in BudgetSql.
 */
public class BudgetDao implements BudgetStore {

    private final DatabaseHelper helper;

    public BudgetDao(DatabaseHelper helper) {
        this.helper = helper;
    }

    // ================================================================= used by the screens

    /** The budget of a month, or null when none was set. */
    public Double getAmount(int userId, String month) {
        Cursor c = helper.getReadableDatabase().rawQuery(BudgetSql.SELECT_AMOUNT,
                new String[]{String.valueOf(userId), month});
        try {
            return c.moveToFirst() ? c.getDouble(0) : null;
        } finally {
            c.close();
        }
    }

    /** Sets the budget of a month (status pending_set until the server has it). */
    public void setAmount(int userId, String month, double amount) {
        helper.getWritableDatabase().execSQL(BudgetSql.SET_AMOUNT,
                new Object[]{userId, month, amount, userId, month});
    }

    public int countPending(int userId) {
        Cursor c = helper.getReadableDatabase().rawQuery(BudgetSql.COUNT_PENDING, new String[]{String.valueOf(userId)});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    // ================================================================= used by the sync engine

    @Override
    public List<BudgetRow> getAllRows(int userId) {
        List<BudgetRow> rows = new ArrayList<>();
        Cursor c = helper.getReadableDatabase().rawQuery(BudgetSql.SELECT_ALL_ROWS, new String[]{String.valueOf(userId)});
        try {
            while (c.moveToNext()) {
                rows.add(new BudgetRow(c.getString(0), c.getDouble(1), c.getString(2), c.getInt(3)));
            }
        } finally {
            c.close();
        }
        return rows;
    }

    @Override
    public void markSynced(int userId, String month, int expectedVersion) {
        helper.getWritableDatabase().execSQL(BudgetSql.MARK_SYNCED, new Object[]{userId, month, expectedVersion});
    }

    @Override
    public void insertFromRemote(int userId, String month, double amount) {
        helper.getWritableDatabase().execSQL(BudgetSql.INSERT_FROM_REMOTE, new Object[]{userId, month, amount});
    }

    @Override
    public void overwriteFromRemote(int userId, String month, int expectedVersion, double amount) {
        helper.getWritableDatabase().execSQL(BudgetSql.OVERWRITE_FROM_REMOTE,
                new Object[]{amount, userId, month, expectedVersion});
    }

    @Override
    public void deleteSyncedRow(int userId, String month) {
        helper.getWritableDatabase().execSQL(BudgetSql.DELETE_SYNCED_ROW, new Object[]{userId, month});
    }
}
