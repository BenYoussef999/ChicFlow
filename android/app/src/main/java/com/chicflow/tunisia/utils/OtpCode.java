package com.chicflow.tunisia.utils;

/** The 6-digit code the user types after receiving it by email. Plain Java, tested on a computer. */
public final class OtpCode {

    public static final int LENGTH = 6;

    private OtpCode() { }

    /** Removes spaces and dashes, so a code pasted as "123 456" or "123-456" still works. */
    public static String clean(String typed) {
        if (typed == null) return "";
        return typed.replaceAll("[\\s-]", "");
    }

    /** Exactly 6 digits (the server checks again). */
    public static boolean isValid(String code) {
        if (code == null || code.length() != LENGTH) return false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }
}
