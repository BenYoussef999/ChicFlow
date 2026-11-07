package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.network.ApiException;

/**
 * Synchronises everything between SQLite (phone) and MySQL (server), in this order:
 *
 *    1. clothes   (push, then pull)
 *    2. outfits   (push, then pull)   needs the server ids of the clothes
 *    3. the weekly plan (push, then pull)   needs the server ids of the outfits
 *
 * Rules worth knowing:
 *  - If the connection fails, the sync stops and every change stays pending. Nothing is lost.
 *  - If the server refuses ONE change (validation error), the others still go through.
 *  - A change that depends on something not yet on the server simply waits for the next sync.
 *  - "Create" is safe to repeat: the server recognises the client_uuid and returns the existing row.
 *  - If the same thing was changed on two devices, the last one to sync wins.
 *  - Must run on a background thread (it blocks while waiting for the network).
 */
public class SyncEngine {

    private final ItemSync items;
    private final OutfitSync outfits;
    private final PlanSync plan;

    public SyncEngine(LocalStore itemStore, OutfitStore outfitStore, PlanStore planStore, RemoteApi remote) {
        this.items = new ItemSync(itemStore, remote);
        this.outfits = new OutfitSync(outfitStore, items, remote);
        this.plan = new PlanSync(planStore, outfits, remote);
    }

    public SyncResult sync(int userId) {
        SyncResult result = new SyncResult();
        try {
            items.push(userId, result);
            items.pull(userId, result);

            outfits.push(userId, result);
            outfits.pull(userId, result);

            plan.push(userId, result);
            plan.pull(userId, result);

            result.completed = true;
        } catch (ApiException e) {
            result.message = e.getMessage();
            if (e.isAuthError()) {
                result.authExpired = true;
            } else {
                result.offline = true;
            }
        }
        return result;
    }
}
