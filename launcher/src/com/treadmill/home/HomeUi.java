package com.treadmill.home;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Visual language + small view builders for the STRIDE companion dock.
 *
 * The dock is a minimal pill that floats at top-centre over every app. Tapped,
 * it expands to a row — ⌂ STRIDE · Netflix · YouTube · a stats toggle — and a
 * slim telemetry strip can be shown over whatever you are watching. Everything
 * is drawn to match STRIDE's "original" HUD: deep navy, thin type, cyan accent.
 *
 * Pure programmatic views (no resource files) so it builds with the minimal
 * aapt2/javac/d8 pipeline.
 */
public final class HomeUi {

    // STRIDE "original" palette (see assets/ui/original.html :root).
    public static final int BG_SOLID   = 0xFF0A1533; // --bg-1
    public static final int BG_PILL    = 0xF20A1533; // navy, ~95% — reads over video
    public static final int CARD       = 0x8C16255A; // rgba(22,37,90,.55)
    public static final int BORDER     = 0xFF1E3068; // --track-line
    public static final int INK        = 0xFFEAF0FF; // --ink
    public static final int INK_DIM    = 0xFF7F92C4; // --ink-dim
    public static final int INK_FAINT  = 0xFF44548A; // --ink-faint
    public static final int ACCENT     = 0xFF39E0FF; // --accent (cyan)
    public static final int WARM       = 0xFFFF9D3C; // --accent-warm
    public static final int GOOD       = 0xFF5DFF9B; // --good

    private HomeUi() {}

    /** The collapsed pill: a minimal, tappable mark at top-centre. */
    public static View collapsedPill(Context ctx) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        int ph = dp(ctx, 7), pw = dp(ctx, 14);
        pill.setPadding(pw, ph, pw, ph);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_PILL);
        bg.setCornerRadius(dp(ctx, 20));
        bg.setStroke(dp(ctx, 1), 0x6639E0FF);
        pill.setBackground(bg);

        // A small cyan "running" dot + a thin wordmark — STRIDE's own dot motif.
        View dot = new View(ctx);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(ACCENT);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9));
        dp.rightMargin = dp(ctx, 9);
        pill.addView(dot, dp);

        TextView mark = new TextView(ctx);
        mark.setText("STRIDE");
        mark.setTextColor(INK);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mark.setLetterSpacing(0.26f);
        mark.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        pill.addView(mark);

        return pill;
    }

    /** A single rounded button in the expanded bar, STRIDE control styling. */
    public static TextView barButton(Context ctx, String label, int accent, boolean active, Runnable onClick) {
        TextView b = new TextView(ctx);
        b.setText(label);
        b.setTextColor(active ? accent : INK);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setLetterSpacing(0.06f);
        b.setGravity(Gravity.CENTER);
        int px = dp(ctx, 16), py = dp(ctx, 10);
        b.setPadding(px, py, px, py);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(active ? 0x2439E0FF : CARD);
        bg.setCornerRadius(dp(ctx, 18));
        bg.setStroke(dp(ctx, active ? 2 : 1), active ? accent : BORDER);
        b.setBackground(bg);
        b.setClickable(true);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    /** One telemetry cell for the strip: small uppercase label over a value. */
    public static LinearLayout metric(Context ctx, String label, TextView value, String unit) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        int mx = dp(ctx, 18);
        cell.setPadding(mx, 0, mx, 0);

        TextView k = new TextView(ctx);
        k.setText(label);
        k.setTextColor(INK_FAINT);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        k.setLetterSpacing(0.20f);
        k.setGravity(Gravity.CENTER);
        cell.addView(k);

        LinearLayout vrow = new LinearLayout(ctx);
        vrow.setOrientation(LinearLayout.HORIZONTAL);
        vrow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        value.setTextColor(INK);
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        value.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        vrow.addView(value);
        if (unit != null && !unit.isEmpty()) {
            TextView u = new TextView(ctx);
            u.setText(unit);
            u.setTextColor(INK_DIM);
            u.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            up.leftMargin = dp(ctx, 3);
            up.bottomMargin = dp(ctx, 4);
            vrow.addView(u, up);
        }
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vp.topMargin = dp(ctx, 2);
        cell.addView(vrow, vp);
        return cell;
    }

    public static int dp(Context ctx, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                ctx.getResources().getDisplayMetrics()));
    }
}
