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
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.function.BooleanSupplier

/**
 * The samples on this phone: those in the source folders, and those that were shared to the app.
 * Files in the folders are only read; removing them goes through a question by Android. Shared ones are the app's own copies.
 */
class Library(c: Context) {
    /**
     * @param path on the MPC, null for one on the phone
     * @param source null for one on the MPC
     * @param origin of one on the MPC, null when unknown
     * @param file any other file on the MPC, null for samples
     * @param time of any other file on the MPC, in milliseconds; 0 for samples
     */
    class Sample private constructor(
        @JvmField val uri: Uri?, @JvmField val name: String, @JvmField val source: String?, @JvmField val pack: String, @JvmField val hash: String, @JvmField val size: Long,
        @JvmField val guess: Category, @JvmField val path: String?, @JvmField val origin: Origin?, @JvmField val file: MpcClient.Entry?, @JvmField val time: Long,
    ) {
        /** Every file on the phone with this content, uri included. */
        @JvmField val copies: MutableList<Uri> = listOfNotNull(uri).toMutableList()

        /** One on the phone. @param folders the folders it is in, the pack first */
        constructor(uri: Uri, name: String, source: String, pack: String, folders: List<String>, hash: String, size: Long) :
                this(uri, name, source, pack, hash, size, Category.guess(name, folders), null, null, null, 0)

        /** One on the MPC. It has no file here, its path stands in for the hash, and its folder for the pack. */
        constructor(path: String, name: String, before: String, size: Long, where: Category, origin: Origin?) :
                this(null, name, null, before + where.folder().replace("/", " / "), path, size, where, path, origin, null, 0)

        /** Any other file on the MPC, such as an export. @param below the folders to show it under, or empty */
        constructor(e: MpcClient.Entry, below: String) :
                this(null, e.name, null, below, e.path, e.size, Category(false, null), e.path, null, e, maxOf(1, e.time * 1000))
    }

    /** What was on the MPC last time, for when it isn't connected. */
    class Seen {
        @JvmField var at = 0L
        @JvmField var samples: List<Sample> = ArrayList()
        /** Hashes of synced samples that weren't there any more. */
        @JvmField val missing: MutableSet<String> = HashSet()
    }

    /** What became of the files that were shared. */
    class Added {
        @JvmField var fresh = 0
        @JvmField var known = 0
        @JvmField var pack: String? = null
        @JvmField var problem: Exception? = null
    }

    private val context = c.applicationContext
    private val hashes: SharedPreferences = context.getSharedPreferences("hashes", Context.MODE_PRIVATE)
    private val settings: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val inbox = Inbox(File(context.filesDir, "shared"), File(context.filesDir, "unpacking"))
    private var origins: MutableMap<String, Origin>? = null // null until they are read

    /** @return the samples in the category folders on the MPC */
    @Throws(Exception::class)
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

    /** Everything that was saved before and is still there. */
    fun saved(): Set<String> {
        val out = HashSet<String>()
        val columns = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
        for (from in listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI))
            context.contentResolver.query(from, columns, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%/$SAVED/%"), null)?.use { c ->
                while (c.moveToNext()) c.getString(1)?.let { out.add(c.getString(0) + "|" + MpcWriter.key(it, c.getLong(2))) }
            }
        return out
    }

    /** Copies a file from the MPC to this phone, for other apps to use too. A copy that fails or is stopped leaves nothing. @return false when stopped */
    @Throws(Exception::class)
    fun save(mpc: MpcClient, s: Sample, stop: BooleanSupplier): Boolean {
        if (savedKey(s) in saved()) return true
        if (Environment.getExternalStorageDirectory().usableSpace < s.size + Inbox.SPARE_BYTES) throw Inbox.NoRoom()
        val r = context.contentResolver
        val to = r.insert(if (Inbox.isAudio(s.name)) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, s.name)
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
                        if (stop.asBoolean) return false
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
        val s = Seen()
        val file = File(context.filesDir, "seen")
        if (!file.exists()) return s
        val known = origins()
        try {
            DataInputStream(file.inputStream().buffered()).use { from ->
                if (from.readUTF() != SEEN + folder()) return s
                s.at = from.readLong()
                val samples = ArrayList<Sample>()
                repeat(from.readInt()) {
                    val path = from.readUTF()
                    val p = path.split("/")
                    val c = Category.parse(p[p.size - 3] + "/" + p[p.size - 2])
                    val size = from.readLong()
                    val origin = known[from.readUTF()]
                    if (c != null) samples.add(Sample(path, p.last(), "", size, c, origin))
                }
                s.samples = samples
                repeat(from.readInt()) { s.missing.add(from.readUTF()) }
                return s
            }
        } catch (e: Exception) { // whatever is wrong with it
            Log.w(TAG, "seen", e)
            return Seen()
        }
    }

    // ---- settings ----

    /** A new list each time, to change and give to setSources(). */
    fun sources(): MutableList<Source> = Source.parse(settings.getString("sources", null))
    fun setSources(s: List<Source>) = settings.edit().putString("sources", Source.format(s)).apply()

    /** The folder on the card, below Samples/User. */
    fun folder(): String = settings.getString("folder", null) ?: MpcWriter.FOLDER
    fun setFolder(f: String) {
        require(MpcWriter.isFolder(f)) { "folder" }
        settings.edit().putString("folder", f).apply()
    }

    // ---- the samples ----

    /** All samples, each content once. Reads new files completely, so not for the UI thread. */
    fun samples(): List<Sample> {
        val seen = LinkedHashMap<String, Sample>()
        for (source in sources()) addFrom(source, seen)
        for (f in inbox.files()) {
            val uri = Uri.fromFile(f)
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
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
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
    fun add(uris: List<Uri>): Added {
        val a = Added()
        for (uri in uris) {
            // Only what another app hands over: a file path could point at anything this app can read.
            if (uri.scheme != "content") continue
            try {
                BufferedInputStream(open(uri)).use { from ->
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

    /** Deletes the app's own copies of shared samples; anything else is ignored. */
    fun delete(uris: List<Uri>) {
        for (u in uris) if (own(u)) u.path?.let { inbox.remove(File(it)) }
    }

    /** Hashes are kept, by what tells whether a file changed. */
    private inline fun cached(key: String, read: () -> String): String =
        hashes.getString(key, null) ?: read().also { hashes.edit().putString(key, it).apply() }

    private fun hash(uri: Uri, key: String): String = cached(key) { open(uri).use(Hash::sha256) }

    /** Android's question to move these to the trash, where they stay for 30 days. Nothing happens unless the user agrees. */
    fun trash(uris: List<Uri>): PendingIntent = MediaStore.createTrashRequest(context.contentResolver, uris, true)

    @Throws(IOException::class)
    fun open(uri: Uri): InputStream = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't read $uri")

    companion object {
        private const val TAG = "Library"
        private const val SAVED = "MPC Exports"
        private const val SEEN = "2:" // the layout of the file
        private val ZIP = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)
        private val ZIP_NAME = Regex("(?i)\\.zip$")

        /** @param date see Origin */
        @JvmStatic fun origin(s: Sample, date: String) = Origin(s.hash, s.size, date, checkNotNull(s.source), s.pack, s.name)

        private fun savedIn(s: Sample): String = (if (Inbox.isAudio(s.name)) "Music/" else "Download/") + SAVED + "/" +
                s.pack.split("/").filter { it.isNotEmpty() }.joinToString("") { MpcWriter.safeName(it) + "/" }

        /** For finding a file among saved(). */
        @JvmStatic fun savedKey(s: Sample): String = savedIn(s) + "|" + MpcWriter.key(s.name, s.size)

        /** One of the app's own copies. */
        @JvmStatic fun own(uri: Uri): Boolean = uri.scheme == "file"

        @JvmStatic fun ledger(c: Context): Ledger {
            val p = c.applicationContext.getSharedPreferences("samples", Context.MODE_PRIVATE)
            return Ledger(object : Ledger.Store {
                override fun get(key: String): String? = p.getString(key, null)
                override fun put(key: String, value: String?) = p.edit().putString(key, value).apply() // null removes
            })
        }
    }
}
