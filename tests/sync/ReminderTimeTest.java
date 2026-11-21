import com.chicflow.tunisia.reminders.ReminderTime;

import java.util.Calendar;
import java.util.TimeZone;

/** Tests of the reminder date maths (no Android). Run by tests/sync/run_sync_tests.sh. */
public class ReminderTimeTest {

    static int passed = 0, failed = 0;
    static final TimeZone TUNIS = TimeZone.getTimeZone("Africa/Tunis");        // UTC+1 all year

    static void check(boolean ok, String label) {
        if (ok) { passed++; System.out.println("  PASS  " + label); }
        else { failed++; System.out.println("  FAIL  " + label); }
    }

    static long at(int y, int mo, int d, int h, int mi, TimeZone z) {
        Calendar c = Calendar.getInstance(z);
        c.clear();
        c.set(y, mo - 1, d, h, mi, 0);
        return c.getTimeInMillis();
    }

    static String show(long t, TimeZone z) {
        Calendar c = Calendar.getInstance(z);
        c.setTimeInMillis(t);
        return String.format("%04d-%02d-%02d %02d:%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    public static void main(String[] args) {
        System.out.println("\n== Next trigger ==");
        // 2026-11-21 is a Saturday
        long now = at(2026, 11, 21, 15, 30, TUNIS);
        check(show(ReminderTime.nextTrigger(now, 20, 0, TUNIS), TUNIS).equals("2026-11-21 20:00"), "before the chosen time: today");
        now = at(2026, 11, 21, 21, 0, TUNIS);
        check(show(ReminderTime.nextTrigger(now, 20, 0, TUNIS), TUNIS).equals("2026-11-22 20:00"), "after the chosen time: tomorrow");
        now = at(2026, 11, 21, 20, 0, TUNIS);
        check(show(ReminderTime.nextTrigger(now, 20, 0, TUNIS), TUNIS).equals("2026-11-22 20:00"), "exactly at the chosen time: tomorrow (never the same instant again)");
        now = at(2026, 12, 31, 23, 59, TUNIS);
        check(show(ReminderTime.nextTrigger(now, 7, 5, TUNIS), TUNIS).equals("2027-01-01 07:05"), "across the end of the year");
        now = at(2028, 2, 28, 22, 0, TUNIS);
        check(show(ReminderTime.nextTrigger(now, 8, 0, TUNIS), TUNIS).equals("2028-02-29 08:00"), "across a leap day");
        long t = ReminderTime.nextTrigger(at(2026, 11, 21, 10, 0, TUNIS), 0, 0, TUNIS);
        check(show(t, TUNIS).equals("2026-11-22 00:00"), "midnight works");
        // a daylight-saving change (Paris, 2026-03-29 02:00 -> 03:00): the clock time stays right
        TimeZone paris = TimeZone.getTimeZone("Europe/Paris");
        t = ReminderTime.nextTrigger(at(2026, 3, 28, 21, 0, paris), 20, 0, paris);
        check(show(t, paris).equals("2026-03-29 20:00"), "the day clocks change: still 20:00 on the clock");

        System.out.println("\n== Day the reminder is about ==");
        // 2026-11-21 = Saturday: the reminder of that evening is about Sunday (7)
        check(ReminderTime.targetDay(at(2026, 11, 21, 20, 0, TUNIS), TUNIS) == 7, "Saturday evening -> Sunday (7)");
        check(ReminderTime.targetDay(at(2026, 11, 22, 20, 0, TUNIS), TUNIS) == 1, "Sunday evening -> Monday (1)");
        check(ReminderTime.targetDay(at(2026, 11, 23, 20, 0, TUNIS), TUNIS) == 2, "Monday evening -> Tuesday (2)");
        check(ReminderTime.targetDay(at(2026, 11, 27, 20, 0, TUNIS), TUNIS) == 6, "Friday evening -> Saturday (6)");
        check(ReminderTime.targetDay(at(2026, 11, 21, 23, 55, TUNIS), TUNIS) == 7, "a 23:55 reminder is still about the next calendar day");
        check(ReminderTime.targetDay(at(2026, 11, 22, 6, 30, TUNIS), TUNIS) == 1, "a MORNING reminder (06:30 Sunday) is about Monday: always the day after");
        // delivered late: the scheduled time decides, not the delivery time
        long scheduled = at(2026, 11, 21, 23, 55, TUNIS);
        check(ReminderTime.targetDay(scheduled, TUNIS) == 7 && ReminderTime.targetDay(scheduled + 10 * 60_000L, TUNIS) == 1,
                "the scheduled time is what counts (a 10-minute-late delivery after midnight would give Monday)");
        // the same instant in another time zone is another calendar day
        long inst = at(2026, 11, 21, 23, 30, TUNIS);
        check(ReminderTime.targetDay(inst, TUNIS) == 7 && ReminderTime.targetDay(inst, TimeZone.getTimeZone("Asia/Tokyo")) == 1,
                "the phone's own time zone decides the day");

        System.out.println("\n" + (failed == 0 ? "ALL " + passed + " REMINDER TIME CHECKS PASSED" : failed + " FAILED, " + passed + " passed"));
        if (failed > 0) System.exit(1);
    }
}
