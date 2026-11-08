package com.chicflow.tunisia.network;

import com.chicflow.tunisia.models.Brand;

import org.json.JSONException;
import org.json.JSONObject;

/** Brand <-> the JSON used by the PHP API (see backend/API.md). */
public final class BrandJson {

    private BrandJson() { }

    /** Server JSON -> brand. The server's null price range / website become "" (what Brand uses for "none"). */
    public static Brand fromJson(JSONObject o) {
        return new Brand(
                o.optInt("id", 0),
                o.optString("name", ""),
                o.optString("category", ""),
                text(o, "price_range"),
                text(o, "website_url"));
    }

    /** Body of brands/save.php (administrators only). */
    public static JSONObject toSaveJson(Brand brand) {
        JSONObject o = new JSONObject();
        try {
            if (brand.getId() != 0) o.put("id", brand.getId());
            o.put("name", brand.getName());
            o.put("category", brand.getCategory());
            o.put("price_range", brand.getPriceRange());
            o.put("website_url", brand.getWebsiteUrl());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return o;
    }

    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "");
    }
}
