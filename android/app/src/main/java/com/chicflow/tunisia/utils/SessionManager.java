package com.chicflow.tunisia.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.chicflow.tunisia.reminders.ReminderScheduler;

import org.json.JSONObject;

/**
 * Remembers who is logged in (token, id, name, role) using SharedPreferences.
 * Used from stage 2 onward.
 */
public class SessionManager {

    private static final String PREFS = "chicflow_session";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_USER_ID = "user_id";
    private static final String KEY_NAME = "name";
    private static final String KEY_ROLE = "role";

    private final SharedPreferences prefs;
    private final Context appContext;

    public SessionManager(Context context) {
        appContext = context.getApplicationContext();
        prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void saveSession(String token, int userId, String name, String role) {
        prefs.edit()
                .putString(KEY_TOKEN, token)
                .putInt(KEY_USER_ID, userId)
                .putString(KEY_NAME, name)
                .putString(KEY_ROLE, role)
                .apply();
        ReminderScheduler.schedule(appContext);         // this user may already have reminders switched on
    }

    /** Saves the "data" part of a login/register answer: { token, user: {id, name, role...} } */
    public void saveFromAuthResponse(JSONObject data) {
        JSONObject user = data.optJSONObject("user");
        if (user == null) {
            user = new JSONObject();
        }
        saveSession(data.optString("token"), user.optInt("id", -1),
                user.optString("name"), user.optString("role", "user"));
    }

    /** Called after the profile was edited, so the greeting shows the new name. */
    public void updateName(String name) {
        prefs.edit().putString(KEY_NAME, name).apply();
    }

    public String getToken()  { return prefs.getString(KEY_TOKEN, null); }
    public int getUserId()    { return prefs.getInt(KEY_USER_ID, -1); }
    public String getName()   { return prefs.getString(KEY_NAME, ""); }
    public String getRole()   { return prefs.getString(KEY_ROLE, "user"); }

    public boolean isLoggedIn() { return getToken() != null; }
    public boolean isAdmin()    { return "admin".equals(getRole()); }

    public void logout() {
        ReminderScheduler.cancel(appContext);           // no reminders for a logged-out phone
        prefs.edit().clear().apply();
    }
}
