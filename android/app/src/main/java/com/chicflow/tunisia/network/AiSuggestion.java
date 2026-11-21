package com.chicflow.tunisia.network;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The answer of the server's AI endpoint (ai/suggest.php), read from its JSON.
 * The item ids are SERVER ids: AiOutfitResolver turns them into the phone's own clothes.
 * Plain Java (no Android classes), so it is tested on a computer.
 */
public final class AiSuggestion {

    public final String name;
    public final String occasion;
    public final String explanation;
    public final List<Integer> serverItemIds;

    private AiSuggestion(String name, String occasion, String explanation, List<Integer> serverItemIds) {
        this.name = name;
        this.occasion = occasion;
        this.explanation = explanation;
        this.serverItemIds = serverItemIds;
    }

    /**
     * @param data the "data" part of the server answer: { "suggestion": { name, occasion, item_ids[], explanation, source } }
     * @return the suggestion, or null when the answer does not have the expected shape
     */
    public static AiSuggestion fromJson(JSONObject data) {
        if (data == null) return null;
        JSONObject s = data.optJSONObject("suggestion");
        if (s == null || !"ai".equals(s.optString("source"))) return null;

        JSONArray array = s.optJSONArray("item_ids");
        if (array == null) return null;
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            int id = array.optInt(i, 0);
            if (id <= 0) return null;                 // not a number, or not a valid id
            ids.add(id);
        }

        String name = s.optString("name", "").trim();
        String occasion = s.optString("occasion", "");
        if (name.isEmpty() || occasion.isEmpty()) return null;
        return new AiSuggestion(name, occasion, s.optString("explanation", ""), ids);
    }
}
