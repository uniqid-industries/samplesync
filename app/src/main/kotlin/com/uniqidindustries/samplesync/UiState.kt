package com.uniqidindustries.samplesync

/** SKIPPED belongs to NEW, and CARD (all files on the card) to EXPORTS. */
enum class Tab { NEW, SKIPPED, MPC, EXPORTS, CARD }

/** The status light: searching, connected, or not. */
enum class Light { SEARCHING, CONNECTED, OFF }

/** Everything on the screen. AppModel makes a new one after every change; the screen only draws it, and formats dates and sizes. */
data class UiState(
    val tab: Tab,
    val light: Light,
    val head: String,
    val text: String,
    /** New samples, and samples on the MPC, for the tabs. */
    val fresh: Int,
    val onMpc: Int,
    val online: Boolean,
    /** Busy with something on the MPC that may not be interrupted by leaving: the screen stays on. */
    val syncing: Boolean,
    /** The open folder in CARD, such as "Projects / Song"; empty for the list to start from. */
    val place: String,
    /** When the list in MPC was read, if that isn't now. */
    val lastSeen: Long?,
    val folders: Folders?,
    val rows: List<Row>,
    /** Press and hold marks a sample. */
    val marks: Boolean,
    /** Instead of the rows, when there are none. */
    val empty: String?,
    /** How many samples REMOVE FROM PHONE is about, and how many are in Skipped. 0: not shown. */
    val removable: Int,
    val skipped: Int,
    /** The way to CARD. */
    val allFiles: Boolean,
    val main: MainButton?,
    val tools: List<ToolButton>,
    val playing: Playing?,
    val choices: Choices?,
    /** Back does something inside the app. */
    val back: Boolean,
    val dialog: Dialog?,
    /** For Settings: the folders on this phone, and the one on the MPC. */
    val sources: List<Source>,
    val folder: String,
)

/** The pads with the folders on the MPC: to look into, or after MOVE to move to. */
data class Folders(val hint: String?, val kinds: List<Kind>, val pads: List<Pad>, val enabled: Boolean) {
    enum class Lit { NO, OPEN, SUGGESTED }

    /** One shots or loops. @param odd how many samples in it seem to belong elsewhere */
    data class Kind(val loop: Boolean, val odd: Int, val on: Boolean)
    data class Pad(val where: Category, val count: Int, val odd: Int, val lit: Lit)
}

/** The pads to give the open sample a category. @param on the one it has */
data class Choices(val loop: Boolean, val names: List<String>, val on: String?)

sealed interface Row {
    /** @param undecided how many of its samples are in the first group */
    data class Header(val pack: Pack, val count: Int, val undecided: Int, val closed: Boolean, val buttons: List<HeaderButton>) : Row

    /** A folder on the card, to open. */
    data class Folder(val entry: MpcClient.Entry) : Row

    /**
     * @param from below the name, unless it is empty
     * @param end what matters in this list, or null for the time of the sample
     * @param doubt its name says that it belongs elsewhere
     */
    data class Line(val sample: Library.Sample, val name: String, val from: String, val end: String?, val mark: Mark, val doubt: Boolean, val indent: Boolean) : Row

    enum class Mark { NONE, OPEN, UNPICKED, PICKED }
}

/** A group in the list. @param name null for the samples without a category, of any pack */
class Pack(val name: String?) {
    val samples = ArrayList<Library.Sample>() // below this heading
    val all = ArrayList<Library.Sample>() // and also those without a category
}

data class HeaderButton(val what: What, val count: Int, val enabled: Boolean = true) {
    enum class What { SYNC, SKIP, UNSKIP, DELETE, SHARE }
}

data class MainButton(val text: String, val look: Look, val enabled: Boolean) {
    enum class Look { SYNC, STOP, UNSKIP }
}

data class ToolButton(val what: What, val count: Int = 0, val enabled: Boolean = true) {
    enum class What { SELECT, DONE, ALL, NONE, UNDO, MOVE, CANCEL, SAVE, SHARE }
}

/** @param from where it came from, or the folder it is in */
data class Playing(val name: String, val from: String, val size: Long, val time: Long, val onPhone: Boolean, val state: Playback.State)

/** @param choices what can be answered besides Cancel, or nothing when there is only something to read */
data class Dialog(val title: String, val text: String?, val choices: List<String>)

/** What has to happen once, outside what the screen shows. */
sealed interface Effect {
    data class Toast(val text: String) : Effect
    data class Share(val samples: List<Library.Sample>) : Effect
    /** Android asks the user before it does this. */
    data class Trash(val uris: List<String>) : Effect
    data object AskAudio : Effect
    /** Only on Android versions that have a permission for the local network. */
    data object AskNetwork : Effect
    data class ScrollTo(val row: Int) : Effect
    data object ScrollToTop : Effect
}
