package com.uniqidindustries.samplesync

import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

/** The whole app without its screen: a stand-in phone, and the SSH server that is set up like the MPC. */
class AppModelTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val limit: Timeout = Timeout.seconds(60)
    private lateinit var uiThread: Thread
    private val ui = Executors.newSingleThreadExecutor { r -> Thread(r, "ui").also { uiThread = it } }.asCoroutineDispatcher()
    private val context by lazy { FakeContext(folder.root) }
    private val phone by lazy { Phone(context) }
    private val sound = Silence()
    private val made = ArrayList<AppModel>()
    private lateinit var model: AppModel

    /** How to reach the MPC; a test can pull the cable. */
    @Volatile private var cable: () -> MpcClient = { TestCard.connect(null) }
    private val connections = java.util.concurrent.CopyOnWriteArrayList<MpcClient>()
    @Volatile private var mayRead = true
    @Volatile private var trusted = false

    /** The samples on the phone, by address. Those that start with file: are the app's own copies. */
    private class Phone(c: FakeContext) : Library(c) {
        class Item(val name: String, val pack: String, val content: ByteArray)
        val items = LinkedHashMap<String, Item>()
        val deleted = ArrayList<String>()
        val kept = LinkedHashMap<String, ByteArray>()
        @Volatile var reading: (String, InputStream) -> InputStream = { _, s -> s }
        @Volatile var received = Added()

        fun put(name: String, pack: String = "Pack", content: ByteArray = name.toByteArray(), at: String = "content://$name") = apply { items[at] = Item(name, pack, content) }

        override fun samples(): List<Sample> {
            val out = LinkedHashMap<String, Sample>()
            for ((at, i) in items) sha(i.content).let { h -> out[h]?.copies?.add(at) ?: out.put(h, Sample(at, i.name, "Splice", i.pack, listOf(i.pack), h, i.content.size.toLong())) }
            return out.values.toList()
        }
        override fun open(uri: String): InputStream = reading(uri, (items[uri] ?: throw FileNotFoundException(uri)).content.inputStream())
        override fun delete(uris: List<String>) { for (u in uris.filter(::own)) { deleted.add(u); items.remove(u) } }
        override fun add(uris: List<Uri>) = received
        override fun saved() = kept.keys.toSet()
        override fun save(mpc: MpcClient, s: Sample, stop: () -> Boolean): Boolean { kept[savedKey(s)] = mpc.read(s.path!!).use { it.readBytes() }; return true }
    }

    private class Silence : Playback {
        override var sample: Library.Sample? = null
        override var state = Playback.State.IDLE
        override val position = 0
        override val duration = 0
        override var changed: () -> Unit = {}
        var from: String? = null
        private fun set(s: Library.Sample?, to: Playback.State) { sample = s; state = to; changed() }
        override fun play(s: Library.Sample, here: String?) { from = here ?: s.path; set(s, Playback.State.PLAYING) }
        override fun mute(s: Library.Sample) = set(s, Playback.State.MUTE)
        override fun toggle() = set(sample, if (state == Playback.State.PLAYING) Playback.State.PAUSED else Playback.State.PLAYING)
        override fun pause() { if (state == Playback.State.PLAYING) toggle() }
        override fun seek(ms: Int) { }
        override fun stop() = set(null, Playback.State.IDLE)
        override fun close() = stop()
    }

    @Before fun card() = TestCard.reset()

    @After fun close() {
        for (m in made) on { m.viewModelScopeCancel() }
        File("/media/OTHER").deleteRecursively()
        ui.close()
    }

    private fun <T> on(job: () -> T): T = if (::uiThread.isInitialized && Thread.currentThread() === uiThread) job() else runBlocking(ui) { job() }
    /** On the UI thread, like the screen: never halfway through a change. */
    private val state get() = on { model.state.value }

    private fun await(what: String, seconds: Int = 20, until: (UiState) -> Boolean): UiState {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) { state.let { if (until(it)) return it }; Thread.sleep(5) }
        throw AssertionError("$what: ${state.head} / ${state.text}")
    }

    /** Starts the app. */
    private fun open(): UiState {
        val mpc = Resume.Connector { cable().also { connections.add(it) } }
        model = on { AppModel(phone, Library.ledger(context), mpc, Spare(mpc), sound, { mayRead }, { trusted = true }, ui, Dispatchers.IO, 10).also { made.add(it) } }
        on { model.start() }
        return settled()
    }

    private fun settled() = await("settles") { !it.syncing && it.light != Light.SEARCHING && it.head.isNotEmpty() }
    private fun effects(): List<Effect> = generateSequence { model.effects.tryReceive().getOrNull() }.toList()
    private fun lines() = state.rows.map { r -> when (r) { is Row.Header -> "# ${r.pack.name ?: "?"} ${r.count}"; is Row.Folder -> "${r.entry.name}/"; is Row.Line -> r.name } }
    private fun row(name: String) = state.rows.first { it is Row.Line && it.name == name || it is Row.Folder && it.entry.name == name || it is Row.Header && it.pack.name == name }
    private fun click(name: String) = on { model.click(row(name)) }
    private fun header(pack: String) = row(pack) as Row.Header
    private fun tool(what: ToolButton.What) = on { model.tool(what) }
    private fun go(t: Tab) = on { model.go(t) }
    private fun main() = on { model.mainClick() }
    private fun onCard(path: String): Path = TestCard.ours.resolve(path)
    private fun category(folder: String) = Category.parse(folder)!!

    // ---- new samples ----

    @Test fun reads() {
        phone.put("kick_a.wav").put("x1.wav").put("snare_b.wav", "Other")
        val s = open()
        check("connected, with what is new", s.head == "CONNECTED" && s.text == "3 new\n1 without a category" && s.fresh == 3 && s.online && s.light == Light.CONNECTED)
        check("undecided first, then the packs ${lines()}", lines() == listOf("# ? 1", "x1.wav", "# Other 1", "snare_b.wav", "# Pack 1", "kick_a.wav"))
        check("a whole pack can go at once", header("Pack").buttons.map { it.what to it.count } == listOf(HeaderButton.What.SYNC to 1, HeaderButton.What.SKIP to 2) && header("Pack").undecided == 1 && header("Other").buttons.isEmpty())
        check("the category at the end", (row("snare_b.wav") as Row.Line).end == "One shot / Snares" && (row("x1.wav") as Row.Line).end == "Pack")
        check("the button counts what has a category", s.main == MainButton("SYNC 2", MainButton.Look.SYNC, true))
        click("Pack")
        check("a pack closes", lines() == listOf("# ? 1", "x1.wav", "# Other 1", "snare_b.wav", "# Pack 1"))
    }

    @Test fun withoutTheMpc() {
        cable = { throw Problem.NotFound() }
        phone.put("kick_a.wav")
        val s = open()
        check("no MPC: says so, and the list can still be done", s.head == "NO MPC FOUND" && s.light == Light.OFF && s.fresh == 1 && !s.main!!.enabled)
        check("asks about the local network", Effect.AskNetwork in effects())
        click("kick_a.wav")
        check("plays what is on the phone", sound.from == "content://kick_a.wav" && state.playing!!.state == Playback.State.PLAYING)
        cable = { TestCard.connect(null) }
        on { model.load() }
        check("and connects later", settled().head == "CONNECTED")
    }

    @Test fun noAccess() {
        mayRead = false
        phone.put("kick_a.wav")
        val s = open()
        check("asks for access first", s.head == "NO ACCESS" && s.fresh == 0 && effects() == listOf(Effect.AskAudio))
        on { model.load() }
        check("not twice in a row", Effect.AskAudio !in effects())
        mayRead = true
        on { model.load() }
        check("reads once it may", settled().fresh == 1)
    }

    @Test fun choosing() {
        phone.put("x1.wav").put("x2.wav").put("x3.wav", "Zed").put("kick.wav")
        open()
        click("x1.wav")
        check("opens and plays", sound.sample?.name == "x1.wav" && state.choices!!.names.first() == "Kicks" && state.choices!!.on == null && state.back)
        on { model.decide("Snares") }
        check("on to the next in the pack", sound.sample?.name == "x2.wav" && (row("x1.wav") as Row.Line).end == "One shot / Snares")
        on { model.decide(null) }
        check("skipped, and on to the next pack", sound.sample?.name == "x3.wav" && state.skipped == 0 && "x2.wav" !in lines())
        on { model.chooseKind(true) }
        check("the pads for loops", state.choices!!.loop && state.choices!!.names.first() == "Drums")
        on { model.decide("Drums") }
        check("the last one stays open", sound.sample?.name == "x3.wav" && state.choices!!.on == "Drums")
        click("kick.wav")
        on { model.chooseKind(true) }
        check("kicks aren't loops: waits for a pad", (row("kick.wav") as Row.Line).end == "One shot / Kicks" && state.choices!!.on == null)
        on { model.back() }
        check("back closes it", state.playing == null && !state.back && state.skipped == 1 && sound.state == Playback.State.IDLE)
        go(Tab.SKIPPED)
        check("in Skipped", lines() == listOf("# Pack 1", "x2.wav") && state.main == MainButton("UNSKIP", MainButton.Look.UNSKIP, false))
        click("x2.wav")
        main()
        on { model.back() }
        check("and back in New", state.tab == Tab.NEW && state.fresh == 4)
    }

    // ---- syncing ----

    @Test fun syncs() {
        phone.put("kick_a.wav").put("hat_b.wav").put("snare_c.wav", "Other").put("x1.wav", "Other")
        open()
        on { model.header(header("Pack").pack, HeaderButton.What.SYNC) }
        settled()
        check("one pack", state.head == "DONE" && state.text == "2 synced\n1 without a category" && Files.exists(onCard("One Shots/Kicks/kick_a.wav")) && !Files.exists(onCard("One Shots/Snares/snare_c.wav")))
        check("gone from New, on the MPC", state.fresh == 2 && state.onMpc == 2 && state.removable == 2)
        main()
        settled()
        check("then the rest", state.text == "1 synced\n1 without a category" && Files.readString(onCard("One Shots/Snares/snare_c.wav")) == "snare_c.wav")
        check("the list of origins is on the card", Origin.parse(Files.readAllBytes(onCard(".samplesync-origins"))).map { it.name }.toSet() == setOf("kick_a.wav", "hat_b.wav", "snare_c.wav"))
        main()
        check("nothing left to send", !state.syncing && !state.main!!.enabled)
        check("remembered after a restart", open().run { fresh == 1 && onMpc == 3 && text == "1 new\n1 without a category" })
        Files.delete(onCard("One Shots/Kicks/kick_a.wav"))
        on { model.load() }
        settled()
        check("deleted on the MPC: doesn't come back by itself", state.fresh == 1 && state.removable == 2 && state.skipped == 1)
        go(Tab.SKIPPED)
        check("but is in Skipped", (row("kick_a.wav") as Row.Line).end == "No longer on MPC")
        click("kick_a.wav")
        main()
        go(Tab.NEW)
        main()
        settled()
        check("and goes again when asked", Files.exists(onCard("One Shots/Kicks/kick_a.wav")) && state.skipped == 0)
    }

    /** Closes all connections in the middle of reading this sample, once. */
    private fun dropAt(name: String, then: () -> Unit = {}) {
        var done = false
        phone.reading = { uri, s ->
            if (done || !uri.endsWith(name)) s else object : InputStream() {
                override fun read() = s.read()
                override fun read(b: ByteArray, at: Int, len: Int): Int {
                    val n = s.read(b, at, minOf(len, 4096))
                    if (!done && s.available() < 500_000) { done = true; then(); connections.forEach { it.close() } }
                    return n
                }
            }
        }
    }

    @Test fun reconnects() {
        phone.put("kick_a.wav").put("kick_b.wav", content = bytes(1_000_000, 4)).put("kick_c.wav")
        open()
        dropAt("kick_b.wav")
        main()
        settled()
        check("continues after a drop, sending nothing twice", state.head == "DONE" && state.text == "3 synced" && Files.readAllBytes(onCard("One Shots/Kicks/kick_b.wav")).contentEquals(bytes(1_000_000, 4))
                && onCard("One Shots/Kicks").toFile().list()!!.toSet() == setOf("kick_a.wav", "kick_b.wav", "kick_c.wav"))
    }

    @Test fun cableOut() {
        phone.put("kick_a.wav").put("kick_b.wav", content = bytes(1_000_000, 4))
        open()
        dropAt("kick_b.wav") { cable = { throw Problem.NotFound() } }
        main()
        settled()
        check("says what went wrong and what is done", state.head == "CONNECTION LOST" && state.text.startsWith("1 synced\n") && state.light == Light.OFF && !state.online)
        check("the rest is still new", state.fresh == 1 && "kick_b.wav" in lines() && !Files.exists(onCard("One Shots/Kicks/kick_b.wav")))
        cable = { TestCard.connect(null) }
        on { model.load() }
        settled()
        main()
        settled()
        check("the next sync finishes it, without leftovers", state.text == "1 synced" && onCard("One Shots/Kicks").toFile().list()!!.toSet() == setOf("kick_a.wav", "kick_b.wav"))
    }

    @Test fun stops() {
        for (i in 1..5) phone.put("kick_$i.wav")
        open()
        phone.reading = { uri, s -> if (uri.endsWith("kick_2.wav")) on { model.mainClick() }; s }
        main()
        val s = settled()
        check("STOP finishes the sample and stops", s.head == "STOPPED" && s.text == "2 synced" && s.fresh == 3)
    }

    @Test fun oneFails() {
        phone.put("kick_a.wav").put("kick_b.wav")
        open()
        phone.reading = { uri, s -> if (uri.endsWith("kick_a.wav")) throw FileNotFoundException("java.x") else s }
        main()
        val s = settled()
        check("one that can't be read stays in the list, the rest goes on", s.head == "DONE" && s.text == "1 synced\n1 not copied, still in the list. Can't read it on this phone. Download or share it again." && lines() == listOf("# Pack 1", "kick_a.wav"))
    }

    @Test fun changedBeforeTheSync() {
        phone.put("kick_a.wav", content = "AAAA".toByteArray())
        open()
        phone.put("kick_a.wav", content = "BBBB".toByteArray())
        main()
        settled()
        check("not what was read before: not copied", state.text == "0 synced\n1 not copied, still in the list. It changed on this phone. Tap here, then sync again." && onCard("One Shots/Kicks").toFile().list()!!.isEmpty())
        on { model.tap() }
        settled()
        main()
        settled()
        check("after reading it again it is", state.text == "1 synced" && Files.readString(onCard("One Shots/Kicks/kick_a.wav")) == "BBBB")
    }

    @Test fun anotherMpc() {
        cable = { if (trusted) TestCard.connect(null) else throw MpcClient.HostKeyChanged() }
        phone.put("kick_a.wav")
        check("another MPC: says so", open().head == "DIFFERENT MPC")
        on { model.tap() }
        check("a tap asks first", state.dialog!!.choices == listOf("Use it") && !trusted)
        on { model.answer(null) }
        check("cancelled: still refused", !trusted && state.head == "DIFFERENT MPC")
        on { model.tap() }
        on { model.answer(0) }
        check("a yes connects, with the samples still there", settled().run { head == "CONNECTED" && fresh == 1 })
    }

    @Test fun nothingElseMeanwhile() {
        phone.put("kick_a.wav")
        open()
        var seen: UiState? = null
        phone.reading = { _, s ->
            on { model.load(); model.removeFromPhone(); model.tool(ToolButton.What.UNDO) }
            seen = state
            s
        }
        main()
        settled()
        check("during a sync: only STOP, and nothing else starts", seen!!.run { syncing && main == MainButton("STOP", MainButton.Look.STOP, true) && tools.isEmpty() && removable == 0 && head == "SYNCING" && text == "1 of 1\nkick_a.wav" }
                && state.text == "1 synced")
        on { check("the folder can't change either", model.mayChangeFolder()) }
    }

    @Test fun addsAFolderDuringASync() {
        phone.put("kick_a.wav")
        open()
        phone.reading = { _, s ->
            on { if (phone.items.size == 1) { phone.put("snare_new.wav", "New"); model.setSources(model.state.value.sources + Source.ofDocument("primary:Music/New")!!) } }
            s
        }
        main()
        val s = await("the new folder shows up") { !it.syncing && it.fresh == 1 }
        check("its samples are there, and the result of the sync stays", "snare_new.wav" in lines() && s.head == "DONE" && s.text == "1 synced")
    }

    @Test fun twoCards() {
        Files.createDirectories(Path.of("/media/OTHER/MPC-Sample/Samples/User"))
        phone.put("kick_a.wav")
        open()
        main()
        check("asks which card", state.dialog == Dialog("Which SD card?", null, listOf("CARD", "OTHER")) && !state.syncing)
        on { model.answer(null) }
        check("cancelled: nothing", state.dialog == null && !state.syncing)
        main()
        on { model.answer(1) }
        settled()
        check("on that card only", Files.exists(Path.of("/media/OTHER/MPC-Sample/Samples/User/SampleSync/One Shots/Kicks/kick_a.wav")) && !Files.exists(onCard("One Shots")))
        go(Tab.MPC)
        check("with the card in the list", lines() == listOf("OTHER: kick_a.wav"))
    }

    // ---- on the MPC ----

    private fun put(path: String, content: String = path) { onCard(path).let { Files.createDirectories(it.parent); Files.writeString(it, content) } }

    @Test fun moves() {
        put("One Shots/Hats/kick_a.wav")
        put("One Shots/Hats/hat_b.wav")
        phone.put("kick_a.wav", content = "One Shots/Hats/kick_a.wav".toByteArray())
        open()
        go(Tab.MPC)
        check("starts with a folder that has something, what looks wrong first", lines() == listOf("kick_a.wav", "hat_b.wav") && (row("kick_a.wav") as Row.Line).run { doubt && end == "Kicks?" })
        check("and a dot on its pad", state.folders!!.pads.first { it.where.name == "Hats" }.run { count == 2 && odd == 1 && lit == Folders.Lit.OPEN } && state.text == "2 samples in SampleSync")
        click("kick_a.wav")
        check("plays from the MPC, and is on the phone too", sound.from == "${onCard("One Shots/Hats/kick_a.wav")}" && state.playing!!.onPhone && state.choices == null)
        tool(ToolButton.What.MOVE)
        check("the suggested pad", state.folders!!.pads.first { it.where.name == "Kicks" }.lit == Folders.Lit.SUGGESTED && state.folders!!.hint == "Move kick_a.wav to:\nOr tap Hats to keep it there."
                && state.tools == listOf(ToolButton(ToolButton.What.CANCEL)))
        on { model.folder(category("One Shots/Kicks")) }
        settled()
        check("moved", state.head == "MOVED" && state.text == "1 sample to One Shots / Kicks" && Files.exists(onCard("One Shots/Kicks/kick_a.wav")) && !Files.exists(onCard("One Shots/Hats/kick_a.wav")))
        check("the phone knows its new folder", Library.ledger(context).category(sha("One Shots/Hats/kick_a.wav".toByteArray()), null)!!.folder() == "One Shots/Kicks")
        tool(ToolButton.What.UNDO)
        settled()
        check("undone", state.head == "MOVED BACK" && state.text == "1 sample back where it was" && Files.exists(onCard("One Shots/Hats/kick_a.wav")) && !state.tools.first { it.what == ToolButton.What.UNDO }.enabled)
        click("kick_a.wav")
        tool(ToolButton.What.MOVE)
        on { model.folder(category("One Shots/Hats")) }
        check("kept where it is: no more doubt", !(row("kick_a.wav") as Row.Line).doubt && Files.exists(onCard("One Shots/Hats/kick_a.wav")) && !state.syncing)
    }

    @Test fun movesSeveral() {
        for (n in listOf("a", "b", "c")) put("One Shots/Kicks/kick_$n.wav")
        open()
        go(Tab.MPC)
        check("the screen knows that it can", state.marks)
        check("press and hold marks", on { model.longClick(row("kick_b.wav")) } && (row("kick_b.wav") as Row.Line).mark == Row.Mark.PICKED && (row("kick_a.wav") as Row.Line).mark == Row.Mark.UNPICKED)
        tool(ToolButton.What.ALL)
        check("all of them", state.tools.map { it.what to it.count } == listOf(ToolButton.What.DONE to 0, ToolButton.What.NONE to 0, ToolButton.What.MOVE to 3))
        click("kick_a.wav")
        Files.delete(onCard("One Shots/Kicks/kick_c.wav"))
        tool(ToolButton.What.MOVE)
        on { model.folderKind(true) }
        on { model.folder(category("Loops/FX")) }
        settled()
        check("moves what is still there, and says what isn't", state.text == "1 sample to Loops / FX\n1 not moved. Not on the MPC any more? Tap here to look again." && Files.exists(onCard("Loops/FX/kick_b.wav")) && Files.exists(onCard("One Shots/Kicks/kick_a.wav")))
    }

    @Test fun lastSeen() {
        put("One Shots/Kicks/kick_a.wav")
        put("One Shots/Kicks/kick_b.wav")
        phone.put("kick_a.wav", content = "One Shots/Kicks/kick_a.wav".toByteArray())
        open()
        cable = { throw Problem.NotFound() }
        open()
        go(Tab.MPC)
        check("without the MPC: the last list, to look through", lines() == listOf("kick_a.wav", "kick_b.wav") && state.lastSeen!! > 0 && state.tools.isEmpty() && !on { model.longClick(row("kick_a.wav")) })
        effects()
        click("kick_b.wav")
        check("what isn't on the phone can't be heard", effects() == listOf(Effect.Toast("Connect your MPC to hear this sample")) && state.playing == null)
        click("kick_a.wav")
        check("what is, can", sound.from == "content://kick_a.wav" && state.playing!!.onPhone)
    }

    // ---- exports ----

    @Test fun exports() {
        val e = TestCard.user.resolve("Export")
        for (n in listOf("Song/Stems/1.wav", "Song/Stems/2.wav", "Song/mix.wav")) e.resolve(n).let { Files.createDirectories(it.parent); Files.writeString(it, n) }
        open()
        go(Tab.EXPORTS)
        await("reads") { it.rows.isNotEmpty() }
        check("folders of a song together, closed ${lines()}", lines().toSet() == setOf("# Song 1", "# Song/Stems 2", "mix.wav") && lines().run { indexOf("# Song/Stems 2") == indexOf("# Song 1") + 1 } && state.text == "4 exports, newest first" && state.allFiles)
        click("Song/Stems")
        check("opened", "1.wav" in lines() && (row("1.wav") as Row.Line).indent)
        on { model.header(header("Song/Stems").pack, HeaderButton.What.SHARE) }
        check("shares a folder", (effects().last() as Effect.Share).samples.map { it.name }.toSet() == setOf("1.wav", "2.wav"))
        click("1.wav")
        check("plays from the MPC", sound.from == "$e/Song/Stems/1.wav" && !state.playing!!.onPhone && state.playing!!.from == "Song/Stems")
        tool(ToolButton.What.SAVE)
        settled()
        check("saved", state.head == "SAVED" && state.text == "1 file is in Music/MPC Exports on this phone" && phone.kept.values.single().decodeToString() == "Song/Stems/1.wav")
        click("1.wav")
        check("and known to be on the phone", state.playing!!.onPhone)
        Files.writeString(e.resolve("Song/Stems/1.wav"), "Song/Stems/X.wav") // a new mix, with the same name and size
        Files.setLastModifiedTime(e.resolve("Song/Stems/1.wav"), java.nio.file.attribute.FileTime.fromMillis(1_000_000_000))
        go(Tab.EXPORTS)
        await("reads") { it.rows.isNotEmpty() }
        click("1.wav")
        check("a new mix is not on the phone yet", !state.playing!!.onPhone)
        go(Tab.CARD)
        await("reads") { it.rows.isNotEmpty() }
        check("all files", lines() == listOf("Exports/", "Samples/", "SD card CARD/") && state.head == "SAVED")
        click("Exports")
        await("reads") { "mix.wav" in lines() }
        check("into a folder", lines() == listOf("Song/", "mix.wav") && state.place == "Exports")
        on { model.back() }
        await("reads") { it.rows.size == 3 }
        on { model.back() }
        check("and back", state.tab == Tab.EXPORTS)
    }

    // ---- making room on the phone: only what is really on the card ----

    @Test fun removes() {
        phone.put("kick_a.wav").put("kick_b.wav").put("kick_c.wav").put("shared.wav", "Kicks", at = "file:///shared.wav").put("twice.wav", "Snares", at = "content://t1").put("twice.wav", "Snares", at = "content://t2")
        open()
        main()
        settled()
        check("five on both", state.removable == 5)
        Files.writeString(onCard("One Shots/Kicks/kick_b.wav"), "KICK_b.wav") // same name and size, other content
        Files.delete(onCard("One Shots/Kicks/kick_c.wav"))
        effects()
        on { model.removeFromPhone() }
        settled()
        check("says what is safe", state.head == "READY TO REMOVE" && state.text == "3 samples are safely on the MPC\n2 not on the MPC any more, so kept on this phone")
        check("names both kinds first", state.dialog!!.text == "They are on the MPC. 3 files go to Android's trash. 1 copy of a shared sample in this app is deleted for good; the files you shared stay where they are." && effects().none { it is Effect.Trash })
        on { model.answer(null) }
        check("cancelled: nothing is removed", state.head == "NOTHING REMOVED" && phone.deleted.isEmpty() && effects().none { it is Effect.Trash })
        on { model.removeFromPhone() }
        settled()
        on { model.answer(0) }
        check("Android gets only what is on the card right now", effects().filterIsInstance<Effect.Trash>().single().uris == listOf("content://kick_a.wav", "content://t1", "content://t2") && phone.deleted.isEmpty())
        on { model.removed(false) }
        check("no to Android: the app's own copies stay too", phone.deleted.isEmpty() && state.text == "Your samples are still on this phone.")
        on { model.removeFromPhone() }
        settled()
        on { model.answer(0) }
        for (u in listOf("content://kick_a.wav", "content://t1", "content://t2")) phone.items.remove(u) // what Android does
        on { model.removed(true) }
        settled()
        check("yes: gone, and it says how many", phone.deleted == listOf("file:///shared.wav") && state.head == "CONNECTED" && state.text.endsWith("\n3 removed from this phone\n2 not on the MPC any more, so kept on this phone"))
        check("what was changed or deleted on the MPC is still here", phone.items.keys == setOf("content://kick_b.wav", "content://kick_c.wav"))
        go(Tab.MPC)
        check("labels stay after the samples are gone", (state.rows + run { on { model.folder(category("One Shots/Snares")) }; state.rows }).filterIsInstance<Row.Line>().first { it.name == "twice.wav" }.from == "Splice · Snares")
    }

    @Test fun removesNothingWithoutTheMpc() {
        phone.put("kick_a.wav").put("shared.wav", "Kicks", at = "file:///shared.wav")
        open()
        main()
        settled()
        effects()
        cable = { throw Problem.NotFound() }
        on { model.removeFromPhone() }
        settled()
        check("no MPC, no removing", state.head == "NO MPC FOUND" && state.text.endsWith("\nNothing was removed.") && phone.deleted.isEmpty() && state.dialog == null && effects().none { it is Effect.Trash })
    }

    private fun readyToRemoveShared() {
        phone.put("shared.wav", "Kicks", at = "file:///shared.wav")
        open()
        main()
        settled()
        on { model.removeFromPhone() }
        settled()
        check("the question is there", state.dialog!!.title == "Remove 1 sample?")
    }

    @Test fun anOldQuestionGoes() {
        readyToRemoveShared()
        on { model.stop() }
        Files.delete(onCard("One Shots/Kicks/shared.wav"))
        on { model.start() }
        check("back in the app: the question is gone", state.dialog == null)
        on { model.answer(0) }
        settled()
        check("and nothing is removed", phone.deleted.isEmpty() && !state.text.contains("removed"))
    }

    @Test fun looksAgainAfterTheYes() {
        readyToRemoveShared()
        Files.delete(onCard("One Shots/Kicks/shared.wav"))
        on { model.answer(0) }
        settled()
        check("deleted on the MPC while the question was open: kept", phone.deleted.isEmpty() && state.text.endsWith("\n0 removed from this phone\n1 not on the MPC any more, so kept on this phone"))
    }

    @Test fun cableOutAfterTheYes() {
        readyToRemoveShared()
        cable = { throw Problem.NotFound() }
        on { model.answer(0) }
        settled()
        check("no MPC after the yes: kept, and it says so", phone.deleted.isEmpty() && state.head == "NO MPC FOUND" && state.text.startsWith("0 removed from this phone\n1 sample shared to this app not removed\n"))
    }

    @Test fun looksAgainAfterAndroidsQuestion() {
        phone.put("kick_a.wav").put("shared.wav", "Kicks", at = "file:///shared.wav")
        open()
        main()
        settled()
        on { model.removeFromPhone() }
        settled()
        on { model.answer(0) }
        phone.items.remove("content://kick_a.wav") // what Android does
        Files.delete(onCard("One Shots/Kicks/shared.wav"))
        on { model.removed(true) }
        settled()
        check("only what Android removed is gone", phone.deleted.isEmpty() && state.text.endsWith("\n1 removed from this phone\n1 not on the MPC any more, so kept on this phone"))
    }

    @Test fun keepsWhatChangedOnThePhone() {
        phone.put("kick_a.wav", content = "AAAA".toByteArray()).put("kick_b.wav").put("kick_b.wav", at = "content://b2")
        open()
        main()
        settled()
        phone.put("kick_a.wav", content = "BBBB".toByteArray()).put("kick_b.wav", content = "KICK_b.wav".toByteArray(), at = "content://b2") // same size, not read again yet
        effects()
        on { model.removeFromPhone() }
        settled()
        check("only files that are still the same go", effects().filterIsInstance<Effect.Trash>().single().uris == listOf("content://kick_b.wav") && state.text == "1 sample is safely on the MPC\n1 changed on this phone, so kept")
    }

    @Test fun removesOwnCopies() {
        phone.put("shared.wav", "Kicks", at = "file:///shared.wav")
        open()
        main()
        settled()
        on { model.removeFromPhone() }
        settled()
        check("only own copies: the app asks itself", state.dialog!!.run { title == "Remove 1 sample?" && choices == listOf("Remove") } && phone.deleted.isEmpty())
        on { model.answer(0) }
        settled()
        check("and deletes them after a yes", phone.deleted == listOf("file:///shared.wav"))
    }

    @Test fun deletesSkippedCopies() {
        phone.put("a.wav", "Zip", at = "file:///a.wav").put("b.wav", "Zip").put("c.wav", at = "file:///c.wav")
        open()
        on { model.header(header("Zip").pack, HeaderButton.What.SKIP) }
        go(Tab.SKIPPED)
        on { model.header(header("Zip").pack, HeaderButton.What.DELETE) }
        check("asks first", state.dialog!!.title == "Delete 1 sample?" && phone.deleted.isEmpty())
        on { model.answer(0) }
        settled()
        check("only the app's own copies in that pack", phone.deleted == listOf("file:///a.wav") && phone.items.size == 2)
    }

    // ---- the rest ----

    @Test fun shared() {
        open()
        phone.put("kick_new.wav", "Zip")
        phone.received = Library.Added().apply { fresh = 1; pack = "Zip" }
        effects()
        on { model.add(emptyList()) }
        await("arrives") { it.fresh == 1 && it.light != Light.SEARCHING }
        check("shared samples show up", lines() == listOf("# Zip 1", "kick_new.wav") && Effect.Toast("1 sample added") in effects() && state.dialog == null)
        phone.received = Library.Added().apply { problem = Inbox.Unplayable() }
        on { model.add(emptyList()) }
        check("or a reason why not", await("asks") { it.dialog != null }.dialog!!.run { title == "NOT FOR THE MPC" && choices.isEmpty() })
        on { model.answer(null) }
        check("which closes", state.dialog == null)
    }

    @Test fun settings() {
        phone.put("kick_a.wav")
        open()
        main()
        settled()
        check("a bad folder is refused", !on { model.setFolder("../x") } && state.folder == "SampleSync")
        check("another folder", on { model.setFolder(" /My Packs/Phone/ ") } && state.folder == "My Packs/Phone")
        settled()
        check("what was read belonged to the old one", state.onMpc == 0 && state.removable == 0 && state.skipped == 1)
        on { model.setSources(emptyList()) }
        check("folders on the phone", settled().online && state.sources.isEmpty())
    }
}

private fun AppModel.viewModelScopeCancel() = (this as androidx.lifecycle.ViewModel).let { v ->
    androidx.lifecycle.ViewModelStore().run { put("model", v); clear() }
}
