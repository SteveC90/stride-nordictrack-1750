package com.treadmill.home;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/**
 * Bootstrap entry point. Treadmill Home runs as an overlay (see OverlayService),
 * not as a launcher, so this activity just ensures the overlay permission and
 * starts the service, then gets out of the way.
 */
public class HomeActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            // Permission is normally granted via adb appops; prompt as a fallback.
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Toast.makeText(this, "Grant \"Display over other apps\", then reopen Treadmill Home",
                        Toast.LENGTH_LONG).show();
            } catch (Exception ignored) {}
        } else {
            startService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "Treadmill Home started", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
