package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Purchase;

import java.util.List;

/** What the sync engine needs from the local database for the purchases (real implementation: PurchaseDao). */
public interface PurchaseStore {

    /** Every purchase of this user, whatever its status (including the ones waiting to be deleted). */
    List<Purchase> getAllRows(int userId);

    /** The server created the purchase: remember its id. Synced, unless the user deleted it meanwhile. */
    void markCreated(int localId, int remoteId);

    /** The server already had this purchase (found by client_uuid): remember its id. */
    void linkToRemote(int localId, int remoteId);

    /** Replace a synced row by the server's version. */
    void overwriteFromRemote(int localId, Purchase remote);

    /** A new purchase from the server (added on another device). */
    void insertFromRemote(int userId, Purchase remote);

    /** Really removes the row. */
    void deleteRow(int localId);
}
