package com.uniqidindustries.samplesync

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected as isSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours, letters and shapes, after the MPC Sample itself: off-white body, grey buttons, light pads on dark blue, a black display. */
object Look {
    // Surfaces. BUTTON is a bit darker than the real one (879095), so that white text stays readable.
    val ROW = Color(0xFFFAFAF8)
    val BUTTON = Color(0xFF626C73)
    val PAD = Color(0xFFC1C7C9)
    val PAD_PANEL = Color(0xFF020E2F)
    val DISPLAY = Color(0xFF04070D)
    val PAD_OFF = Color(0xFF3A4148)
    // Lit buttons: FX, pad play, play and record. YELLOW is the waveform on the display.
    val ORANGE = Color(0xFFFF9616)
    val CYAN = Color(0xFF0BC1FF)
    val GREEN = Color(0xFF11DE71)
    val RED = Color(0xFFD9142F)
    val YELLOW = Color(0xFFF2E14C)
    // Text: INK and DIM on light surfaces, WHITE on dark ones, WARN for what still needs a choice.
    val INK = Color(0xFF14181D)
    val DIM = Color(0xFF474F55)
    val WHITE = Color(0xFFFAFEFE)
    val WARN = Color(0xFF8A3500)

    val EDGE = Color(0x33000000)
    val TOUCH = Color(0xFF879095)

    // The phone's own typefaces.
    val PLAIN = FontFamily(Typeface.DEFAULT)
    val BOLD = FontFamily(Typeface.DEFAULT_BOLD)
    val MEDIUM = FontFamily(Typeface.create("sans-serif-medium", Typeface.NORMAL))
    val STRONG = FontFamily(Typeface.create("sans-serif-medium", Typeface.BOLD))
    val BLACK = FontFamily(Typeface.create("sans-serif-black", Typeface.NORMAL))
    val MONO = FontFamily(Typeface.MONOSPACE)
    val MONO_BOLD = FontFamily(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD))

    fun style(size: Int, color: Color, font: FontFamily, align: TextAlign = TextAlign.Unspecified, spacing: TextUnit = TextUnit.Unspecified) =
        TextStyle(color = color, fontSize = size.sp, fontFamily = font, textAlign = align, letterSpacing = spacing, platformStyle = PlatformTextStyle(includeFontPadding = true))
}

@Composable
fun Words(text: String, size: Int, color: Color, modifier: Modifier = Modifier, font: FontFamily = Look.PLAIN, lines: Int = Int.MAX_VALUE, cut: TextOverflow = TextOverflow.Ellipsis, align: TextAlign = TextAlign.Unspecified,
    spacing: TextUnit = TextUnit.Unspecified) = BasicText(text, modifier, Look.style(size, color, font, align, spacing), maxLines = lines, overflow = cut, softWrap = lines > 1)

/** A coloured surface with a thin edge. */
fun Modifier.panel(color: Color, radius: Dp): Modifier = RoundedCornerShape(radius).let { clip(it).background(color).border(1.dp, Look.EDGE, it) }

@Composable
fun Modifier.press(enabled: Boolean = true, label: String? = null, click: () -> Unit): Modifier =
    clickable(remember { MutableInteractionSource() }, ripple(color = Look.TOUCH), enabled, label, Role.Button, click)

/**
 * @param spoken what a screen reader says instead of the text
 * @param fit makes the text smaller when it doesn't fit
 * @param selected null for a button that can't be selected
 */
@Composable
fun Key(text: String, color: Color, ink: Color, modifier: Modifier = Modifier, size: Int = 13, height: Dp = 48.dp, padding: PaddingValues = PaddingValues(), enabled: Boolean = true, faded: Boolean = !enabled,
    selected: Boolean? = null, spoken: String? = null, fit: Boolean = false, spacing: TextUnit = TextUnit.Unspecified, click: () -> Unit) {
    Box(modifier.heightIn(min = height).alpha(if (faded) 0.4f else 1f).panel(color, 8.dp).press(enabled, click = click)
        .semantics(mergeDescendants = true) {
            role = Role.Button
            if (selected != null) isSelected = selected
            if (spoken != null) contentDescription = spoken
        }.padding(padding), Alignment.Center) {
        BasicText(text, if (spoken == null) Modifier else Modifier.clearAndSetSemantics { }, Look.style(size, ink, Look.STRONG, TextAlign.Center, spacing), maxLines = if (fit) 1 else Int.MAX_VALUE, softWrap = !fit, overflow = TextOverflow.Clip,
            autoSize = if (fit) TextAutoSize.StepBased(8.sp, size.sp, 1.sp) else null)
    }
}
