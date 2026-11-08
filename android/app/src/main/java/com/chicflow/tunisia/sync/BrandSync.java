package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Brand;
import com.chicflow.tunisia.network.ApiException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 6: the Local Style catalog. It is the simplest phase: there is nothing to push
 * (only an administrator changes the catalog, directly on the server), so the phone just
 * makes its copy equal to the server's list.
 */
class BrandSync {

    private final BrandStore store;
    private final RemoteApi remote;

    BrandSync(BrandStore store, RemoteApi remote) {
        this.store = store;
        this.remote = remote;
    }

    void pull(SyncResult result) throws ApiException {
        List<Brand> remoteBrands = remote.pullBrands();

        Map<Integer, Brand> localById = new HashMap<>();
        for (Brand b : store.getAll()) localById.put(b.getId(), b);

        Set<Integer> idsOnServer = new HashSet<>();
        for (Brand r : remoteBrands) {
            idsOnServer.add(r.getId());
            Brand local = localById.get(r.getId());
            if (local == null || differs(local, r)) {
                store.upsert(r);                       // new brand, or changed by an administrator
                result.pulled++;
            }
        }

        for (Brand local : localById.values()) {
            if (!idsOnServer.contains(local.getId())) {
                store.deleteRow(local.getId());        // removed by an administrator
                result.pulled++;
            }
        }
    }

    private static boolean differs(Brand a, Brand b) {
        return !SyncSupport.eq(a.getName(), b.getName())
                || !SyncSupport.eq(a.getCategory(), b.getCategory())
                || !SyncSupport.eq(a.getPriceRange(), b.getPriceRange())
                || !SyncSupport.eq(a.getWebsiteUrl(), b.getWebsiteUrl());
    }
}
