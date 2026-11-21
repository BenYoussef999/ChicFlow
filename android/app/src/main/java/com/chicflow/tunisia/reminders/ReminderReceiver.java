package com.chicflow.tunisia.reminders;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.repository.WeekRepository;
import com.chicflow.tunisia.utils.SessionManager;

import java.util.TimeZone;

/** Runs when the reminder alarm fires: arms the next day's alarm, then shows tomorrow's outfit (if one is planned). */
public class ReminderReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        long scheduledAt = intent.getLongExtra(ReminderScheduler.EXTRA_SCHEDULED_AT, System.currentTimeMillis());

        ReminderScheduler.schedule(context);          // first: the chain must never break, whatever happens below

        if (!new SessionManager(context).isLoggedIn()) return;
        if (!new ReminderSettings(context).isEnabled()) return;

        try {
            int day = ReminderTime.targetDay(scheduledAt, TimeZone.getDefault());
            Outfit outfit = WeekRepository.getInstance().getPlannedOutfit(day);
            if (outfit != null) OutfitNotifier.show(context, day, outfit);
        } catch (RuntimeException e) {
            // a problem while reading the plan must not crash the app in the background: skip this reminder
        }
    }
}
