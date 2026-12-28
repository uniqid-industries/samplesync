package com.uniqidindustries.samplesync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.Random
import org.junit.Before
import org.junit.Test

/** Looking around on the card, playing from it, and the connection that is kept ready. */
class ReadTest {
    private val export = TestCard.user.resolve("Export")
    private val stems = export.resolve("Song/Stems/dr [1]*?.wav")
    private val big = bytes(9_000_001, 5)

    private fun put(p: Path, b: ByteArray, time: Long) {
        Files.createDirectories(p.parent)
        Files.write(p, b)
        Files.setLastModifiedTime(p, FileTime.fromMillis(time * 1000))
    }

    private fun names(l: List<MpcClient.Entry>) = l.map { it.name }

    @Before fun card() {
        TestCard.reset()
        Files.setLastModifiedTime(export.resolve("mix.wav"), FileTime.fromMillis(1_000_000))
        put(stems, big, 3000)
        put(export.resolve("Song/Stems/.hidden.wav"), ByteArray(1), 9000)
        put(export.resolve("Song/notes.txt"), ByteArray(1), 9000)
        put(export.resolve("é.WAV"), ByteArray(2), 2000)
        put(TestCard.card.resolve("MPC-Sample/Projects/A/A.xpj"), ByteArray(3), 1)
        put(TestCard.card.resolve("System Volume Information/x"), ByteArray(1), 1)
    }

    @Test fun lists() = TestCard.connect(null).use { c ->
        val got = c.exports().map { (e, below) -> "$below:${e.name}:${e.time}" }
        check("exports: audio only, newest first, with their folder $got", got == listOf("Song/Stems:dr [1]*?.wav:3000", ":é.WAV:2000", ":mix.wav:1000"))
        check("places ${names(c.places())}", names(c.places()) == listOf("Exports", "Projects", "Samples", "SD card CARD"))
        check("a folder: no hidden files or junk ${names(c.visible("/media/CARD"))}", names(c.visible("/media/CARD")) == listOf("MPC-Sample"))
        check("folders first ${names(c.visible("$export"))}", names(c.visible("$export")) == listOf("Song", "mix.wav", "é.WAV"))
        for (bad in listOf("/etc", "/media/CARD/../../etc", "/media/CARD/.x", "/media")) fails<IllegalArgumentException>("won't list $bad") { c.visible(bad) }
        for (bad in listOf("/etc/passwd", "$export", "$export/none.wav")) fails<IOException>("won't open $bad") { c.Reader(bad) }
    }

    @Test fun streams() = TestCard.connect(null).use { c ->
        val r = c.Reader("$stems")
        val all = ByteArray(big.size)
        val buf = ByteArray(131072)
        var p = 0
        while (p < all.size) { val n = r.read(p.toLong(), buf, 0, buf.size); buf.copyInto(all, p, 0, n); p += n }
        check("streams a whole file unchanged", r.size == big.size.toLong() && all.contentEquals(big))
        val rnd = Random(1)
        var ok = true
        for (i in 0 until 60) {
            val off = if (i % 3 == 0) big.size - 1 - rnd.nextInt(300000) else rnd.nextInt(big.size)
            val len = 1 + rnd.nextInt(buf.size)
            val n = r.read(off.toLong(), buf, 0, len)
            ok = ok and (n == minOf(len, big.size - off) && buf.copyOf(n).contentEquals(big.copyOfRange(off, off + n)))
        }
        check("jumping around gives the right bytes", ok)
        val part = ByteArray(30)
        r.read(1000, part, 10, 15)
        check("reads into the middle of a buffer", part[9] == 0.toByte() && part[25] == 0.toByte() && part.copyOfRange(10, 25).contentEquals(big.copyOfRange(1000, 1015)))
        check("past the end: nothing", r.read(big.size.toLong(), buf, 0, 10) == 0 && r.read(big.size + 5L, buf, 0, 10) == 0)
    }

    @Test fun spare() {
        var made = 0
        var got: ByteArray? = null
        val spare = Spare { made++; TestCard.connect(null) }
        val read = Resume.Job { c -> got = c.read("$export/mix.wav", 100) }
        spare.run(read)
        spare.run(read)
        check("not kept while the app is away", made == 2 && spare.take() == null)
        spare.keep(true)
        spare.ready()
        spare.ready()
        var same = true
        repeat(50) { got = null; spare.run(read); same = same and got.contentEquals(byteArrayOf('3'.code.toByte())) }
        spare.run { c -> got = c.read("$stems", big.size) }
        check("one connection for many reads, whole files $made", same && made == 3 && got.contentEquals(big))
        fails<IOException>("too long to read at once") { spare.run { c -> c.read("$stems", 100) } }
        spare.ready()
        val mine = spare.take()
        check("taken: nobody else has it", mine != null && spare.take() == null && !spare.quick(read))
        mine!!.close()
        spare.give(mine)
        check("a dead one isn't kept", spare.take() == null)
        spare.ready()
        val dead = spare.take()!!
        spare.give(dead)
        dead.close()
        got = null
        spare.run(read)
        check("a dead one is replaced", got.contentEquals(byteArrayOf('3'.code.toByte())))
        spare.keep(false)
        check("closed when the app goes away", spare.take() == null)
    }

    @Test fun cardPaths() {
        check("only paths on a card", MpcClient.isCardPath("/media/CARD") && MpcClient.isCardPath("$stems")
                && listOf("/etc/shadow", "/media", "/media/", "/media/../etc/shadow", "/media/CARD/.hidden", "/media/CARD//x", "/media/CARD/", "media/CARD/x", "root", "").none { MpcClient.isCardPath(it) })
    }
}
