package com.uniqidindustries.samplesync

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SocketFactory
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Socket

/**
 * The connection to the MPC, and reading from it. Everything that writes is in MpcWriter.
 * @param knownKey host key seen earlier, or null the first time.
 */
class MpcClient @Throws(Exception::class) constructor(sockets: Sockets, knownKey: String?) : Closeable {
    /** Makes a connected socket to the MPC's SSH port. */
    fun interface Sockets {
        @Throws(IOException::class) fun connect(): Socket
    }

    /** @param time last changed, in seconds */
    class Entry private constructor(@JvmField val path: String, @JvmField val name: String, @JvmField val size: Long, @JvmField val time: Long, @JvmField val dir: Boolean) {
        constructor(path: String, name: String, a: SftpATTRS) : this(path, name, a.size, a.mTime.toLong() and 0xffffffffL, a.isDir)
        /** The same one, under a name for on the screen. */
        constructor(e: Entry, name: String) : this(e.path, name, e.size, e.time, e.dir)
    }

    class HostKeyChanged : Exception()

    private val session: Session
    internal val sftp: ChannelSftp

    init {
        // Opened here and not by JSch, which would replace the reason of a failure by a text of its own.
        val socket = sockets.connect()
        session = JSch().getSession("root", "mpc", 22) // a label only: the socket comes from sockets
        // The key is checked below, before any file access. No secret is sent: the login has no password.
        session.setConfig("StrictHostKeyChecking", "no")
        // What the MPC (OpenSSH 9.6) and JSch 0.1.55 share; MpcKex adds the MPC's host key type.
        session.setConfig("kex", "ecdh-sha2-nistp256")
        session.setConfig("ecdh-sha2-nistp256", MpcKex::class.java.name)
        session.setConfig("server_host_key", MpcKex.TYPE)
        for (d in listOf("c2s", "s2c")) {
            session.setConfig("cipher.$d", "aes128-ctr")
            session.setConfig("mac.$d", "hmac-sha2-256")
        }
        session.setConfig("PreferredAuthentications", "none,password")
        session.setPassword("")
        session.setSocketFactory(object : SocketFactory {
            override fun createSocket(h: String?, p: Int) = socket
            override fun getInputStream(s: Socket) = s.getInputStream()
            override fun getOutputStream(s: Socket) = s.getOutputStream()
        })
        sftp = try {
            session.serverAliveInterval = 5000 // notices an unplugged cable
            session.serverAliveCountMax = 2
            session.connect(TIMEOUT_MS)
            if (knownKey != null && knownKey != hostKey()) throw HostKeyChanged()
            (session.openChannel("sftp") as ChannelSftp).also { it.connect(TIMEOUT_MS) }
        } catch (e: Exception) {
            session.disconnect()
            socket.close()
            throw e
        }
    }

    fun hostKey(): String = MpcKex.hostKey(session.hostKey.key)

    fun isConnected(): Boolean = session.isConnected && sftp.isConnected

    /** Names of the cards that hold the MPC's own folder with user samples. */
    @Throws(SftpException::class)
    fun cards(): List<String> =
        children("/media").filter { it.dir && !it.name.startsWith(".") && stat(MpcWriter.userSamples(it.name)) != null }.map { it.name }.sorted()

    // ---- looking around on the cards ----

    /** Audio in the MPC's export folder, by the folders below that ("" or "Song/Stems"), newest first. */
    @Throws(SftpException::class)
    fun exports(): Map<Entry, String> {
        val found = ArrayList<Pair<Entry, String>>()
        for (card in cards()) walk("/media/$card$EXPORTS", "", 0, found)
        return found.sortedWith(compareByDescending<Pair<Entry, String>> { it.first.time }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.path }).toMap()
    }

    private fun walk(dir: String, below: String, depth: Int, out: MutableList<Pair<Entry, String>>) {
        for (e in visible(dir)) {
            if (!e.dir) { if (Inbox.isAudio(e.name)) out.add(e to below) }
            else if (depth < MAX_DEPTH) walk(e.path, (if (below.isEmpty()) "" else "$below/") + e.name, depth + 1, out)
        }
    }

    /** Where to start: the folders that matter, then each whole card. */
    @Throws(SftpException::class)
    fun places(): List<Entry> {
        val cards = cards()
        val out = ArrayList<Entry>()
        for ((name, path) in PLACES) for (card in cards) {
            val e = stat("/media/$card$path")
            if (e != null && e.dir) out.add(Entry(e, if (cards.size > 1) "$name ($card)" else name))
        }
        for (card in cards) stat("/media/$card")?.let { out.add(Entry(it, "SD card $card")) }
        return out
    }

    /** What is in a folder, folders first, without hidden files and what computers leave on a card. */
    @Throws(SftpException::class)
    fun visible(dir: String): List<Entry> {
        require(isCardPath(dir)) { "not on a card" }
        return children(dir).filterNot { it.name.startsWith(".") || it.name == "System Volume Information" || it.name.equals("\$RECYCLE.BIN", ignoreCase = true) }
            .sortedWith(compareByDescending<Entry> { it.dir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    @Throws(SftpException::class)
    fun read(path: String): InputStream = sftp.get(quote(path))

    /** Reads one file at any position; reading on from the previous position is fast. Use one Reader per client. */
    inner class Reader @Throws(IOException::class, SftpException::class) constructor(private val path: String) {
        @JvmField val size: Long = file(path).size
        private var from: InputStream? = null
        private var pos = 0L

        /** Fills buf from at with up to len bytes; returns fewer only at the end of the file. */
        @Throws(IOException::class)
        fun read(offset: Long, buf: ByteArray, at: Int, len: Int): Int {
            val n = minOf(len.toLong(), size - offset).coerceAtLeast(0).toInt()
            if (n == 0) return 0
            try {
                if (from == null || offset < pos || offset - pos > SKIP_MAX) {
                    from?.close()
                    from = null
                    from = sftp.get(quote(path), null, offset)
                    pos = offset
                }
                val skip = ByteArray(minOf(8192, offset - pos).toInt())
                while (pos < offset) fill(skip, 0, minOf(skip.size.toLong(), offset - pos).toInt())
                fill(buf, at, n)
                return n
            } catch (e: SftpException) {
                throw IOException(e)
            }
        }

        private fun fill(buf: ByteArray, at: Int, len: Int) {
            var done = 0
            while (done < len) {
                val n = from!!.read(buf, at + done, len - done)
                if (n <= 0) throw IOException("file ended early")
                done += n
                pos += n
            }
        }
    }

    /** Everything in a folder, hidden files too; empty when the folder isn't there. */
    @Throws(SftpException::class)
    fun children(dir: String): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            sftp.ls(quote(dir)) { e ->
                if (e.filename != "." && e.filename != "..") out.add(Entry(dir + "/" + e.filename, e.filename, e.attrs))
                ChannelSftp.LsEntrySelector.CONTINUE
            }
        } catch (e: SftpException) {
            if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e
        }
        return out
    }

    /** Null when it doesn't exist. */
    @Throws(SftpException::class)
    fun stat(path: String): Entry? = try {
        Entry(path, path.substringAfterLast('/'), sftp.stat(quote(path)))
    } catch (e: SftpException) {
        if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e
    }

    /** A file on a card, and not a folder. */
    private fun file(path: String): Entry = (if (isCardPath(path)) stat(path) else null)?.takeUnless { it.dir } ?: throw IOException("no such file")

    /** A whole file on a card of at most max bytes. */
    @Throws(IOException::class, SftpException::class)
    fun read(path: String, max: Int): ByteArray {
        val e = file(path)
        if (e.size > max) throw IOException("too long")
        val all = sftp.get(quote(path)).use { it.readAllBytes() }
        if (all.size.toLong() != e.size) throw IOException("file ended early")
        return all
    }

    @Throws(Exception::class)
    fun sha256(path: String): String = sftp.get(quote(path)).use(Hash::sha256)

    override fun close() = session.disconnect()

    companion object {
        const val TIMEOUT_MS = 8000
        private const val MAX_DEPTH = 6
        private const val SKIP_MAX = 512 * 1024
        private const val EXPORTS = "/MPC-Sample/Samples/User/Export"
        private val PLACES = listOf("Exports" to EXPORTS, "Projects" to "/MPC-Sample/Projects", "Samples" to "/MPC-Sample/Samples", "Expansions" to "/Expansions")
        private val SPECIAL = Regex("""[\\*?]""")

        /** Only paths on a card that aren't hidden, so nothing else on the MPC can be opened for other apps. */
        @JvmStatic fun isCardPath(path: String): Boolean =
            path.startsWith("/media/") && path.substring(1).split("/").none { it.isEmpty() || it.startsWith(".") }

        /** JSch treats * ? and \ in paths as patterns, so they are escaped. */
        fun quote(path: String): String = SPECIAL.replace(path) { "\\" + it.value }
    }
}
