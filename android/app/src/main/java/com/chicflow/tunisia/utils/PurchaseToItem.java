package com.chicflow.tunisia.utils;

import com.chicflow.tunisia.models.ClothingItem;

/**
 * "Also add it to my wardrobe": turns what the user typed for a purchase into a wardrobe item.
 * The purchase keeps its own description (up to 150 characters) but a clothing name is limited to 100,
 * so the name is cleaned and shortened here, and the server never refuses the item.
 * Plain Java, tested on a computer (including against the real server).
 */
public final class PurchaseToItem {

    private PurchaseToItem() { }

    /** Same limit as the server (clothes/create.php). */
    public static final int MAX_NAME = 100;

    /**
     * @param description the purchase's description
     * @param amount      the price paid: it becomes the item's price
     * @param date        yyyy-MM-dd: it becomes the item's date added
     * @param categoryKey one of ClothingOptions.CATEGORY_KEYS
     * @param color       one of ClothingOptions.COLOR_NAMES
     */
    public static ClothingItem toWardrobeItem(String description, double amount, String date, String categoryKey, String color) {
        return new ClothingItem(0, clothingName(description), categoryKey, color, amount, null, date);
    }

    /** One line, no double spaces, at most 100 characters (never cutting an emoji in half). */
    static String clothingName(String description) {
        String name = description == null ? "" : description.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        if (name.codePointCount(0, name.length()) > MAX_NAME) {
            name = name.substring(0, name.offsetByCodePoints(0, MAX_NAME)).trim();
        }
        return name;
    }
}
