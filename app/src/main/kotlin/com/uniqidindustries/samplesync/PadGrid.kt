package com.uniqidindustries.samplesync

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.delay

private const val STEP_MS = 110L

/** A 4x4 pad grid as status light: orange runs while searching, two pads are green when connected and red when not. The display next to it says the same. */
@Composable
fun PadGrid(light: Light, modifier: Modifier) {
    var step by remember { mutableIntStateOf(0) }
    if (light == Light.SEARCHING) LaunchedEffect(Unit) { while (true) { step = (System.currentTimeMillis() / STEP_MS % 16).toInt(); delay(STEP_MS) } }
    Canvas(modifier) {
        val gap = size.width * 0.07f
        val pad = (size.width - 3 * gap) / 4
        for (i in 0 until 16) {
            val lit = if (light == Light.SEARCHING) i == step else i == 6 || i == 9
            val color = if (!lit) Look.PAD_OFF else when (light) { Light.SEARCHING -> Look.ORANGE; Light.CONNECTED -> Look.GREEN; Light.OFF -> Look.RED }
            drawRoundRect(color, Offset(i % 4 * (pad + gap), i / 4 * (pad + gap)), Size(pad, pad), CornerRadius(pad * 0.18f))
        }
    }
}
