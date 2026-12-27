package com.uniqidindustries.samplesync;

import com.jcraft.jsch.SftpException;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The only class that writes to the MPC. It adds samples below Samples/User/Splice and nothing else:
 * it never overwrites a file, and the only files it deletes are its own unfinished copies.
 */
public final class MpcWriter {
    private static final String PART = "\\.samplesync-[0-9a-f]{16}\\.part";
    private static final long SPARE_BYTES = 50L * 1024 * 1024;

    public interface Source { InputStream open() throws IOException; }

    public static final class CardFull extends IOException {
        CardFull() { super("The SD card is full."); }
    }

    public static final class CardGone extends IOException {
        CardGone() { super("The SD card is gone."); }
    }

    private final MpcClient mpc;
    private final String root;

    /** @param card one of MpcClient.cards() */
    public MpcWriter(MpcClient mpc, String card) throws Exception {
        if (!mpc.cards().contains(card)) throw new CardGone();
        this.mpc = mpc;
        root = userSamples(card) + "/Splice";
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
            if (maybe.contains(hash)) out.putIfAbsent(hash, Category.parse(e.path.substring(root.length() + 1, e.path.lastIndexOf('/'))));
        }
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
        return mpc.sftp.statVFS(MpcClient.quote(root.substring(0, root.lastIndexOf('/')))).getAvailForNonRoot() * 1024;
    }

    /** Makes Splice, One Shots or Loops, and the category; the folder above them must exist. */
    private void mkdirs(String dir) throws SftpException {
        for (String d : new String[] {root, dir.substring(0, dir.lastIndexOf('/')), dir})
            if (mpc.stat(d) == null) mpc.sftp.mkdir(d);
    }

    private void remove(String part) throws SftpException {
        if (!part.substring(part.lastIndexOf('/') + 1).matches(PART)) throw new IllegalArgumentException(part);
        if (mpc.stat(part) != null) mpc.sftp.rm(MpcClient.quote(allowed(part)));
    }

    /** Every path that is written, renamed or deleted passes here: a file directly in one of our category folders. */
    private String allowed(String path) {
        if (!isAllowed(root, path)) throw new IllegalArgumentException("not allowed: " + path);
        return path;
    }

    static boolean isAllowed(String root, String path) {
        if (!root.matches("/media/[^/]+/MPC-Sample/Samples/User/Splice") || root.contains("/../") || !path.startsWith(root + "/")) return false;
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

    private static String numbered(String name, int i) {
        int dot = name.lastIndexOf('.');
        if (i == 1) return name;
        return dot < 1 ? name + " (" + i + ")" : name.substring(0, dot) + " (" + i + ")" + name.substring(dot);
    }

    /** Without the " (2)" that numbered() may have added. */
    private static String plain(String name) { return name.replaceFirst(" \\(\\d+\\)(?=\\.[^.]*$|$)", ""); }
}
