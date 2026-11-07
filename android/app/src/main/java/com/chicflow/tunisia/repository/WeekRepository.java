package com.chicflow.tunisia.repository;

import android.content.Context;

import com.chicflow.tunisia.db.DatabaseHelper;
import com.chicflow.tunisia.db.PlanDao;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.sync.SyncManager;
import com.chicflow.tunisia.utils.SessionManager;

/**
 * THE ONLY place where the screens read or write the weekly plan: day (1 = Monday ... 7 = Sunday) -> outfit.
 * One outfit per day. Saved in SQLite first, then synchronised in the background.
 */
public class WeekRepository {

    private static WeekRepository instance;

    private final PlanDao dao;
    private final SessionManager session;

    public static synchronized void init(Context context) {
        if (instance == null) {
            instance = new WeekRepository(context.getApplicationContext());
        }
    }

    public static synchronized WeekRepository getInstance() {
        if (instance == null) {
            throw new IllegalStateException("WeekRepository.init() was not called (see ChicFlowApp)");
        }
        return instance;
    }

    private WeekRepository(Context context) {
        this.dao = new PlanDao(DatabaseHelper.getInstance(context));
        this.session = new SessionManager(context);
    }

    private int userId() {
        return session.getUserId();
    }

    /** The outfit planned for a day, or null. */
    public Outfit getPlannedOutfit(int day) {
        int outfitId = dao.getVisibleOutfitId(userId(), day);
        return outfitId == 0 ? null : OutfitRepository.getInstance().getById(outfitId);
    }

    /** Plans an outfit (LOCAL id) for a day, replacing what was planned. */
    public void setPlan(int day, int outfitId) {
        dao.setDay(userId(), day, outfitId);
        SyncManager.getInstance().requestSync();
    }

    public void removePlan(int day) {
        dao.removeDay(userId(), day);
        SyncManager.getInstance().requestSync();
    }

    /** Number of days (0 to 7) that have an outfit. */
    public int plannedCount() {
        return dao.countVisible(userId());
    }
}
