package com.chicflow.tunisia.reminders;

import com.chicflow.tunisia.utils.WeekDays;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * The date maths of the reminders, free of Android classes (tested on a computer).
 * A reminder fires every day at the chosen time and talks about the outfit planned for the NEXT day
 * ("the evening before"). The weekly plan repeats every week, so only the weekday matters.
 */
public final class ReminderTime {

    private ReminderTime() { }

    /** The next moment (strictly after "now") when the clock shows hour:minute. */
    public static long nextTrigger(long nowMillis, int hour, int minute, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(nowMillis);
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= nowMillis) {
            c.add(Calendar.DAY_OF_YEAR, 1);
        }
        return c.getTimeInMillis();
    }

    /**
     * The day of the week (1 = Monday ... 7 = Sunday) the reminder is about: the day AFTER the one it fires on.
     * It uses the time the reminder was SCHEDULED for, not the time it actually fired, so a reminder set for
     * 23:55 that Android delivers at 00:03 still talks about the right day.
     */
    public static int targetDay(long scheduledMillis, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(scheduledMillis);
        c.add(Calendar.DAY_OF_YEAR, 1);
        return WeekDays.fromCalendar(c.get(Calendar.DAY_OF_WEEK));
    }
}
