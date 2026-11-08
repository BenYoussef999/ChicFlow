package com.chicflow.tunisia.repository;

import android.content.Context;

import com.chicflow.tunisia.db.BrandDao;
import com.chicflow.tunisia.db.DatabaseHelper;
import com.chicflow.tunisia.models.Brand;
import com.chicflow.tunisia.network.ApiClient;
import com.chicflow.tunisia.network.BrandJson;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * THE ONLY place where the Local Style screen reads or changes the brand catalog.
 *
 * Reading: from the phone's SQLite copy (so the catalog also shows offline). The SyncManager keeps
 * that copy equal to the server's list.
 *
 * Changing (administrators only): the catalog is shared by every user, so a change goes DIRECTLY to
 * the server (it needs a connection). When the server accepts it, the local copy is updated at once.
 *
 * The catalog starts EMPTY on purpose: brands, prices and links must be real, so an administrator adds them.
 */
public class BrandRepository {

    /** Answer of an add / delete, delivered on the main thread. */
    public interface Result {
        void onSuccess();

        void onError(String message);
    }

    private static BrandRepository instance;

    private final BrandDao dao;
    private final ApiClient api;

    public static synchronized void init(Context context) {
        if (instance == null) {
            instance = new BrandRepository(context.getApplicationContext());
        }
    }

    public static synchronized BrandRepository getInstance() {
        if (instance == null) {
            throw new IllegalStateException("BrandRepository.init() was not called (see ChicFlowApp)");
        }
        return instance;
    }

    private BrandRepository(Context context) {
        this.dao = new BrandDao(DatabaseHelper.getInstance(context));
        this.api = ApiClient.getInstance(context);
    }

    /** All brands, A to Z. */
    public List<Brand> getAll() {
        return dao.getAll();
    }

    /** Administrators only (the server answers 403 to anybody else). Needs a connection. */
    public void add(Brand brand, Result result) {
        api.post("brands/save.php", BrandJson.toSaveJson(brand), new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                JSONObject saved = data.optJSONObject("brand");
                if (saved != null) dao.upsert(BrandJson.fromJson(saved));
                result.onSuccess();
            }

            @Override
            public void onError(String message, int httpStatus) {
                result.onError(message);
            }
        });
    }

    /** Administrators only. A brand the server no longer has (404) is simply removed from the phone too. */
    public void delete(int id, Result result) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        api.post("brands/delete.php", body, new ApiClient.Callback() {
            @Override
            public void onSuccess(JSONObject data) {
                dao.deleteRow(id);
                result.onSuccess();
            }

            @Override
            public void onError(String message, int httpStatus) {
                if (httpStatus == 404) {
                    dao.deleteRow(id);
                    result.onSuccess();
                } else {
                    result.onError(message);
                }
            }
        });
    }
}
