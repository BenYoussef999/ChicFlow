package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.BudgetRow;
import com.chicflow.tunisia.network.ApiException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase 4: the monthly budgets (month -> amount). Nothing depends on them and they need no id
 * translation: a month ("2026-10") is the same on the phone and on the server.
 */
class BudgetSync {

    private final BudgetStore store;
    private final RemoteApi remote;

    BudgetSync(BudgetStore store, RemoteApi remote) {
        this.store = store;
        this.remote = remote;
    }

    // ------------------------------------------------------------------ PUSH

    void push(int userId, SyncResult result) throws ApiException {
        for (BudgetRow row : store.getAllRows(userId)) {
            if (!SyncStatus.BUDGET_PENDING_SET.equals(row.getSyncStatus())) continue;
            try {
                remote.setBudget(row.getMonth(), row.getAmount());
                store.markSynced(userId, row.getMonth(), row.getVersion());
                result.pushed++;
            } catch (ApiException e) {
                SyncSupport.skipOrAbort(e, result);
            }
        }
    }

    // ------------------------------------------------------------------ PULL

    void pull(int userId, SyncResult result) throws ApiException {
        List<BudgetRow> remoteRows = remote.pullBudgets();
        List<BudgetRow> rows = store.getAllRows(userId);          // read AFTER the push: statuses changed

        Map<String, BudgetRow> localByMonth = new HashMap<>();
        for (BudgetRow row : rows) localByMonth.put(row.getMonth(), row);

        Set<String> monthsOnServer = new HashSet<>();
        for (BudgetRow r : remoteRows) {
            monthsOnServer.add(r.getMonth());
            BudgetRow local = localByMonth.get(r.getMonth());

            if (local == null) {
                store.insertFromRemote(userId, r.getMonth(), r.getAmount());      // set on another device
                result.pulled++;
            } else if (SyncStatus.SYNCED.equals(local.getSyncStatus())
                    && Double.compare(local.getAmount(), r.getAmount()) != 0) {
                store.overwriteFromRemote(userId, r.getMonth(), local.getVersion(), r.getAmount());
                result.pulled++;
            }
            // pending rows: our change is newer, it is pushed next time
        }

        // A synced month the server no longer has was removed on the server side
        for (BudgetRow local : rows) {
            if (SyncStatus.SYNCED.equals(local.getSyncStatus()) && !monthsOnServer.contains(local.getMonth())) {
                store.deleteSyncedRow(userId, local.getMonth());
                result.pulled++;
            }
        }
    }
}
