package com.uniqidindustries.samplesync

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val GAP = 8.dp

/** Draws UiState and passes on what the user does. It decides nothing by itself. @param act does what happens outside the app */
@Composable
fun Screen(s: UiState, model: AppModel, openSettings: () -> Unit, act: (Effect) -> Unit) {
    val list = rememberLazyListState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Scrolling goes on its own: a finger on the list cancels it, and that may not end this loop.
            for (e in model.effects) when (e) {
                is Effect.ScrollTo -> launch { list.show(e.row) }
                Effect.ScrollToTop -> launch { list.scrollToItem(0) }
                else -> act(e)
            }
        }
    }
    BackHandler(s.back, model::back)
    val view = LocalView.current
    SideEffect { view.keepScreenOn = s.syncing }

    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).padding(start = 16.dp, top = GAP, end = 16.dp)) {
        if (maxWidth > maxHeight && maxHeight < 500.dp) Row { // a phone on its side: the list next to the rest, or there would be no room for it
            val scroll = rememberScrollState()
            LaunchedEffect(s.choices != null) { if (s.choices != null) { repeat(2) { withFrameNanos { } }; scroll.animateScrollTo(scroll.maxValue) } } // to the pads, at the end
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(scroll).padding(bottom = GAP)) {
                Controls(s, model, openSettings)
                Extras(s, model)
                if (s.playing != null && s.choices != null) Panel(s.playing, s.choices, model)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Rows(s, list, model, Modifier.weight(1f), 0.dp)
                if (s.playing != null && s.choices == null) Panel(s.playing, null, model)
                Buttons(s, model)
            }
        } else Column {
            Controls(s, model, openSettings)
            Rows(s, list, model, Modifier.weight(1f), GAP)
            Extras(s, model)
            if (s.playing != null) Panel(s.playing, s.choices, model)
            Buttons(s, model)
        }
    }
}

/** What stands above the list. */
@Composable
private fun Controls(s: UiState, model: AppModel, openSettings: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Words("SAMPLESYNC", 22, Look.INK, font = Look.BLACK, modifier = Modifier.weight(1f), lines = 1, spacing = 0.18.em)
        Key("Settings", Look.BUTTON, Look.WHITE, padding = PaddingValues(horizontal = 16.dp), click = openSettings)
    }
    Display(s, model::tap)
    Tabs(s, model::go)
    Top(s, model::back)
    if (s.folders != null) FolderPads(s.folders, model)
}

/** The big button, or those of the tabs with what is on the MPC. */
@Composable
private fun Buttons(s: UiState, model: AppModel) {
    if (s.main != null) {
        val stop = s.main.look == MainButton.Look.STOP
        Key(s.main.text, if (stop) Look.RED else if (s.main.look == MainButton.Look.UNSKIP) Look.ORANGE else Look.GREEN, if (stop) Look.WHITE else Look.INK,
            Modifier.fillMaxWidth().padding(vertical = GAP), size = 15, height = 52.dp, enabled = s.main.enabled, spacing = 0.12.em, click = model::mainClick)
    }
    if (s.tools.isNotEmpty()) Row(Modifier.padding(vertical = GAP)) {
        for (t in s.tools) {
            val main = t.what == ToolButton.What.MOVE || t.what == ToolButton.What.SHARE
            Pad(t.what.name + (if (t.count == 0) "" else " ${t.count}"), if (main) Look.ORANGE else Look.BUTTON, if (main) Look.INK else Look.WHITE, size = 13, enabled = t.enabled) { model.tool(t.what) }
        }
    }
}

/** Only scrolls when the row isn't whole on the screen, and then no further than needed. */
private suspend fun LazyListState.show(row: Int) {
    repeat(2) { withFrameNanos { } } // the list may have just become shorter, or have other rows
    val i = layoutInfo.visibleItemsInfo.firstOrNull { it.index == row }
    val height = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
    if (i == null) animateScrollToItem(row, if (row < firstVisibleItemIndex) 0 else -height * 3 / 4)
    else if (i.offset < 0) animateScrollToItem(row)
    else if (i.offset + i.size > height) animateScrollToItem(row, i.size - height)
}

/** The "display": pad grid as status light, with the status in words next to it. Tap to try again. */
@Composable
private fun Display(s: UiState, click: () -> Unit) {
    // Short messages while busy don't shrink the display, or the list below would jump away under a finger.
    var last by remember { mutableIntStateOf(0) }
    val least = if (s.light == Light.SEARCHING) with(LocalDensity.current) { last.toDp() } else 0.dp
    Row(Modifier.padding(top = GAP).fillMaxWidth().heightIn(min = least).onSizeChanged { last = it.height }.panel(Look.DISPLAY, 10.dp).press(label = "try again", click = click).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PadGrid(s.light, Modifier.size(56.dp))
        Column(Modifier.weight(1f).padding(start = 16.dp).then(if (s.syncing) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite })) { // not every file name
            Words(s.head, 17, Look.YELLOW, font = Look.MONO_BOLD, modifier = Modifier.fillMaxWidth())
            Words(s.text, 13, Look.WHITE, font = Look.MONO, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Tabs(s: UiState, go: (Tab) -> Unit) = Row(Modifier.padding(top = GAP)) {
    for (t in listOf(Tab.NEW, Tab.MPC, Tab.EXPORTS)) {
        val on = t == s.tab || t == Tab.NEW && s.tab == Tab.SKIPPED || t == Tab.EXPORTS && s.tab == Tab.CARD
        val text = if (t == Tab.NEW) "New ${s.fresh}" else if (t == Tab.EXPORTS) "Exports" else if (s.onMpc == 0) "On MPC" else "On MPC ${s.onMpc}"
        Pad(text, if (on) Look.CYAN else Look.BUTTON, if (on) Look.INK else Look.WHITE, size = 13, selected = on) { go(t) }
    }
}

@Composable
private fun Top(s: UiState, back: () -> Unit) {
    if (s.lastSeen != null) Words("Last seen " + DateUtils.formatDateTime(LocalContext.current, s.lastSeen,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL) + ". Connect your MPC to move samples.", 13, Look.DIM, modifier = Modifier.padding(top = GAP).fillMaxWidth())
    else if (s.tab == Tab.SKIPPED || s.tab == Tab.CARD) Row(Modifier.padding(top = GAP), verticalAlignment = Alignment.CenterVertically) {
        if (s.tab == Tab.SKIPPED) Words("Skipped", 17, Look.INK, font = Look.STRONG, modifier = Modifier.weight(1f))
        else Words(s.place.ifEmpty { "All files on the card" }, 15, Look.INK, font = Look.STRONG, modifier = Modifier.weight(1f), lines = 1, cut = TextOverflow.StartEllipsis)
        Small("BACK", Look.BUTTON, Look.WHITE, click = back)
    }
}

/** A button as wide as its text. */
@Composable
private fun Small(text: String, color: Color, ink: Color, height: Dp = 44.dp, left: Dp = GAP, enabled: Boolean = true, click: () -> Unit) =
    Key(text, color, ink, Modifier.padding(start = left), size = 12, height = height, padding = PaddingValues(horizontal = 12.dp), enabled = enabled, click = click)

/** One of a few next to each other, all as wide. */
@Composable
private fun RowScope.Pad(text: String, color: Color, ink: Color, size: Int = 12, height: Dp = 48.dp, enabled: Boolean = true, faded: Boolean = !enabled, selected: Boolean? = null, spoken: String? = null, fit: Boolean = true,
    click: () -> Unit) = Key(text, color, ink, Modifier.weight(1f).padding(horizontal = 3.dp).height(height), size, height, PaddingValues(horizontal = 4.dp), enabled, faded, selected, spoken, fit, click = click)

/** Rows of four, filled up with empty places. */
@Composable
private fun <T> ColumnScope.Fours(all: List<T>, pad: @Composable RowScope.(T) -> Unit) {
    for (some in all.chunked(4)) Row(Modifier.padding(top = 6.dp)) {
        for (x in some) pad(x)
        repeat(4 - some.size) { Spacer(Modifier.weight(1f)) }
    }
}

// ---- the folders on the MPC ----

@Composable
private fun FolderPads(f: Folders, model: AppModel) = Column(Modifier.padding(top = GAP).fillMaxWidth().panel(Look.PAD_PANEL, 10.dp).padding(4.dp, 8.dp)) {
    if (f.hint != null) Words(f.hint, 13, Look.WHITE, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp))
    Row { for (k in f.kinds) FolderPad(if (k.loop) "LOOP" else "ONE SHOT", if (k.loop) "Loops" else "One shots", k.odd, k.on, Look.CYAN, f.enabled) { model.folderKind(k.loop) } }
    Fours(f.pads) { p ->
        val suggested = p.lit == Folders.Lit.SUGGESTED
        FolderPad(p.where.name + (if (p.count == 0) "" else " ${p.count}"), "${p.where.name}, ${p.count}" + (if (p.count == 1) " sample" else " samples") + (if (suggested) ", suggested" else ""),
            p.odd, p.lit != Folders.Lit.NO, if (suggested) Look.GREEN else Look.ORANGE, f.enabled) { model.folder(p.where) }
    }
}

/** @param odd how many samples in it seem to belong elsewhere; gives the pad a dot */
@Composable
private fun RowScope.FolderPad(text: String, spoken: String, odd: Int, on: Boolean, lit: Color, enabled: Boolean, click: () -> Unit) = Box(Modifier.weight(1f)) {
    Row { Pad(text, if (on) lit else Look.PAD, Look.INK, height = 40.dp, enabled = enabled, faded = false, selected = on, spoken = spoken + (if (odd == 0) "" else ", $odd to check"), click = click) }
    if (odd > 0) Box(Modifier.align(Alignment.TopEnd).offset((-7).dp, 4.dp).size(8.dp).background(Look.WARN, CircleShape))
}

// ---- the list ----

/** The list, or why there is none. */
@Composable
private fun Rows(s: UiState, state: LazyListState, model: AppModel, modifier: Modifier, top: Dp) {
    if (s.rows.isEmpty()) Box(modifier.fillMaxWidth().padding(top = top).padding(16.dp), Alignment.Center) { Words(s.empty.orEmpty(), 15, Look.DIM, align = TextAlign.Center) }
    else Lines(s.rows, s.marks, state, model, modifier.padding(top = top))
}

@Composable
private fun Lines(rows: List<Row>, marks: Boolean, state: LazyListState, model: AppModel, modifier: Modifier) = LazyColumn(modifier.fillMaxWidth(), state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    items(rows, contentType = { it is Row.Header }) { r ->
        when (r) {
            is Row.Header -> Header(r, { model.click(r) }) { model.header(r.pack, it) }
            is Row.Folder -> Line("\u25B8", "folder", r.entry.name, "", "", false, Look.ROW, 10.dp, { model.click(r) }, null)
            is Row.Line -> Line(when (r.mark) { Row.Mark.NONE -> ""; Row.Mark.OPEN -> "\u25B6\uFE0E"; Row.Mark.UNPICKED -> "\u25CB"; Row.Mark.PICKED -> "\u2713" },
                when (r.mark) { Row.Mark.NONE -> null; Row.Mark.OPEN -> "open"; Row.Mark.UNPICKED -> "not marked"; Row.Mark.PICKED -> "marked" }, r.name, r.from, r.end ?: date(r.sample.time), r.doubt,
                if (r.mark == Row.Mark.OPEN || r.mark == Row.Mark.PICKED) Look.PAD else Look.ROW, if (r.indent) 26.dp else 10.dp, { model.click(r) }, if (marks) { { model.longClick(r) } } else null)
        }
    }
}

@Composable
private fun Header(h: Row.Header, click: () -> Unit, button: (HeaderButton.What) -> Unit) {
    val name = h.pack.name
    val many = if (h.count == 0) "" else " \u00B7 ${h.count}"
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).then(if (name == null) Modifier else Modifier.press(label = if (h.closed) "open" else "close", click = click)).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(if (name == null) "Choose a category$many" else (if (h.closed) "\u25B8 " else "\u25BE ") + name + many, 14, if (name == null) Look.WARN else Look.INK, font = Look.STRONG, lines = 2,
                modifier = Modifier.fillMaxWidth().semantics { heading(); if (name != null) { contentDescription = name + many; stateDescription = if (h.closed) "closed" else "open" } })
            if (h.undecided > 0) Words("${h.undecided} without a category", 12, Look.DIM)
        }
        for (b in h.buttons) {
            val sync = b.what == HeaderButton.What.SYNC
            Small(b.what.name + (if (b.count == 0) "" else " ${b.count}"), if (sync) Look.GREEN else if (b.what == HeaderButton.What.DELETE) Look.RED else Look.BUTTON, if (sync) Look.INK else Look.WHITE,
                40.dp, 6.dp, b.enabled) { button(b.what) }
        }
    }
}

/** @param state what a screen reader says instead of the mark @param hold null when press and hold does nothing */
@Composable
private fun Line(mark: String, state: String?, name: String, from: String, end: String, doubt: Boolean, color: Color, left: Dp, click: () -> Unit, hold: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).panel(color, 4.dp)
        .combinedClickable(remember { MutableInteractionSource() }, ripple(color = Look.TOUCH), onLongClickLabel = if (hold == null) null else "mark", onLongClick = hold, onClick = click)
        .semantics { if (state != null) stateDescription = state }.padding(start = left, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Words(mark, 14, Look.INK, font = Look.BOLD, modifier = Modifier.width(22.dp).clearAndSetSemantics { })
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Words(name, 14, Look.INK, font = Look.MEDIUM, lines = 1, cut = TextOverflow.MiddleEllipsis) // what it is often stands at the end
            if (from.isNotEmpty()) Words(from, 12, Look.DIM, lines = 1)
        }
        if (end.isNotEmpty()) Words(end, 12, if (doubt) Look.WARN else Look.DIM, font = if (doubt) Look.BOLD else Look.PLAIN, modifier = Modifier.widthIn(max = 160.dp).padding(start = 10.dp), lines = 1)
    }
}

@Composable
private fun date(ms: Long): String =
    DateUtils.formatDateTime(LocalContext.current, ms, if (DateUtils.isToday(ms)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)

// ---- below the list ----

@Composable
private fun Extras(s: UiState, model: AppModel) {
    if (s.removable > 0) Row(Modifier.padding(top = GAP), verticalAlignment = Alignment.CenterVertically) {
        Words(if (s.removable == 1) "1 sample here is also on your MPC" else "${s.removable} samples here are also on your MPC", 13, Look.INK, modifier = Modifier.weight(1f))
        Small("REMOVE FROM PHONE", Look.ORANGE, Look.INK, enabled = s.online, click = model::removeFromPhone)
    }
    if (s.skipped > 0) Wide("Skipped: ${s.skipped}") { model.go(Tab.SKIPPED) }
    if (s.allFiles) Wide("All files on the card") { model.go(Tab.CARD) }
}

@Composable
private fun Wide(text: String, click: () -> Unit) = Key("$text  \u203A", Look.PAD, Look.INK, Modifier.fillMaxWidth().padding(top = GAP), height = 44.dp, click = click)

/** Player, and pads for the category, for the open sample. */
@Composable
private fun Panel(p: Playing, choices: Choices?, model: AppModel) = Column(Modifier.padding(top = GAP).fillMaxWidth().panel(Look.PAD_PANEL, 10.dp).padding(GAP)) {
    val mute = p.state == Playback.State.MUTE
    val playing = p.state == Playback.State.PLAYING
    val loading = p.state == Playback.State.LOADING
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!mute) Key(if (playing) "\u275A\u275A" else if (loading) "\u2026" else "\u25B6\uFE0E", Look.GREEN, Look.INK, Modifier.size(48.dp), size = 20, spoken = if (playing) "Pause" else if (loading) "Loading" else "Play", click = model::playPause)
        var at by remember { mutableIntStateOf(0) }
        var all by remember { mutableIntStateOf(0) }
        LaunchedEffect(p.state, p.name) { do { at = model.position; all = model.duration; delay(60) } while (playing) }
        Column(Modifier.weight(1f)) {
            Words(p.name, 13, Look.WHITE, font = Look.MEDIUM, modifier = Modifier.padding(start = 16.dp), lines = 1, cut = TextOverflow.MiddleEllipsis)
            val from = (if (p.time == 0L) listOf(p.from) else listOf(p.from, Formatter.formatShortFileSize(LocalContext.current, p.size), date(p.time), if (mute) "not audio" else "")) + (if (p.onPhone) "on phone" else "")
            from.filter { it.isNotEmpty() }.joinToString(" \u00B7 ").let { if (it.isNotEmpty()) Words(it, 12, Look.WHITE, modifier = Modifier.padding(start = 16.dp), lines = 2) }
            if (!mute) Position(at, all, playing || p.state == Playback.State.PAUSED) { model.seek(it); at = it }
        }
        if (!mute) Words(if (p.state == Playback.State.FAILED) "Can't play" else time(at, all), 13, Look.YELLOW, font = Look.MONO)
    }
    if (choices == null) return@Column
    Row(Modifier.padding(top = 6.dp)) {
        for (loop in listOf(false, true)) Pad(if (loop) "LOOP" else "ONE SHOT", if (choices.loop == loop) Look.CYAN else Look.PAD, Look.INK, selected = choices.loop == loop) { model.chooseKind(loop) }
    }
    Fours(choices.names + null) { n ->
        if (n == null) Pad("Skip", Look.BUTTON, Look.WHITE) { model.decide(null) }
        else Pad(n, if (n == choices.on) Look.ORANGE else Look.PAD, Look.INK, selected = n == choices.on) { model.decide(n) }
    }
}

private fun time(at: Int, all: Int): String =
    if (all < 60_000) String.format(Locale.ROOT, "%.1f s", all / 1000f) else String.format(Locale.ROOT, "%d:%02d / %d:%02d", at / 60_000, at / 1000 % 60, all / 60_000, all / 1000 % 60)

/** Where the player is, to drag. It jumps once the finger lets go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Position(at: Int, all: Int, enabled: Boolean, seek: (Int) -> Unit) {
    var drag by remember { mutableStateOf(false) }
    val end = maxOf(1, all).toFloat()
    val state = remember { SliderState(value = 0f) } // from 0 to 1
    LaunchedEffect(at, end, drag) { if (!drag) state.value = (at / end).coerceIn(0f, 1f) }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Slider(state, { drag = true; state.value = it }, Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(18.dp).semantics { contentDescription = "Position" }, enabled,
            onValueChangeFinished = { if (drag) seek((state.value * end).toInt()); drag = false },
            thumb = { Box(Modifier.size(12.dp).background(if (enabled) Look.CYAN else Look.PAD, CircleShape)) },
            track = {
                Box(Modifier.fillMaxWidth().height(2.dp).background(Look.PAD.copy(alpha = 0.3f))) { Box(Modifier.fillMaxWidth(state.value).height(2.dp).background(Look.CYAN)) }
            })
    }
}
