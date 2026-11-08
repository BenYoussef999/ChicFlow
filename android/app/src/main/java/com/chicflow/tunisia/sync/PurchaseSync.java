package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Purchase;
import com.chicflow.tunisia.network.ApiException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 5: the purchases. Like the clothes, but a purchase is never edited:
 *  PUSH creates, then deletes. PULL the server's list and make the phone match it,
 *  never touching a change that is still waiting to be pushed.
 */
class PurchaseSync {

    private final PurchaseStore store;
    private final RemoteApi remote;

    PurchaseSync(PurchaseStore store, RemoteApi remote) {
        this.store = store;
        this.remote = remote;
    }

    // ------------------------------------------------------------------ PUSH

    void push(int userId, SyncResult result) throws ApiException {
        List<Purchase> rows = store.getAllRows(userId);

        for (Purchase row : rows) {
            if (SyncStatus.PENDING_CREATE.equals(row.getSyncStatus())) pushCreate(row, result);
        }
        for (Purchase row : rows) {
            if (SyncStatus.PENDING_DELETE.equals(row.getSyncStatus()) && row.getRemoteId() != 0) pushDelete(row, result);
        }
    }

    private void pushCreate(Purchase row, SyncResult result) throws ApiException {
        try {
            Purchase created = remote.createPurchase(row);
            store.markCreated(row.getId(), created.getRemoteId());
            result.pushed++;
        } catch (ApiException e) {
            SyncSupport.skipOrAbort(e, result);
        }
    }

    private void pushDelete(Purchase row, SyncResult result) throws ApiException {
        try {
            remote.deletePurchase(row.getRemoteId());
        } catch (ApiException e) {
            if (!e.isNotFound()) {             // 404 = already gone, which is what we wanted
                SyncSupport.skipOrAbort(e, result);
                return;
            }
        }
        store.deleteRow(row.getId());
        result.pushed++;
    }

    // ------------------------------------------------------------------ PULL

    void pull(int userId, SyncResult result) throws ApiException {
        List<Purchase> remoteRows = remote.pullPurchases();
        List<Purchase> rows = store.getAllRows(userId);          // read AFTER the push: statuses changed

        Map<Integer, Purchase> localByRemoteId = new HashMap<>();
        Map<String, Purchase> localByUuid = new HashMap<>();
        for (Purchase row : rows) {
            if (row.getRemoteId() != 0) localByRemoteId.put(row.getRemoteId(), row);
            if (row.getClientUuid() != null) localByUuid.put(row.getClientUuid(), row);
        }

        Set<Integer> remoteIds = new HashSet<>();
        Map<String, Purchase> remoteByUuid = new HashMap<>();

        for (Purchase r : remoteRows) {
            remoteIds.add(r.getRemoteId());
            if (r.getClientUuid() != null) remoteByUuid.put(r.getClientUuid(), r);

            Purchase local = localByRemoteId.get(r.getRemoteId());
            if (local == null && r.getClientUuid() != null) {
                local = localByUuid.get(r.getClientUuid());      // our create reached the server, but we never heard back
            }

            if (local == null) {
                store.insertFromRemote(userId, r);                // added on another device
                result.pulled++;
            } else if (SyncStatus.PENDING_DELETE.equals(local.getSyncStatus())) {
                continue;                                         // we are deleting it: do not bring it back
            } else if (local.getRemoteId() == 0) {
                store.linkToRemote(local.getId(), r.getRemoteId());
            } else if (SyncStatus.SYNCED.equals(local.getSyncStatus()) && differs(local, r)) {
                store.overwriteFromRemote(local.getId(), r);
                result.pulled++;
            }
        }

        // Rows the server no longer has were deleted on another device
        for (Purchase local : rows) {
            if (local.getRemoteId() != 0 && !remoteIds.contains(local.getRemoteId())) {
                store.deleteRow(local.getId());
                result.pulled++;
            }
        }

        // Rows deleted on the phone BEFORE we ever learned their server id: the server may still have them
        for (Purchase local : rows) {
            if (!SyncStatus.PENDING_DELETE.equals(local.getSyncStatus()) || local.getRemoteId() != 0) continue;

            Purchase onServer = local.getClientUuid() == null ? null : remoteByUuid.get(local.getClientUuid());
            if (onServer != null) {
                try {
                    remote.deletePurchase(onServer.getRemoteId());
                } catch (ApiException e) {
                    if (!e.isNotFound()) {
                        SyncSupport.skipOrAbort(e, result);
                        continue;
                    }
                }
            }
            store.deleteRow(local.getId());
        }
    }

    private static boolean differs(Purchase a, Purchase b) {
        return !SyncSupport.eq(a.getDescription(), b.getDescription())
                || !SyncSupport.eq(a.getDate(), b.getDate())
                || Double.compare(a.getAmount(), b.getAmount()) != 0;
    }
}
