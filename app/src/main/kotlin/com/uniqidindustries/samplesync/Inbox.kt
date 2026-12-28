package com.uniqidindustries.samplesync

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Samples that were shared to the app, copied to its own storage: one folder per pack, with the folders of the zip below it.
 * A pack is unpacked elsewhere first, so a failure never leaves half of one behind.
 * @param work a folder for unfinished files, on the same storage; its contents are deleted
 */
class Inbox(private val root: File, private val work: File) {
    class NoRoom : IOException()
    open class NoAudio : IOException()
    /** Audio, but of a kind the MPC doesn't know. */
    class Unplayable : NoAudio()

    /**
     * @param name gets the right extension when it has none that the MPC knows
     * @return 1, or 0 when the same file was there already
     */
    @Synchronized
    fun add(from: InputStream, name: String): Int {
        val buffered = BufferedInputStream(from)
        buffered.mark(12)
        val kind = kind(buffered.readNBytes(12))
        buffered.reset()
        if (kind == "m4a" || kind == "aac") throw Unplayable()
        val full = if (isAudio(name)) name else name + "." + (kind ?: throw NoAudio())
        val part = File(fresh(), "file")
        try {
            copy(buffered, part, Long.MAX_VALUE)
            return if (place(part, File(root, LOOSE), clean(full))) 1 else 0
        } finally {
            work.deleteRecursively()
        }
    }

    /** Unpacks the audio files of a zip. @return how many were not there yet */
    @Synchronized
    fun addZip(from: InputStream, pack: String): Int {
        val zip = File(fresh(), "zip")
        val files = File(work, "files")
        try {
            copy(from, zip, Long.MAX_VALUE)
            // Names without the UTF-8 mark are read byte by byte, and decoded in decoded().
            ZipFile(zip, Charsets.ISO_8859_1).use { z ->
                val audio = z.entries().toList().filterNot { it.isDirectory }.mapNotNull { e -> path(decoded(e.name))?.takeIf { isAudio(it.last()) }?.let { e to it } }
                if (audio.any { (e, _) -> e.size < 0 }) throw ZipException("no size")
                if (audio.isEmpty()) throw NoAudio()
                val total = audio.sumOf { (e, _) -> e.size }
                if (total < 0 || total > root.usableSpace - SPARE_BYTES) throw NoRoom()
                if (!files.mkdir()) throw IOException("mkdir")
                audio.forEachIndexed { i, (e, _) ->
                    // A wrong password or a damaged file shows up here.
                    z.getInputStream(e).use { if (copy(it, File(files, "$i"), e.size) != e.crc) throw ZipException("checksum") }
                }
                val top = File(root, clean(pack))
                var added = 0
                audio.forEachIndexed { i, (_, path) ->
                    val dir = path.dropLast(1).fold(top) { d, name -> File(d, clean(name)) }
                    if (place(File(files, "$i"), dir, clean(path.last()))) added++
                }
                return added
            }
        } finally {
            work.deleteRecursively()
        }
    }

    /** All files, in a fixed order. */
    fun files(): List<File> = ArrayList<File>().also { collect(root, it) }

    private fun collect(dir: File, out: MutableList<File>) {
        dir.listFiles()?.sorted()?.forEach { if (it.isDirectory) collect(it, out) else out.add(it) }
    }

    /** The folders between the storage and a file, the pack first. */
    fun folders(f: File): List<String> = generateSequence(f.parentFile) { it.parentFile }.takeWhile { it != root }.map { it.name }.toList().reversed()

    /** Deletes some of files(), and the folders that are empty after that. Nothing when one of them isn't ours. */
    @Synchronized
    fun remove(some: Collection<File>) {
        val there = some.filter { it.exists() }
        val ours = files().toSet()
        require(there.all { it in ours }) { "not ours" }
        for (f in there) {
            if (!f.delete()) continue
            var d = f.parentFile
            while (d != null && d != root && d.delete()) d = d.parentFile
        }
    }

    private fun fresh(): File {
        work.deleteRecursively()
        if (!work.mkdirs() || !root.isDirectory && !root.mkdirs()) throw IOException("mkdir")
        return work
    }

    /** @return the checksum */
    private fun copy(from: InputStream, to: File, limit: Long): Long {
        val crc = CRC32()
        val buf = ByteArray(65536)
        val room = root.usableSpace - SPARE_BYTES
        var size = 0L
        to.outputStream().use { out ->
            while (true) {
                val n = from.read(buf)
                if (n < 0) return crc.value
                size += n
                if (size > limit) throw ZipException("larger than it says")
                if (size > room) throw NoRoom()
                crc.update(buf, 0, n)
                out.write(buf, 0, n)
            }
        }
    }

    companion object {
        /** For loose files. */
        const val LOOSE = "Shared"
        const val SPARE_BYTES = 100L * 1024 * 1024
        private val AUDIO = Regex("(?i).+\\.(wav|aif|aiff|flac|mp3|ogg)")
        private val SLASHES = Regex("/+")

        /** What the MPC Sample can play. */
        fun isAudio(name: String): Boolean = AUDIO.matches(name)

        /** The extension that goes with the content, or null when it isn't clear. The MPC seems to go by the extension, and other apps don't always tell the truth about it. */
        private fun kind(b: ByteArray): String? {
            val s = String(b, Charsets.ISO_8859_1)
            fun bits(i: Int, mask: Int) = b[i].toInt() and mask
            return when {
                s.startsWith("RIFF") && s.startsWith("WAVE", 8) -> "wav"
                s.startsWith("FORM") && s.startsWith("AIF", 8) -> "aif"
                s.startsWith("fLaC") -> "flac"
                s.startsWith("OggS") -> "ogg"
                s.startsWith("ftyp", 4) -> "m4a"
                s.startsWith("ID3") -> "mp3"
                b.size < 2 || bits(0, 0xff) != 0xff || bits(1, 0xe0) != 0xe0 -> null
                bits(1, 0x06) != 0 -> "mp3"
                bits(1, 0xf0) == 0xf0 -> "aac"
                else -> null
            }
        }

        /** Gives a finished file its place, with a number if there is another one with that name. @return false when the same file was there already */
        private fun place(part: File, dir: File, name: String): Boolean {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("mkdir")
            for (i in generateSequence(1) { it + 1 }) {
                val to = File(dir, MpcWriter.numbered(name, i))
                if (!to.exists()) {
                    Files.move(part.toPath(), to.toPath())
                    return true
                }
                if (to.isFile && to.length() == part.length() && sha(to) == sha(part)) return false
            }
            error("unreachable")
        }

        private fun sha(f: File) = f.inputStream().use(Hash::sha256)

        /** One file or folder name; can't be a path or "..", and leaves room for a number. */
        fun clean(name: String): String {
            val s = MpcWriter.safeName(name)
            if (s.length <= 80) return s
            val dot = s.lastIndexOf('.')
            val end = if (dot > 0 && s.length - dot <= 6) s.substring(dot) else ""
            return MpcWriter.safeName(s.substring(0, 80 - end.length) + end)
        }

        /** The parts of a path in a zip, or null for hidden files and what macOS adds. */
        private fun path(name: String): List<String>? {
            val parts = name.replace('\\', '/').split(SLASHES).filter { it.isNotEmpty() }
            return parts.takeUnless { it.isEmpty() || it.any { p -> p.startsWith(".") || p == "__MACOSX" } }
        }

        /** Many zips hold UTF-8 names without saying so. */
        private fun decoded(s: String): String {
            if (!Charsets.ISO_8859_1.newEncoder().canEncode(s)) return s
            return try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(s.toByteArray(Charsets.ISO_8859_1))).toString()
            } catch (_: CharacterCodingException) {
                s
            }
        }
    }
}
