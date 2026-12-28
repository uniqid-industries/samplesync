package com.uniqidindustries.samplesync

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the app keeps on the phone. The texts and files have to stay as version 0.11.4 wrote them, or people lose their data in an update. */
class LibraryTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var context: FakeContext
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private fun file(name: String) = File(folder.root, name)
    private fun open() = Library(context)
    private fun origin(hash: String, name: String, pack: String = "Pack") = Origin(hash, 5, "2026-01-02", "Splice", pack, name)

    @Before fun phone() { context = FakeContext(folder.root) }

    @Test fun settings() {
        val l = open()
        check("a fresh start: Splice, and the usual folder on the MPC", l.sources() == listOf(Source.SPLICE) && l.folder() == "SampleSync")
        l.setSources(listOf(Source.ofDocument("primary:Music/Kits")!!, Source.SPLICE))
        l.setFolder("My Packs/Phone")
        check("the stored settings are those of 0.11.4", context.preferences["settings"] == mapOf(
            "sources" to "external_primary:Music/Kits/\nexternal_primary:Download/Splice/Samples/\n", "folder" to "My Packs/Phone"))
        check("and read back", open().sources().map { it.label() } == listOf("Music/Kits", "Splice") && open().folder() == "My Packs/Phone")
        fails<IllegalArgumentException>("no folder outside Samples/User", { open().folder() == "My Packs/Phone" }) { l.setFolder("../x") }
        l.setSources(emptyList())
        check("no folders at all stays that way", open().sources().isEmpty())
    }

    @Test fun choices() {
        val l = Library.ledger(context)
        l.sent(a, Category.parse("Loops/Bass")!!)
        check("choices are in the same place as in 0.11.4", context.preferences["samples"] == mapOf(a to "sent:Loops/Bass"))
        check("and read back later", Library.ledger(context).state(a) == Ledger.State.SENT)
    }

    @Test fun origins() {
        open().learn(listOf(origin(a, "a.wav")))
        val l = open()
        l.learn(listOf(origin(a, "a.wav", "Other"), origin(b, "b.wav")))
        check("the first origin of a sample stays", open().origins().map { it.key to it.value.pack } == listOf(a to "Pack", b to "Pack"))
        check("the file is that of 0.11.4", file("origins").readText() == "$a\t5\t2026-01-02\tSplice\tPack\ta.wav\t.\n$b\t5\t2026-01-02\tSplice\tPack\tb.wav\t.\n")
        check("nothing unfinished stays behind", !file("origins.part").exists())
        l.origins().let { (it as MutableMap).clear() }
        check("what it hands out is a copy", l.origins().size == 2)
    }

    /** As version 0.11.4 wrote it. */
    private fun seenFile(folder: String = "SampleSync", layout: String = "2:"): ByteArray = ByteArrayOutputStream().also { to ->
        DataOutputStream(to).run {
            writeUTF(layout + folder)
            writeLong(1_700_000_000_000)
            writeInt(2)
            writeUTF("/media/CARD/MPC-Sample/Samples/User/SampleSync/One Shots/Kicks/a é.wav"); writeLong(5); writeUTF(a)
            writeUTF("/media/CARD/MPC-Sample/Samples/User/SampleSync/Loops/FX/b.wav"); writeLong(6_000_000_000); writeUTF("")
            writeInt(1)
            writeUTF(b)
        }
    }.toByteArray()

    @Test fun lastSeen() {
        check("nothing seen yet", open().seen().run { at == 0L && samples.isEmpty() && missing.isEmpty() })
        open().learn(listOf(origin(a, "a é.wav")))
        file("seen").writeBytes(seenFile())
        val s = open().seen()
        check("reads the list of 0.11.4", s.at == 1_700_000_000_000 && s.missing == setOf(b) && s.samples.map { it.name to it.size } == listOf("a é.wav" to 5L, "b.wav" to 6_000_000_000))
        val first = s.samples[0]
        check("with folder, category and origin", first.guess.folder() == "One Shots/Kicks" && first.pack == "One Shots / Kicks" && first.hash == first.path && first.path.endsWith("/Kicks/a é.wav")
                && first.origin!!.pack == "Pack" && s.samples[1].origin == null && first.uri == null && first.time == 0L)
        file("seen").delete()
        open().save(s)
        check("writes the same list", file("seen").readBytes().contentEquals(seenFile()) && !file("seen.part").exists())
        for ((what, bytes) in listOf("of another folder" to seenFile("Other"), "of an older version" to seenFile(layout = "1:"), "that was cut off" to seenFile().copyOf(90), "that is empty" to ByteArray(0))) {
            file("seen").writeBytes(bytes)
            check("a list $what is left out", open().seen().run { samples.isEmpty() && missing.isEmpty() })
        }
    }

    @Test fun namesForSaving() {
        TestCard.reset()
        TestCard.connect().use { c ->
            val mix = Library.Sample(c.stat("${TestCard.user}/Export/mix.wav")!!, "")
            fun copy(name: String, folder: String = "Music/MPC Exports/", size: Long = 1) = Library.Copy("at $name", folder, name, size)
            fun name(vararg there: Library.Copy, same: String? = null) = Library.nameFor(mix, there.toList(), { "h" }) { if (it == same) "h" else null }
            check("its own name when that is free", name() == "mix.wav" && name(copy("mix.wav", "Music/MPC Exports/Song/"), same = "at mix.wav") == "mix.wav")
            check("the same content isn't saved twice, also under a number", name(copy("mix.wav"), same = "at mix.wav") == null && name(copy("mix.wav"), copy("mix (2).wav"), same = "at mix (2).wav") == null)
            check("other content with the same name and size gets a number", name(copy("MIX.wav")) == "mix (2).wav" && name(copy("mix.wav"), copy("mix (2).wav")) == "mix (3).wav")
            check("and with another size too", name(copy("mix.wav", size = 9)) == "mix (2).wav")
            check("nothing alike: reads nothing", Library.nameFor(mix, listOf(copy("mix.wav", size = 9)), { error("read") }) { error("read") } == "mix (2).wav")
        }
    }

    @Test fun onTheCard() {
        TestCard.reset()
        val kicks = TestCard.ours.resolve("One Shots/Kicks")
        Files.createDirectories(kicks)
        for (n in listOf("known.wav", "renamed.wav")) { Files.write(kicks.resolve(n), n.take(5).toByteArray()); Files.setLastModifiedTime(kicks.resolve(n), FileTime.fromMillis(9_000)) }
        val l = open()
        l.learn(listOf(origin(a, "known.wav"), origin(sha("renam".toByteArray()), "old name.wav", "Found")))
        TestCard.connect().use { c ->
            val got = l.onCard(c, listOf("CARD"), "SampleSync").sortedBy { it.name }
            check("samples on the MPC, with where they came from", got.map { it.name to it.origin?.pack } == listOf("known.wav" to "Pack", "renamed.wav" to "Found") && got.all { it.pack == "One Shots / Kicks" })
            check("remembers the hash of what it had to read", context.preferences["hashes"] == mapOf("mpc|$kicks/renamed.wav|5|9" to sha("renam".toByteArray())))
            check("the card in front when there are more", l.onCard(c, listOf("CARD", "CARD"), "SampleSync")[0].pack == "CARD: One Shots / Kicks")

            val export = Library.Sample(c.stat("${TestCard.user}/Export/mix.wav")!!, "Song/Ste:ms")
            check("where an export is saved", Library.savedKey(export) == "Music/MPC Exports/Song/Ste_ms/|mix.wav|1")
            check("an export has its time, in milliseconds", export.time > 1_600_000_000_000 && export.path == "${TestCard.user}/Export/mix.wav" && export.guess.name == null)
            Files.write(TestCard.card.resolve("p.xpj"), ByteArray(3))
            check("and a file that isn't audio", Library.savedKey(Library.Sample(c.stat("${TestCard.card}/p.xpj")!!, "")) == "Download/MPC Exports/|p.xpj|3")
        }
    }
}
