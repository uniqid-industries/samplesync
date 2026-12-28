package com.uniqidindustries.samplesync

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * The only class that writes to the MPC. It adds samples below one folder in Samples/User and nothing else:
 * it never overwrites a file, and the only files it deletes are its own unfinished copies. Moving is renaming, within that folder.
 * The one other file it writes is a hidden list of where the samples came from, which it only adds lines to.
 * @param card one of MpcClient.cards()
 * @param folder below Samples/User; see isFolder()
 */
class MpcWriter @Throws(Exception::class) constructor(private val mpc: MpcClient, card: String, folder: String) {
    fun interface Source {
        @Throws(IOException::class) fun open(): InputStream
    }

    class CardFull : IOException("The SD card is full.")
    class CardGone : IOException("The SD card is gone.")
    /** The sample to move isn't there any more, or is a different file now. */
    class SampleGone : IOException("The sample is gone.")

    /**
     * One sample that goes to another category folder.
     * @param name what it should be called there, if that is free
     */
    class Move(@JvmField val from: String, @JvmField val was: Category, @JvmField val to: Category, @JvmField val name: String, @JvmField val size: Long) {
        /** Where it went, once move() is done. */
        @JvmField var target: String? = null

        /** The way back, with the name it had. */
        fun back() = Move(checkNotNull(target) { "not moved" }, to, was, from.substringAfterLast('/'), size)
    }

    private val user = userSamples(card)
    private val root = "$user/$folder"

    init {
        require(isFolder(folder)) { "folder" }
        if (card !in mpc.cards()) throw CardGone()
    }

    /**
     * Copies one sample to its category folder. Does nothing if the same file is there already.
     * @return the path on the card
     */
    @Throws(Exception::class)
    fun send(source: Source, size: Long, sha256: String, name: String, category: Category): String {
        require(HASH.matches(sha256)) { "hash" }
        val dir = root + "/" + category.folder()
        val safe = safeName(name)
        var i = 1
        var target: String
        while (true) {
            target = dir + "/" + numbered(safe, i++)
            val there = mpc.stat(target) ?: break
            if (!there.dir && there.size == size && mpc.sha256(target) == sha256) return target
        }
        if (freeBytes() < size + SPARE_BYTES) throw CardFull()
        mkdirs(dir)
        val part = dir + "/.samplesync-" + sha256.substring(0, 16) + ".part"
        remove(part) // left behind by an interrupted copy of the same sample
        source.open().use { mpc.sftp.put(it, MpcClient.quote(allowed(part))) }
        if (mpc.stat(part)?.size != size) {
            remove(part)
            throw IOException("The copy is incomplete.")
        }
        // The server replaces an existing target without asking, so look again right before renaming.
        if (mpc.stat(target) != null) {
            remove(part)
            throw IOException("Another file with this name just appeared.")
        }
        mpc.sftp.rename(MpcClient.quote(allowed(part)), MpcClient.quote(allowed(target)))
        return target
    }

    /** Can be called again with the same Move after the connection dropped halfway. */
    @Throws(Exception::class)
    fun move(m: Move) {
        allowed(m.from)
        val there = mpc.stat(m.from)
        val before = m.target
        if (there == null && before != null && mpc.stat(before)?.size == m.size) return // only the answer got lost
        if (there == null || there.dir || there.size != m.size) throw SampleGone()
        val dir = root + "/" + m.to.folder()
        if (m.from.startsWith("$dir/")) { m.target = m.from; return }
        mkdirs(dir)
        // The server replaces an existing file without asking, so the target has to be a free name.
        val safe = safeName(m.name)
        var target = "$dir/$safe"
        var i = 2
        while (mpc.stat(target) != null) target = dir + "/" + numbered(plain(safe), i++)
        m.target = target
        mpc.sftp.rename(MpcClient.quote(allowed(m.from)), MpcClient.quote(allowed(target)))
    }

    /** The samples in the category folders. */
    @Throws(SftpException::class)
    fun samples(): Map<MpcClient.Entry, Category> =
        files().filter { !it.name.startsWith(".") && Inbox.isAudio(it.name) && isAllowed(root, it.path) }.associateWith(::categoryOf)

    private fun categoryOf(e: MpcClient.Entry): Category = checkNotNull(Category.parse(e.path.substring(root.length + 1).substringBeforeLast('/')))

    /** Deletes unfinished copies from an earlier, interrupted sync. */
    @Throws(SftpException::class)
    fun cleanUp() {
        for (e in files()) if (PART.matches(e.name)) remove(e.path)
    }

    /** Which of these samples are in one of the category folders already, and in which. Keys are hashes, values {name, size}. */
    @Throws(Exception::class)
    fun present(samples: Map<String, Array<Any>>): Map<String, Category> = HashMap<String, Category>().also { present(samples, it) }

    /** Adds what it finds to out right away, and doesn't read those again when called once more. */
    @Throws(Exception::class)
    fun present(samples: Map<String, Array<Any>>, out: MutableMap<String, Category>) {
        val byKey = samples.entries.groupBy({ (_, s) -> key(s[0] as String, s[1] as Long) }, { it.key })
        for (e in files()) {
            val maybe = byKey[plain(e.name) + "|" + e.size] ?: continue
            if (out.keys.containsAll(maybe)) continue
            val hash = mpc.sha256(e.path)
            if (hash in maybe) out.putIfAbsent(hash, categoryOf(e))
        }
    }

    /** Which of these samples are not in the category folders. Same keys and values as in present(); goes by name and size, and by content if the name is gone. */
    @Throws(Exception::class)
    fun missing(samples: Map<String, Array<Any>>): Map<String, Array<Any>> {
        val files = files()
        val there = files.mapTo(HashSet()) { key(it.name, it.size) }
        val out = samples.filterValues { key(it[0] as String, it[1] as Long) !in there }.toMutableMap()
        val sizes = out.values.mapTo(HashSet()) { it[1] as Long }
        for (e in files) if (out.isNotEmpty() && e.size in sizes) out.remove(mpc.sha256(e.path)) // renamed
        return out
    }

    /** Where samples on this card came from, as far as it was written down. */
    @Throws(Exception::class)
    fun origins(): List<Origin> = originsFile()?.let(Origin::parse) ?: emptyList()

    /** @return the list, empty when there is none yet, or null when there is something else in its place */
    private fun originsFile(): ByteArray? {
        val path = "$root/$ORIGINS"
        val e = mpc.stat(path) ?: return ByteArray(0)
        if (e.dir || e.size > MAX_ORIGINS) return null
        val file = mpc.sftp.get(MpcClient.quote(path)).use { it.readAllBytes() }
        if (file.size.toLong() != e.size) throw IOException("The list is incomplete.")
        return file
    }

    /**
     * Writes down the origin of the samples in the category folders that aren't in the list yet. Can be called again after the connection dropped halfway.
     * @return how many were added
     */
    @Throws(Exception::class)
    fun remember(known: Collection<Origin>): Int {
        val there = files().mapTo(HashSet()) { key(it.name, it.size) }
        val file = originsFile() ?: return 0
        val listed = Origin.parse(file).mapTo(HashSet()) { it.hash }
        val add = known.filter { key(it.name, it.size) in there && listed.add(it.hash) }
        if (add.isEmpty()) return 0
        val more = Origin.more(file, add)
        if (file.size + more.size > MAX_ORIGINS) return 0
        if (freeBytes() < more.size + SPARE_BYTES) throw CardFull()
        val path = "$root/$ORIGINS"
        // Goes behind what is there; right before that, it has to be the file that was just read.
        if ((mpc.stat(path)?.size ?: 0L) != file.size.toLong()) throw IOException("The list just changed.")
        mpc.sftp.put(ByteArrayInputStream(more), MpcClient.quote(path), ChannelSftp.APPEND)
        if (mpc.stat(path)?.size != (file.size + more.size).toLong()) throw IOException("The list is incomplete.")
        return add.size
    }

    private fun files(): List<MpcClient.Entry> = listOf(false, true).flatMap { loop ->
        mpc.children(root + "/" + (if (loop) Category.LOOPS else Category.ONE_SHOTS)).filter { it.dir && it.name in Category.names(loop) }
            .flatMap { d -> mpc.children(d.path).filterNot { it.dir } }
    }

    private fun freeBytes(): Long = mpc.sftp.statVFS(MpcClient.quote(user)).availForNonRoot * 1024

    /** Makes the folders between Samples/User, which must exist, and a category. */
    private fun mkdirs(dir: String) {
        var i = user.length
        while (i >= 0) {
            i = dir.indexOf('/', i + 1)
            val d = if (i < 0) dir else dir.substring(0, i)
            if (mpc.stat(d) == null) mpc.sftp.mkdir(d)
        }
    }

    private fun remove(part: String) {
        require(PART.matches(part.substringAfterLast('/'))) { part }
        if (mpc.stat(part) != null) mpc.sftp.rm(MpcClient.quote(allowed(part)))
    }

    /** Every path that is written, renamed or deleted passes here, except the list in remember(): a file directly in one of our category folders. */
    private fun allowed(path: String): String {
        require(isAllowed(root, path)) { "not allowed: $path" }
        return path
    }

    companion object {
        /** Where samples go, below Samples/User, unless the user picks another folder. */
        const val FOLDER = "SampleSync"
        /** Hidden, so the MPC doesn't show it. One file for all samples: every file takes a whole block on the card, however small. */
        private const val ORIGINS = ".samplesync-origins"
        private const val MAX_ORIGINS = 16L * 1024 * 1024 // more than that isn't ours
        private const val SPARE_BYTES = 50L * 1024 * 1024
        private val PART = Regex("\\.samplesync-[0-9a-f]{16}\\.part")
        private val HASH = Regex("[0-9a-f]{64}")
        private val ROOT = Regex("/media/[^/]+/MPC-Sample/Samples/User/.+")
        private val UNSAFE = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
        private val FIRST_DOTS = Regex("^\\.+")
        private val LAST_DOTS = Regex("[. ]+$")
        private val NUMBER = Regex(" \\(\\d+\\)(?=\\.[^.]*$|$)")

        /** A folder name, or a few with slashes between them. Can't point outside Samples/User. */
        @JvmStatic fun isFolder(folder: String): Boolean =
            folder.length <= 100 && folder.split("/").none { s -> s.isEmpty() || s.startsWith(".") || s != s.trim { it <= ' ' } || s != safeName(s) }

        fun userSamples(card: String) = "/media/$card/MPC-Sample/Samples/User"

        fun isAllowed(root: String, path: String): Boolean {
            if (!ROOT.matches(root) || "/../" in root || !isFolder(root.substringAfter("/User/")) || !path.startsWith("$root/")) return false
            val rest = path.substring(root.length + 1)
            val slash = rest.lastIndexOf('/')
            if (slash < 0 || Category.parse(rest.substring(0, slash)) == null) return false
            val name = rest.substring(slash + 1)
            return PART.matches(name) || !name.startsWith(".") && name == safeName(name)
        }

        /** The original name, without characters an SD card (exFAT) can't store. */
        @JvmStatic fun safeName(name: String): String =
            LAST_DOTS.replaceFirst(FIRST_DOTS.replaceFirst(UNSAFE.replace(name, "_"), "_"), "_").ifEmpty { "_" }

        fun numbered(name: String, i: Int): String {
            if (i == 1) return name
            val dot = name.lastIndexOf('.')
            return if (dot < 1) "$name ($i)" else name.substring(0, dot) + " ($i)" + name.substring(dot)
        }

        /** Without the " (2)" that numbered() may have added. */
        private fun plain(name: String) = NUMBER.replaceFirst(name, "")

        /** The same for a sample on the phone and its copy on the card. */
        @JvmStatic fun key(name: String, size: Long): String = plain(safeName(name)) + "|" + size
    }
}
