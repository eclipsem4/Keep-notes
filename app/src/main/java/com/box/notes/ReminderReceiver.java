package com.box.notes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Fires when a page reminder is due and shows a notification that opens that page. */
public class ReminderReceiver extends BroadcastReceiver {
    static final String CHANNEL = "box_reminders";

    @Override
    public void onReceive(Context ctx, Intent in) {
        String id = in.getStringExtra("id");
        String title = in.getStringExtra("t");
        boolean daily = in.getBooleanExtra("daily", false);
        if (daily) Reminders.scheduleDaily(ctx); else if (id != null) Reminders.fired(ctx, id);
        if (title == null || title.length() == 0) title = "Your page";
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Page reminders", NotificationManager.IMPORTANCE_HIGH));
        }
        Intent open = new Intent(ctx, MainActivity.class);
        open.putExtra("action", daily ? "new" : "open:" + (id == null ? "" : id));
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, id == null ? 0 : id.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        b.setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle(daily ? "Keep Ideas" : "Keep Ideas reminder")
                .setContentText(title)
                .setContentIntent(pi)
                .setAutoCancel(true);
        nm.notify(id == null ? 1 : id.hashCode(), b.build());
    }
}
