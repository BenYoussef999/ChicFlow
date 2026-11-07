package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Outfit;

import java.util.List;

/**
 * What the sync engine needs from the local database for outfits (real implementation: OutfitDao).
 * Same ideas as LocalStore: "expectedVersion" protects edits made while a sync is running.
 */
public interface OutfitStore {

    /**
     * Every outfit row of this user, whatever its status. Outfit.getItemIds() = LOCAL ids of the
     * outfit's clothes that still exist and are not being deleted (so it can be empty).
     */
    List<Outfit> getAllRows(int userId);

    /** The outfit has no clothes left: handle it like a deletion. */
    void markDeleted(int userId, int localId);

    void markCreated(int localId, int expectedVersion, int remoteId);

    void markUpdated(int localId, int expectedVersion);

    void linkToRemote(int localId, int remoteId);

    /** Replace a synced outfit by the server's version. localItemIds = its clothes, as LOCAL ids. */
    void overwriteFromRemote(int localId, int expectedVersion, Outfit remote, List<Integer> localItemIds);

    void insertFromRemote(int userId, Outfit remote, List<Integer> localItemIds);

    /** Really removes the row, its clothes links and its weekly-plan entries. */
    void deleteRow(int localId);
}
