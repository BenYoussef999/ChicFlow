package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.models.PlanRow;
import com.chicflow.tunisia.network.ApiException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 3: the weekly plan (day -> outfit). Runs AFTER the outfits, because the server needs the
 * SERVER id of the outfit. A day waits until its outfit exists on the server.
 */
class PlanSync {

    private final PlanStore store;
    private final OutfitSync outfits;
    private final RemoteApi remote;

    PlanSync(PlanStore store, OutfitSync outfits, RemoteApi remote) {
        this.store = store;
        this.outfits = outfits;
        this.remote = remote;
    }

    // ------------------------------------------------------------------ PUSH

    void push(int userId, SyncResult result) throws ApiException {
        List<PlanRow> rows = store.getAllRows(userId);
        Map<Integer, Outfit> outfitByLocalId = outfits.rowsByLocalId(userId);

        for (PlanRow row : rows) {
            if (SyncStatus.PLAN_PENDING_SET.equals(row.getSyncStatus())) {
                pushSet(userId, row, outfitByLocalId.get(row.getOutfitId()), result);
            } else if (SyncStatus.PLAN_PENDING_REMOVE.equals(row.getSyncStatus())) {
                pushRemove(userId, row, result);
            }
        }
    }

    private void pushSet(int userId, PlanRow row, Outfit outfit, SyncResult result) throws ApiException {
        boolean outfitGone = outfit == null
                || SyncStatus.PENDING_DELETE.equals(outfit.getSyncStatus())
                || outfit.getItemIds().isEmpty();
        if (outfitGone) {                      // the outfit of that day does not exist any more
            store.deleteIfUnchanged(userId, row.getDay(), row.getVersion());
            return;
        }
        if (outfit.getRemoteId() == 0) {
            return;                            // the outfit is not on the server yet: try again at the next sync
        }
        try {
            remote.setPlan(row.getDay(), outfit.getRemoteId());
            store.markSynced(userId, row.getDay(), row.getVersion());
            result.pushed++;
        } catch (ApiException e) {
            if (e.isNotFound()) {              // the outfit was deleted on the server
                store.deleteIfUnchanged(userId, row.getDay(), row.getVersion());
            } else {
                SyncSupport.skipOrAbort(e, result);
            }
        }
    }

    private void pushRemove(int userId, PlanRow row, SyncResult result) throws ApiException {
        try {
            remote.removePlan(row.getDay());
            store.deleteIfUnchanged(userId, row.getDay(), row.getVersion());
            result.pushed++;
        } catch (ApiException e) {
            SyncSupport.skipOrAbort(e, result);
        }
    }

    // ------------------------------------------------------------------ PULL

    void pull(int userId, SyncResult result) throws ApiException {
        List<PlanRow> remoteRows = remote.pullPlan();
        List<PlanRow> rows = store.getAllRows(userId);

        Map<Integer, PlanRow> localByDay = new HashMap<>();
        for (PlanRow row : rows) localByDay.put(row.getDay(), row);

        Map<Integer, Integer> localOutfitByRemote = new HashMap<>();
        for (Outfit o : outfits.rowsByLocalId(userId).values()) {
            if (o.getRemoteId() != 0) localOutfitByRemote.put(o.getRemoteId(), o.getId());
        }

        Set<Integer> daysOnServer = new HashSet<>();
        for (PlanRow r : remoteRows) {
            daysOnServer.add(r.getDay());
            Integer outfitLocalId = localOutfitByRemote.get(r.getOutfitId());
            PlanRow local = localByDay.get(r.getDay());

            if (outfitLocalId == null) continue;               // an outfit we do not know yet: next time

            if (local == null) {
                store.insertFromRemote(userId, r.getDay(), outfitLocalId);
                result.pulled++;
            } else if (SyncStatus.SYNCED.equals(local.getSyncStatus()) && local.getOutfitId() != outfitLocalId) {
                store.overwriteFromRemote(userId, r.getDay(), local.getVersion(), outfitLocalId);
                result.pulled++;
            }
            // pending rows: our change is newer, it is pushed next time
        }

        // A synced day the server no longer has was cleared on another device (or its outfit was deleted)
        for (PlanRow local : rows) {
            if (SyncStatus.SYNCED.equals(local.getSyncStatus()) && !daysOnServer.contains(local.getDay())) {
                store.deleteRow(userId, local.getDay());
                result.pulled++;
            }
        }
    }
}
