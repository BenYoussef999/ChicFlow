package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.network.ApiException;

import java.io.File;

/** The three photo calls of the server (api/clothes/photo.php and photo_delete.php). Blocks: background thread only. */
public interface PhotoApi {

    /** Sends the picture of the item with this SERVER id. Returns the opaque photo_url the server now shows. */
    String upload(int remoteItemId, File file) throws ApiException;

    /** Saves the item's picture into dest (404 = the server has none). */
    void download(int remoteItemId, File dest) throws ApiException;

    /** Removes the item's photo on the server (also fine when it has none). */
    void delete(int remoteItemId) throws ApiException;
}
