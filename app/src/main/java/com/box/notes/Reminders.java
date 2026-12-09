package com.box.notes;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Map;

/** Schedules page reminders and the daily writing reminder, and puts them back after a reboot. */
final class Reminders {
    private static final String PREFS = "box_remind";

    private Reminders() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static AlarmManager am(Context c) {
        return (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    }

    static PendingIntent pi(Context c, String id, String title, boolean daily) {
        Intent i = new Intent(c, ReminderReceiver.class);
        i.putExtra("id", id);
        i.putExtra("t", title);
        i.putExtra("daily", daily);
        return PendingIntent.getBroadcast(c, id.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void set(Context c, String id, String title, long when) {
        am(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi(c, id, title, false));
        prefs(c).edit().putString("r:" + id, when + "|" + title).apply();
    }

    static void cancel(Context c, String id) {
        am(c).cancel(pi(c, id, "", false));
        prefs(c).edit().remove("r:" + id).apply();
    }

    static void fired(Context c, String id) {
        prefs(c).edit().remove("r:" + id).apply();
    }

    private static long nextAt(int h, int m) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, h);
        cal.set(Calendar.MINUTE, m);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis() + 1000) cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /** Turn the daily reminder on or off, at hour h and minute m. */
    static void daily(Context c, boolean on, int h, int m) {
        am(c).cancel(pi(c, "daily", "", true));
        prefs(c).edit().putInt("daily", on ? h * 60 + m : -1).apply();
        scheduleDaily(c);
    }

    /** Set the next daily alarm (also called after each one rings). */
    static void scheduleDaily(Context c) {
        int v = prefs(c).getInt("daily", -1);
        if (v < 0) return;
        am(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt(v / 60, v % 60),
                pi(c, "daily", "Write one idea today", true));
    }

    static void rescheduleAll(Context c) {
        scheduleDaily(c);
        for (Map.Entry<String, ?> e : prefs(c).getAll().entrySet()) {
            String k = e.getKey();
            if (!k.startsWith("r:") || !(e.getValue() instanceof String)) continue;
            String v = (String) e.getValue();
            int bar = v.indexOf('|');
            if (bar < 0) continue;
            try {
                long when = Long.parseLong(v.substring(0, bar));
                if (when > System.currentTimeMillis()) {
                    am(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when,
                            pi(c, k.substring(2), v.substring(bar + 1), false));
                } else {
                    prefs(c).edit().remove(k).apply();
                }
            } catch (NumberFormatException ignored) { }
        }
    }
}
