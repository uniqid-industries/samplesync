package com.uniqidindustries.samplesync;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.StrictMode;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The MPC's SD card in Android's file picker and for sharing, read-only. Files are read from the MPC while the other app reads them. */
public final class MpcProvider extends DocumentsProvider {
    private static final String AUTHORITY = "com.uniqidindustries.samplesync.docs", TAG = "MpcProvider", ROOT = "root", NAME = "SampleSync";
    private static final String[] ROOT_COLUMNS = {Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON};
    private static final String[] DOC_COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS};

    /** Files that were listed or shared lately, by path. Some apps ask from their main thread, where the network is off limits; what is known needs none. */
    private static final Map<String, MpcClient.Entry> KNOWN = Collections.synchronizedMap(new LinkedHashMap<String, MpcClient.Entry>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, MpcClient.Entry> e) { return size() > 2000; }
    });

    static void know(MpcClient.Entry e) {
        KNOWN.remove(e.path); // to the end of the line
        KNOWN.put(e.path, e);
    }

    static Uri uri(String path) { return DocumentsContract.buildDocumentUri(AUTHORITY, path); }

    static String mime(String name) {
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        return m != null ? m : "application/octet-stream";
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : ROOT_COLUMNS);
        c.newRow().add(Root.COLUMN_ROOT_ID, ROOT).add(Root.COLUMN_TITLE, NAME).add(Root.COLUMN_SUMMARY, "SD card of your MPC")
                .add(Root.COLUMN_DOCUMENT_ID, ROOT).add(Root.COLUMN_ICON, R.drawable.icon)
                .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY);
        return c;
    }

    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        if (id.equals(ROOT)) {
            c.newRow().add(Document.COLUMN_DOCUMENT_ID, ROOT).add(Document.COLUMN_DISPLAY_NAME, NAME)
                    .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_FLAGS, 0);
            return c;
        }
        add(c, find(id));
        return c;
    }

    private MpcClient.Entry find(String id) throws FileNotFoundException {
        check(id);
        MpcClient.Entry known = KNOWN.get(id);
        if (known != null) return known;
        StrictMode.ThreadPolicy was = allowNetwork();
        try (MpcClient mpc = Mpc.get(getContext()).connect()) {
            MpcClient.Entry e = mpc.stat(id);
            if (e == null) throw new FileNotFoundException("no such file");
            know(e);
            return e;
        } catch (Exception e) {
            Log.w(TAG, "find", e);
            throw new FileNotFoundException(Problem.picking(e));
        } finally {
            StrictMode.setThreadPolicy(was);
        }
    }

    /** The ban on using the network from a main thread comes along with a call from another app, although this isn't that thread. */
    private static StrictMode.ThreadPolicy allowNetwork() {
        StrictMode.ThreadPolicy was = StrictMode.getThreadPolicy();
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder(was).permitNetwork().build());
        return was;
    }

    @Override public Cursor queryChildDocuments(String id, String[] projection, String sort) throws FileNotFoundException {
        if (!id.equals(ROOT)) check(id);
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        StrictMode.ThreadPolicy was = allowNetwork();
        try (MpcClient mpc = Mpc.get(getContext()).connect()) {
            for (MpcClient.Entry e : id.equals(ROOT) ? mpc.places() : mpc.visible(id)) {
                if (!e.dir) know(e);
                add(c, e);
            }
        } catch (Exception e) {
            Log.w(TAG, "list", e);
            Bundle b = new Bundle();
            b.putString(DocumentsContract.EXTRA_ERROR, Problem.picking(e));
            c.setExtras(b);
        } finally {
            StrictMode.setThreadPolicy(was);
        }
        return c;
    }

    private static void add(MatrixCursor c, MpcClient.Entry e) {
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, e.path).add(Document.COLUMN_DISPLAY_NAME, e.name)
                .add(Document.COLUMN_MIME_TYPE, e.dir ? Document.MIME_TYPE_DIR : mime(e.name))
                .add(Document.COLUMN_SIZE, e.dir ? null : e.size).add(Document.COLUMN_LAST_MODIFIED, e.time * 1000)
                .add(Document.COLUMN_FLAGS, e.dir ? Document.FLAG_DIR_PREFERS_LAST_MODIFIED : 0);
    }

    /** Gives a normal, seekable file descriptor whose reads go to the MPC. Connects at the first read, on a thread of its own. */
    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal) throws FileNotFoundException {
        check(id);
        if (!mode.equals("r")) throw new FileNotFoundException("read-only");
        MpcClient.Entry file = find(id);
        if (file.dir) throw new FileNotFoundException("a folder");
        HandlerThread thread = new HandlerThread("mpc-read");
        thread.start();
        try {
            return getContext().getSystemService(StorageManager.class).openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
                private MpcClient mpc;
                private MpcClient.Reader reader;

                @Override public long onGetSize() { return file.size; }
                @Override public int onRead(long offset, int size, byte[] data) throws ErrnoException {
                    try {
                        if (reader == null) {
                            if (mpc == null) mpc = Mpc.get(getContext()).connect();
                            MpcClient.Reader r = mpc.new Reader(id);
                            if (r.size != file.size) { KNOWN.remove(id); throw new IOException("changed meanwhile"); }
                            reader = r;
                        }
                        return reader.read(offset, data, 0, size);
                    } catch (Exception e) {
                        Log.w(TAG, "read", e);
                        throw new ErrnoException("read", OsConstants.EIO);
                    }
                }
                @Override public void onRelease() {
                    if (mpc != null) mpc.close();
                    thread.quitSafely();
                }
            }, new Handler(thread.getLooper()));
        } catch (IOException e) {
            thread.quit();
            Log.w(TAG, "open", e);
            throw new FileNotFoundException(Problem.picking(e));
        }
    }

    private static void check(String id) throws FileNotFoundException {
        if (!MpcClient.isCardPath(id)) throw new FileNotFoundException("not on the card");
    }
}
