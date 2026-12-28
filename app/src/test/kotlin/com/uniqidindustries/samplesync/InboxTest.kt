package com.uniqidindustries.samplesync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InboxTest {
    @get:Rule val folder = TemporaryFolder()
    private val base by lazy { folder.root }
    private val root by lazy { File(base, "shared") }
    private val work by lazy { File(base, "work") }
    private val x by lazy { Inbox(root, work) }

    private fun zip(vararg files: String, names: Charset = Charsets.UTF_8): ByteArray {
        val b = ByteArrayOutputStream()
        ZipOutputStream(b, names).use { z ->
            for (f in files) { z.putNextEntry(ZipEntry(f)); if (!f.endsWith("/")) z.write("sound of $f".toByteArray()); z.closeEntry() }
        }
        return b.toByteArray()
    }

    private fun input(vararg b: Int) = ByteArrayInputStream(ByteArray(b.size) { b[it].toByte() })
    private fun latin(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun tree(i: Inbox = x) = i.files().map { i.folders(it).joinToString("/") + "/" + it.name }

    /** Calls also(index) for each central directory entry of a zip. */
    private fun ByteArray.directory(also: (Int) -> Unit) {
        for (i in 0 until size - 4) if (this[i] == 'P'.code.toByte() && this[i + 1] == 'K'.code.toByte() && this[i + 2] == 1.toByte()) also(i)
    }

    private val pack = zip("Acme/", "Acme/Kicks/01.wav", "Acme/Loops\\b.AIFF", "Acme/readme.txt", "__MACOSX/Acme/Kicks/._01.wav", "Acme/.hid/x.wav", "Acme/café.wav")

    @Test fun zips() {
        check("empty at first", x.files().isEmpty())
        check("only the audio of a zip", x.addZip(ByteArrayInputStream(pack), "Acme Pack") == 3)
        check("with its folders ${tree()}", tree() == listOf("Acme Pack/Acme/Kicks/01.wav", "Acme Pack/Acme/Loops/b.AIFF", "Acme Pack/Acme/café.wav"))
        check("the same zip again adds nothing", x.addZip(ByteArrayInputStream(pack), "Acme Pack") == 0 && x.files().size == 3)
        x.addZip(ByteArrayInputStream(zip("café.wav", names = Charsets.ISO_8859_1)), "Latin")
        check("old name encoding", "Latin/café.wav" in tree())
        val one = File(root, "Latin/café.wav")
        x.remove(listOf(one))
        check("removed, with its empty folder", !one.parentFile!!.exists() && x.files().size == 3)
        fails<IllegalArgumentException>("only its own files", { File("/etc/hostname").exists() && x.files().size == 3 }) { x.remove(x.files() + File("/etc/hostname")) }
    }

    @Test fun looseFiles() {
        check("loose file", x.add(input(1), "a.wav") == 1 && "Shared/a.wav" in tree())
        check("same again", x.add(input(1), "a.wav") == 0)
        check("other content, same name", x.add(input(2), "a.wav") == 1 && "Shared/a (2).wav" in tree())
        x.add(input(3), "../../../evil.wav")
        x.addZip(ByteArrayInputStream(pack), "../../out")
        x.add(input(4), "é".repeat(300) + ".wav")
        check("nothing outside its own folder", base.list()!!.toList() == listOf("shared") && x.files().size == 7)
    }

    @Test fun kinds() {
        x.add(input(1), "a.wav")
        val had = tree()
        for (b in listOf(latin("\u0000\u0000\u0000 ftypM4A \u0000"), byteArrayOf(-1, 0xf1.toByte(), 1))) for (m4a in listOf("x.m4a", "x.m4a.mp3"))
            fails<IOException>("no M4A or AAC as $m4a", { Problem.adding(it).title == "NOT FOR THE MPC" && tree() == had }) { x.add(ByteArrayInputStream(b), m4a) }
        fails<IOException>("no other files", { Problem.adding(it).title == "NO SAMPLES" && tree() == had }) { x.add(input(1, 2), "x.bin") }
        for ((content, kind) in listOf("RIFF1234WAVE" to "wav", "FORM1234AIFC" to "aif", "fLaC" to "flac", "OggS" to "ogg", "ID3" to "mp3", "\u00ff\u00fb\u0090" to "mp3")) {
            check("content makes it .$kind", x.add(ByteArrayInputStream(latin(content)), "kind ${content.length}") == 1)
            val made = x.files().singleOrNull { it.name == "kind ${content.length}.$kind" }
            check("and leaves it whole", made != null && made.readBytes().contentEquals(latin(content)))
            x.remove(listOf(made!!))
        }
    }

    private fun refused(why: Class<out IOException>, zip: ByteArray, title: String, i: Inbox = x) {
        val before = tree()
        fails<IOException>(title, { why.isInstance(it) && Problem.adding(it).title == title && tree() == before && !work.exists() }) { i.addZip(ByteArrayInputStream(zip), "Bad") }
    }

    @Test fun badZips() {
        x.add(input(1), "a.wav")
        refused(Inbox.NoAudio::class.java, zip("a.txt"), "NO SAMPLES")
        refused(ZipException::class.java, byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 0), "CAN'T OPEN ZIP")
        refused(ZipException::class.java, zip("ok.wav", "b.wav").also { it[45] = (it[45].toInt() xor 0x55).toByte() }, "CAN'T OPEN ZIP")
        val locked = zip("l.wav") // as if encrypted: the flag in both headers
        locked[6] = (locked[6].toInt() or 1).toByte()
        locked.directory { locked[it + 8] = (locked[it + 8].toInt() or 1).toByte() }
        refused(ZipException::class.java, locked, "CAN'T OPEN ZIP")
        val huge = zip("h.wav") // says it is 4 GB, 1 byte short
        huge.directory { huge[it + 24] = -2; for (k in 25..27) huge[it + k] = -1 }
        val small = Inbox(object : File(base, "shared") { override fun getUsableSpace() = 1L shl 30 }, work)
        refused(Inbox.NoRoom::class.java, huge, "PHONE FULL", small)
        check("nothing added by those", x.files().size == 1)
    }
}
