package com.chicflow.tunisia.network;

import com.chicflow.tunisia.models.Purchase;

import org.json.JSONException;
import org.json.JSONObject;

/** Purchase <-> the JSON used by the PHP API (see backend/API.md). */
public final class PurchaseJson {

    private PurchaseJson() { }

    /** Server JSON -> purchase (remoteId = the server's id). */
    public static Purchase fromJson(JSONObject o) {
        Purchase purchase = new Purchase(
                0,
                o.optString("description", ""),
                o.optDouble("amount", 0),
                o.optString("purchase_date", ""));
        purchase.setRemoteId(o.optInt("id", 0));
        purchase.setClientUuid(o.isNull("client_uuid") ? null : o.optString("client_uuid"));
        return purchase;
    }

    /** Body of budget/purchase_add.php */
    public static JSONObject toCreateJson(Purchase purchase) {
        JSONObject o = new JSONObject();
        try {
            o.put("description", purchase.getDescription());
            o.put("amount", purchase.getAmount());
            o.put("purchase_date", purchase.getDate());
            o.put("client_uuid", purchase.getClientUuid());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return o;
    }
}
