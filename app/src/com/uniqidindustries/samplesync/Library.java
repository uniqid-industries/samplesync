package com.uniqidindustries.samplesync;

import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The samples on this phone: those in the source folders, and those that were shared to the app.
 * Files in the folders are only read; removing them goes through a question by Android. Shared ones are the app's own copies.
 */
final class Library {
    static final class Sample {
        final Uri uri;
        final List<Uri> copies = new ArrayList<>(); // every file with this content, uri included
        final String name, pack, hash, path; // path: on the MPC, null for one on the phone
        final String source; // null for one on the MPC
        final Origin origin; // of one on the MPC, null when unknown
        final MpcClient.Entry file; // any other file on the MPC, null for samples
        final long time; // of any other file on the MPC, in milliseconds; 0 for samples
        final long size;
        final Category guess;
        /** @param folders the folders it is in, the pack first */
        Sample(Uri uri, String name, String source, String pack, List<String> folders, String hash, long size) {
            this.uri = uri; this.name = name; this.pack = pack; this.hash = hash; this.size = size;
            guess = Category.guess(name, folders);
            path = null;
            file = null;
            origin = null;
            time = 0;
            this.source = source;
            copies.add(uri);
        }

        /** One on the MPC. It has no file here, its path stands in for the hash, and its folder for the pack. */
        Sample(String path, String name, String before, long size, Category where, Origin origin) {
            this.path = path; this.name = name; this.size = size;
            this.origin = origin;
            file = null;
            time = 0;
            uri = null;
            source = null;
            hash = path;
            guess = where;
            pack = before + where.folder().replace("/", " / ");
        }

        /** Any other file on the MPC, such as an export. @param below the folders to show it under, or empty */
        Sample(MpcClient.Entry e, String below) {
            file = e;
            path = hash = e.path; name = e.name; size = e.size; pack = below;
            time = Math.max(1, e.time * 1000);
            uri = null;
            source = null;
            origin = null;
            guess = new Category(false, null);
        }
    }

    /** @return the samples in the category folders on the MPC */
    List<Sample> onCard(MpcClient c, List<String> cards, String folder) throws Exception {
        Map<String, Origin> known = origins();
        List<Sample> out = new ArrayList<>();
        for (String card : cards) {
            Map<MpcClient.Entry, Category> samples = new MpcWriter(c, card, folder).samples();
            Map<MpcClient.Entry, Origin> from = Origins.match(samples.keySet(), known, e -> {
                String key = "mpc|" + e.path + "|" + e.size + "|" + e.time, hash = hashes.getString(key, null);
                if (hash == null) hashes.edit().putString(key, hash = c.sha256(e.path)).apply();
                return hash;
            });
            for (Map.Entry<MpcClient.Entry, Category> e : samples.entrySet())
                out.add(new Sample(e.getKey().path, e.getKey().name, cards.size() > 1 ? card + ": " : "", e.getKey().size, e.getValue(), from.get(e.getKey())));
        }
        return out;
    }

    // ---- where samples came from: the phone's copy of the lists on the cards ----

    /** By the hash of the sample. */
    synchronized Map<String, Origin> origins() {
        if (origins == null) {
            origins = new LinkedHashMap<>();
            try {
                File f = new File(context.getFilesDir(), "origins");
                if (f.exists()) for (Origin o : Origin.parse(Files.readAllBytes(f.toPath()))) origins.putIfAbsent(o.hash, o);
            } catch (IOException e) {
                Log.w("Library", "origins", e);
            }
        }
        return new LinkedHashMap<>(origins);
    }

    /** Keeps what isn't known yet; the first origin of a sample stays. */
    synchronized void learn(Collection<Origin> some) {
        origins();
        boolean more = false;
        for (Origin o : some) more |= origins.putIfAbsent(o.hash, o) == null;
        if (!more) return;
        File file = new File(context.getFilesDir(), "origins"), part = new File(context.getFilesDir(), "origins.part");
        try {
            Files.write(part.toPath(), Origin.more(new byte[0], origins.values()));
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Log.w("Library", "origins", e);
        }
    }

    /** @param date see Origin */
    static Origin origin(Sample s, String date) { return new Origin(s.hash, s.size, date, s.source, s.pack, s.name); }

    // ---- copies of files from the MPC on this phone ----

    private static final String SAVED = "MPC Exports";

    private static String savedIn(Sample s) {
        StringBuilder dir = new StringBuilder((Inbox.isAudio(s.name) ? "Music/" : "Download/") + SAVED + "/");
        for (String d : s.pack.split("/")) if (!d.isEmpty()) dir.append(MpcWriter.safeName(d)).append('/');
        return dir.toString();
    }

    /** For finding a file among saved(). */
    static String savedKey(Sample s) { return savedIn(s) + "|" + MpcWriter.key(s.name, s.size); }

    /** Everything that was saved before and is still there. */
    Set<String> saved() {
        Set<String> out = new HashSet<>();
        String[] columns = {MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE};
        for (Uri from : new Uri[] {MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI})
            try (Cursor c = context.getContentResolver().query(from, columns, MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[] {"%/" + SAVED + "/%"}, null)) {
                while (c != null && c.moveToNext()) if (c.getString(1) != null) out.add(c.getString(0) + "|" + MpcWriter.key(c.getString(1), c.getLong(2)));
            }
        return out;
    }

    /** Copies a file from the MPC to this phone, for other apps to use too. A copy that fails or is stopped leaves nothing. @return false when stopped */
    boolean save(MpcClient mpc, Sample s, BooleanSupplier stop) throws Exception {
        if (saved().contains(savedKey(s))) return true;
        if (Environment.getExternalStorageDirectory().getUsableSpace() < s.size + Inbox.SPARE_BYTES) throw new Inbox.NoRoom();
        ContentResolver r = context.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, s.name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, MpcProvider.mime(s.name));
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, savedIn(s));
        v.put(MediaStore.MediaColumns.IS_PENDING, 1); // no other app sees it until it is complete
        Uri to = r.insert(Inbox.isAudio(s.name) ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (to == null) throw new IOException("no place to save");
        boolean ok = false;
        try {
            long n = 0;
            try (InputStream in = mpc.read(s.path); OutputStream out = r.openOutputStream(to)) {
                if (out == null) throw new IOException("can't write");
                byte[] buf = new byte[65536];
                for (int k; (k = in.read(buf)) >= 0; n += k) {
                    if (stop.getAsBoolean()) return false;
                    out.write(buf, 0, k);
                }
            }
            if (n != s.size) throw new IOException("The copy is incomplete.");
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            ok = r.update(to, v, null, null) == 1;
            if (!ok) throw new IOException("not finished");
            return true;
        } finally {
            if (!ok) r.delete(to, null, null);
        }
    }

    /** What was on the MPC last time, for when it isn't connected. */
    static final class Seen {
        long when;
        List<Sample> samples = new ArrayList<>();
        Set<String> missing = new HashSet<>(); // hashes of synced samples that weren't there any more
    }

    private static final String SEEN = "2:"; // the layout of the file

    void save(Seen s) {
        File file = new File(context.getFilesDir(), "seen"), part = new File(context.getFilesDir(), "seen.part");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(part)))) {
            out.writeUTF(SEEN + folder());
            out.writeLong(s.when);
            out.writeInt(s.samples.size());
            for (Sample x : s.samples) { out.writeUTF(x.path); out.writeLong(x.size); out.writeUTF(x.origin == null ? "" : x.origin.hash); }
            out.writeInt(s.missing.size());
            for (String h : s.missing) out.writeUTF(h);
        } catch (IOException e) {
            Log.w("Library", "seen", e);
            return;
        }
        if (!part.renameTo(file)) Log.w("Library", "seen: not saved");
    }

    Seen seen() {
        Seen s = new Seen();
        File file = new File(context.getFilesDir(), "seen");
        if (!file.exists()) return s;
        Map<String, Origin> known = origins();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (!in.readUTF().equals(SEEN + folder())) return s;
            s.when = in.readLong();
            for (int n = in.readInt(); n > 0; n--) {
                String path = in.readUTF();
                String[] p = path.split("/");
                Category c = Category.parse(p[p.length - 3] + "/" + p[p.length - 2]);
                long size = in.readLong();
                Origin from = known.get(in.readUTF());
                if (c != null) s.samples.add(new Sample(path, p[p.length - 1], "", size, c, from));
            }
            for (int n = in.readInt(); n > 0; n--) s.missing.add(in.readUTF());
            return s;
        } catch (IOException | RuntimeException e) {
            Log.w("Library", "seen", e);
            return new Seen();
        }
    }

    /** What became of the files that were shared. */
    static final class Added {
        int fresh, known;
        String pack;
        Exception problem;
    }

    private final Context context;
    private final SharedPreferences hashes, settings;
    private final Inbox inbox;
    private Map<String, Origin> origins; // null until they are read

    Library(Context c) {
        context = c.getApplicationContext();
        hashes = context.getSharedPreferences("hashes", Context.MODE_PRIVATE);
        settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        inbox = new Inbox(new File(context.getFilesDir(), "shared"), new File(context.getFilesDir(), "unpacking"));
    }

    static Ledger ledger(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences("samples", Context.MODE_PRIVATE);
        return new Ledger(new Ledger.Store() {
            @Override public String get(String key) { return p.getString(key, null); }
            @Override public void put(String key, String value) { p.edit().putString(key, value).apply(); } // null removes
        });
    }

    List<Source> sources() { return Source.parse(settings.getString("sources", null)); }
    void setSources(List<Source> s) { settings.edit().putString("sources", Source.format(s)).apply(); }

    /** The folder on the card, below Samples/User. */
    String folder() { return settings.getString("folder", MpcWriter.FOLDER); }
    void setFolder(String f) {
        if (!MpcWriter.isFolder(f)) throw new IllegalArgumentException("folder");
        settings.edit().putString("folder", f).apply();
    }

    /** All samples, each content once. Reads new files completely, so not for the UI thread. */
    List<Sample> samples() {
        List<Sample> out = new ArrayList<>();
        Map<String, Sample> seen = new HashMap<>();
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.VOLUME_NAME};
        for (Source source : sources())
        try (Cursor c = context.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[] {source.path + "%"}, MediaStore.MediaColumns.DISPLAY_NAME)) {
            while (c != null && c.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                String name = c.getString(1);
                List<String> folders = source.below(c.getString(5), c.getString(2)); // LIKE also finds a bit more
                if (folders == null || name == null || !Inbox.isAudio(name)) continue;
                if (c.getString(2).contains("/" + SAVED + "/") && !source.path.contains("/" + SAVED + "/")) continue; // came from the MPC
                String pack = (folders.isEmpty() ? source.name() : folders.get(0)).replace('_', ' ');
                long size = c.getLong(3);
                try {
                    String hash = hash(uri, c.getLong(0) + "|" + size + "|" + c.getLong(4));
                    Sample known = seen.get(hash);
                    if (known != null) { if (!known.copies.contains(uri)) known.copies.add(uri); continue; }
                    Sample s = new Sample(uri, name, source.label(), pack, folders, hash, size);
                    seen.put(hash, s);
                    out.add(s);
                } catch (IOException e) {
                    Log.w("Library", name, e); // deleted meanwhile, or still being written: next time
                }
            }
        }
        for (File f : inbox.files()) {
            Uri uri = Uri.fromFile(f);
            List<String> folders = inbox.folders(f);
            try {
                String hash = hash(uri, f.getPath() + "|" + f.length() + "|" + f.lastModified());
                Sample known = seen.get(hash);
                if (known != null) { known.copies.add(uri); continue; }
                Sample s = new Sample(uri, f.getName(), Origin.SHARED, folders.get(0), folders, hash, f.length());
                seen.put(hash, s);
                out.add(s);
            } catch (IOException e) {
                Log.w("Library", f.getName(), e);
            }
        }
        return out;
    }

    /** Copies shared files to the app's own storage, and unpacks zips. Can take a while. */
    Added add(List<Uri> uris) {
        Added a = new Added();
        for (Uri uri : uris) {
            // Only what another app hands over: a file path could point at anything this app can read.
            if (!"content".equals(uri.getScheme())) continue;
            try (BufferedInputStream in = new BufferedInputStream(open(uri))) {
                String name = displayName(uri);
                in.mark(4);
                boolean zip = in.read() == 'P' && in.read() == 'K' && in.read() == 3 && in.read() == 4;
                in.reset();
                int before = a.fresh;
                if (zip) {
                    a.pack = name.replaceFirst("(?i)\\.zip$", "").replace('_', ' ');
                    a.fresh += inbox.addZip(in, a.pack);
                } else a.fresh += inbox.add(in, name);
                if (a.fresh == before) a.known++;
            } catch (IOException | RuntimeException e) { // whatever the other app throws at us
                Log.w("Library", "add", e);
                if (a.problem == null || a.problem instanceof Inbox.NoAudio) a.problem = e;
            }
        }
        return a;
    }

    private String displayName(Uri uri) {
        String name = null;
        try (Cursor c = context.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        }
        if (name == null || name.isEmpty()) name = "Shared pack";
        if (!Inbox.isAudio(name)) {
            String type = context.getContentResolver().getType(uri), end = type == null ? null : MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
            if (type != null && type.startsWith("audio/") && end != null) name += "." + end;
        }
        return name;
    }

    /** One of the app's own copies. */
    static boolean own(Uri uri) { return "file".equals(uri.getScheme()); }

    /** Deletes the app's own copies of shared samples; anything else is ignored. */
    void delete(List<Uri> uris) { for (Uri u : uris) if (own(u)) inbox.remove(new File(u.getPath())); }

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
