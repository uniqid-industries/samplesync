package com.uniqidindustries.samplesync

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.TextView
import kotlin.math.roundToInt

/** Colours and shapes, after the MPC Sample itself: off-white body, grey buttons, light pads on dark blue, a black display. */
object Look {
    // Surfaces. BUTTON is a bit darker than the real one (879095), so that white text stays readable.
    const val ROW = 0xFFFAFAF8.toInt()
    const val BUTTON = 0xFF626C73.toInt()
    const val PAD = 0xFFC1C7C9.toInt()
    const val PAD_PANEL = 0xFF020E2F.toInt()
    const val DISPLAY = 0xFF04070D.toInt()
    const val PAD_OFF = 0xFF3A4148.toInt()
    // Lit buttons: FX, pad play, play and record. YELLOW is the waveform on the display.
    const val ORANGE = 0xFFFF9616.toInt()
    const val CYAN = 0xFF0BC1FF.toInt()
    const val GREEN = 0xFF11DE71.toInt()
    const val RED = 0xFFD9142F.toInt()
    const val YELLOW = 0xFFF2E14C.toInt()
    // Text: INK and DIM on light surfaces, WHITE on dark ones, WARN for what still needs a choice.
    const val INK = 0xFF14181D.toInt()
    const val DIM = 0xFF474F55.toInt()
    const val WHITE = 0xFFFAFEFE.toInt()
    const val WARN = 0xFF8A3500.toInt()

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).roundToInt()

    fun panel(c: Context, color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(c, radius).toFloat()
        setStroke(dp(c, 1), 0x33000000)
    }

    /** For the corner of a pad: something in it needs a look. */
    fun dot(c: Context): Drawable = LayerDrawable(arrayOf(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(WARN) })).apply {
        setLayerSize(0, dp(c, 8), dp(c, 8))
        setLayerGravity(0, Gravity.TOP or Gravity.END)
        setLayerInset(0, 0, dp(c, 4), dp(c, 4), 0)
    }

    fun pressable(c: Context, color: Int, radius: Int): Drawable = RippleDrawable(ColorStateList.valueOf(0x66879095), panel(c, color, radius), null)

    fun text(c: Context, sp: Int, color: Int, face: Typeface, words: String = "") = TextView(c).apply {
        textSize = sp.toFloat()
        setTextColor(color)
        typeface = face
        text = words
    }
}
