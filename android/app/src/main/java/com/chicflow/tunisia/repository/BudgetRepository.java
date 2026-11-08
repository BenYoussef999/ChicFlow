package com.chicflow.tunisia.repository;

import android.content.Context;

import com.chicflow.tunisia.db.BudgetDao;
import com.chicflow.tunisia.db.DatabaseHelper;
import com.chicflow.tunisia.db.PurchaseDao;
import com.chicflow.tunisia.models.Purchase;
import com.chicflow.tunisia.sync.SyncManager;
import com.chicflow.tunisia.utils.SessionManager;

import java.util.List;
import java.util.UUID;

/**
 * THE ONLY place where the screens read or write the monthly budgets and the purchases.
 * A month is a text like "2026-10".
 *
 * Data lives in SQLite (so the app works offline). Every change is saved locally first and marked
 * as "pending"; the SyncManager then sends it to the server in the background.
 * Every call only sees the data of the logged-in user.
 *
 * The total spent is CALCULATED from the purchases (same formula as the server), never stored.
 */
public class BudgetRepository {

    private static BudgetRepository instance;

    private final BudgetDao budgetDao;
    private final PurchaseDao purchaseDao;
    private final SessionManager session;

    public static synchronized void init(Context context) {
        if (instance == null) {
            instance = new BudgetRepository(context.getApplicationContext());
        }
    }

    public static synchronized BudgetRepository getInstance() {
        if (instance == null) {
            throw new IllegalStateException("BudgetRepository.init() was not called (see ChicFlowApp)");
        }
        return instance;
    }

    private BudgetRepository(Context context) {
        DatabaseHelper database = DatabaseHelper.getInstance(context);
        this.budgetDao = new BudgetDao(database);
        this.purchaseDao = new PurchaseDao(database);
        this.session = new SessionManager(context);
    }

    private int userId() {
        return session.getUserId();
    }

    /** The budget of a month, or null if none was set. */
    public Double getBudget(String month) {
        return budgetDao.getAmount(userId(), month);
    }

    /** Saves the budget of a month locally, then syncs. */
    public void setBudget(String month, double amount) {
        budgetDao.setAmount(userId(), month, toCents(amount));
        SyncManager.getInstance().requestSync();
    }

    /** Purchases of a month, newest first. */
    public List<Purchase> purchasesForMonth(String month) {
        return purchaseDao.forMonth(userId(), month);
    }

    /** Total spent in a month: calculated, never stored. */
    public double totalSpent(String month) {
        return purchaseDao.totalForMonth(userId(), month);
    }

    /** Saves a new purchase locally, then syncs. Sets the purchase's id. */
    public Purchase addPurchase(Purchase purchase) {
        Purchase toSave = new Purchase(0, purchase.getDescription(), toCents(purchase.getAmount()), purchase.getDate());
        toSave.setClientUuid(UUID.randomUUID().toString());
        purchase.setClientUuid(toSave.getClientUuid());
        purchase.setId(purchaseDao.insert(userId(), toSave));
        SyncManager.getInstance().requestSync();
        return purchase;
    }

    /** Deletes a purchase (by its local id): hidden at once, removed from the server at the next sync. */
    public void deletePurchase(int id) {
        purchaseDao.markDeleted(userId(), id);
        SyncManager.getInstance().requestSync();
    }

    /** The server keeps cents (2 decimals), so the phone does too: both always show the same total. */
    private static double toCents(double amount) {
        return Math.round(amount * 100.0) / 100.0;
    }
}
