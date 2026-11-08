package com.chicflow.tunisia.db;

import android.database.Cursor;

import com.chicflow.tunisia.models.Brand;
import com.chicflow.tunisia.sync.BrandStore;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the local copy of the Local Style catalog (table "brands").
 * Used by the screen (through BrandRepository) and by the sync engine (as its BrandStore).
 * The SQL itself is in BrandSql.
 */
public class BrandDao implements BrandStore {

    private final DatabaseHelper helper;

    public BrandDao(DatabaseHelper helper) {
        this.helper = helper;
    }

    /** The whole catalog, A to Z. */
    @Override
    public List<Brand> getAll() {
        List<Brand> brands = new ArrayList<>();
        Cursor c = helper.getReadableDatabase().rawQuery(BrandSql.SELECT_ALL, null);
        try {
            while (c.moveToNext()) {
                brands.add(new Brand(c.getInt(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)));
            }
        } finally {
            c.close();
        }
        return brands;
    }

    @Override
    public void upsert(Brand brand) {
        helper.getWritableDatabase().execSQL(BrandSql.UPSERT, new Object[]{
                brand.getId(), brand.getName(), brand.getCategory(), nullToEmpty(brand.getPriceRange()), nullToEmpty(brand.getWebsiteUrl())});
    }

    @Override
    public void deleteRow(int id) {
        helper.getWritableDatabase().execSQL(BrandSql.DELETE_ROW, new Object[]{id});
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }
}
