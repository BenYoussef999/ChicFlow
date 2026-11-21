package com.chicflow.tunisia.reminders;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.TimeZone;

/**
 * Arms (or cancels) the next reminder alarm. One alarm at a time: when it fires, ReminderReceiver arms the next one.
 * The alarm is "inexact" (it may be a few minutes late, which is fine for a reminder): that kind needs no special
 * permission on any Android version and saves battery. It survives Doze (setAndAllowWhileIdle) but not a reboot,
 * a time change or an app update: BootReceiver re-arms it then, and the app arms it at every start.
 */
public final class ReminderScheduler {

    static final String EXTRA_SCHEDULED_AT = "scheduled_at";
    private static final int REQUEST_CODE = 4242;

    private ReminderScheduler() { }

    /** Arms the next reminder when the user has them on, cancels it otherwise. Safe to call at any time. */
    public static void schedule(Context context) {
        Context app = context.getApplicationContext();
        ReminderSettings settings = new ReminderSettings(app);
        if (!settings.isEnabled()) {
            cancel(app);
            return;
        }
        AlarmManager alarms = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;

        long at = ReminderTime.nextTrigger(System.currentTimeMillis(), settings.getHour(), settings.getMinute(), TimeZone.getDefault());
        PendingIntent pending = pendingIntent(app, at, PendingIntent.FLAG_UPDATE_CURRENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
        } else {
            alarms.set(AlarmManager.RTC_WAKEUP, at, pending);
        }
    }

    public static void cancel(Context context) {
        Context app = context.getApplicationContext();
        AlarmManager alarms = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        PendingIntent existing = pendingIntent(app, 0, PendingIntent.FLAG_NO_CREATE);
        if (existing != null) {
            alarms.cancel(existing);
            existing.cancel();
        }
    }

    private static PendingIntent pendingIntent(Context app, long scheduledAt, int flag) {
        Intent intent = new Intent(app, ReminderReceiver.class);
        intent.putExtra(EXTRA_SCHEDULED_AT, scheduledAt);
        return PendingIntent.getBroadcast(app, REQUEST_CODE, intent, flag | PendingIntent.FLAG_IMMUTABLE);
    }
}
