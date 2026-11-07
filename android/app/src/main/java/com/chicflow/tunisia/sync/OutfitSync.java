package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.network.ApiException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 2: outfits. Runs AFTER the clothes, because an outfit is made of clothes and the server
 * needs the SERVER ids of those clothes (the phone numbers them differently).
 *
 *  - A new outfit waits until all its clothes exist on the server.
 *  - An outfit that lost all its clothes is deleted.
 *  - The only thing that can change in an existing outfit is its "favorite" flag.
 */
class OutfitSync {

    private final OutfitStore store;
    private final ItemSync items;
    private final RemoteApi remote;

    OutfitSync(OutfitStore store, ItemSync items, RemoteApi remote) {
        this.store = store;
        this.items = items;
        this.remote = remote;
    }

    /** All outfit rows keyed by LOCAL id (the plan phase needs them). */
    Map<Integer, Outfit> rowsByLocalId(int userId) {
        Map<Integer, Outfit> map = new HashMap<>();
        for (Outfit row : store.getAllRows(userId)) map.put(row.getId(), row);
        return map;
    }

    // ------------------------------------------------------------------ PUSH

    void push(int userId, SyncResult result) throws ApiException {
        // 0) An outfit whose clothes were all deleted is deleted too
        for (Outfit row : store.getAllRows(userId)) {
            if (!SyncStatus.PENDING_DELETE.equals(row.getSyncStatus()) && row.getItemIds().isEmpty()) {
                store.markDeleted(userId, row.getId());
            }
        }

        List<Outfit> rows = store.getAllRows(userId);                         // statuses changed
        Map<Integer, Integer> serverItemIds = items.remoteIdsByLocal(userId); // clothes were synced just before

        for (Outfit row : rows) {
            if (SyncStatus.PENDING_CREATE.equals(row.getSyncStatus())) pushCreate(row, serverItemIds, result);
        }
        for (Outfit row : rows) {
            if (SyncStatus.PENDING_UPDATE.equals(row.getSyncStatus())) pushFavorite(row, serverItemIds, result);
        }
        for (Outfit row : rows) {
            if (SyncStatus.PENDING_DELETE.equals(row.getSyncStatus()) && row.getRemoteId() != 0) pushDelete(row, result);
        }
    }

    private void pushCreate(Outfit row, Map<Integer, Integer> serverItemIds, SyncResult result) throws ApiException {
        List<Integer> remoteIds = new ArrayList<>();
        for (int localItemId : row.getItemIds()) {
            Integer remoteId = serverItemIds.get(localItemId);
            if (remoteId == null || remoteId == 0) {
                return;            // one of its clothes is not on the server yet: try again at the next sync
            }
            remoteIds.add(remoteId);
        }
        try {
            Outfit created = remote.createOutfit(row, remoteIds);
            store.markCreated(row.getId(), row.getVersion(), created.getRemoteId());
            result.pushed++;
        } catch (ApiException e) {
            SyncSupport.skipOrAbort(e, result);
        }
    }

    private void pushFavorite(Outfit row, Map<Integer, Integer> serverItemIds, SyncResult result) throws ApiException {
        if (row.getRemoteId() == 0) {
            pushCreate(row, serverItemIds, result);
            return;
        }
        try {
            remote.setFavorite(row.getRemoteId(), row.isFavorite());
            store.markUpdated(row.getId(), row.getVersion());
            result.pushed++;
        } catch (ApiException e) {
            if (e.isNotFound()) {              // deleted on another device: the server wins
                store.deleteRow(row.getId());
                result.pulled++;
            } else {
                SyncSupport.skipOrAbort(e, result);
            }
        }
    }

    private void pushDelete(Outfit row, SyncResult result) throws ApiException {
        try {
            remote.deleteOutfit(row.getRemoteId());
        } catch (ApiException e) {
            if (!e.isNotFound()) {
                SyncSupport.skipOrAbort(e, result);
                return;
            }
        }
        store.deleteRow(row.getId());
        result.pushed++;
    }

    // ------------------------------------------------------------------ PULL

    void pull(int userId, SyncResult result) throws ApiException {
        List<Outfit> remoteOutfits = remote.pullOutfits();
        List<Outfit> rows = store.getAllRows(userId);
        Map<Integer, Integer> localItemByRemote = items.localIdsByRemote(userId);

        Map<Integer, Outfit> localByRemoteId = new HashMap<>();
        Map<String, Outfit> localByUuid = new HashMap<>();
        for (Outfit row : rows) {
            if (row.getRemoteId() != 0) localByRemoteId.put(row.getRemoteId(), row);
            if (row.getClientUuid() != null) localByUuid.put(row.getClientUuid(), row);
        }

        Set<Integer> remoteIds = new HashSet<>();
        Map<String, Outfit> remoteByUuid = new HashMap<>();

        for (Outfit r : remoteOutfits) {
            remoteIds.add(r.getRemoteId());
            if (r.getClientUuid() != null) remoteByUuid.put(r.getClientUuid(), r);

            // The server lists its item ids; the phone needs its own
            List<Integer> localItemIds = new ArrayList<>();
            for (int serverItemId : r.getItemIds()) {
                Integer local = localItemByRemote.get(serverItemId);
                if (local != null) localItemIds.add(local);
            }

            Outfit local = localByRemoteId.get(r.getRemoteId());
            if (local == null && r.getClientUuid() != null) {
                local = localByUuid.get(r.getClientUuid());     // our create reached the server, answer lost
            }

            if (local == null) {
                if (!localItemIds.isEmpty()) {                   // created on another device
                    store.insertFromRemote(userId, r, localItemIds);
                    result.pulled++;
                }
            } else if (SyncStatus.PENDING_DELETE.equals(local.getSyncStatus())) {
                continue;
            } else if (local.getRemoteId() == 0) {
                store.linkToRemote(local.getId(), r.getRemoteId());
            } else if (SyncStatus.SYNCED.equals(local.getSyncStatus())) {
                if (!localItemIds.isEmpty() && differs(local, r, localItemIds)) {
                    store.overwriteFromRemote(local.getId(), local.getVersion(), r, localItemIds);
                    result.pulled++;
                }
            }
        }

        // Outfits the server no longer has were deleted on another device
        for (Outfit local : rows) {
            if (local.getRemoteId() != 0 && !remoteIds.contains(local.getRemoteId())) {
                store.deleteRow(local.getId());
                result.pulled++;
            }
        }

        // Outfits deleted on the phone before we learned their server id
        for (Outfit local : rows) {
            if (!SyncStatus.PENDING_DELETE.equals(local.getSyncStatus()) || local.getRemoteId() != 0) continue;

            Outfit onServer = local.getClientUuid() == null ? null : remoteByUuid.get(local.getClientUuid());
            if (onServer != null) {
                try {
                    remote.deleteOutfit(onServer.getRemoteId());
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

    private static boolean differs(Outfit local, Outfit remote, List<Integer> remoteAsLocalItemIds) {
        return !SyncSupport.eq(local.getName(), remote.getName())
                || !SyncSupport.eq(local.getOccasion(), remote.getOccasion())
                || !SyncSupport.eq(local.getExplanation(), remote.getExplanation())
                || !SyncSupport.eq(local.getSource(), remote.getSource())
                || local.isFavorite() != remote.isFavorite()
                || !new HashSet<>(local.getItemIds()).equals(new HashSet<>(remoteAsLocalItemIds));
    }
}
