package com.uniqidindustries.samplesync;

import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The samples the Splice app saved on this phone. Only reads them; removing goes through a question by Android. */
final class Library {
    static final class Sample {
        final Uri uri;
        final List<Uri> copies = new ArrayList<>(); // every file with this content, uri included
        final String name, pack, hash;
        final long size;
        final Category guess;
        Sample(Uri uri, String name, String pack, String hash, long size) {
            this.uri = uri; this.name = name; this.pack = pack; this.hash = hash; this.size = size;
            guess = Category.guess(name);
            copies.add(uri);
        }
    }

    private static final String FOLDER = "Download/Splice/Samples/";
    private final Context context;
    private final SharedPreferences hashes;

    Library(Context c) {
        context = c.getApplicationContext();
        hashes = context.getSharedPreferences("hashes", Context.MODE_PRIVATE);
    }

    static Ledger ledger(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences("samples", Context.MODE_PRIVATE);
        return new Ledger(new Ledger.Store() {
            @Override public String get(String key) { return p.getString(key, null); }
            @Override public void put(String key, String value) { p.edit().putString(key, value).apply(); } // null removes
        });
    }

    /** All samples, each content once. Reads new files completely, so not for the UI thread. */
    List<Sample> samples() {
        List<Sample> out = new ArrayList<>();
        Map<String, Sample> seen = new HashMap<>();
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED};
        try (Cursor c = context.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[] {FOLDER + "%"}, MediaStore.MediaColumns.DISPLAY_NAME)) {
            while (c != null && c.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                String name = c.getString(1), pack = c.getString(2).substring(FOLDER.length()).replace("/", "").replace('_', ' ');
                long size = c.getLong(3);
                try {
                    String hash = hash(uri, c.getLong(0) + "|" + size + "|" + c.getLong(4));
                    Sample known = seen.get(hash);
                    if (known != null) { known.copies.add(uri); continue; }
                    Sample s = new Sample(uri, name, pack, hash, size);
                    seen.put(hash, s);
                    out.add(s);
                } catch (IOException e) {
                    Log.w("Library", name, e); // deleted meanwhile, or still being written: next time
                }
            }
        }
        return out;
    }

    private String hash(Uri uri, String key) throws IOException {
        String h = hashes.getString(key, null);
        if (h != null) return h;
        try (InputStream in = open(uri)) { h = Hash.sha256(in); }
        hashes.edit().putString(key, h).apply();
        return h;
    }

    /** Android's question to move these to the trash, where they stay for 30 days. Nothing happens unless the user agrees. */
    PendingIntent trash(List<Uri> uris) { return MediaStore.createTrashRequest(context.getContentResolver(), uris, true); }

    InputStream open(Uri uri) throws IOException {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("Can't read " + uri);
        return in;
    }
}
