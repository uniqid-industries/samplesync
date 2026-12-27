package com.uniqidindustries.samplesync;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The only class that writes to the MPC. It adds samples below one folder in Samples/User and nothing else:
 * it never overwrites a file, and the only files it deletes are its own unfinished copies. Moving is renaming, within that folder.
 * The one other file it writes is a hidden list of where the samples came from, which it only adds lines to.
 */
public final class MpcWriter {
    /** Where samples go, below Samples/User, unless the user picks another folder. */
    public static final String FOLDER = "SampleSync";
    private static final String PART = "\\.samplesync-[0-9a-f]{16}\\.part";
    /** Hidden, so the MPC doesn't show it. One file for all samples: every file takes a whole block on the card, however small. */
    static final String ORIGINS = ".samplesync-origins";
    private static final long MAX_ORIGINS = 16L * 1024 * 1024; // more than that isn't ours
    private static final long SPARE_BYTES = 50L * 1024 * 1024;

    public interface Source { InputStream open() throws IOException; }

    public static final class CardFull extends IOException {
        CardFull() { super("The SD card is full."); }
    }

    public static final class CardGone extends IOException {
        CardGone() { super("The SD card is gone."); }
    }

    /** The sample to move isn't there any more, or is a different file now. */
    public static final class SampleGone extends IOException {
        SampleGone() { super("The sample is gone."); }
    }

    /** One sample that goes to another category folder. */
    public static final class Move {
        final String from, name;
        final Category was, to;
        final long size;
        /** Where it went, once move() is done. */
        String target;

        /** @param name what it should be called there, if that is free */
        public Move(String from, Category was, Category to, String name, long size) {
            this.from = from;
            this.was = was;
            this.to = to;
            this.name = name;
            this.size = size;
        }

        /** The way back, with the name it had. */
        public Move back() { return new Move(target, to, was, from.substring(from.lastIndexOf('/') + 1), size); }
    }

    private final MpcClient mpc;
    private final String user, root;

    /**
     * @param card one of MpcClient.cards()
     * @param folder below Samples/User; see isFolder()
     */
    public MpcWriter(MpcClient mpc, String card, String folder) throws Exception {
        if (!isFolder(folder)) throw new IllegalArgumentException("folder");
        if (!mpc.cards().contains(card)) throw new CardGone();
        this.mpc = mpc;
        root = userSamples(card) + "/" + folder;
        user = userSamples(card);
    }

    /** A folder name, or a few with slashes between them. Can't point outside Samples/User. */
    public static boolean isFolder(String folder) {
        if (folder.length() > 100) return false;
        for (String s : folder.split("/", -1)) if (s.isEmpty() || s.startsWith(".") || !s.equals(s.trim()) || !s.equals(safeName(s))) return false;
        return true;
    }

    static String userSamples(String card) { return "/media/" + card + "/MPC-Sample/Samples/User"; }

    /**
     * Copies one sample to its category folder. Does nothing if the same file is there already.
     * @return the path on the card
     */
    public String send(Source source, long size, String sha256, String name, Category category) throws Exception {
        if (!sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("hash");
        String dir = root + "/" + category.folder();
        String target = null;
        name = safeName(name);
        for (int i = 1; target == null; i++) {
            String path = dir + "/" + numbered(name, i);
            MpcClient.Entry there = mpc.stat(path);
            if (there == null) target = path;
            else if (!there.dir && there.size == size && mpc.sha256(path).equals(sha256)) return path;
        }
        if (freeBytes() < size + SPARE_BYTES) throw new CardFull();
        mkdirs(dir);
        String part = dir + "/.samplesync-" + sha256.substring(0, 16) + ".part";
        remove(part); // left behind by an interrupted copy of the same sample
        try (InputStream in = source.open()) {
            mpc.sftp.put(in, MpcClient.quote(allowed(part)));
        }
        MpcClient.Entry copied = mpc.stat(part);
        if (copied == null || copied.size != size) {
            remove(part);
            throw new IOException("The copy is incomplete.");
        }
        // The server replaces an existing target without asking, so look again right before renaming.
        if (mpc.stat(target) != null) {
            remove(part);
            throw new IOException("Another file with this name just appeared.");
        }
        mpc.sftp.rename(MpcClient.quote(allowed(part)), MpcClient.quote(allowed(target)));
        return target;
    }

    /** Can be called again with the same Move after the connection dropped halfway. */
    public void move(Move m) throws Exception {
        allowed(m.from);
        MpcClient.Entry there = mpc.stat(m.from);
        if (there == null && m.target != null) {
            MpcClient.Entry moved = mpc.stat(m.target);
            if (moved != null && moved.size == m.size) return; // only the answer got lost
        }
        if (there == null || there.dir || there.size != m.size) throw new SampleGone();
        String dir = root + "/" + m.to.folder();
        if (m.from.startsWith(dir + "/")) { m.target = m.from; return; }
        mkdirs(dir);
        // The server replaces an existing file without asking, so the target has to be a free name.
        String target = dir + "/" + safeName(m.name);
        for (int i = 2; mpc.stat(target) != null; i++) target = dir + "/" + numbered(plain(safeName(m.name)), i);
        m.target = target;
        mpc.sftp.rename(MpcClient.quote(allowed(m.from)), MpcClient.quote(allowed(target)));
    }

    /** The samples in the category folders, by path. */
    Map<MpcClient.Entry, Category> samples() throws SftpException {
        Map<MpcClient.Entry, Category> out = new LinkedHashMap<>();
        for (MpcClient.Entry e : files())
            if (!e.name.startsWith(".") && Inbox.isAudio(e.name) && isAllowed(root, e.path)) out.put(e, categoryOf(e.path));
        return out;
    }

    private Category categoryOf(String path) { return Category.parse(path.substring(root.length() + 1, path.lastIndexOf('/'))); }

    /** Deletes unfinished copies from an earlier, interrupted sync. */
    public void cleanUp() throws SftpException {
        for (MpcClient.Entry e : files()) if (e.name.matches(PART)) remove(e.path);
    }

    /** Which of these samples are in one of the category folders already, and in which. Keys are hashes, values {name, size}. */
    public Map<String, Category> present(Map<String, Object[]> samples) throws Exception {
        Map<String, Category> out = new HashMap<>();
        present(samples, out);
        return out;
    }

    /** Adds what it finds to out right away, and doesn't read those again when called once more. */
    void present(Map<String, Object[]> samples, Map<String, Category> out) throws Exception {
        Map<String, List<String>> bySize = new HashMap<>();
        for (Map.Entry<String, Object[]> s : samples.entrySet())
            bySize.computeIfAbsent(plain(safeName((String) s.getValue()[0])) + "|" + s.getValue()[1], k -> new ArrayList<>()).add(s.getKey());
        for (MpcClient.Entry e : files()) {
            List<String> maybe = bySize.get(plain(e.name) + "|" + e.size);
            if (maybe == null || out.keySet().containsAll(maybe)) continue;
            String hash = mpc.sha256(e.path);
            if (maybe.contains(hash)) out.putIfAbsent(hash, categoryOf(e.path));
        }
    }

    /** Which of these samples are not in the category folders. Same keys and values as in present(); goes by name and size, and by content if the name is gone. */
    Map<String, Object[]> missing(Map<String, Object[]> samples) throws Exception {
        List<MpcClient.Entry> files = files();
        Set<String> there = new HashSet<>();
        for (MpcClient.Entry e : files) there.add(key(e.name, e.size));
        Map<String, Object[]> out = new HashMap<>();
        Set<Long> sizes = new HashSet<>();
        for (Map.Entry<String, Object[]> s : samples.entrySet())
            if (!there.contains(key((String) s.getValue()[0], (Long) s.getValue()[1]))) {
                out.put(s.getKey(), s.getValue());
                sizes.add((Long) s.getValue()[1]);
            }
        for (MpcClient.Entry e : files) if (!out.isEmpty() && sizes.contains(e.size)) out.remove(mpc.sha256(e.path)); // renamed
        return out;
    }

    /** The same for a sample on the phone and its copy on the card. */
    static String key(String name, long size) { return plain(safeName(name)) + "|" + size; }

    /** Where samples on this card came from, as far as it was written down. */
    List<Origin> origins() throws Exception {
        byte[] file = originsFile();
        return file == null ? new ArrayList<>() : Origin.parse(file);
    }

    /** @return the list, empty when there is none yet, or null when there is something else in its place */
    private byte[] originsFile() throws Exception {
        String path = root + "/" + ORIGINS;
        MpcClient.Entry e = mpc.stat(path);
        if (e == null) return new byte[0];
        if (e.dir || e.size > MAX_ORIGINS) return null;
        try (InputStream in = mpc.sftp.get(MpcClient.quote(path))) {
            byte[] file = in.readAllBytes();
            if (file.length != e.size) throw new IOException("The list is incomplete.");
            return file;
        }
    }

    /**
     * Writes down the origin of the samples in the category folders that aren't in the list yet. Can be called again after the connection dropped halfway.
     * @return how many were added
     */
    int remember(Collection<Origin> known) throws Exception {
        Set<String> there = new HashSet<>(), listed = new HashSet<>();
        for (MpcClient.Entry e : files()) there.add(key(e.name, e.size));
        byte[] file = originsFile();
        if (file == null) return 0;
        for (Origin o : Origin.parse(file)) listed.add(o.hash);
        List<Origin> add = new ArrayList<>();
        for (Origin o : known) if (there.contains(key(o.name, o.size)) && listed.add(o.hash)) add.add(o);
        if (add.isEmpty()) return 0;
        byte[] more = Origin.more(file, add);
        if (file.length + more.length > MAX_ORIGINS) return 0;
        if (freeBytes() < more.length + SPARE_BYTES) throw new CardFull();
        String path = root + "/" + ORIGINS;
        // Goes behind what is there; right before that, it has to be the file that was just read.
        MpcClient.Entry now = mpc.stat(path);
        if ((now == null ? 0 : now.size) != file.length) throw new IOException("The list just changed.");
        mpc.sftp.put(new ByteArrayInputStream(more), MpcClient.quote(path), ChannelSftp.APPEND);
        now = mpc.stat(path);
        if (now == null || now.size != file.length + more.length) throw new IOException("The list is incomplete.");
        return add.size();
    }

    private List<MpcClient.Entry> files() throws SftpException {
        List<MpcClient.Entry> out = new ArrayList<>();
        for (boolean loop : new boolean[] {false, true}) {
            String kind = root + "/" + (loop ? Category.LOOPS : Category.ONE_SHOTS);
            for (MpcClient.Entry d : mpc.children(kind))
                if (d.dir && Category.names(loop).contains(d.name))
                    for (MpcClient.Entry e : mpc.children(d.path)) if (!e.dir) out.add(e);
        }
        return out;
    }

    private long freeBytes() throws SftpException {
        return mpc.sftp.statVFS(MpcClient.quote(user)).getAvailForNonRoot() * 1024;
    }

    /** Makes the folders between Samples/User, which must exist, and a category. */
    private void mkdirs(String dir) throws SftpException {
        for (int i = user.length(); i >= 0; ) {
            i = dir.indexOf('/', i + 1);
            String d = i < 0 ? dir : dir.substring(0, i);
            if (mpc.stat(d) == null) mpc.sftp.mkdir(d);
        }
    }

    private void remove(String part) throws SftpException {
        if (!part.substring(part.lastIndexOf('/') + 1).matches(PART)) throw new IllegalArgumentException(part);
        if (mpc.stat(part) != null) mpc.sftp.rm(MpcClient.quote(allowed(part)));
    }

    /** Every path that is written, renamed or deleted passes here, except the list in remember(): a file directly in one of our category folders. */
    private String allowed(String path) {
        if (!isAllowed(root, path)) throw new IllegalArgumentException("not allowed: " + path);
        return path;
    }

    static boolean isAllowed(String root, String path) {
        if (!root.matches("/media/[^/]+/MPC-Sample/Samples/User/.+") || root.contains("/../") || !isFolder(root.substring(root.indexOf("/User/") + 6)) || !path.startsWith(root + "/")) return false;
        String rest = path.substring(root.length() + 1);
        int slash = rest.lastIndexOf('/');
        if (slash < 0 || Category.parse(rest.substring(0, slash)) == null) return false;
        String name = rest.substring(slash + 1);
        return name.matches(PART) || !name.startsWith(".") && name.equals(safeName(name));
    }

    /** The original name, without characters an SD card (exFAT) can't store. */
    static String safeName(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceFirst("^\\.+", "_").replaceFirst("[. ]+$", "_");
        return s.isEmpty() ? "_" : s;
    }

    static String numbered(String name, int i) {
        int dot = name.lastIndexOf('.');
        if (i == 1) return name;
        return dot < 1 ? name + " (" + i + ")" : name.substring(0, dot) + " (" + i + ")" + name.substring(dot);
    }

    /** Without the " (2)" that numbered() may have added. */
    private static String plain(String name) { return name.replaceFirst(" \\(\\d+\\)(?=\\.[^.]*$|$)", ""); }
}
