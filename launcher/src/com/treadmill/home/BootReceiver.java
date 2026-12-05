package com.treadmill.home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the overlay after the console finishes booting. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                || "android.intent.action.QUICKBOOT_POWERON".equals(a)) {
            context.startService(new Intent(context, OverlayService.class));
        }
    }
}
