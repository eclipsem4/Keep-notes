package com.box.notes;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After the phone restarts, put the reminders back. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent in) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(in.getAction())) Reminders.rescheduleAll(ctx);
    }
}
