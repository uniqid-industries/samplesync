package com.uniqidindustries.samplesync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog as Window
import androidx.compose.ui.window.DialogProperties

/** The app's own dialogs, above the screen. */
enum class Sheet { NONE, SETTINGS, FOLDER, LICENSES, WRONG_FOLDER }

/** @param buttons texts and what they do; the first one stands left when there are three, or when it is an aside */
@Composable
private fun Paper(close: () -> Unit, left: Pair<String, () -> Unit>?, right: List<Pair<String, () -> Unit>>, content: @Composable ColumnScope.() -> Unit) = Window(close, DialogProperties(usePlatformDefaultWidth = false)) {
    Column(Modifier.padding(horizontal = 31.dp).widthIn(max = 560.dp).fillMaxWidth().panel(Look.ROW, 12.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(20.dp, 20.dp, 20.dp, 4.dp), content = content)
        Row(Modifier.padding(horizontal = 11.dp)) {
            if (left != null) Choice(left.first, left.second)
            Spacer(Modifier.weight(1f))
            for ((text, click) in right) Choice(text, click)
        }
    }
}

@Composable
private fun Choice(text: String, click: () -> Unit) = Box(Modifier.heightIn(min = 54.dp).press(click = click).padding(horizontal = 12.dp), Alignment.Center) { Words(text, 16, Look.INK) }

@Composable
private fun Title(text: String) = Words(text, 20, Look.INK, font = Look.MEDIUM, modifier = Modifier.padding(bottom = 10.dp).semantics { heading() })

/** A question by AppModel, or something to know. */
@Composable
fun Question(d: Dialog, answer: (Int?) -> Unit) {
    val cancel = { answer(null) }
    if (d.text == null) Paper(cancel, null, emptyList()) {
        Title(d.title)
        d.choices.forEachIndexed { i, c -> Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).press { answer(i) }, Alignment.CenterStart) { Words(c, 16, Look.INK) } }
        Spacer(Modifier.height(12.dp))
    } else Paper(cancel, null, if (d.choices.isEmpty()) listOf("OK" to cancel) else listOf("Cancel" to cancel, d.choices[0] to { answer(0) })) {
        Title(d.title)
        Words(d.text, 15, Look.INK)
    }
}

/** @param pickFolder opens Android's folder picker */
@Composable
fun Sheets(open: Sheet, s: UiState, model: AppModel, show: (Sheet) -> Unit, pickFolder: () -> Unit) {
    when (open) {
        Sheet.NONE -> { }
        Sheet.SETTINGS -> Settings(s, model, show, pickFolder)
        Sheet.FOLDER -> FolderName(s.folder, model) { show(Sheet.SETTINGS) }
        Sheet.LICENSES -> Licenses { show(Sheet.NONE) }
        Sheet.WRONG_FOLDER -> Question(Dialog("CAN'T USE THIS FOLDER",
            "Pick a folder in the storage of this phone. In the menu of the folder picker, choose the name of your phone instead of Downloads or a cloud service.", emptyList())) { show(Sheet.SETTINGS) }
    }
}

@Composable
private fun Heading(text: String, first: Boolean = false) = Words(text, 13, Look.DIM, font = Look.STRONG, modifier = Modifier.padding(top = if (first) 0.dp else 20.dp).semantics { heading() })

@Composable
private fun Settings(state: UiState, model: AppModel, show: (Sheet) -> Unit, pickFolder: () -> Unit) {
    val sources = state.sources
    val wide = Modifier.fillMaxWidth().padding(top = 8.dp)
    Paper({ show(Sheet.NONE) }, "Licenses" to { show(Sheet.LICENSES) }, listOf("Close" to { show(Sheet.NONE) })) {
        Heading("Folders on this phone", true)
        if (sources.isEmpty()) Words("None. You can still share samples to this app.", 13, Look.DIM)
        for (s in sources) Row(wide, verticalAlignment = Alignment.CenterVertically) {
            Words(s.label(), 15, Look.INK, modifier = Modifier.weight(1f))
            Key("Remove", Look.BUTTON, Look.WHITE, padding = PaddingValues(horizontal = 10.dp), spoken = "Remove " + s.label()) { model.setSources(sources - s) }
        }
        Key("Add folder", Look.CYAN, Look.INK, wide, click = pickFolder)
        if (Source.SPLICE !in sources) Key("Add Splice", Look.CYAN, Look.INK, wide) { model.setSources(listOf(Source.SPLICE) + sources) }
        Heading("Folder on the MPC")
        Key("Samples/User/" + state.folder, Look.BUTTON, Look.WHITE, wide, padding = PaddingValues(8.dp)) { if (model.mayChangeFolder()) show(Sheet.FOLDER) }
    }
}

@Composable
private fun FolderName(now: String, model: AppModel, close: () -> Unit) {
    val name = rememberTextFieldState(now)
    var refused by rememberSaveable { mutableStateOf<String?>(null) }
    val wrong = refused == name.text.toString() // until something is changed
    val save = { val text = name.text.toString(); if (model.setFolder(text)) close() else refused = text } // stays open when the name is no good
    Paper(close, "Default" to { name.setTextAndPlaceCursorAtEnd(MpcWriter.FOLDER) }, listOf("Cancel" to close, "Save" to save)) {
        Words("Folder in Samples/User. Samples that are on the MPC already stay where they are.", 13, Look.DIM)
        BasicTextField(name, Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, end = 4.dp).semantics { contentDescription = "Folder on the MPC"; if (wrong) error(WRONG) },
            textStyle = Look.style(18, Look.INK, Look.PLAIN), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Look.INK),
            decorator = { field -> Column { Box(Modifier.padding(vertical = 6.dp)) { field() }; Box(Modifier.fillMaxWidth().height(1.dp).background(if (wrong) Look.RED else Look.DIM)) } })
        if (wrong) Words(WRONG, 12, Look.RED, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
    }
}

private const val WRONG = "Use letters, numbers and spaces, with / between folders"

/** The app's own license and those of the libraries in it, from the same files as in the repository. */
@Composable
private fun Licenses(close: () -> Unit) {
    val assets = LocalContext.current.assets
    val text = remember {
        val marks = Regex("(?m)^(```.*\\R|#+ )")
        listOf("LICENSE", "THIRD_PARTY_NOTICES.md").joinToString("", "SampleSync\n\n") { f -> marks.replace(assets.open(f).use { it.readBytes().decodeToString() }, "") + "\n\n" } +
                "Not affiliated with or endorsed by Akai Professional, inMusic or Splice."
    }
    Paper(close, null, listOf("Close" to close)) { Words(text, 12, Look.INK, font = Look.MONO) }
}
