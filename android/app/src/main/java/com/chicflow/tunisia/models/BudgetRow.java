package com.chicflow.tunisia.models;

import com.chicflow.tunisia.sync.SyncStatus;

/** The budget of one month ("2026-10" -> 300 TND), as stored on the phone. One row per user and month. */
public class BudgetRow {

    private final String month;      // yyyy-MM
    private final double amount;
    private final String syncStatus; // synced | pending_set
    private final int version;       // +1 at every change made on the phone

    public BudgetRow(String month, double amount, String syncStatus, int version) {
        this.month = month;
        this.amount = amount;
        this.syncStatus = syncStatus;
        this.version = version;
    }

    /** A budget as the server has it (always "synced"). */
    public static BudgetRow fromServer(String month, double amount) {
        return new BudgetRow(month, amount, SyncStatus.SYNCED, 1);
    }

    public String getMonth() { return month; }
    public double getAmount() { return amount; }
    public String getSyncStatus() { return syncStatus; }
    public int getVersion() { return version; }
}
