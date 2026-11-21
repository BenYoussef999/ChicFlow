package com.chicflow.tunisia.reminders;

import android.content.Context;
import android.content.SharedPreferences;

import com.chicflow.tunisia.utils.SessionManager;

/** The reminder settings of the logged-in user (kept on the phone, one set per user). Off by default. */
public class ReminderSettings {

    public static final int DEFAULT_HOUR = 20;
    public static final int DEFAULT_MINUTE = 0;

    private final SharedPreferences prefs;
    private final int userId;

    public ReminderSettings(Context context) {
        Context app = context.getApplicationContext();
        prefs = app.getSharedPreferences("chicflow_reminders", Context.MODE_PRIVATE);
        userId = new SessionManager(app).getUserId();
    }

    private String key(String name) {
        return name + "_" + userId;
    }

    public boolean isEnabled() {
        return userId > 0 && prefs.getBoolean(key("enabled"), false);
    }

    public void setEnabled(boolean enabled) {
        if (userId > 0) prefs.edit().putBoolean(key("enabled"), enabled).apply();
    }

    public int getHour() {
        return prefs.getInt(key("hour"), DEFAULT_HOUR);
    }

    public int getMinute() {
        return prefs.getInt(key("minute"), DEFAULT_MINUTE);
    }

    public void setTime(int hour, int minute) {
        if (userId > 0) prefs.edit().putInt(key("hour"), hour).putInt(key("minute"), minute).apply();
    }
}
