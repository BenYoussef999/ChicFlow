package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.PlanRow;

import java.util.List;

/** What the sync engine needs from the local database for the weekly plan (real implementation: PlanDao). */
public interface PlanStore {

    /** All plan rows of this user. PlanRow.getOutfitId() = LOCAL outfit id. */
    List<PlanRow> getAllRows(int userId);

    /** The server has this day: synced, unless the day was changed meanwhile. */
    void markSynced(int userId, int day, int expectedVersion);

    /** Removes the row, unless the day was changed meanwhile. */
    void deleteIfUnchanged(int userId, int day, int expectedVersion);

    void deleteRow(int userId, int day);

    void insertFromRemote(int userId, int day, int outfitLocalId);

    /** Replace a synced day by the server's outfit (does nothing if the day was changed meanwhile). */
    void overwriteFromRemote(int userId, int day, int expectedVersion, int outfitLocalId);
}
