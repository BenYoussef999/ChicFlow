package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.models.PlanRow;
import com.chicflow.tunisia.network.ApiException;

import java.util.List;

/** What the sync engine needs from the server. Real implementation: RestRemoteApi. All calls BLOCK. */
public interface RemoteApi {

    // ---------------------------------------------------------------- clothes
    /** Sends a new item (with its clientUuid). Returns the server's version, with remoteId set. */
    ClothingItem createItem(ClothingItem item) throws ApiException;

    /** Sends the new values of an item that has a remoteId. */
    void updateItem(ClothingItem item) throws ApiException;

    void deleteItem(int remoteId) throws ApiException;

    /** All items of the logged-in user, as the server has them. */
    List<ClothingItem> pullItems() throws ApiException;

    // ---------------------------------------------------------------- outfits
    /** Sends a new outfit; serverItemIds = its clothes as SERVER ids. Returns the server's version. */
    Outfit createOutfit(Outfit outfit, List<Integer> serverItemIds) throws ApiException;

    void setFavorite(int remoteId, boolean favorite) throws ApiException;

    void deleteOutfit(int remoteId) throws ApiException;

    /** All outfits of the user. Outfit.getItemIds() = SERVER item ids. */
    List<Outfit> pullOutfits() throws ApiException;

    // ---------------------------------------------------------------- weekly plan
    /** Plan the outfit (SERVER id) for a day. Replaces what was planned. */
    void setPlan(int day, int outfitRemoteId) throws ApiException;

    void removePlan(int day) throws ApiException;

    /** PlanRow.getOutfitId() = SERVER outfit id. */
    List<PlanRow> pullPlan() throws ApiException;
}
