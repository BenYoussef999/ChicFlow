package com.chicflow.tunisia.db;

import android.content.ContentValues;
import android.database.Cursor;

import com.chicflow.tunisia.models.Purchase;
import com.chicflow.tunisia.sync.PurchaseStore;
import com.chicflow.tunisia.sync.SyncStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reads and writes the purchases (table "purchases") in SQLite.
 * Used by the screens (through BudgetRepository) and by the sync engine (as its PurchaseStore).
 * The SQL itself is in PurchaseSql.
 */
public class PurchaseDao implements PurchaseStore {

    private final DatabaseHelper helper;

    public PurchaseDao(DatabaseHelper helper) {
        this.helper = helper;
    }

    // ================================================================= used by the screens

    /** Adds a new purchase (status pending_create). Returns its local id. */
    public int insert(int userId, Purchase purchase) {
        ContentValues values = new ContentValues();
        values.put("user_id", userId);
        values.put("client_uuid", purchase.getClientUuid());
        values.put("description", purchase.getDescription());
        values.put("amount", purchase.getAmount());
        values.put("purchase_date", purchase.getDate());
        values.put("sync_status", SyncStatus.PENDING_CREATE);
        return (int) helper.getWritableDatabase().insertOrThrow(PurchaseSql.TABLE, null, values);
    }

    public void markDeleted(int userId, int localId) {
        helper.getWritableDatabase().execSQL(PurchaseSql.MARK_DELETED, new Object[]{localId, userId});
    }

    /** Purchases of a month ("2026-10"), newest first. */
    public List<Purchase> forMonth(int userId, String month) {
        return read(PurchaseSql.SELECT_MONTH, new String[]{String.valueOf(userId), month});
    }

    /** Total spent in a month: calculated from the purchases, never stored. */
    public double totalForMonth(int userId, String month) {
        Cursor c = helper.getReadableDatabase().rawQuery(PurchaseSql.TOTAL_MONTH,
                new String[]{String.valueOf(userId), month});
        try {
            return c.moveToFirst() ? c.getDouble(0) : 0;
        } finally {
            c.close();
        }
    }

    public int countPending(int userId) {
        Cursor c = helper.getReadableDatabase().rawQuery(PurchaseSql.COUNT_PENDING, new String[]{String.valueOf(userId)});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    // ================================================================= used by the sync engine

    @Override
    public List<Purchase> getAllRows(int userId) {
        return read(PurchaseSql.SELECT_ALL_ROWS, new String[]{String.valueOf(userId)});
    }

    @Override
    public void markCreated(int localId, int remoteId) {
        helper.getWritableDatabase().execSQL(PurchaseSql.MARK_CREATED, new Object[]{remoteId, localId});
    }

    @Override
    public void linkToRemote(int localId, int remoteId) {
        helper.getWritableDatabase().execSQL(PurchaseSql.LINK_REMOTE, new Object[]{remoteId, localId});
    }

    @Override
    public void overwriteFromRemote(int localId, Purchase remote) {
        helper.getWritableDatabase().execSQL(PurchaseSql.OVERWRITE_FROM_REMOTE, new Object[]{
                remote.getRemoteId(), remote.getDescription(), remote.getAmount(), remote.getDate(), localId});
    }

    @Override
    public void insertFromRemote(int userId, Purchase remote) {
        // Purchases created before client_uuid existed have none: give them a local one
        String uuid = remote.getClientUuid() != null ? remote.getClientUuid() : UUID.randomUUID().toString();

        ContentValues values = new ContentValues();
        values.put("user_id", userId);
        values.put("remote_id", remote.getRemoteId());
        values.put("client_uuid", uuid);
        values.put("description", remote.getDescription());
        values.put("amount", remote.getAmount());
        values.put("purchase_date", remote.getDate());
        values.put("sync_status", SyncStatus.SYNCED);
        helper.getWritableDatabase().insertOrThrow(PurchaseSql.TABLE, null, values);
    }

    @Override
    public void deleteRow(int localId) {
        helper.getWritableDatabase().execSQL(PurchaseSql.DELETE_ROW, new Object[]{localId});
    }

    // ================================================================= helpers

    private List<Purchase> read(String sql, String[] args) {
        List<Purchase> result = new ArrayList<>();
        Cursor c = helper.getReadableDatabase().rawQuery(sql, args);
        try {
            int iLocal = c.getColumnIndexOrThrow("local_id");
            int iRemote = c.getColumnIndexOrThrow("remote_id");
            int iUuid = c.getColumnIndexOrThrow("client_uuid");
            int iDesc = c.getColumnIndexOrThrow("description");
            int iAmount = c.getColumnIndexOrThrow("amount");
            int iDate = c.getColumnIndexOrThrow("purchase_date");
            int iStatus = c.getColumnIndexOrThrow("sync_status");

            while (c.moveToNext()) {
                Purchase p = new Purchase(c.getInt(iLocal), c.getString(iDesc), c.getDouble(iAmount), c.getString(iDate));
                p.setRemoteId(c.isNull(iRemote) ? 0 : c.getInt(iRemote));
                p.setClientUuid(c.getString(iUuid));
                p.setSyncStatus(c.getString(iStatus));
                result.add(p);
            }
        } finally {
            c.close();
        }
        return result;
    }
}
