package com.uniqidindustries.samplesync;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.TextView;

/** Colours and shapes, after the MPC Sample itself: off-white body, grey buttons, light pads on dark blue, a black display. */
final class Look {
    // Surfaces. BUTTON is a bit darker than the real one (879095), so that white text stays readable.
    static final int ROW = 0xFFFAFAF8, BUTTON = 0xFF626C73, PAD = 0xFFC1C7C9, PAD_PANEL = 0xFF020E2F, DISPLAY = 0xFF04070D, PAD_OFF = 0xFF3A4148;
    // Lit buttons: FX, pad play, play and record. YELLOW is the waveform on the display.
    static final int ORANGE = 0xFFFF9616, CYAN = 0xFF0BC1FF, GREEN = 0xFF11DE71, RED = 0xFFD9142F, YELLOW = 0xFFF2E14C;
    // Text: INK and DIM on light surfaces, WHITE on dark ones, WARN for what still needs a choice.
    static final int INK = 0xFF14181D, DIM = 0xFF474F55, WHITE = 0xFFFAFEFE, WARN = 0xFF8A3500;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable panel(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), 0x33000000);
        return d;
    }

    /** For the corner of a pad: something in it needs a look. */
    static Drawable dot(Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(WARN);
        LayerDrawable l = new LayerDrawable(new Drawable[] {d});
        l.setLayerSize(0, dp(c, 8), dp(c, 8));
        l.setLayerGravity(0, Gravity.TOP | Gravity.END);
        l.setLayerInset(0, 0, dp(c, 4), dp(c, 4), 0);
        return l;
    }

    static Drawable pressable(Context c, int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x66879095), panel(c, color, radius), null);
    }

    static TextView text(Context c, float sp, int color, Typeface face, String words) {
        TextView t = text(c, sp, color, face);
        t.setText(words);
        return t;
    }

    static TextView text(Context c, float sp, int color, Typeface face) {
        TextView t = new TextView(c);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        return t;
    }
}
