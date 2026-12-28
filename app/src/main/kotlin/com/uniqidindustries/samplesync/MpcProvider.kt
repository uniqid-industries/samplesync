package com.uniqidindustries.samplesync

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.StrictMode
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Collections
import java.util.Locale

/** The MPC's SD card in Android's file picker and for sharing, read-only. Files are read from the MPC while the other app reads them. */
class MpcProvider : DocumentsProvider() {
    override fun onCreate() = true

    private fun connect(): MpcClient = Mpc.get(requireContext()).connect()

    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(projection ?: ROOT_COLUMNS).also {
        it.newRow().add(Root.COLUMN_ROOT_ID, ROOT).add(Root.COLUMN_TITLE, NAME).add(Root.COLUMN_SUMMARY, "SD card of your MPC")
            .add(Root.COLUMN_DOCUMENT_ID, ROOT).add(Root.COLUMN_ICON, R.drawable.icon)
            .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY)
    }

    @Throws(FileNotFoundException::class)
    override fun queryDocument(id: String, projection: Array<String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        if (id == ROOT) c.newRow().add(Document.COLUMN_DOCUMENT_ID, ROOT).add(Document.COLUMN_DISPLAY_NAME, NAME)
            .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_FLAGS, 0)
        else add(c, find(id))
        return c
    }

    private fun find(id: String): MpcClient.Entry {
        requireCardPath(id)
        KNOWN[id]?.let { return it }
        try {
            return withNetwork { connect().use { it.stat(id) } ?: throw FileNotFoundException("no such file") }.also(::know)
        } catch (e: Exception) {
            Log.w(TAG, "find", e)
            throw FileNotFoundException(Problem.picking(e))
        }
    }

    /** The ban on using the network from a main thread comes along with a call from another app, although this isn't that thread. */
    private inline fun <T> withNetwork(job: () -> T): T {
        val was = StrictMode.getThreadPolicy()
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder(was).permitNetwork().build())
        try {
            return job()
        } finally {
            StrictMode.setThreadPolicy(was)
        }
    }

    @Throws(FileNotFoundException::class)
    override fun queryChildDocuments(id: String, projection: Array<String>?, sort: String?): Cursor {
        if (id != ROOT) requireCardPath(id)
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        try {
            withNetwork {
                connect().use { mpc ->
                    for (e in if (id == ROOT) mpc.places() else mpc.visible(id)) {
                        if (!e.dir) know(e)
                        add(c, e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "list", e)
            c.extras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, Problem.picking(e)) }
        }
        return c
    }

    private fun add(c: MatrixCursor, e: MpcClient.Entry) {
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, e.path).add(Document.COLUMN_DISPLAY_NAME, e.name)
            .add(Document.COLUMN_MIME_TYPE, if (e.dir) Document.MIME_TYPE_DIR else mime(e.name))
            .add(Document.COLUMN_SIZE, if (e.dir) null else e.size).add(Document.COLUMN_LAST_MODIFIED, e.time * 1000)
            .add(Document.COLUMN_FLAGS, if (e.dir) Document.FLAG_DIR_PREFERS_LAST_MODIFIED else 0)
    }

    /** Gives a normal, seekable file descriptor whose reads go to the MPC. Connects at the first read, on a thread of its own. */
    @Throws(FileNotFoundException::class)
    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        requireCardPath(id)
        if (mode != "r") throw FileNotFoundException("read-only")
        val file = find(id)
        if (file.dir) throw FileNotFoundException("a folder")
        val thread = HandlerThread("mpc-read")
        thread.start()
        try {
            return requireContext().getSystemService(StorageManager::class.java)
                .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, Reading(file, thread), Handler(thread.looper))
        } catch (e: IOException) {
            thread.quit()
            Log.w(TAG, "open", e)
            throw FileNotFoundException(Problem.picking(e))
        }
    }

    private inner class Reading(private val file: MpcClient.Entry, private val thread: HandlerThread) : ProxyFileDescriptorCallback() {
        private var mpc: MpcClient? = null
        private var reader: MpcClient.Reader? = null

        override fun onGetSize(): Long = file.size

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
            try {
                return (reader ?: open()).read(offset, data, 0, size)
            } catch (e: Exception) {
                Log.w(TAG, "read", e)
                throw ErrnoException("read", OsConstants.EIO)
            }
        }

        private fun open(): MpcClient.Reader {
            val r = (mpc ?: connect().also { mpc = it }).Reader(file.path)
            if (r.size != file.size) { KNOWN.remove(file.path); throw IOException("changed meanwhile") }
            reader = r
            return r
        }

        override fun onRelease() {
            mpc?.close()
            thread.quitSafely()
        }
    }

    companion object {
        private const val AUTHORITY = "com.uniqidindustries.samplesync.docs"
        private const val TAG = "MpcProvider"
        private const val ROOT = "root"
        private const val NAME = "SampleSync"
        private val ROOT_COLUMNS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON)
        private val DOC_COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        /** Files that were listed or shared lately, by path. Some apps ask from their main thread, where the network is off limits; what is known needs none. */
        private val KNOWN: MutableMap<String, MpcClient.Entry> = Collections.synchronizedMap(object : LinkedHashMap<String, MpcClient.Entry>() {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<String, MpcClient.Entry>) = size > 2000
        })

        @JvmStatic fun know(e: MpcClient.Entry) {
            KNOWN.remove(e.path) // to the end of the line
            KNOWN[e.path] = e
        }

        @JvmStatic fun uri(path: String): Uri = DocumentsContract.buildDocumentUri(AUTHORITY, path)

        @JvmStatic fun mime(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase(Locale.ROOT)) ?: "application/octet-stream"

        private fun requireCardPath(id: String) {
            if (!MpcClient.isCardPath(id)) throw FileNotFoundException("not on the card")
        }
    }
}
