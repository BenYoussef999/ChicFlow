package com.chicflow.tunisia.repository;

import android.content.Context;

import com.chicflow.tunisia.db.DatabaseHelper;
import com.chicflow.tunisia.db.OutfitDao;
import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.sync.SyncManager;
import com.chicflow.tunisia.utils.SessionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * THE ONLY place where the screens read or write outfits.
 * Saved in SQLite first (so it works offline), then synchronised in the background.
 * Every call only sees the outfits of the logged-in user.
 */
public class OutfitRepository {

    private static OutfitRepository instance;

    private final OutfitDao dao;
    private final SessionManager session;

    public static synchronized void init(Context context) {
        if (instance == null) {
            instance = new OutfitRepository(context.getApplicationContext());
        }
    }

    public static synchronized OutfitRepository getInstance() {
        if (instance == null) {
            throw new IllegalStateException("OutfitRepository.init() was not called (see ChicFlowApp)");
        }
        return instance;
    }

    private OutfitRepository(Context context) {
        this.dao = new OutfitDao(DatabaseHelper.getInstance(context));
        this.session = new SessionManager(context);
    }

    private int userId() {
        return session.getUserId();
    }

    /** Saved outfits, newest first. An outfit whose clothes were all deleted is not listed. */
    public List<Outfit> getAll(boolean favoritesOnly) {
        return dao.getVisible(userId(), favoritesOnly);
    }

    public Outfit getById(int id) {
        return dao.getById(userId(), id);
    }

    /** Saves a new outfit (its itemIds are LOCAL clothing item ids), then syncs. Sets the outfit's id. */
    public Outfit add(Outfit outfit) {
        outfit.setClientUuid(UUID.randomUUID().toString());
        outfit.setId(dao.insert(userId(), outfit));
        SyncManager.getInstance().requestSync();
        return outfit;
    }

    public void setFavorite(int id, boolean favorite) {
        dao.setFavorite(userId(), id, favorite);
        SyncManager.getInstance().requestSync();
    }

    public void delete(int id) {
        dao.markDeleted(userId(), id);
        SyncManager.getInstance().requestSync();
    }

    /** The clothing items of an outfit. */
    public List<ClothingItem> itemsOf(Outfit outfit) {
        WardrobeRepository wardrobe = WardrobeRepository.getInstance();
        List<ClothingItem> result = new ArrayList<>();
        for (int itemId : outfit.getItemIds()) {
            ClothingItem item = wardrobe.getById(itemId);
            if (item != null) result.add(item);
        }
        return result;
    }
}
