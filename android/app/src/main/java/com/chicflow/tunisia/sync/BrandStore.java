package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.models.Brand;

import java.util.List;

/** What the sync engine needs from the local database for the Local Style catalog (real implementation: BrandDao). */
public interface BrandStore {

    /** The whole local copy of the catalog. */
    List<Brand> getAll();

    /** Adds the brand, or replaces it if its id is already there. */
    void upsert(Brand brand);

    void deleteRow(int id);
}
