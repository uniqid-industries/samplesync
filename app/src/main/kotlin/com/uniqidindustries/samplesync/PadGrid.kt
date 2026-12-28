package com.uniqidindustries.samplesync

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** A 4x4 pad grid as status light: orange runs while searching, two pads are green when connected and red when not. */
class PadGrid(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var state = Light.OFF

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO } // the display next to it says the same

    fun set(s: Light) {
        state = s
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val gap = width * 0.07f
        val pad = (width - 3 * gap) / 4
        val step = (System.currentTimeMillis() / STEP_MS % 16).toInt()
        for (i in 0 until 16) {
            val lit = if (state == Light.SEARCHING) i == step else i == 6 || i == 9
            paint.color = if (!lit) Look.PAD_OFF else if (state == Light.SEARCHING) Look.ORANGE else if (state == Light.CONNECTED) Look.GREEN else Look.RED
            val x = i % 4 * (pad + gap)
            val y = i / 4 * (pad + gap)
            canvas.drawRoundRect(x, y, x + pad, y + pad, pad * 0.18f, pad * 0.18f, paint)
        }
        if (state == Light.SEARCHING) postInvalidateDelayed(STEP_MS)
    }

    private companion object { const val STEP_MS = 110L }
}
