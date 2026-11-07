package com.chicflow.tunisia.network;

import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.models.PlanRow;
import com.chicflow.tunisia.sync.RemoteApi;
import com.chicflow.tunisia.sync.SyncStatus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** RemoteApi for the PHP REST API. Which endpoints are called, and with what, is decided here. */
public class RestRemoteApi implements RemoteApi {

    private final Transport transport;

    public RestRemoteApi(Transport transport) {
        this.transport = transport;
    }

    // ================================================================= clothes

    @Override
    public ClothingItem createItem(ClothingItem item) throws ApiException {
        JSONObject data = transport.post("clothes/create.php", ItemJson.toCreateJson(item));
        return ItemJson.fromJson(required(data, "item"));
    }

    @Override
    public void updateItem(ClothingItem item) throws ApiException {
        transport.post("clothes/update.php", ItemJson.toUpdateJson(item));
    }

    @Override
    public void deleteItem(int remoteId) throws ApiException {
        transport.post("clothes/delete.php", body("id", remoteId));
    }

    @Override
    public List<ClothingItem> pullItems() throws ApiException {
        JSONArray array = requiredArray(transport.get("clothes/list.php?sort=newest"), "items");
        List<ClothingItem> items = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json != null) items.add(ItemJson.fromJson(json));
        }
        return items;
    }

    // ================================================================= outfits

    @Override
    public Outfit createOutfit(Outfit outfit, List<Integer> serverItemIds) throws ApiException {
        JSONObject data = transport.post("outfits/create.php", OutfitJson.toCreateJson(outfit, serverItemIds));
        return OutfitJson.fromJson(required(data, "outfit"));
    }

    @Override
    public void setFavorite(int remoteId, boolean favorite) throws ApiException {
        JSONObject body = body("id", remoteId);
        try {
            body.put("is_favorite", favorite);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        transport.post("outfits/favorite.php", body);
    }

    @Override
    public void deleteOutfit(int remoteId) throws ApiException {
        transport.post("outfits/delete.php", body("id", remoteId));
    }

    @Override
    public List<Outfit> pullOutfits() throws ApiException {
        JSONArray array = requiredArray(transport.get("outfits/list.php"), "outfits");
        List<Outfit> outfits = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json != null) outfits.add(OutfitJson.fromJson(json));
        }
        return outfits;
    }

    // ================================================================= weekly plan

    @Override
    public void setPlan(int day, int outfitRemoteId) throws ApiException {
        JSONObject body = body("day_of_week", day);
        try {
            body.put("outfit_id", outfitRemoteId);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        transport.post("plan/set.php", body);
    }

    @Override
    public void removePlan(int day) throws ApiException {
        transport.post("plan/remove.php", body("day_of_week", day));
    }

    @Override
    public List<PlanRow> pullPlan() throws ApiException {
        JSONArray array = requiredArray(transport.get("plan/list.php"), "plan");
        List<PlanRow> rows = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json != null) {
                rows.add(new PlanRow(json.optInt("day_of_week"), json.optInt("outfit_id"), SyncStatus.SYNCED, 1));
            }
        }
        return rows;
    }

    // ================================================================= helpers

    private static JSONObject body(String key, int value) {
        JSONObject body = new JSONObject();
        try {
            body.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return body;
    }

    private static JSONObject required(JSONObject data, String key) throws ApiException {
        JSONObject json = data.optJSONObject(key);
        if (json == null) {
            throw new ApiException("Unexpected answer from the server.", -1);
        }
        return json;
    }

    private static JSONArray requiredArray(JSONObject data, String key) throws ApiException {
        JSONArray array = data.optJSONArray(key);
        if (array == null) {
            throw new ApiException("Unexpected answer from the server.", -1);
        }
        return array;
    }
}
