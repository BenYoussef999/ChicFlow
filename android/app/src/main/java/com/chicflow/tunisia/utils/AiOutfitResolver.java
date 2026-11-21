package com.chicflow.tunisia.utils;

import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.network.AiSuggestion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the AI's answer (SERVER ids) into clothes of the phone, and refuses anything strange.
 * The server already checked the answer; the app checks it again, because it is cheap and the phone is
 * the last line: if one piece is not in the wardrobe (deleted meanwhile, on another device...),
 * the whole suggestion is dropped and the rule-based suggestion is used instead.
 * Plain Java, tested on a computer.
 */
public final class AiOutfitResolver {

    private AiOutfitResolver() { }

    public static final int MIN_ITEMS = 2;
    public static final int MAX_ITEMS = 6;

    /** How many of the clothes does the server know about? (only those can be sent to the AI) */
    public static int countKnownByServer(List<ClothingItem> wardrobe) {
        int n = 0;
        for (ClothingItem item : wardrobe) {
            if (item.getRemoteId() > 0) n++;
        }
        return n;
    }

    /**
     * @return the clothes in the AI's order, or null when the suggestion cannot be used.
     */
    public static List<ClothingItem> resolve(AiSuggestion suggestion, String requestedOccasion, List<ClothingItem> wardrobe) {
        if (suggestion == null || !suggestion.occasion.equals(requestedOccasion)) return null;
        int count = suggestion.serverItemIds.size();
        if (count < MIN_ITEMS || count > MAX_ITEMS) return null;

        Map<Integer, ClothingItem> byServerId = new HashMap<>();
        for (ClothingItem item : wardrobe) {
            if (item.getRemoteId() > 0) byServerId.put(item.getRemoteId(), item);
        }

        List<ClothingItem> result = new ArrayList<>();
        for (int serverId : suggestion.serverItemIds) {
            ClothingItem item = byServerId.get(serverId);
            if (item == null || result.contains(item)) return null;
            result.add(item);
        }
        return result;
    }
}
