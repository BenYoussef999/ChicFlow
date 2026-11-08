package com.chicflow.tunisia.models;

import com.chicflow.tunisia.sync.SyncStatus;

/**
 * A clothing purchase. Matches the MySQL table "purchases".
 * A purchase is never edited: the user adds it or deletes it.
 */
public class Purchase {

    private int id;                  // id on the phone (what the screens use). 0 = not saved yet
    private final String description;
    private final double amount;
    private final String date;       // yyyy-MM-dd

    // --- used by the synchronisation (see docs/SYNC.md)
    private int remoteId;            // id on the server. 0 = the server does not know this purchase yet
    private String clientUuid;       // generated on the phone: lets the server ignore a repeated "create"
    private String syncStatus = SyncStatus.PENDING_CREATE;

    public Purchase(int id, String description, double amount, String date) {
        this.id = id;
        this.description = description;
        this.amount = amount;
        this.date = date;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public String getDescription() { return description; }
    public double getAmount() { return amount; }
    public String getDate() { return date; }

    public int getRemoteId() { return remoteId; }
    public void setRemoteId(int remoteId) { this.remoteId = remoteId; }

    public String getClientUuid() { return clientUuid; }
    public void setClientUuid(String clientUuid) { this.clientUuid = clientUuid; }

    public String getSyncStatus() { return syncStatus; }
    public void setSyncStatus(String syncStatus) { this.syncStatus = syncStatus; }
}
