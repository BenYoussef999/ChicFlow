package com.chicflow.tunisia.network;

/**
 * Why the AI suggestion could not be used. The Smart Outfit screen shows the matching sentence next to the
 * rule-based suggestion that replaces it, so the user is never left guessing. Plain Java, tested on a computer.
 */
public enum AiProblem {

    /** Fewer than 2 of the user's clothes are known by the server (the AI can only see synced clothes). */
    NOT_SYNCED,
    /** No connection to the server. */
    OFFLINE,
    /** The server has no AI key (config.php). */
    NOT_CONFIGURED,
    /** The AI is busy, or this user used up his allowance: the server's own sentence says which. */
    BUSY,
    /** Anything else that went wrong on the server or at the AI service. */
    SERVER_ERROR,
    /** The AI answered, but its suggestion cannot be used with the clothes on this phone. */
    BAD_ANSWER;

    /** Maps what ApiClient reports (HTTP status, -1 when there was no connection). */
    public static AiProblem fromHttpStatus(int status) {
        if (status == -1 || status == 0) return OFFLINE;
        if (status == 503) return NOT_CONFIGURED;
        if (status == 429) return BUSY;
        if (status == 422) return NOT_SYNCED;       // the server says: fewer than 2 clothes in the wardrobe
        return SERVER_ERROR;
    }
}
