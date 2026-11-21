package com.chicflow.tunisia.network;

import org.json.JSONObject;

/**
 * What the server says after register.php or resend_otp.php when the email must be confirmed with a code.
 * Plain Java (no Android classes), tested on a computer with a real server answer.
 */
public final class VerificationInfo {

    public static final int DEFAULT_RETRY_SECONDS = 60;

    public final String email;
    public final boolean emailSent;       // false = the server could not send the email: the user can ask again
    public final int retryAfterSeconds;   // how long before a new code can be requested
    public final int expiresInMinutes;

    private VerificationInfo(String email, boolean emailSent, int retryAfterSeconds, int expiresInMinutes) {
        this.email = email;
        this.emailSent = emailSent;
        this.retryAfterSeconds = retryAfterSeconds;
        this.expiresInMinutes = expiresInMinutes;
    }

    /**
     * @param data          the "data" part of register.php's answer
     * @param typedEmail    used when the answer does not repeat the email
     * @return the info, or null when no verification is needed (the answer is a normal login with a token)
     */
    public static VerificationInfo fromRegisterJson(JSONObject data, String typedEmail) {
        if (data == null || !data.optBoolean("verification_required", false)) return null;
        String email = data.optString("email", "");
        return new VerificationInfo(
                email.isEmpty() ? typedEmail : email,
                data.optBoolean("email_sent", false),
                seconds(data.optInt("retry_after", DEFAULT_RETRY_SECONDS)),
                data.optInt("expires_in_minutes", 10));
    }

    /** resend_otp.php: { sent: true, retry_after: n }. Returns the seconds to wait before the next request. */
    public static int retryAfterFromResendJson(JSONObject data) {
        return data == null ? DEFAULT_RETRY_SECONDS : seconds(data.optInt("retry_after", DEFAULT_RETRY_SECONDS));
    }

    /** A countdown between 1 second and 1 hour, whatever the server sends. */
    private static int seconds(int value) {
        if (value < 1) return 1;
        return Math.min(value, 3600);
    }
}
