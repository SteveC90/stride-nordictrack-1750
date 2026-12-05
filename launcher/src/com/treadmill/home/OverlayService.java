package com.treadmill.home;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The STRIDE companion dock.
 *
 * A minimal pill floats at top-centre over every app. Tapped, it expands to
 * ⌂ STRIDE · Netflix · YouTube · a STATS toggle. A long-press on ⌂ STRIDE is a
 * hidden shortcut to the stock Android launcher (kept off the bar so other users
 * don't wander into Android). With STATS on, a slim telemetry
 * strip (incline / speed / distance / calories) is shown over whatever app you
 * are in — fed by a broadcast from STRIDE, which owns the board. When STRIDE is
 * itself in front, the strip hides (STRIDE already draws the numbers).
 *
 * Two overlay windows: the pill (clickable, top-centre) and the strip
 * (display-only, just below). Both WRAP_CONTENT, so they occupy only their own
 * bounds and every touch outside them passes through to the app beneath.
 */
public class OverlayService extends Service {

    static final String STRIDE_PKG = "dev.stride.hud";
    static final String ACTION_STATS = "com.treadmill.STATS";
    static final String[] NETFLIX = {"com.netflix.mediaclient"};
    static final String[] YOUTUBE = {
            "org.smarttube.stable", "com.teamsmart.videomanager.tv",
            "com.google.android.youtube.tv", "com.google.android.youtube"};

    private WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout pillRoot;     // hosts collapsed OR expanded content
    private View collapsed;
    private View expanded;
    private boolean isExpanded;

    private View strip;               // telemetry strip
    private boolean stripShown;
    private TextView vIncline, vSpeed, vDistance, vCalories;
    // A training run's place in its plan ("Tempo · 10:42"), and for the few
    // seconds before the belt changes speed, the warning that it is about to.
    // Hidden on anything that is not a training run.
    private TextView vSeg;
    private View segCell, segDiv;
    private GradientDrawable stripBg;
    private boolean alertActive;      // a speed change is being counted down

    private boolean statsEnabled;     // user toggle
    private boolean strideForeground; // from STRIDE broadcast
    private final Runnable collapseLater = this::collapse;

    // Strip visibility is debounced so a flapping foreground flag (STRIDE being
    // paused/resumed in quick succession behind a streaming app, or any rapid
    // broadcast churn) can't thrash the overlay window add/remove. We record the
    // *desired* state and only apply it once it has settled: showing is near-
    // instant, hiding waits ~900 ms so a brief foreground blip doesn't drop the
    // strip. Identical repeats are coalesced, so steady telemetry is a no-op.
    private static final String TAG = "DockStrip";
    private static final long STRIP_SHOW_MS = 120L;
    private static final long STRIP_HIDE_MS = 900L;
    private boolean lastWant;          // last desired strip visibility
    private final Runnable applyStrip = () -> { if (lastWant) showStrip(); else hideStrip(); };

    private final BroadcastReceiver statsReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { onStats(i); }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildViews();
        try {
            registerReceiver(statsReceiver, new IntentFilter(ACTION_STATS));
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        showPill();
        return START_STICKY;
    }

    // --------------------------------------------------------------- views

    private void buildViews() {
        collapsed = HomeUi.collapsedPill(this);
        collapsed.setOnClickListener(v -> expand());

        expanded = buildExpandedBar();

        pillRoot = new FrameLayout(this);
        pillRoot.addView(collapsed);

        strip = buildStrip();
    }

    private View buildExpandedBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = HomeUi.dp(this, 6);
        bar.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(HomeUi.BG_PILL);
        bg.setCornerRadius(HomeUi.dp(this, 22));
        bg.setStroke(HomeUi.dp(this, 1), HomeUi.BORDER);
        bar.setBackground(bg);

        bar.addView(spacer(4));
        // Tap = bring STRIDE to the front. Long-press = the hidden way to the
        // stock Android launcher (no "Apps" button, so other users can't find it).
        TextView strideBtn = HomeUi.barButton(this, "⌂ STRIDE", HomeUi.ACCENT, false, this::openStride);
        strideBtn.setOnLongClickListener(v -> { openAndroidHome(); return true; });
        bar.addView(strideBtn);
        bar.addView(spacer(6));
        bar.addView(HomeUi.barButton(this, "Netflix", 0xFFE50914, false,
                () -> launch("Netflix isn't installed", NETFLIX)));
        bar.addView(spacer(6));
        bar.addView(HomeUi.barButton(this, "YouTube", 0xFFFF3B30, false,
                () -> launch("YouTube isn't installed", YOUTUBE)));
        bar.addView(spacer(6));
        bar.addView(statsToggle());
        bar.addView(spacer(6));
        // collapse chevron
        TextView chev = HomeUi.barButton(this, "⌃", HomeUi.INK_DIM, false, this::collapse);
        bar.addView(chev);
        bar.addView(spacer(4));
        return bar;
    }

    private TextView statsBtn;
    private TextView statsToggle() {
        statsBtn = HomeUi.barButton(this, statsLabel(), HomeUi.GOOD, statsEnabled, this::toggleStats);
        return statsBtn;
    }
    private String statsLabel() { return statsEnabled ? "◉ STATS" : "○ STATS"; }

    private View spacer(int w) {
        View s = new View(this);
        s.setLayoutParams(new LinearLayout.LayoutParams(HomeUi.dp(this, w), 1));
        return s;
    }

    private View buildStrip() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int ph = HomeUi.dp(this, 8), pw = HomeUi.dp(this, 10);
        row.setPadding(pw, ph, pw, ph);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(HomeUi.BG_PILL);
        bg.setCornerRadius(HomeUi.dp(this, 18));
        bg.setStroke(HomeUi.dp(this, 1), HomeUi.BORDER);
        row.setBackground(bg);
        stripBg = bg;

        vIncline = new TextView(this);  vIncline.setText("0.0");
        vSpeed = new TextView(this);    vSpeed.setText("0.0");
        vDistance = new TextView(this); vDistance.setText("0");
        vCalories = new TextView(this); vCalories.setText("0");

        row.addView(HomeUi.metric(this, "INCLINE", vIncline, "%"));
        row.addView(div());
        row.addView(HomeUi.metric(this, "SPEED", vSpeed, "km/h"));
        row.addView(div());
        row.addView(HomeUi.metric(this, "DISTANCE", vDistance, "m"));
        row.addView(div());
        row.addView(HomeUi.metric(this, "CALORIES", vCalories, "kcal"));

        vSeg = new TextView(this);
        segDiv = div();
        segCell = HomeUi.metric(this, "PLAN", vSeg, "");
        // Words rather than a number, so a size that fits a sentence.
        vSeg.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 19);
        segDiv.setVisibility(View.GONE);
        segCell.setVisibility(View.GONE);
        row.addView(segDiv);
        row.addView(segCell);
        return row;
    }

    private View div() {
        View d = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(HomeUi.BORDER);
        d.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                HomeUi.dp(this, 1), HomeUi.dp(this, 30));
        d.setLayoutParams(lp);
        return d;
    }

    // --------------------------------------------------- window management

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT;
    }

    private WindowManager.LayoutParams pillParams() {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = HomeUi.dp(this, 6);
        return p;
    }

    private WindowManager.LayoutParams stripParams() {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = HomeUi.dp(this, 54);
        return p;
    }

    private boolean pillShown;
    private void showPill() {
        if (!pillShown) {
            try { wm.addView(pillRoot, pillParams()); pillShown = true; }
            catch (Exception e) { toast("Overlay blocked: " + e.getClass().getSimpleName()); }
        }
    }

    private void expand() {
        if (isExpanded) return;
        isExpanded = true;
        pillRoot.removeAllViews();
        pillRoot.addView(expanded);
        relayoutPill();
        ui.removeCallbacks(applyStrip);   // cancel any pending show
        lastWant = false;
        hideStrip();               // don't let the bar and strip fight for the top
        scheduleCollapse();
    }

    private void collapse() {
        ui.removeCallbacks(collapseLater);
        if (!isExpanded) { syncStrip(); return; }
        isExpanded = false;
        pillRoot.removeAllViews();
        pillRoot.addView(collapsed);
        relayoutPill();
        syncStrip();
    }

    private void relayoutPill() {
        try { wm.updateViewLayout(pillRoot, pillParams()); } catch (Exception ignored) {}
    }

    private void scheduleCollapse() {
        ui.removeCallbacks(collapseLater);
        ui.postDelayed(collapseLater, 4500);
    }

    // --------------------------------------------------------- strip show/hide

    /** The strip belongs up only when stats are on, STRIDE is not in front, and
     *  the dock is collapsed (so the expanded bar never lands on top of it).
     *  A speed change being counted down shows it whether stats are on or not:
     *  that warning is the one thing here somebody must not miss. */
    private void syncStrip() {
        boolean want = (statsEnabled || alertActive) && !strideForeground && !isExpanded;
        if (want == lastWant) return;              // coalesce: nothing changed
        Log.d(TAG, "strip want=" + want + " (stats=" + statsEnabled
                + " strideFg=" + strideForeground + " expanded=" + isExpanded + ")");
        lastWant = want;
        ui.removeCallbacks(applyStrip);
        ui.postDelayed(applyStrip, want ? STRIP_SHOW_MS : STRIP_HIDE_MS);
    }

    private void showStrip() {
        if (!stripShown) {
            try { wm.addView(strip, stripParams()); stripShown = true; }
            catch (Exception ignored) {}
        }
    }

    private void hideStrip() {
        if (stripShown) {
            try { wm.removeView(strip); } catch (Exception ignored) {}
            stripShown = false;
        }
    }

    // --------------------------------------------------------------- actions

    private void toggleStats() {
        statsEnabled = !statsEnabled;
        if (statsBtn != null) {
            statsBtn.setText(statsLabel());
            // reflect active state inline (rebuild styling cheaply)
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(statsEnabled ? 0x2439E0FF : HomeUi.CARD);
            bg.setCornerRadius(HomeUi.dp(this, 18));
            bg.setStroke(HomeUi.dp(this, statsEnabled ? 2 : 1),
                    statsEnabled ? HomeUi.GOOD : HomeUi.BORDER);
            statsBtn.setBackground(bg);
            statsBtn.setTextColor(statsEnabled ? HomeUi.GOOD : HomeUi.INK);
        }
        syncStrip();
        scheduleCollapse();
    }

    private void openStride() {
        launch("STRIDE isn't installed", new String[]{STRIDE_PKG});
    }

    /** Open the stock Android launcher (its app drawer reaches Settings + any app).
     *  Not a dock button — reached only by a long-press on ⌂ STRIDE, so it stays
     *  out of the way of other users. */
    private void openAndroidHome() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .setComponent(new android.content.ComponentName(
                            "com.android.launcher3", "com.android.launcher3.Launcher"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            // Fallback: Android Settings directly.
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { toast("No launcher found"); }
        }
        collapse();
    }

    private void launch(String notFound, String[] pkgs) {
        PackageManager pm = getPackageManager();
        for (String p : pkgs) {
            Intent i = pm.getLaunchIntentForPackage(p);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(i); } catch (Exception ignored) {}
                collapse();
                return;
            }
        }
        toast(notFound);
    }

    // --------------------------------------------------------- stats intake

    private void onStats(Intent i) {
        strideForeground = i.getBooleanExtra("fg", strideForeground);
        if (vIncline != null) {
            if (i.hasExtra("incline")) vIncline.setText(fmt1(i.getFloatExtra("incline", 0f)));
            if (i.hasExtra("speed"))   vSpeed.setText(fmt1(i.getFloatExtra("speed", 0f)));
            if (i.hasExtra("distance"))vDistance.setText(String.valueOf(i.getIntExtra("distance", 0)));
            if (i.hasExtra("calories"))vCalories.setText(String.valueOf(i.getIntExtra("calories", 0)));
        }
        if (vSeg != null) {
            String seg = i.getStringExtra("seg");
            String alert = i.getStringExtra("alert");
            boolean hasAlert = alert != null && !alert.isEmpty();
            boolean hasSeg = seg != null && !seg.isEmpty();
            vSeg.setText(hasAlert ? alert : hasSeg ? seg : "");
            vSeg.setTextColor(hasAlert ? HomeUi.WARM : HomeUi.INK);
            int vis = (hasAlert || hasSeg) ? View.VISIBLE : View.GONE;
            if (segCell.getVisibility() != vis) {
                segCell.setVisibility(vis);
                segDiv.setVisibility(vis);
            }
            if (hasAlert != alertActive) {
                alertActive = hasAlert;
                stripBg.setStroke(HomeUi.dp(this, hasAlert ? 2 : 1),
                        hasAlert ? HomeUi.WARM : HomeUi.BORDER);
            }
        }
        syncStrip();
    }

    private static String fmt1(float v) { return String.format(java.util.Locale.US, "%.1f", v); }

    // --------------------------------------------------------------- helpers

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(statsReceiver); } catch (Exception ignored) {}
        ui.removeCallbacks(collapseLater);
        ui.removeCallbacks(applyStrip);
        hideStrip();
        if (pillShown) { try { wm.removeView(pillRoot); } catch (Exception ignored) {} pillShown = false; }
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
