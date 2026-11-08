package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.BudgetRow;

import java.util.List;

/** What the sync engine needs from the local database for the monthly budgets (real implementation: BudgetDao). */
public interface BudgetStore {

    /** All budget rows of this user (one per month). */
    List<BudgetRow> getAllRows(int userId);

    /** The server has this amount: synced, unless the amount was changed meanwhile. */
    void markSynced(int userId, String month, int expectedVersion);

    /** A month the server has and the phone does not. */
    void insertFromRemote(int userId, String month, double amount);

    /** Replace a synced amount by the server's (does nothing if the budget was changed meanwhile). */
    void overwriteFromRemote(int userId, String month, int expectedVersion, double amount);

    /** Removes a synced month the server no longer has. */
    void deleteSyncedRow(int userId, String month);
}
