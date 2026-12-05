package dev.stride.hud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * treadmillUpdate addition (not part of pristine STRIDE).
 *
 * A do-nothing foreground service whose only job is to keep STRIDE's *process*
 * alive. The console has 2 GB of RAM; when a heavy streaming app (Netflix) is in
 * the foreground, STRIDE drops into the cached-app bucket and the low-memory
 * killer culls it first (oom_adj ~900). That silently kills the process mid-walk
 * — the activity restarts fresh on the welcome screen while the board keeps the
 * belt turning, a state STRIDE's own author guards against.
 *
 * A running foreground service pins the whole hosting process at a far safer
 * oom_adj (~200, foreground-service bucket), so the belt stays under STRIDE's
 * control while you watch something else. The notification is effectively
 * invisible in kiosk use. Started idempotently from MainActivity.onResume; never
 * stopped (STRIDE is the kiosk home and should always be protected).
 */
class KeepAliveService : Service() {

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTE_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Re-assert foreground if the service was restarted (START_STICKY).
        startForeground(NOTE_ID, buildNotification())
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL, "STRIDE", NotificationManager.IMPORTANCE_MIN)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL)
        else
            Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
        return b
            .setContentTitle("STRIDE")
            .setContentText("Treadmill connected")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "stride_keepalive"
        private const val NOTE_ID = 42

        /** Idempotent: safe to call on every resume. */
        fun start(ctx: Context) {
            val i = Intent(ctx, KeepAliveService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                else ctx.startService(i)
            } catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) } catch (_: Exception) {}
        }
    }
}
