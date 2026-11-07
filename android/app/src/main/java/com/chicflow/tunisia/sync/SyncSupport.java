package com.chicflow.tunisia.sync;

import com.chicflow.tunisia.network.ApiException;

/** Small rules shared by the three synchronisation phases. */
final class SyncSupport {

    private SyncSupport() { }

    /**
     * A problem with ONE change. If the connection or the login is the problem, stop everything
     * (rethrow). If the server simply refused this change, count it and carry on with the others.
     */
    static void skipOrAbort(ApiException e, SyncResult result) throws ApiException {
        if (e.isAuthError() || e.isNetworkError() || e.isServerError()) {
            throw e;
        }
        result.failed++;
    }

    static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
