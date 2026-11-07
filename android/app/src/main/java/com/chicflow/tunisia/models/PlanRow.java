package com.chicflow.tunisia.models;

/**
 * One day of the weekly plan: day (1 = Monday ... 7 = Sunday) -> outfit.
 * outfitId is a LOCAL outfit id on the phone, and a SERVER outfit id in rows that come from the server.
 */
public class PlanRow {

    private final int day;
    private final int outfitId;
    private final String syncStatus;     // synced, pending_set, pending_remove
    private final int version;

    public PlanRow(int day, int outfitId, String syncStatus, int version) {
        this.day = day;
        this.outfitId = outfitId;
        this.syncStatus = syncStatus;
        this.version = version;
    }

    public int getDay() { return day; }
    public int getOutfitId() { return outfitId; }
    public String getSyncStatus() { return syncStatus; }
    public int getVersion() { return version; }
}
