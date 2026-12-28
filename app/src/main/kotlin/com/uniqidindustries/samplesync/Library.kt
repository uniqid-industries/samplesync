package com.uniqidindustries.samplesync

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * The samples on this phone: those in the source folders, and those that were shared to the app.
 * Files in the folders are only read; removing them goes through a question by Android. Shared ones are the app's own copies.
 */
open class Library(c: Context) {
    /**
     * @param uri where it is on the phone, null for one on the MPC
     * @param path on the MPC, null for one on the phone
     * @param source null for one on the MPC
     * @param origin of one on the MPC, null when unknown
     * @param file any other file on the MPC, null for samples
     * @param time of any other file on the MPC, in milliseconds; 0 for samples
     */
    class Sample private constructor(
        val uri: String?, val name: String, val source: String?, val pack: String, val hash: String, val size: Long,
        val guess: Category, val path: String?, val origin: Origin?, val file: MpcClient.Entry?, val time: Long,
    ) {
        /** Every file on the phone with this content, uri included. */
        val copies: MutableList<String> = listOfNotNull(uri).toMutableList()

        /** One on the phone. @param folders the folders it is in, the pack first */
        constructor(uri: String, name: String, source: String, pack: String, folders: List<String>, hash: String, size: Long) :
                this(uri, name, source, pack, hash, size, Category.guess(name, folders), null, null, null, 0)

        /** One on the MPC. It has no file here, its path stands in for the hash, and its folder for the pack. */
        constructor(path: String, name: String, before: String, size: Long, where: Category, origin: Origin?) :
                this(null, name, null, before + where.folder().replace("/", " / "), path, size, where, path, origin, null, 0)

        /** Any other file on the MPC, such as an export. @param below the folders to show it under, or empty */
        constructor(e: MpcClient.Entry, below: String) :
                this(null, e.name, null, below, e.path, e.size, Category(false, null), e.path, null, e, maxOf(1, e.time * 1000))
    }

    /** What was on the MPC last time, for when it isn't connected. @param missing hashes of synced samples that weren't there any more */
    class Seen(val at: Long = 0, val samples: List<Sample> = emptyList(), val missing: Set<String> = emptySet())

    /** What became of the files that were shared. */
    class Added {
        var fresh = 0
        var known = 0
        var pack: String? = null
        var problem: Exception? = null
    }

    private val context = c.applicationContext
    private val hashes: SharedPreferences = context.getSharedPreferences("hashes", Context.MODE_PRIVATE)
    private val settings: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val inbox = Inbox(File(context.filesDir, "shared"), File(context.filesDir, "unpacking"))
    private var origins: MutableMap<String, Origin>? = null // null until they are read

    /** @return the samples in the category folders on the MPC */
    fun onCard(c: MpcClient, cards: List<String>, folder: String): List<Sample> {
        val known = origins()
        return cards.flatMap { card ->
            val samples = MpcWriter(c, card, folder).samples()
            val from = Origins.match(samples.keys, known) { e -> cached("mpc|${e.path}|${e.size}|${e.time}") { c.sha256(e.path) } }
            samples.map { (e, where) -> Sample(e.path, e.name, if (cards.size > 1) "$card: " else "", e.size, where, from[e]) }
        }
    }

    // ---- where samples came from: the phone's copy of the lists on the cards ----

    /** By the hash of the sample. */
    @Synchronized
    fun origins(): Map<String, Origin> = LinkedHashMap(readOrigins())

    private fun readOrigins(): MutableMap<String, Origin> = origins ?: LinkedHashMap<String, Origin>().also { read ->
        origins = read
        try {
            val f = File(context.filesDir, "origins")
            if (f.exists()) for (o in Origin.parse(f.readBytes())) read.putIfAbsent(o.hash, o)
        } catch (e: IOException) {
            Log.w(TAG, "origins", e)
        }
    }

    /** Keeps what isn't known yet; the first origin of a sample stays. */
    @Synchronized
    fun learn(some: Collection<Origin>) {
        val all = readOrigins()
        if (some.count { all.putIfAbsent(it.hash, it) == null } == 0) return
        try {
            replace("origins") { it.writeBytes(Origin.more(ByteArray(0), all.values)) }
        } catch (e: IOException) {
            Log.w(TAG, "origins", e)
        }
    }

    /** Writes a file next to the old one first, so there is always a whole one. */
    private fun replace(name: String, write: (File) -> Unit) {
        val part = File(context.filesDir, "$name.part")
        write(part)
        Files.move(part.toPath(), File(context.filesDir, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    // ---- copies of files from the MPC on this phone ----

    /** One file among those that were saved. @param folder such as "Music/MPC Exports/" */
    class Copy(val uri: String, val folder: String, val name: String, val size: Long)

    /** Everything that was saved before and is still there; see savedKey(). */
    open fun saved(): Set<String> = copies().mapTo(HashSet()) { it.folder + "|" + MpcWriter.key(it.name, it.size) }

    private fun copies(): List<Copy> {
        val out = ArrayList<Copy>()
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
        for (from in listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI))
            context.contentResolver.query(from, columns, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%/$SAVED/%"), null)?.use { c ->
                while (c.moveToNext()) c.getString(2)?.let { out.add(Copy(ContentUris.withAppendedId(from, c.getLong(0)).toString(), c.getString(1), it, c.getLong(3))) }
            }
        return out
    }

    /** Copies a file from the MPC to this phone, for other apps to use too. A copy that fails or is stopped leaves nothing. @return false when stopped */
    open fun save(mpc: MpcClient, s: Sample, stop: () -> Boolean): Boolean {
        val name = nameFor(s, copies(), { mpc.sha256(checkNotNull(s.path)) }, ::contentOf) ?: return true
        if (Environment.getExternalStorageDirectory().usableSpace < s.size + Inbox.SPARE_BYTES) throw Inbox.NoRoom()
        val r = context.contentResolver
        val to = r.insert(if (Inbox.isAudio(s.name)) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MpcProvider.mime(s.name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, savedIn(s))
            put(MediaStore.MediaColumns.IS_PENDING, 1) // no other app sees it until it is complete
        }) ?: throw IOException("no place to save")
        var ok = false
        try {
            var n = 0L
            mpc.read(checkNotNull(s.path)).use { from ->
                (r.openOutputStream(to) ?: throw IOException("can't write")).use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val k = from.read(buf)
                        if (k < 0) break
                        if (stop()) return false
                        out.write(buf, 0, k)
                        n += k
                    }
                }
            }
            if (n != s.size) throw IOException("The copy is incomplete.")
            ok = r.update(to, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1
            if (!ok) throw IOException("not finished")
            return true
        } finally {
            if (!ok) r.delete(to, null, null)
        }
    }

    /** Remembers that this very file was saved: a later export can have the same name and size. */
    fun wasSaved(s: Sample) = hashes.edit { putString(savedMark(s), "yes") }
    fun isSaved(s: Sample): Boolean = hashes.getString(savedMark(s), null) != null
    private fun savedMark(s: Sample) = "saved|${s.path}|${s.size}|${s.time}"

    // ---- what was on the MPC last time ----

    fun save(s: Seen) {
        try {
            replace("seen") { part ->
                DataOutputStream(part.outputStream().buffered()).use { out ->
                    out.writeUTF(SEEN + folder())
                    out.writeLong(s.at)
                    out.writeInt(s.samples.size)
                    for (x in s.samples) { out.writeUTF(checkNotNull(x.path)); out.writeLong(x.size); out.writeUTF(x.origin?.hash ?: "") }
                    out.writeInt(s.missing.size)
                    for (h in s.missing) out.writeUTF(h)
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "seen", e)
        }
    }

    fun seen(): Seen {
        val file = File(context.filesDir, "seen")
        if (!file.exists()) return Seen()
        val known = origins()
        try {
            DataInputStream(file.inputStream().buffered()).use { from ->
                if (from.readUTF() != SEEN + folder()) return Seen()
                val at = from.readLong()
                val samples = ArrayList<Sample>()
                repeat(from.readInt()) {
                    val path = from.readUTF()
                    val p = path.split("/")
                    val c = Category.parse(p[p.size - 3] + "/" + p[p.size - 2])
                    val size = from.readLong()
                    val origin = known[from.readUTF()]
                    if (c != null) samples.add(Sample(path, p.last(), "", size, c, origin))
                }
                val missing = HashSet<String>()
                repeat(from.readInt()) { missing.add(from.readUTF()) }
                return Seen(at, samples, missing)
            }
        } catch (e: Exception) { // whatever is wrong with it
            Log.w(TAG, "seen", e)
            return Seen()
        }
    }

    // ---- settings ----

    /** A new list each time, to change and give to setSources(). */
    fun sources(): MutableList<Source> = Source.parse(settings.getString("sources", null))
    fun setSources(s: List<Source>) = settings.edit { putString("sources", Source.format(s)) }

    /** The folder on the card, below Samples/User. */
    fun folder(): String = settings.getString("folder", null) ?: MpcWriter.FOLDER
    fun setFolder(f: String) {
        require(MpcWriter.isFolder(f)) { "folder" }
        settings.edit { putString("folder", f) }
    }

    // ---- the samples ----

    /** All samples, each content once. Reads new files completely, so not for the UI thread. */
    open fun samples(): List<Sample> {
        val seen = LinkedHashMap<String, Sample>()
        for (source in sources()) addFrom(source, seen)
        for (f in inbox.files()) {
            val uri = Uri.fromFile(f).toString()
            val folders = inbox.folders(f)
            try {
                val hash = hash(uri, "${f.path}|${f.length()}|${f.lastModified()}")
                val known = seen[hash]
                if (known != null) known.copies.add(uri)
                else seen[hash] = Sample(uri, f.name, Origin.SHARED, folders[0], folders, hash, f.length())
            } catch (e: IOException) {
                Log.w(TAG, f.name, e)
            }
        }
        return ArrayList(seen.values)
    }

    private fun addFrom(source: Source, seen: MutableMap<String, Sample>) {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.VOLUME_NAME)
        context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("${source.path}%"), MediaStore.MediaColumns.DISPLAY_NAME)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val path = c.getString(2) ?: continue
                val folders = source.below(c.getString(5) ?: continue, path) ?: continue // LIKE also finds a bit more
                if (!Inbox.isAudio(name)) continue
                if ("/$SAVED/" in path && "/$SAVED/" !in source.path) continue // came from the MPC
                val pack = (folders.firstOrNull() ?: source.name()).replace('_', ' ')
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                val size = c.getLong(3)
                try {
                    val hash = hash(uri, "$id|$size|${c.getLong(4)}")
                    val known = seen[hash]
                    if (known == null) seen[hash] = Sample(uri, name, source.label(), pack, folders, hash, size)
                    else if (uri !in known.copies) known.copies.add(uri)
                } catch (e: IOException) {
                    Log.w(TAG, name, e) // deleted meanwhile, or still being written: next time
                }
            }
        }
    }

    /** Copies shared files to the app's own storage, and unpacks zips. Can take a while. */
    open fun add(uris: List<Uri>): Added {
        val a = Added()
        for (uri in uris) {
            // Only what another app hands over: a file path could point at anything this app can read.
            if (uri.scheme != "content") continue
            try {
                BufferedInputStream(open(uri.toString())).use { from ->
                    val name = displayName(uri)
                    from.mark(4)
                    val zip = from.readNBytes(4).contentEquals(ZIP)
                    from.reset()
                    val fresh = if (zip) {
                        val pack = ZIP_NAME.replaceFirst(name, "").replace('_', ' ')
                        a.pack = pack
                        inbox.addZip(from, pack)
                    } else inbox.add(from, name)
                    a.fresh += fresh
                    if (fresh == 0) a.known++
                }
            } catch (e: Exception) { // whatever the other app throws at us
                Log.w(TAG, "add", e)
                if (a.problem == null || a.problem is Inbox.NoAudio) a.problem = e
            }
        }
        return a
    }

    private fun displayName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            .orEmpty().ifEmpty { "Shared pack" }

    /** Deletes the app's own copies of shared samples; anything else is ignored. Not for the UI thread. */
    open fun delete(uris: List<String>) {
        inbox.remove(uris.filter(::own).mapNotNull { it.toUri().path }.map(::File))
    }

    /** Hashes are kept, by what tells whether a file changed. */
    private inline fun cached(key: String, read: () -> String): String =
        hashes.getString(key, null) ?: read().also { hashes.edit { putString(key, it) } }

    /** The hash of what is in a file on this phone right now, or null when it can't be read. */
    fun contentOf(uri: String): String? = try {
        open(uri).use(Hash::sha256)
    } catch (e: Exception) { // gone, or no longer allowed
        Log.w(TAG, "content", e)
        null
    }

    /** A file with this hash turned out to hold something else: the next look at the phone reads it again. */
    fun forgetHash(hash: String) {
        val wrong = hashes.all.filter { (k, v) -> v == hash && !k.startsWith("mpc|") }.keys
        if (wrong.isNotEmpty()) hashes.edit { for (k in wrong) remove(k) }
    }

    private fun hash(uri: String, key: String): String = cached(key) { open(uri).use(Hash::sha256) }

    /** Android's question to move these to the trash, where they stay for 30 days. Nothing happens unless the user agrees. */
    fun trash(uris: List<String>): PendingIntent = MediaStore.createTrashRequest(context.contentResolver, uris.map { it.toUri() }, true)

    open fun open(uri: String): InputStream = context.contentResolver.openInputStream(uri.toUri()) ?: throw IOException("Can't read $uri")

    companion object {
        private const val TAG = "Library"
        private const val SAVED = "MPC Exports"
        private const val SEEN = "2:" // the layout of the file
        private val ZIP = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)
        private val ZIP_NAME = Regex("(?i)\\.zip$")

        /** @param date see Origin */
        fun origin(s: Sample, date: String) = Origin(s.hash, s.size, date, checkNotNull(s.source), s.pack, s.name)

        private fun savedIn(s: Sample): String = (if (Inbox.isAudio(s.name)) "Music/" else "Download/") + SAVED + "/" +
                s.pack.split("/").filter { it.isNotEmpty() }.joinToString("") { MpcWriter.safeName(it) + "/" }

        /** For finding a file among saved(). */
        fun savedKey(s: Sample): String = savedIn(s) + "|" + MpcWriter.key(s.name, s.size)

        /**
         * What to call a file from the MPC on this phone, or null when it is there already. The name and size only tell which files to compare.
         * @param there what was saved before
         * @param hash of the file on the MPC; only asked when there is something to compare it with
         */
        fun nameFor(s: Sample, there: List<Copy>, hash: () -> String, hashOf: (String) -> String?): String? {
            val beside = there.filter { it.folder == savedIn(s) }
            val alike = beside.filter { MpcWriter.key(it.name, it.size) == MpcWriter.key(s.name, s.size) }
            if (alike.isNotEmpty()) hash().let { h -> if (alike.any { hashOf(it.uri) == h }) return null }
            val taken = beside.mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
            fun free(name: String) = MpcWriter.safeName(name).lowercase(Locale.ROOT) !in taken
            return if (free(s.name)) s.name else generateSequence(2) { it + 1 }.map { MpcWriter.numbered(MpcWriter.plain(s.name), it) }.first(::free)
        }

        /** One of the app's own copies. */
        fun own(uri: String): Boolean = uri.startsWith("file:")

        fun ledger(c: Context): Ledger {
            val p = c.applicationContext.getSharedPreferences("samples", Context.MODE_PRIVATE)
            return Ledger(object : Ledger.Store {
                override fun get(key: String): String? = p.getString(key, null)
                override fun put(key: String, value: String?) = p.edit { putString(key, value) } // null removes
            })
        }
    }
}
