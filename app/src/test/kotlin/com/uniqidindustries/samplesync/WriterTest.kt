package com.uniqidindustries.samplesync

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Writing to the card: only where it is allowed, and never over or instead of something else. */
class WriterTest {
    private val user = TestCard.user
    private val ours = TestCard.ours
    private val kick = bytes(3_000_001, 1)
    private val other = bytes(3_000_001, 2)
    private val kicks = Category.parse("One Shots/Kicks")!!
    private val snares = Category.parse("One Shots/Snares")!!
    private lateinit var before: List<String>

    private fun <T> writer(folder: String = "SampleSync", job: (MpcWriter, MpcClient) -> T): T = TestCard.connect().use { job(MpcWriter(it, "CARD", folder), it) }

    private fun MpcWriter.send(b: ByteArray, name: String, folder: String): Path =
        Path.of(send({ ByteArrayInputStream(b) }, b.size.toLong(), sha(b), name, Category.parse(folder)!!))

    private fun asked(name: String, size: Int) = arrayOf<Any>(name, size.toLong())
    private fun inode(p: Path): Any = Files.getAttribute(p, "unix:ino")
    private fun holds(p: Path, b: ByteArray) = Files.readAllBytes(p).contentEquals(b)
    private fun count(p: Path) = p.toFile().list()!!.size

    @Before fun card() {
        TestCard.reset()
        before = TestCard.tree(user)
    }

    /** After every test here, whatever it did. */
    @After fun nothingElseChanged() {
        val mine = listOf("SampleSync/.samplesync-origins ", "SampleSync/One Shots/", "SampleSync/Loops/", "My Packs/From phone/One Shots/")
        check("everything that was on the card is untouched", TestCard.tree(user).filterNot { f -> mine.any { f.startsWith(it) } } == before)
    }

    @Test fun hostKey() {
        TestCard.connect(null).use { check("host key as the server has it", it.hostKey() == TestCard.key) }
        fails<MpcClient.HostKeyChanged>("changed key refused") { TestCard.connect("x y") }
    }

    @Test fun cards() = TestCard.connect().use { c ->
        check("only cards with the MPC folder ${c.cards()}", c.cards() == listOf("CARD"))
        for (bad in listOf("EMPTY", "NOPE", "../etc", "")) fails<IOException>("refuses card '$bad'") { MpcWriter(c, bad, "SampleSync") }
    }

    @Test fun sending() = writer { w, _ ->
        w.cleanUp()
        check("nothing is made before a sample is sent", !Files.exists(ours.resolve("One Shots")))
        val p = w.send(kick, "kick.wav", "One Shots/Kicks")
        check("copied unchanged to its folder", p == ours.resolve("One Shots/Kicks/kick.wav") && holds(p, kick))
        check("only the folder that is needed", count(ours.resolve("One Shots")) == 1 && !Files.exists(ours.resolve("Loops")))
        val time = Files.getLastModifiedTime(p)
        val inode = inode(p)
        check("same file again changes nothing", w.send(kick, "kick.wav", "One Shots/Kicks") == p && Files.getLastModifiedTime(p) == time && inode(p) == inode)
        val p2 = w.send(other, "kick.wav", "One Shots/Kicks")
        check("other content with the same name and size gets a number", p2.endsWith("kick (2).wav") && holds(p, kick) && holds(p2, other))
        check("and is recognised next time", w.send(other, "kick.wav", "One Shots/Kicks") == p2 && count(p.parent) == 2)
        val odd = w.send(kick, "é [1]*?\\ #&'.wav", "Loops/FX")
        check("odd names ${odd.fileName}", odd.endsWith("é [1]___ #&'.wav") && holds(odd, kick))
        val sneaky = w.send(kick, "../../../../../../etc/x", "Loops/FX")
        check("a name can't leave the folder", sneaky.parent == ours.resolve("Loops/FX") && Files.exists(sneaky))

        val fresh = bytes(3_000_001, 3)
        val ask = mapOf(sha(kick) to asked("kick.wav", kick.size), sha(other) to asked("kick.wav", other.size), sha(fresh) to asked("kick.wav", fresh.size))
        val on = w.present(ask)
        check("knows what is on the card already, and where", on.size == 2 && on[sha(kick)]!!.folder() == "One Shots/Kicks" && on[sha(other)]!!.folder() == "One Shots/Kicks")
        // Cleaning up the phone relies on this: what is gone from the card, or changed there, isn't "present".
        Files.delete(p2)
        Files.write(p, kick.clone().also { it[1_500_000]++ })
        Files.delete(odd)
        Files.delete(sneaky)
        check("deleted or changed on the card: not present", w.present(ask).isEmpty())
    }

    @Test fun refusals() = writer { w, _ ->
        fails<IOException>("short copy refused, nothing left", { count(ours.resolve("Loops/Bass")) == 0 }) {
            w.send({ ByteArrayInputStream(kick, 0, 1000) }, kick.size.toLong(), sha(kick), "short.wav", Category.parse("Loops/Bass")!!)
        }
        fails<MpcWriter.SampleChanged>("other content of the same size refused, nothing left", { count(ours.resolve("Loops/Bass")) == 0 }) {
            w.send({ ByteArrayInputStream(other) }, kick.size.toLong(), sha(kick), "other.wav", Category.parse("Loops/Bass")!!)
        }
        fails<MpcWriter.CardFull>("full card: refused before writing", { !Files.exists(ours.resolve("Loops/Drums")) }) {
            w.send({ ByteArrayInputStream(kick) }, 1L shl 50, sha(kick), "big.wav", Category.parse("Loops/Drums")!!)
        }
        fails<IllegalStateException>("undecided refused") { w.send({ ByteArrayInputStream(kick) }, 5, sha(kick), "x.wav", Category(false, null)) }
        fails<IllegalArgumentException>("something that isn't a hash refused") { w.send({ ByteArrayInputStream(kick) }, 5, "../x", "x.wav", kicks) }
    }

    @Test fun moving() = writer { w, _ ->
        val m1 = bytes(5000, 11)
        val m2 = bytes(5000, 12)
        val p1 = w.send(m1, "mv [x]*.wav", "One Shots/Kicks")
        val p2 = w.send(m2, "mv [x]*.wav", "One Shots/Snares")
        val inode = inode(p1)
        val m = MpcWriter.Move("$p1", kicks, snares, "${p1.fileName}", m1.size.toLong())
        w.move(m)
        val to = Path.of(m.target)
        check("moved, not copied; the other file keeps its name ${to.fileName}", !Files.exists(p1) && to == ours.resolve("One Shots/Snares/mv [x]_ (2).wav")
                && inode(to) == inode && holds(p2, m2) && holds(to, m1))
        w.move(m)
        check("again, after a lost answer: nothing happens", Files.exists(to) && !Files.exists(p1))
        check("listed in its new folder", w.samples().any { (e, c) -> e.path == m.target && c.folder() == "One Shots/Snares" })
        val back = m.back()
        w.move(back)
        check("undo: back with its own name", Path.of(back.target) == p1 && holds(p1, m1) && !Files.exists(to))
        val n2 = w.send(m2, "num.wav", "One Shots/Snares")
        w.send(m1, "num.wav", "One Shots/Kicks")
        val m3 = bytes(5000, 13)
        val k2 = w.send(m3, "num.wav", "One Shots/Kicks")
        w.send(bytes(5000, 14), "num.wav", "One Shots/Snares") // both folders have num.wav and num (2).wav now
        val num = MpcWriter.Move("$k2", kicks, snares, "${k2.fileName}", m3.size.toLong())
        w.move(num)
        check("one number only", num.target!!.endsWith("/num (3).wav") && holds(n2, m2))
        check("and still recognised", w.present(mapOf(sha(m3) to asked("num.wav", m3.size)))[sha(m3)]!!.folder() == "One Shots/Snares")
        val ask = mapOf(sha(m3) to asked("num.wav", m3.size), sha(m2) to asked("renamed on a computer.wav", m2.size), "gone" to asked("gone.wav", 4321))
        check("missing: only what is really gone", w.missing(ask).keys == setOf("gone"))
        val same = MpcWriter.Move("$p1", kicks, kicks, "mv.wav", m1.size.toLong())
        w.move(same)
        check("to its own folder: stays", same.target == "$p1" && Files.exists(p1))
        fails<MpcWriter.SampleGone>("changed file refused", { Files.exists(p1) }) { w.move(MpcWriter.Move("$p1", kicks, snares, "x.wav", 1)) }
        fails<MpcWriter.SampleGone>("missing file refused") { w.move(MpcWriter.Move("${p1}x", kicks, snares, "x.wav", 1)) }
        for (bad in listOf("$user/mine.wav", "$user/Splice/Loops/FX/old.wav", "$ours/loose.wav", "/etc/passwd"))
            fails<IllegalArgumentException>("won't move $bad", { File(bad).exists() }) { w.move(MpcWriter.Move(bad, kicks, snares, "x.wav", 1)) }
    }

    @Test fun origins() = writer { w, c ->
        val list = ours.resolve(".samplesync-origins")
        val o1 = bytes(7001, 21)
        val o2 = bytes(7001, 22)
        val o3 = bytes(7003, 23)
        val p1 = w.send(o1, "from.wav", "One Shots/Kicks")
        val p2 = w.send(o2, "from.wav", "One Shots/Kicks")
        val p3 = w.send(o3, "é ?.wav", "Loops/FX")
        val a1 = Origin(sha(o1), o1.size.toLong(), "2026-01-02", "Splice", "Pack \t\n één", "from.wav")
        val a2 = Origin(sha(o2), o2.size.toLong(), "", "Music/My Kits", "808", "from.wav")
        val a3 = Origin(sha(o3), o3.size.toLong(), "", Origin.SHARED, "Zip", "é ?.wav")
        val away = Origin(sha(bytes(7004, 24)), 7004, "", "Splice", "x", "not there.wav")
        check("no list yet, and reading makes none", w.origins().isEmpty() && !Files.exists(list))
        check("nothing to add: no list", w.remember(listOf(away)) == 0 && !Files.exists(list))
        check("only what is on the card", w.remember(listOf(a1, away)) == 1)
        val first = Files.readAllBytes(list)
        check("again adds nothing", w.remember(listOf(a1, away)) == 0 && holds(list, first))
        check("added behind the rest", w.remember(listOf(a1, a2)) == 1 && Files.readAllBytes(list).copyOf(first.size).contentEquals(first))
        val o = w.origins()
        check("read back", o.size == 2 && o[0].pack == "Pack    één" && o[0].date == "2026-01-02" && o[1].source == "Music/My Kits" && o[1].name == "from.wav")
        // A drop can leave any part of what was being added.
        val before3 = Files.readAllBytes(list)
        val line = Origin.more(before3, listOf(a3))
        check("a line that was cut off anywhere is added again, without touching the rest", (0..line.size).all { n ->
            val cut = before3 + line.copyOf(n)
            Files.write(list, cut)
            w.remember(listOf(a3))
            val r = w.origins()
            r.size == 3 && r[2].name == "é ?.wav" && r[2].pack == "Zip" && Files.readAllBytes(list).copyOf(cut.size).contentEquals(cut)
        })
        check("the list is no sample", w.samples().keys.none { "origins" in it.name })

        val known = w.origins().associateBy { it.hash }.toMutableMap()
        val read = ArrayList<String>()
        val hasher = Origins.Hasher { e -> read.add(e.name); c.sha256(e.path) }
        Files.move(p3, p3.resolveSibling("renamed.wav"))
        val m = MpcWriter.Move("$p1", kicks, Category.parse("Loops/Bass")!!, "from.wav", o1.size.toLong())
        w.move(m)
        val found = Origins.match(w.samples().keys, known, hasher).mapKeys { it.key.path }
        check("found after moving and renaming, and with equal names and sizes", found.size == 3 && found[m.target]!!.pack.startsWith("Pack")
                && found["$p2"]!!.pack == "808" && found["${p3.resolveSibling("renamed.wav")}"]!!.pack == "Zip")
        check("only reads what isn't clear $read", read.size == 3)
        Files.delete(p2)
        known.remove(sha(o2))
        read.clear()
        check("one name, one size: reads nothing for it", Origins.match(w.samples().keys, known, hasher).size == 2 && read == listOf("renamed.wav"))
        Files.delete(list)
        Files.createDirectory(list)
        check("something else in its place: left alone", w.origins().isEmpty() && w.remember(listOf(a1)) == 0 && Files.isDirectory(list))
    }

    @Test fun cableOut() {
        // The connection drops during a copy.
        val c1 = TestCard.connect()
        val w1 = MpcWriter(c1, "CARD", "SampleSync")
        fails<Exception>("interrupted copy reported") {
            w1.send({
                object : InputStream() {
                    var n = 0
                    override fun read() = 7
                    override fun read(b: ByteArray, at: Int, len: Int): Int { n += len; if (n > 1_000_000) c1.close(); return len }
                }
            }, 50_000_000, sha(other), "cut.wav", Category.parse("Loops/Vocals")!!)
        }
        val vocals = ours.resolve("Loops/Vocals")
        val left = vocals.toFile().list()!!
        check("no half sample under its real name ${left.toList()}", left.size == 1 && left[0].startsWith(".samplesync-"))
        val keep = vocals.resolve(".samplesync-mine.part")
        val hidden = vocals.resolve(".other")
        Files.write(keep, ByteArray(1))
        Files.write(hidden, ByteArray(1))
        writer { w, _ -> w.cleanUp() }
        check("only its own leftover is cleaned up", count(vocals) == 2 && Files.exists(keep) && Files.exists(hidden))
    }

    @Test fun anotherFolder() {
        val q = writer("My Packs/From phone") { w, _ -> w.send(kick, "kick.wav", "One Shots/Kicks") }
        check("another folder, made when needed", q == user.resolve("My Packs/From phone/One Shots/Kicks/kick.wav") && holds(q, kick))
        TestCard.connect().use { c ->
            for (bad in listOf("", "/", "..", "a/../..", "../x", "/etc", "a//b", "a/", ".x", "a\\b", " a", "a:b"))
                fails<IllegalArgumentException>("refuses folder '$bad'") { MpcWriter(c, "CARD", bad) }
        }
    }

    @Test fun allowed() {
        val r = "$ours"
        val bad = listOf(r, "$r/a.wav", "$r/.samplesync-origins", "$r/Loops/a.wav", "$r/Loops/Kicks/a.wav", "$r/Loops/FX/.a", "$r/Loops/FX/..",
            "$r/Loops/FX/../FX/a.wav", "$r/Loops/FX/sub/a.wav", "${r}Backup/a.wav", "$user/a.wav", "$user/Splice/Loops/FX/a.wav", "/etc/passwd", "")
        check("only files in the category folders may be written", MpcWriter.isAllowed(r, "$r/Loops/FX/a.wav") && MpcWriter.isAllowed(r, "$r/Loops/FX/.samplesync-0123456789abcdef.part")
                && bad.none { MpcWriter.isAllowed(r, it) }
                && !MpcWriter.isAllowed("$user", "$user/Loops/FX/a.wav") && !MpcWriter.isAllowed("$user/../x", "$user/../x/Loops/FX/a.wav")
                && !MpcWriter.isAllowed("/etc", "/etc/Loops/FX/a.wav")
                && !MpcWriter.isAllowed("/media/../MPC-Sample/Samples/User/SampleSync", "/media/../MPC-Sample/Samples/User/SampleSync/Loops/FX/a.wav"))
    }
}
