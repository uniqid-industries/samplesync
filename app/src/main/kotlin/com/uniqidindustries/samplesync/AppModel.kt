package com.uniqidindustries.samplesync

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.util.Locale
import java.util.TreeMap
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the app does and shows: new samples, to give a category and send to the MPC; the samples on the MPC, to move; and exports, to play, save and share.
 * Everything here is for the UI thread, except what is handed to in(): that blocks, on a thread of its own.
 * @param mayRead whether Android lets the app read the samples on the phone
 * @param forgetMpc makes the next MPC that answers the one to remember
 */
class AppModel(
    private val library: Library, private val ledger: Ledger, private val mpc: Resume.Connector, private val spare: Spare, private val player: Playback,
    private val mayRead: () -> Boolean, private val forgetMpc: () -> Unit, ui: CoroutineDispatcher, io: CoroutineDispatcher, private val pauseMs: Long = 2000,
) : ViewModel(CoroutineScope(SupervisorJob() + ui)) {
    private val worker = io.limitedParallelism(1) // reading the phone, then the MPC, in order
    private val browsing = io.limitedParallelism(1) // lists of files on the MPC; doesn't wait for a sync
    private val adding = io.limitedParallelism(1) // shared files; doesn't wait for the MPC
    private val spares = io.limitedParallelism(1) // keeps that one ready

    private var all: List<Library.Sample> = emptyList()
    private val closed = HashSet<String>() // names of packs
    private var doomed: Doomed? = null // waits for the answer to the question about removing
    private var removal: Dialog? = null // that question, when it is the app's own
    private var receiving = 0 // shared files being added
    private var light = Light.OFF
    private var head = ""
    private var text = ""
    private var tab = Tab.NEW
    private var files: List<Library.Sample>? = null // in EXPORTS or CARD; null until they are read
    private var dirs: List<MpcClient.Entry> = emptyList() // in CARD
    private val place = ArrayList<MpcClient.Entry>() // the open folders in CARD, the innermost last
    private val opened = HashSet<String>() // folders in EXPORTS that show their files
    private var saved: Set<String> = emptySet() // see Library.savedKey()
    private var unread: String? = null // why files couldn't be read
    @Volatile private var reading = 0 // the latest list of files; older answers are ignored
    private var selected: Library.Sample? = null
    private var kind = false // the pads show loop categories
    private var cards: List<String> = emptyList() // empty while not connected
    private var seen = library.seen() // what is on the MPC, or was when it was last connected
    private var open = Category(false, "Kicks") // the folder on the MPC that is on the screen
    private val picked = LinkedHashSet<Library.Sample>() // in that folder, to move together
    private var picking = false // marking samples
    private var moving = false // choosing the folder they go to
    private var undo: List<MpcWriter.Move> = emptyList()
    @Volatile private var request = 0 // the latest check of the connection; older answers are ignored
    private var note = "" // shown once, below the next summary
    private var unopened = true // the samples on the MPC weren't shown yet
    private var askedAudio = false
    private var busy: Busy? = null
    @Volatile private var stopSync = false
    private var dialog: Dialog? = null
    private var answered: (Int?) -> Unit = {}

    /** Working on the MPC; nothing else may start meanwhile. */
    private enum class Busy { STOPPABLE, MOVING, CHECKING }

    private val shown = MutableStateFlow(screen())
    val state: StateFlow<UiState> get() = shown
    private val pending = Channel<Effect>(Channel.UNLIMITED)
    val effects: ReceiveChannel<Effect> get() = pending

    init { player.changed = { shown.value = shown.value.copy(playing = playing()) } }

    private fun publish() {
        if (tab == Tab.MPC && unopened && seen.samples.isNotEmpty()) { // start with a folder that has something in it
            unopened = false
            if (inFolder(open).isEmpty()) open = first(false)
            if (inFolder(open).isEmpty()) open = first(true)
        }
        shown.value = screen()
    }

    private fun effect(e: Effect) { pending.trySend(e) }

    /**
     * Runs a job that may block, then what follows on the UI thread, unless the app is gone by then. The job catches its own exceptions.
     * What follows takes its turn behind what the job sent there itself; the result of withContext() could get ahead of that.
     */
    private fun <T> CoroutineDispatcher.run(job: () -> T, then: (T) -> Unit = {}) {
        viewModelScope.launch(this) {
            val result = job()
            onUi { then(result) }
        }
    }

    /** From within such a job. */
    private fun onUi(block: () -> Unit) { viewModelScope.launch { block() } }

    /** Works on the MPC, also when the connection drops. @return why it failed, or null */
    private fun work(name: String, job: Resume.Job): Exception? = try {
        Resume.run(mpc, job, { stopSync }, { onUi(::waiting) }, pauseMs)
        null
    } catch (e: Exception) {
        Log.w(TAG, name, e)
        e
    }

    // ---- the app comes and goes ----

    fun start() {
        spares.run({ spare.keep(true) })
        load()
    }

    fun stop() {
        spares.run({ spare.keep(false) })
        player.pause()
    }

    override fun onCleared() {
        stopSync = true
        reading++
        player.close()
        thread { spare.keep(false) } // the scope is gone
    }

    // ---- shared files ----

    /** Files that were shared to the app, or a zip opened with it. */
    fun add(uris: List<Uri>) {
        receiving++
        publish()
        adding.run({ library.add(uris) to library.samples() }) { (a, found) -> added(a, found) }
    }

    private fun added(a: Library.Added, found: List<Library.Sample>) {
        receiving--
        publish()
        if (a.fresh > 0 || a.known > 0) {
            go(Tab.NEW)
            a.pack?.let { closed.remove(it) }
            effect(Effect.Toast(if (a.fresh == 0) "These samples were added before" else "${count(a.fresh)} added"))
        }
        if (a.problem != null || a.fresh + a.known == 0) Problem.adding(a.problem).let { ask(Dialog(it.title, it.text, emptyList())) }
        if (busy != null) { all = found; reselect(); publish() } // the sync has its own list
        else load()
    }

    // ---- questions ----

    private fun ask(d: Dialog, answer: (Int?) -> Unit = {}) {
        dialog = d
        answered = answer
        publish()
    }

    /** @param choice one of Dialog.choices, or null for Cancel, OK or Back */
    fun answer(choice: Int?) {
        if (dialog == null) return
        dialog = null
        publish()
        answered(choice)
    }

    // ---- choosing ----

    private fun state(s: Library.Sample) = ledger.state(s.hash)
    private fun category(s: Library.Sample): Category = ledger.category(s.hash, s.guess) ?: s.guess

    fun click(row: Row) {
        when (row) {
            is Row.Header -> {
                val name = row.pack.name ?: return
                val set = if (tab == Tab.EXPORTS) opened else closed
                if (!set.remove(name)) set.add(name)
                publish()
            }
            is Row.Folder -> { place.add(row.entry); browse() }
            is Row.Line -> {
                val s = row.sample
                when {
                    tab == Tab.MPC && busy != null -> { }
                    picking -> pick(s)
                    s === selected -> playPause()
                    s.path != null && cards.isEmpty() && local(s) == null -> effect(Effect.Toast("Connect your MPC to hear this sample"))
                    else -> select(s)
                }
            }
        }
    }

    private fun mayMark() = tab != Tab.NEW && tab != Tab.SKIPPED && busy == null && cards.isNotEmpty()

    /** Marks a sample. @return false when there is nothing to mark here */
    fun longClick(row: Row): Boolean {
        if (!mayMark() || row !is Row.Line) return false
        pick(row.sample)
        return true
    }

    /** Opens a sample and plays it; null closes the panel. */
    private fun select(s: Library.Sample?) {
        selected = s
        picked.clear()
        picking = false
        moving = false
        if (s == null) player.stop()
        else {
            kind = category(s).loop
            if (Inbox.isAudio(s.name)) play(s) else player.mute(s)
        }
        publish()
        if (s != null) shown.value.rows.indexOfFirst { it is Row.Line && it.sample === s }.let { if (it >= 0) effect(Effect.ScrollTo(it)) }
    }

    /** Marks a sample on the MPC to move together with others, or takes the mark away. */
    private fun pick(s: Library.Sample) {
        if (!picking) {
            select(null)
            picking = true
        }
        moving = false
        if (!picked.remove(s)) picked.add(s)
        publish()
    }

    /** Back: out of the choice of a folder first, then out of the rest. */
    fun back() {
        if (moving) {
            moving = false
            publish()
        } else if (selected != null || picking) select(null)
        else if (tab == Tab.SKIPPED) go(Tab.NEW)
        else if (tab == Tab.CARD) up()
    }

    /** One shot or loop, for the open sample. */
    fun chooseKind(loop: Boolean) {
        val s = selected ?: return
        val now = category(s)
        kind = loop
        // Same category on the other side: done. Otherwise the choice waits for a pad.
        if (now.name != null && now.loop != loop && now.name in Category.names(loop)) ledger.choose(s.hash, Category(loop, now.name))
        publish()
    }

    /** Stores the choice for the open sample and moves on to the next one without a category. @param name null to skip it */
    fun decide(name: String?) {
        val s = selected ?: return
        if (name == null) ledger.skip(s.hash) else ledger.choose(s.hash, Category(kind, name))
        val open = listed().filter { category(it).name == null }
        val next = open.firstOrNull { it.pack == s.pack } ?: open.firstOrNull() // in the same pack, or else the first
        if (next != null) {
            closed.remove(next.pack)
            select(next)
        } else if (name == null) select(null)
        else publish() // stays open, without playing it again
    }

    // ---- the folders on the MPC ----

    /** Where the name of a sample on the MPC says it belongs, or null when it is fine where it is. */
    private fun doubt(s: Library.Sample): Category? = if (ledger.isSettled(s.guess, s.name, s.size)) null else Category.doubt(s.name, s.guess)

    private fun inFolder(c: Category) = seen.samples.filter { it.guess.folder() == c.folder() }

    /** The samples that Move is about: those marked, or else the one that is open. */
    private fun chosen(): List<Library.Sample> = if (picking) picked.toList() else listOfNotNull(selected)

    private fun openFolder(c: Category) {
        open = c
        val more = picking
        select(null)
        picking = more // goes on in the next folder
        publish()
        effect(Effect.ScrollToTop)
    }

    private fun first(loop: Boolean): Category = Category.names(loop).firstNotNullOfOrNull { n -> seen.samples.firstOrNull { it.guess.loop == loop && it.guess.name == n }?.guess }
        ?: Category(loop, Category.names(loop)[0])

    /** One shots or loops, on the pads with folders. */
    fun folderKind(loop: Boolean) {
        if (moving) { kind = loop; publish() }
        else if (open.loop != loop) openFolder(first(loop))
    }

    /** A pad with a folder: opens it, or after MOVE puts the samples there. */
    fun folder(c: Category) {
        if (!moving) { openFolder(c); return }
        val going = chosen()
        if (c.folder() == open.folder()) { // looked at it: this is where it belongs
            for (s in going) ledger.settle(c, s.name, s.size)
            select(null)
        } else move(going.map { MpcWriter.Move(checkNotNull(it.path), it.guess, c, it.name, it.size) }, false)
    }

    /** The buttons at the bottom of the tabs with what is on the MPC. */
    fun tool(what: ToolButton.What) {
        val going = chosen()
        when (what) {
            ToolButton.What.SELECT -> { select(null); picking = true; publish() }
            ToolButton.What.DONE -> select(null)
            ToolButton.What.ALL -> { picked.addAll(listed()); publish() }
            ToolButton.What.NONE -> { picked.clear(); publish() }
            ToolButton.What.UNDO -> move(undo, true)
            ToolButton.What.CANCEL -> back()
            ToolButton.What.SAVE -> save(going)
            ToolButton.What.SHARE -> if (going.isNotEmpty()) effect(Effect.Share(going))
            ToolButton.What.MOVE -> if (going.isNotEmpty()) {
                moving = true
                kind = (doubt(going[0]) ?: open).loop
                publish()
            }
        }
    }

    // ---- the list ----

    /** Synced before, but not on the MPC any more. */
    private fun gone(s: Library.Sample) = state(s) == Ledger.State.SENT && s.hash in seen.missing

    private fun isSkipped(s: Library.Sample) = state(s) == Ledger.State.SKIPPED || gone(s)

    /** On this phone and on the MPC. */
    private fun both() = all.filter { state(it) == Ledger.State.SENT && !gone(it) }

    fun go(t: Tab) {
        if (t == Tab.CARD) place.clear()
        tab = t
        files = null // of the other tab
        describe()
        if (t == Tab.EXPORTS || t == Tab.CARD) { browse(); return }
        select(null)
        effect(Effect.ScrollToTop)
    }

    /** The samples in the open tab, in order. */
    private fun listed(): List<Library.Sample> = when (tab) {
        Tab.EXPORTS, Tab.CARD -> files.orEmpty()
        Tab.MPC -> inFolder(open).sortedWith(compareBy<Library.Sample> { doubt(it) == null }.thenBy { it.name.lowercase(Locale.ROOT) })
        Tab.SKIPPED -> byPack(all.filter(::isSkipped)) { true }
        // What still needs a category comes first, then the packs.
        Tab.NEW -> byPack(all.filter { state(it) == Ledger.State.NEW }) { it.name != null }
    }

    private fun byPack(some: List<Library.Sample>, first: (Category) -> Boolean): List<Library.Sample> = some.map { it to category(it) }
        .sortedWith(compareBy<Pair<Library.Sample, Category>> { (_, c) -> first(c) }.thenBy { (s, _) -> s.pack.lowercase(Locale.ROOT) }.thenBy { (s, _) -> s.pack }
            .thenBy { (_, c) -> if (c.name == null) "" else c.folder() }.thenBy { (s, _) -> s.name.lowercase(Locale.ROOT) }).map { it.first }

    private fun rows(items: List<Library.Sample>): List<Row> = when (tab) {
        Tab.CARD -> dirs.map { Row.Folder(it) } + items.map(::line)
        Tab.MPC -> items.map(::line)
        Tab.EXPORTS -> exportRows(items)
        Tab.NEW, Tab.SKIPPED -> packRows(items)
    }

    /** The folders of a song stand together, where its newest file would, and its own files before its stems. */
    private fun exportRows(items: List<Library.Sample>): List<Row> {
        val packs = TreeMap<String, Pack>()
        for (s in items) if (s.pack.isNotEmpty()) packs.getOrPut(s.pack) { Pack(s.pack) }.run { samples.add(s); all.add(s) }
        val done = HashSet<String>()
        return items.flatMap { s ->
            if (s.pack.isEmpty()) listOf(line(s))
            else if (!done.add(song(s.pack))) emptyList()
            else packs.values.filter { song(it.name!!) == song(s.pack) }.flatMap { group(it, it.name !in opened) }
        }
    }

    private fun packRows(items: List<Library.Sample>): List<Row> {
        val undecided = Pack(null)
        val packs = TreeMap<String, Pack>(compareBy<String> { it.lowercase(Locale.ROOT) }.thenBy { it })
        for (s in items) {
            val p = packs.getOrPut(s.pack) { Pack(s.pack) }
            p.all.add(s)
            (if (tab == Tab.SKIPPED || category(s).name != null) p else undecided).samples.add(s)
        }
        return (if (undecided.samples.isEmpty()) emptyList() else group(undecided, false)) + packs.values
            .filterNot { it.samples.isEmpty() && it.all.size == 1 } // it is in the first group, and there is nothing to do for a whole pack
            .flatMap { group(it, it.name in closed) }
    }

    private fun group(p: Pack, closed: Boolean): List<Row> =
        listOf(Row.Header(p, p.samples.size, if (p.name == null) 0 else p.all.size - p.samples.size, closed, headerButtons(p))) + (if (closed) emptyList() else p.samples.map(::line))

    private fun headerButtons(p: Pack): List<HeaderButton> {
        if (busy != null || p.name == null) return emptyList()
        val several = p.all.size > 1 // one sample is just as quick by itself
        return when (tab) {
            Tab.EXPORTS -> if (picking) emptyList() else listOf(HeaderButton(HeaderButton.What.SHARE, p.samples.size))
            Tab.NEW -> if (!several) emptyList() else listOfNotNull(
                if (p.samples.isEmpty()) null else HeaderButton(HeaderButton.What.SYNC, p.samples.size, cards.isNotEmpty()), HeaderButton(HeaderButton.What.SKIP, p.all.size))
            Tab.SKIPPED -> listOfNotNull(if (several) HeaderButton(HeaderButton.What.UNSKIP, p.all.size) else null,
                if (ownCopies(p).isEmpty()) null else HeaderButton(HeaderButton.What.DELETE, 0))
            else -> emptyList()
        }
    }

    /** A button of a pack. */
    fun header(p: Pack, what: HeaderButton.What) {
        when (what) {
            HeaderButton.What.SHARE -> effect(Effect.Share(p.samples))
            HeaderButton.What.SYNC -> chooseCard(p.name)
            HeaderButton.What.SKIP -> { for (s in p.all) ledger.skip(s.hash); select(null) }
            HeaderButton.What.UNSKIP -> unskip(p.all)
            HeaderButton.What.DELETE -> deleteCopies(p)
        }
    }

    private fun unskip(some: List<Library.Sample>) {
        for (s in some) ledger.renew(s.hash)
        select(null)
    }

    /** Skipped samples that were shared to the app: it has its own copies, which nothing else can remove. */
    private fun ownCopies(p: Pack) = p.all.filterNot(::gone).flatMap { it.copies }.filter(Library::own)

    private fun deleteCopies(p: Pack) {
        val own = ownCopies(p)
        ask(Dialog("Delete ${count(own.size)}?", "This deletes the copies in this app. The files you shared stay where they are.", listOf("Delete"))) {
            if (it != 0) return@ask
            select(null)
            adding.run({ library.delete(own) }) { load() }
        }
    }

    /** A sample, with what matters in this list at the end; on the MPC also where it came from. */
    private fun line(s: Library.Sample): Row.Line {
        val d = if (tab == Tab.MPC) doubt(s) else null
        val k = category(s)
        val end = when {
            tab == Tab.NEW -> if (k.name == null) s.pack else (if (k.loop) "Loop / " else "One shot / ") + k.name
            s.time > 0 -> null
            tab == Tab.SKIPPED -> if (gone(s)) "No longer on MPC" else ""
            d == null -> ""
            d.name == s.guess.name -> if (d.loop) "Loop?" else "One shot?"
            else -> d.name + "?"
        }
        val mark = if (picking) (if (s in picked) Row.Mark.PICKED else Row.Mark.UNPICKED) else if (s === selected) Row.Mark.OPEN else Row.Mark.NONE
        return Row.Line(s, (if (s.path != null && cards.size > 1) cardOf(s.path) + ": " else "") + s.name,
            if (tab == Tab.MPC && s.origin != null) s.origin.full() else "", end, mark, d != null, tab == Tab.EXPORTS && s.pack.isNotEmpty())
    }

    // ---- the screen ----

    private fun screen(): UiState {
        val online = cards.isNotEmpty()
        val syncing = busy != null
        val items = listed()
        val rows = rows(items)
        val extras = tab == Tab.NEW && selected == null && !syncing
        return UiState(
            tab = tab, light = light, head = head, text = displayed(),
            fresh = all.count { state(it) == Ledger.State.NEW }, onMpc = seen.samples.size, online = online, syncing = syncing,
            place = place.joinToString(" / ") { it.name }, lastSeen = if (tab == Tab.MPC && !online && seen.samples.isNotEmpty()) seen.at else null,
            folders = if (tab == Tab.MPC && seen.samples.isNotEmpty()) folders() else null,
            rows = rows, marks = mayMark(), empty = if (rows.isEmpty()) empty() else null,
            removable = if (extras) both().size else 0, skipped = if (extras) all.count(::isSkipped) else 0,
            allFiles = tab == Tab.EXPORTS && online && selected == null && !picking && !syncing,
            main = mainButton(), tools = if (online && !syncing) tools(items) else emptyList(),
            playing = playing(),
            choices = selected?.takeIf { tab == Tab.NEW && !syncing }?.let { s -> category(s).let { Choices(kind, Category.names(kind), if (it.loop == kind) it.name else null) } },
            back = selected != null || picking || moving || tab == Tab.SKIPPED || tab == Tab.CARD, dialog = dialog,
            sources = library.sources(), folder = library.folder(),
        )
    }

    private fun empty(): String = when (tab) {
        Tab.SKIPPED -> "Nothing is skipped."
        Tab.EXPORTS, Tab.CARD -> if (cards.isEmpty()) "Connect your MPC to hear, save and share what is on it."
            else unread ?: if (files == null) "Reading the card" else if (tab == Tab.CARD) "This folder is empty." else "There are no exports on your MPC yet."
        Tab.NEW -> "No new samples.\n\nDownload some with Splice, share audio files or a zipped pack to SampleSync, or add a folder in Settings."
        Tab.MPC -> if (seen.samples.isNotEmpty()) "This folder is empty."
            else if (cards.isEmpty()) "Connect your MPC to see its samples here, and to move them to another category."
            else "There are no samples in ${library.folder()} on your MPC yet."
    }

    private fun folders(): Folders {
        val going = if (moving) chosen() else emptyList()
        val better = going.mapNotNull { doubt(it)?.folder() }.toSet()
        val loop = if (moving) kind else open.loop
        fun odd(some: List<Library.Sample>) = if (moving) 0 else some.count { doubt(it) != null }
        return Folders(
            if (!moving) null else "Move " + (going.singleOrNull()?.name ?: count(going.size)) + " to:"
                    + (if (better.isEmpty()) "" else "\nOr tap ${open.name} to keep ${if (going.size == 1) "it" else "them"} there."),
            listOf(false, true).map { l -> Folders.Kind(l, odd(seen.samples.filter { it.guess.loop == l }), loop == l) },
            Category.names(loop).map { n ->
                val c = Category(loop, n)
                val samples = inFolder(c)
                Folders.Pad(c, samples.size, odd(samples), if (c.folder() in better) Folders.Lit.SUGGESTED else if (c.folder() == open.folder()) Folders.Lit.OPEN else Folders.Lit.NO)
            }, busy == null)
    }

    private fun mainButton(): MainButton? {
        if (busy == null && tab != Tab.NEW && tab != Tab.SKIPPED) return null
        val ready = all.count { state(it) == Ledger.State.NEW && category(it).name != null }
        val sync = if (ready > 0) "SYNC $ready" else "SYNC"
        return when (busy) {
            Busy.STOPPABLE -> MainButton("STOP", MainButton.Look.STOP, true)
            Busy.MOVING -> MainButton("MOVING", MainButton.Look.SYNC, false)
            Busy.CHECKING -> MainButton(sync, MainButton.Look.SYNC, false)
            null -> if (tab == Tab.SKIPPED) MainButton("UNSKIP", MainButton.Look.UNSKIP, selected != null)
                else MainButton(sync, MainButton.Look.SYNC, ready > 0 && cards.isNotEmpty())
        }
    }

    private fun tools(items: List<Library.Sample>): List<ToolButton> {
        val loose = tab == Tab.EXPORTS || tab == Tab.CARD
        if (tab != Tab.MPC && !loose) return emptyList()
        if (moving) return listOf(ToolButton(ToolButton.What.CANCEL))
        val going = chosen()
        val n = if (picking) going.size else 0
        val can = going.isNotEmpty()
        val select = if (picking) ToolButton(ToolButton.What.DONE) else ToolButton(ToolButton.What.SELECT, enabled = items.isNotEmpty())
        if (loose) return listOf(select, ToolButton(ToolButton.What.SAVE, n, can), ToolButton(ToolButton.What.SHARE, n, can))
        return listOf(select,
            if (!picking) ToolButton(ToolButton.What.UNDO, enabled = undo.isNotEmpty())
            else ToolButton(if (items.isNotEmpty() && picked.containsAll(items)) ToolButton.What.NONE else ToolButton.What.ALL, enabled = items.isNotEmpty()),
            ToolButton(ToolButton.What.MOVE, n, can))
    }

    private fun playing(): Playing? = selected?.let { playing(player.sample ?: it) }

    private fun playing(s: Library.Sample) = Playing(s.name, s.origin?.full() ?: if (s.time == 0L) "" else s.pack, s.size, s.time,
        local(s) != null || s.time > 0 && Library.savedKey(s) in saved && library.isSaved(s), player.state)

    /** For the display while connected. */
    private fun summary(): String {
        if (tab == Tab.MPC) return "${count(seen.samples.size)} in ${library.folder()}"
        if (tab == Tab.EXPORTS) return files?.let { "${it.size}" + (if (it.size == 1) " export" else " exports, newest first") } ?: "Exports"
        if (tab == Tab.CARD) return "All files, read only"
        val fresh = all.filter { state(it) == Ledger.State.NEW }
        val open = fresh.count { category(it).name == null }
        return if (all.isEmpty()) "No samples on this phone" else if (fresh.isEmpty()) "Everything is synced" else "${fresh.size} new" + (if (open == 0) "" else "\n$open without a category")
    }

    /** Keeps the summary right, unless the display has something else to say. */
    private fun describe() { if (busy == null && head == ONLINE) display(Light.CONNECTED, ONLINE, summary()) }

    /** Only the display, so it can follow a sync closely: publish() what else changed first. */
    private fun display(l: Light, head: String, text: String) {
        light = l
        this.head = head
        this.text = text
        shown.value = shown.value.copy(light = l, head = head, text = displayed())
    }

    private fun displayed() = if (receiving == 0) text else "$text\nAdding your shared samples"

    private fun waiting() = display(Light.SEARCHING, "WAITING FOR MPC", "The MPC stopped answering. This usually passes within a minute; it continues by itself.")

    // ---- samples on the MPC ----

    private fun disconnected() {
        cards = emptyList()
        undo = emptyList()
        reading++
        files = null
        dirs = emptyList()
        if (picking || moving || selected?.path != null) select(null)
    }

    /** The copy on this phone of a sample on the MPC, or null. */
    private fun local(s: Library.Sample): Library.Sample? =
        if (s.path == null || s.time > 0) null else MpcWriter.key(s.name, s.size).let { key -> both().lastOrNull { MpcWriter.key(it.name, it.size) == key } }

    /** @param missing null for the same as before, except what was sent */
    private fun saw(now: List<Library.Sample>, missing: Set<String>?, sent: Set<String> = emptySet()) {
        seen = Library.Seen(System.currentTimeMillis(), now, (missing ?: seen.missing) - sent)
        library.save(seen)
    }

    // ---- exports and other files on the MPC: only read, played, saved and shared ----

    private fun cardOf(path: String) = path.split("/")[2]

    /** The outermost folder, with the card before it when there are more. */
    private fun song(folders: String): String = folders.split("/").let { if (cards.size > 1 && it.size > 1) it[0] + "/" + it[1] else it[0] }

    /** From an open folder to the one it is in, and from the first list back to the exports. */
    private fun up() {
        if (place.isEmpty()) { go(Tab.EXPORTS); return }
        place.removeAt(place.lastIndex)
        browse()
    }

    /** Opens the list of the tab from the start. */
    private fun browse() {
        files = null
        dirs = emptyList()
        select(null)
        effect(Effect.ScrollToTop)
        readFiles()
    }

    private class Found(val files: List<Library.Sample>, val dirs: List<MpcClient.Entry>, val saved: Set<String>, val problem: Problem?)

    /** Reads the exports, or the open folder on the card. */
    private fun readFiles() {
        val mine = ++reading
        unread = null
        if (cards.isEmpty()) { publish(); return }
        val exports = tab == Tab.EXPORTS
        val several = cards.size > 1
        val dir = place.lastOrNull()?.path
        browsing.run({
            if (mine != reading) return@run null
            var found: List<Library.Sample> = emptyList()
            var dirs: List<MpcClient.Entry> = emptyList()
            val look = Resume.Job { c ->
                if (exports) found = c.exports().map { (e, below) -> Library.Sample(e, listOf(if (several) cardOf(e.path) else "", below).filter { it.isNotEmpty() }.joinToString("/")) }
                else (if (dir == null) c.places() else c.visible(dir)).partition { it.dir }.let { (d, f) -> dirs = d; found = f.map { Library.Sample(it, "") } }
            }
            try {
                if (!spare.quick(look)) Resume.run(mpc, look, { mine != reading }, { }, pauseMs)
                Found(found, dirs, library.saved(), null)
            } catch (e: Exception) {
                Log.w(TAG, "files", e)
                Found(emptyList(), emptyList(), emptySet(), Problem.of(e, false))
            }
        }) { f ->
            if (f == null || mine != reading) return@run
            files = f.files
            dirs = f.dirs
            saved = f.saved
            unread = f.problem?.text
            reselect()
            publish()
            describe()
        }
    }

    /** Before anything that works on the MPC for a while. */
    private fun begin(b: Busy, head: String, text: String) {
        busy = b
        stopSync = false
        request++ // an older check may not change the display any more
        select(null)
        display(Light.SEARCHING, head, text)
    }

    private fun progress(head: String, text: String) = onUi { if (busy != null) display(Light.SEARCHING, head, text) }

    /** Copies files from the MPC to this phone. */
    private fun save(some: List<Library.Sample>) {
        if (busy != null || some.isEmpty() || cards.isEmpty()) return
        begin(Busy.STOPPABLE, "SAVING", "0 of ${some.size}")
        worker.run({
            var done = 0
            var failed = 0
            val left = ArrayDeque(some)
            val why = work("save") { c ->
                while (!stopSync && left.isNotEmpty()) {
                    val s = left.first()
                    progress("SAVING", "${done + failed + 1} of ${some.size}\n${s.name}")
                    try {
                        if (!library.save(c, s) { stopSync }) return@work
                        library.wasSaved(s)
                        done++
                    } catch (e: Exception) {
                        Log.w(TAG, "save", e)
                        if (e is Inbox.NoRoom || !c.isConnected()) throw e
                        failed++
                    }
                    left.removeFirst()
                }
            }
            val have = library.saved()
            onUi {
                busy = null
                saved = have
                if (why != null && why !is Inbox.NoRoom) disconnected()
                publish()
                val text = "$done" + (if (done == 1) " file is" else " files are") + " in " + (if (some.all { Inbox.isAudio(it.name) }) "Music" else "Music or Download") + "/MPC Exports on this phone" +
                        (if (failed == 0) "" else "\n$failed not saved. Not on the MPC any more? Tap here to look again.")
                if (why != null) Problem.of(why, true).let { display(if (why is Inbox.NoRoom) Light.CONNECTED else Light.OFF, it.title, text + "\n" + it.text) }
                else display(Light.CONNECTED, if (stopSync) "STOPPED" else if (done == 0) "NOT SAVED" else "SAVED", text)
            }
        })
    }

    /** Renames the samples on the card; nothing is copied or deleted. */
    private fun move(moves: List<MpcWriter.Move>, undoing: Boolean) {
        if (busy != null || moves.isEmpty() || cards.isEmpty()) return
        val on = cards
        val folder = library.folder()
        begin(Busy.MOVING, "MOVING", count(moves.size))
        worker.run({
            val done = LinkedHashSet<MpcWriter.Move>()
            var failed = 0
            var now: List<Library.Sample> = emptyList()
            val left = ArrayDeque(moves)
            val why = work("move") { c ->
                while (!stopSync && left.isNotEmpty()) {
                    val m = left.first()
                    try {
                        MpcWriter(c, cardOf(m.from), folder).move(m)
                        done.add(m)
                        val target = checkNotNull(m.target)
                        if (!undoing) ledger.settle(m.to, target.substringAfterLast('/'), m.size)
                        // The same sample on this phone, now or later, gets the new category too.
                        val hash = c.sha256(target)
                        if (ledger.state(hash) == Ledger.State.SENT) ledger.sent(hash, m.to)
                    } catch (e: Exception) {
                        Log.w(TAG, "move", e)
                        if (e is MpcWriter.CardGone || !c.isConnected()) throw e
                        if (m !in done) failed++
                    }
                    left.removeFirst()
                }
                now = library.onCard(c, on, folder)
            }
            onUi { moved(done.toList(), failed, undoing, now, why) }
        })
    }

    private fun moved(done: List<MpcWriter.Move>, failed: Int, undoing: Boolean, now: List<Library.Sample>, why: Exception?) {
        busy = null
        if (why != null) disconnected()
        else {
            saw(now, null)
            undo = if (undoing) emptyList() else done.map { it.back() }
            if (undoing && done.isNotEmpty()) open = done[0].to // see them come back
        }
        publish()
        val text = when {
            done.isEmpty() -> "Nothing was moved."
            done.size == 1 && undoing -> "1 sample back where it was"
            undoing -> "${count(done.size)} back where they were"
            else -> "${count(done.size)} to ${done[0].to.folder().replace("/", " / ")}"
        } + (if (failed == 0) "" else "\n$failed not moved. Not on the MPC any more? Tap here to look again.")
        if (why != null) Problem.of(why, true).let { display(Light.OFF, it.title, text + "\n" + it.text) }
        else display(Light.CONNECTED, if (done.isEmpty()) "NOT MOVED" else if (undoing) "MOVED BACK" else "MOVED", text)
    }

    // ---- the player ----

    private fun play(s: Library.Sample) {
        if (s.path == null) player.play(s, s.uri)
        else if (s.time > 0 || cards.isNotEmpty()) player.play(s, null)
        else local(s)?.let { player.play(s, it.uri) } // then only one that is on the phone too can be opened
    }

    fun playPause() {
        val s = player.sample
        if (player.state == Playback.State.FAILED && s != null) play(s) else player.toggle()
    }

    fun seek(ms: Int) = player.seek(ms)
    val position: Int get() = player.position
    val duration: Int get() = player.duration

    // ---- phone and MPC ----

    private class Looked(val cards: List<String>, val samples: List<Library.Sample>, val missing: Set<String>)

    /** A tap on the display: tries again, or asks about another MPC first. */
    fun tap() {
        if (busy != null || head != Problem.DIFFERENT) { load(); return }
        ask(Dialog("Use this MPC?", "Only do this if you connected another MPC, or its software was reinstalled. The app remembers this one from now on. Your samples and choices stay.", listOf("Use it"))) {
            if (it != 0) return@ask
            forgetMpc()
            load()
        }
    }

    /** Reads the samples on the phone, then looks for the MPC and for samples that are on its card already. */
    fun load() {
        dropRemoval()
        if (busy != null) return
        if (!mayRead()) {
            if (!askedAudio) effect(Effect.AskAudio)
            askedAudio = !askedAudio // the next tap asks again
            display(Light.OFF, "NO ACCESS", "Allow access to music and audio to find your samples. Tap here, or use Android's settings for this app.")
            return
        }
        val mine = ++request
        val folder = library.folder()
        display(Light.SEARCHING, "READING", "Looking for your MPC over USB")
        worker.run({
            val found = library.samples()
            onUi { if (mine == request) { all = found; reselect(); publish() } }
            var looked: Looked? = null
            var why: Exception? = null
            try {
                val there = HashMap<String, Category>()
                Resume.run(mpc, { looked = look(it, found, folder, there) }, { mine != request }, { onUi { if (mine == request) waiting() } }, pauseMs)
                there.forEach(ledger::sent)
            } catch (e: Exception) {
                Log.w(TAG, "connect", e)
                why = e
            }
            looked to why
        }) { (looked, why) ->
            if (looked != null && why == null && looked.cards.isNotEmpty()) spares.run(::keepReady)
            if (mine != request) return@run
            if (looked == null || why != null) {
                disconnected()
                publish()
                Problem.of(checkNotNull(why), false).let { display(Light.OFF, it.title, it.text) }
                effect(Effect.AskNetwork)
                return@run
            }
            cards = looked.cards
            if (cards.isNotEmpty()) saw(looked.samples, looked.missing)
            reselect()
            publish()
            if (tab == Tab.EXPORTS || tab == Tab.CARD) readFiles()
            if (cards.isEmpty()) display(Light.OFF, "NO CARD", "The MPC has no SD card with an MPC-Sample folder.")
            else display(Light.CONNECTED, ONLINE, summary() + note)
            note = ""
        }
    }

    /** Only reads: sync() and removeFromPhone() write. @param there gets the samples of the phone that turn out to be on a card */
    private fun look(c: MpcClient, found: List<Library.Sample>, folder: String, there: MutableMap<String, Category>): Looked {
        val fresh = found.filter { ledger.unplaced(it.hash) }.associate(::asked)
        val sent = found.filter { state(it) == Ledger.State.SENT && it.hash !in fresh }.associate(::asked)
        val on = c.cards()
        for (card in on) MpcWriter(c, card, folder).present(fresh, there)
        // What the cards say comes first, then what this phone still has.
        for (card in on)
            try {
                library.learn(MpcWriter(c, card, folder).origins())
            } catch (e: Exception) { // only the labels depend on it
                if (!c.isConnected()) throw e
                Log.w(TAG, "origins", e)
            }
        library.learn(found.filter { it.hash in there || it.hash in sent }.map { Library.origin(it, "") })
        val samples = library.onCard(c, on, folder)
        val missing = on.fold(sent) { left, card -> MpcWriter(c, card, folder).missing(left) }
        return Looked(on, samples, missing.keys)
    }

    /** For MpcWriter.present() and missing(). */
    private fun asked(s: Library.Sample) = s.hash to arrayOf<Any>(s.name, s.size)

    private fun keepReady() {
        try { spare.ready() } catch (e: Exception) { Log.w(TAG, "spare", e) } // then the next tap makes one
    }

    /** After reading the phone again the sample objects are new. */
    private fun reselect() {
        if (picking) select(null)
        val s = selected ?: return
        val from = if (s.path == null) all else if (s.time == 0L) seen.samples else files.orEmpty()
        val now = from.firstOrNull { it.hash == s.hash }
        if (now != null) selected = now else select(null)
    }

    /** The button at the bottom: sync everything, stop, or bring back a skipped sample. */
    fun mainClick() {
        when {
            busy == Busy.STOPPABLE -> stopSync = true
            busy != null -> { }
            tab == Tab.SKIPPED -> selected?.let { unskip(listOf(it)) }
            else -> chooseCard(null)
        }
    }

    /** @param pack only this one, or null for everything */
    private fun chooseCard(pack: String?) {
        val names = cards
        if (names.size == 1) sync(names[0], pack)
        else if (names.isNotEmpty()) ask(Dialog("Which SD card?", null, names)) { if (it != null) sync(names[it], pack) }
    }

    private fun sync(card: String, pack: String?) {
        if (busy != null) return
        val folder = library.folder()
        val on = cards
        val todo = all.filter { state(it) == Ledger.State.NEW && (pack == null || pack == it.pack) }.map { it to category(it) }.filter { it.second.name != null }
        if (todo.isEmpty()) return
        begin(Busy.STOPPABLE, "SYNCING", "0 of ${todo.size}")
        worker.run({
            var done = 0
            var failed = 0
            var first: Exception? = null
            var after: List<Library.Sample> = emptyList()
            val left = ArrayDeque(todo)
            val why = work("sync") { c ->
                val w = MpcWriter(c, card, folder)
                w.cleanUp()
                while (!stopSync && left.isNotEmpty()) {
                    val (s, to) = left.first()
                    progress("SYNCING", "${done + failed + 1} of ${todo.size}\n${s.name}")
                    try {
                        val at = w.send({ library.open(checkNotNull(s.uri)) }, s.size, s.hash, s.name, to)
                        if (s.guess.name == null || s.guess.folder() != to.folder()) ledger.settle(to, at.substringAfterLast('/'), s.size) // the user's choice
                        ledger.sent(s.hash, to)
                        library.learn(listOf(Library.origin(s, LocalDate.now().toString())))
                        done++
                    } catch (e: Exception) {
                        Log.w(TAG, s.name, e)
                        if (e is MpcWriter.CardFull || !c.isConnected()) throw e
                        if (e is MpcWriter.SampleChanged) library.forgetHash(s.hash)
                        if (first == null) first = e
                        failed++
                    }
                    left.removeFirst()
                }
                remember(c, w)
                after = library.onCard(c, on, folder)
            }
            onUi {
                if (why == null) saw(after, null, todo.mapTo(HashSet()) { it.first.hash })
                synced(done, failed, first, why)
            }
        })
    }

    /** Writes on the card where its samples came from. When only that fails, the phone still knows, and the next time adds it. */
    private fun remember(c: MpcClient, w: MpcWriter) {
        try {
            w.remember(library.origins().values)
        } catch (e: Exception) {
            if (!c.isConnected()) throw e
            Log.w(TAG, "origins", e)
        }
    }

    private fun synced(done: Int, failed: Int, sample: Exception?, why: Exception?) {
        busy = null
        if (why != null && why !is MpcWriter.CardFull) disconnected()
        publish()
        val left = all.count { state(it) == Ledger.State.NEW && category(it).name == null }
        val text = "$done synced" + (if (failed == 0) "" else "\n$failed not copied, still in the list. ${Problem.sample(sample)}") + (if (left == 0) "" else "\n$left without a category")
        if (why != null) Problem.of(why, true).let { display(Light.OFF, it.title, text + "\n" + it.text) }
        else display(Light.CONNECTED, if (stopSync) "STOPPED" else "DONE", text)
    }

    // ---- making room on the phone ----

    /** What is really on the card, and the files on this phone that hold the same right now, by hash. */
    private class Checked(val there: Set<String>, val same: Map<String, List<String>>, val why: Exception?)

    /** Compares the content of both sides, now. Blocks. @param copies the files of a sample that it is about */
    private fun check(some: List<Library.Sample>, on: List<String>, folder: String, copies: (Library.Sample) -> List<String>, more: (MpcClient, Set<String>) -> Unit = { _, _ -> }): Checked {
        val there = HashMap<String, Category>()
        val why = work("clean up") { c ->
            for (card in on) MpcWriter(c, card, folder).present(some.associate(::asked), there)
            more(c, there.keys)
        }
        if (why != null) return Checked(emptySet(), emptyMap(), why)
        val same = some.filter { it.hash in there }.associate { s -> s.hash to copies(s).filter { library.contentOf(it) == s.hash } }
        for ((hash, files) in same) if (files.isEmpty()) library.forgetHash(hash)
        return Checked(there.keys, same, null)
    }

    /**
     * Moves synced samples to the phone's trash, and deletes the app's own copies of shared ones, but only those whose exact content is on the card right now:
     * a sample that was deleted on the MPC may have its last copy here.
     */
    fun removeFromPhone() {
        if (busy != null || cards.isEmpty()) return
        val sent = both()
        val on = cards
        val folder = library.folder()
        begin(Busy.CHECKING, "CHECKING", "Looking for ${count(sent.size)} on the MPC")
        worker.run({
            check(sent, on, folder, { it.copies }) { c, there ->
                // Once they are gone from this phone, nothing else tells where they came from.
                library.learn(sent.filter { it.hash in there }.map { Library.origin(it, "") })
                for (card in on) remember(c, MpcWriter(c, card, folder))
            }
        }) { remove(sent, it, on, folder) }
    }

    /** Samples of which the app deletes its own copies, after the last yes and another look at the card. @param going all samples that go, also those in Android's question */
    private class Doomed(val samples: List<Library.Sample>, val going: Int, val gone: Int, val changed: Int, val cards: List<String>, val folder: String)

    private fun kept(gone: Int, changed: Int) = (if (gone == 0) "" else "\n$gone not on the MPC any more, so kept on this phone") +
            (if (changed == 0) "" else "\n$changed changed on this phone, so kept")

    private fun remove(sent: List<Library.Sample>, now: Checked, on: List<String>, folder: String) {
        busy = null
        if (now.why != null) disconnected()
        publish()
        if (now.why != null) {
            Problem.of(now.why, true).let { display(Light.OFF, it.title, it.text + "\nNothing was removed.") }
            return
        }
        val uris = ArrayList<String>()
        val own = ArrayList<Library.Sample>()
        var copies = 0 // of the app's own
        var going = 0
        for (s in sent) {
            val same = now.same[s.hash].orEmpty()
            if (same.isEmpty() || uris.size + same.size > MAX_TRASH) continue
            val (mine, others) = same.partition(Library::own)
            uris.addAll(others)
            copies += mine.size
            if (mine.isNotEmpty()) own.add(s)
            going++
        }
        val gone = sent.size - now.there.size
        val changed = now.same.values.count { it.isEmpty() }
        val kept = kept(gone, changed)
        if (going == 0) { display(Light.CONNECTED, "NOTHING REMOVED", kept.trim()); return }
        doomed = Doomed(own, going, gone, changed, on, folder)
        display(Light.CONNECTED, "READY TO REMOVE", "$going" + (if (going == 1) " sample is" else " samples are") + " safely on the MPC" + kept)
        if (uris.isEmpty()) // Android has nothing to ask, so the app does
            askRemoval(Dialog("Remove ${count(going)}?", "They are on the MPC. This deletes the copies in this app; the files you shared stay where they are.", listOf("Remove"))) { removed(it == 0) }
        else if (own.isEmpty()) effect(Effect.Trash(uris))
        else // Android only asks about the files, so the app first tells about its own copies.
            askRemoval(Dialog("Remove $going samples?", "They are on the MPC. ${uris.size}" + (if (uris.size == 1) " file goes" else " files go") + " to Android's trash. $copies"
                    + (if (copies == 1) " copy of a shared sample in this app is" else " copies of shared samples in this app are") + " deleted for good; the files you shared stay where they are.",
                listOf("Next"))) { if (it == 0) effect(Effect.Trash(uris)) else removed(false) }
    }

    private fun askRemoval(d: Dialog, answer: (Int?) -> Unit) {
        ask(d, answer)
        removal = d
    }

    /** What was on the card a while ago says nothing about now, so the question goes when the app comes back or the connection changes. */
    private fun dropRemoval() {
        val d = removal ?: return
        removal = null
        if (dialog !== d) return // answered
        dialog = null
        doomed = null
        publish()
    }

    /** Android's question about Effect.Trash. */
    fun trash(uris: List<String>) = library.trash(uris)

    /** Android couldn't even ask. */
    fun trashFailed() {
        doomed = null
        display(Light.CONNECTED, "NOTHING REMOVED", "Android couldn't remove the samples. Tap here, then try again.")
    }

    /** The answer to Android's question, or to the app's own. That may have taken a while, so what can't be restored is compared once more. */
    fun removed(yes: Boolean) {
        val d = doomed
        doomed = null
        if (!yes) {
            display(Light.CONNECTED, "NOTHING REMOVED", "Your samples are still on this phone.")
            return
        }
        if (d == null || busy != null) { load(); return } // the app was restarted meanwhile: its own copies stay
        if (d.samples.isEmpty()) {
            note = "\n${d.going} removed from this phone" + kept(d.gone, d.changed)
            load()
            return
        }
        begin(Busy.CHECKING, "CHECKING", "Looking for ${count(d.samples.size)} on the MPC once more")
        worker.run({
            val now = check(d.samples, d.cards, d.folder, { it.copies.filter(Library::own) })
            library.delete(now.same.values.flatten())
            now
        }) { now ->
            busy = null
            val gone = if (now.why == null) d.samples.size - now.there.size else 0
            val changed = now.same.values.count { it.isEmpty() }
            val left = if (now.why == null) gone + changed else d.samples.size
            val text = "${d.going - left} removed from this phone" + kept(d.gone + gone, d.changed + changed)
            if (now.why == null) {
                note = "\n" + text
                load()
            } else {
                disconnected()
                publish()
                Problem.of(now.why, true).let { display(Light.OFF, it.title, "$text\n${count(left)} shared to this app not removed\n${it.text}") }
            }
        }
    }

    // ---- settings ----

    fun setSources(s: List<Source>) {
        library.setSources(s)
        publish()
        if (busy == null) load()
        else adding.run({ library.samples() }) { all = it; reselect(); publish() } // the sync has its own list
    }

    /** @return false when it can't be changed now */
    fun mayChangeFolder(): Boolean {
        if (busy != null) effect(Effect.Toast("Wait until the sync is done"))
        return busy == null
    }

    /** @return false when the name is no good */
    fun setFolder(name: String): Boolean {
        val f = OUTER_SLASHES.replace(name.trim { it <= ' ' }, "")
        if (!MpcWriter.isFolder(f)) return false
        library.setFolder(f)
        disconnected()
        seen = Library.Seen() // what was read belongs to the old folder
        unopened = true
        publish()
        load()
        return true
    }

    private companion object {
        const val TAG = "SampleSync"
        const val ONLINE = "CONNECTED"
        const val MAX_TRASH = 500 // files per question; Android has a limit
        val OUTER_SLASHES = Regex("^/+|/+$")

        fun count(n: Int) = "$n" + (if (n == 1) " sample" else " samples")
    }
}
