package com.chicflow.tunisia.network;

import com.chicflow.tunisia.models.Outfit;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Outfit <-> the JSON used by the PHP API (see backend/API.md). */
public final class OutfitJson {

    private OutfitJson() { }

    /** Server JSON -> outfit. itemIds are SERVER item ids. */
    public static Outfit fromJson(JSONObject o) {
        List<Integer> itemIds = new ArrayList<>();
        JSONArray array = o.optJSONArray("item_ids");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                itemIds.add(array.optInt(i));
            }
        }
        Outfit outfit = new Outfit(0,
                text(o, "name"),
                text(o, "occasion"),
                text(o, "explanation"),
                text(o, "source"),
                o.optBoolean("is_favorite", false),
                itemIds);
        outfit.setRemoteId(o.optInt("id", 0));
        outfit.setClientUuid(text(o, "client_uuid"));
        return outfit;
    }

    /** Body of outfits/create.php (serverItemIds = the clothes as SERVER ids). */
    public static JSONObject toCreateJson(Outfit outfit, List<Integer> serverItemIds) {
        JSONObject o = new JSONObject();
        try {
            JSONArray ids = new JSONArray();
            for (int id : serverItemIds) {
                ids.put(id);
            }
            o.put("name", outfit.getName());
            o.put("occasion", outfit.getOccasion());
            o.put("explanation", outfit.getExplanation() == null ? JSONObject.NULL : outfit.getExplanation());
            o.put("source", outfit.getSource());
            o.put("is_favorite", outfit.isFavorite());
            o.put("item_ids", ids);
            o.put("client_uuid", outfit.getClientUuid());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return o;
    }

    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? null : o.optString(key);
    }
}
