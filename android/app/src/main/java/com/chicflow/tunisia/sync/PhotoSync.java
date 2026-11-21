package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.PhotoRow;
import com.chicflow.tunisia.network.ApiException;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Synchronises the photos of the clothes. Runs AFTER the clothes themselves (it needs their server ids and the
 * photo_url the server shows). The items table keeps the server's photo_url; our own table (PhotoStore) keeps
 * the picture file and what we know about the server:
 *
 *   pending_upload : the user chose a picture  -> send it once the item exists on the server
 *   pending_remove : the user removed it       -> tell the server
 *   synced         : same picture on both sides; syncedUrl = the server's photo_url when they matched
 *
 * Then pictures that exist on the server but not on this phone (another phone, a reinstall) are downloaded,
 * and when the server's picture changed (photo_url different from syncedUrl) the new one is downloaded.
 * Rules: a network, login or server error stops the sync (nothing is lost, it is retried later); a refusal for
 * ONE picture (too large, not found) drops that picture only, so the same failure is not repeated for ever.
 */
public class PhotoSync {

    private final LocalStore items;
    private final PhotoStore store;
    private final PhotoApi api;

    public PhotoSync(LocalStore items, PhotoStore store, PhotoApi api) {
        this.items = items;
        this.store = store;
        this.api = api;
    }

    public void sync(int userId) throws ApiException {
        Map<Integer, ClothingItem> byLocalId = new HashMap<>();
        for (ClothingItem item : items.getAllRows(userId)) byLocalId.put(item.getId(), item);

        removeOrphans(userId, byLocalId);
        Set<Integer> changedNow = push(userId, byLocalId);
        pull(userId, byLocalId, changedNow);
    }

    // ------------------------------------------------------------------ 1. photos of items that no longer exist

    private void removeOrphans(int userId, Map<Integer, ClothingItem> byLocalId) {
        for (PhotoRow row : store.getRows(userId)) {
            ClothingItem item = byLocalId.get(row.getLocalId());
            if (item == null || SyncStatus.PENDING_DELETE.equals(item.getSyncStatus())) {
                forget(userId, row);
            }
        }
    }

    // ------------------------------------------------------------------ 2. what the user changed

    /** @return the local ids of the items whose picture was just sent or removed on the server */
    private Set<Integer> push(int userId, Map<Integer, ClothingItem> byLocalId) throws ApiException {
        Set<Integer> changed = new HashSet<>();
        for (PhotoRow row : store.getRows(userId)) {
            ClothingItem item = byLocalId.get(row.getLocalId());
            if (item == null) continue;                              // removed above

            if (PhotoRow.PENDING_UPLOAD.equals(row.getState())) {
                if (item.getRemoteId() <= 0) continue;                // the item is not on the server yet: next time
                File file = store.fileFor(row.getFile());
                if (!file.isFile()) {                                 // the picture file is gone: nothing to send
                    store.delete(userId, row.getLocalId());
                    continue;
                }
                try {
                    String url = api.upload(item.getRemoteId(), file);
                    store.upsert(userId, row.getLocalId(), row.getFile(), PhotoRow.SYNCED, url);
                    changed.add(row.getLocalId());
                } catch (ApiException e) {
                    if (mustStop(e)) throw e;
                    forget(userId, row);                              // refused (413, 422, 404...): drop this picture only
                }
            } else if (PhotoRow.PENDING_REMOVE.equals(row.getState())) {
                if (item.getRemoteId() > 0) {
                    try {
                        api.delete(item.getRemoteId());
                    } catch (ApiException e) {
                        if (mustStop(e)) throw e;                     // any other refusal: the server has nothing to remove
                    }
                }
                store.delete(userId, row.getLocalId());
                changed.add(row.getLocalId());
            }
        }
        return changed;
    }

    // ------------------------------------------------------------------ 3. what changed on the server

    private void pull(int userId, Map<Integer, ClothingItem> byLocalId, Set<Integer> changedNow) throws ApiException {
        Map<Integer, PhotoRow> rows = new HashMap<>();
        for (PhotoRow row : store.getRows(userId)) rows.put(row.getLocalId(), row);

        for (ClothingItem item : byLocalId.values()) {
            // only trust the server's photo_url of an item that is fully synced (otherwise it may be out of date)
            if (!SyncStatus.SYNCED.equals(item.getSyncStatus()) || item.getRemoteId() <= 0) continue;
            if (changedNow.contains(item.getId())) continue;          // just changed on the server: the next sync brings the new photo_url

            PhotoRow row = rows.get(item.getId());
            if (row != null && !PhotoRow.SYNCED.equals(row.getState())) continue;     // a change of the user is waiting

            String serverUrl = item.getPhotoUrl();
            boolean serverHasPhoto = serverUrl != null && !serverUrl.isEmpty();

            if (serverHasPhoto) {
                boolean upToDate = row != null && serverUrl.equals(row.getSyncedUrl()) && store.fileFor(row.getFile()).isFile();
                if (!upToDate) download(userId, item, row, serverUrl);
            } else if (row != null) {
                forget(userId, row);                                  // the photo was removed on another device
            }
        }
    }

    private void download(int userId, ClothingItem item, PhotoRow old, String serverUrl) throws ApiException {
        String name = store.newFileName(userId);
        File dest = store.fileFor(name);
        try {
            api.download(item.getRemoteId(), dest);
        } catch (ApiException e) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            if (mustStop(e)) throw e;
            return;                                                   // 404 and such: try again at the next sync
        }
        if (old != null && !old.getFile().isEmpty() && !old.getFile().equals(name)) {
            //noinspection ResultOfMethodCallIgnored
            store.fileFor(old.getFile()).delete();
        }
        store.upsert(userId, item.getId(), name, PhotoRow.SYNCED, serverUrl);
    }

    // ------------------------------------------------------------------ helpers

    /** Deletes the row and its picture file. */
    private void forget(int userId, PhotoRow row) {
        if (!row.getFile().isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            store.fileFor(row.getFile()).delete();
        }
        store.delete(userId, row.getLocalId());
    }

    /** No answer, expired login or server trouble: stop, everything is retried at the next sync. */
    private static boolean mustStop(ApiException e) {
        return e.isNetworkError() || e.isAuthError() || e.isServerError();
    }
}
