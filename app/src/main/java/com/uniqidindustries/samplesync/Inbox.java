package com.uniqidindustries.samplesync;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Samples that were shared to the app, copied to its own storage: one folder per pack, with the folders of the zip below it.
 * A pack is unpacked elsewhere first, so a failure never leaves half of one behind.
 */
public final class Inbox {
    /** For loose files. */
    static final String LOOSE = "Shared";
    static final long SPARE_BYTES = 100L * 1024 * 1024;

    static final class NoRoom extends IOException { }
    static class NoAudio extends IOException { }
    /** Audio, but of a kind the MPC doesn't know. */
    static final class Unplayable extends NoAudio { }

    private final File root, work;

    /** @param work a folder for unfinished files, on the same storage; its contents are deleted */
    public Inbox(File root, File work) {
        this.root = root;
        this.work = work;
    }

    /** What the MPC Sample can play. */
    static boolean isAudio(String name) { return name.matches("(?i).+\\.(wav|aif|aiff|flac|mp3|ogg)"); }

    /** The extension that goes with the content, or null when it isn't clear. The MPC seems to go by the extension, and other apps don't always tell the truth about it. */
    private static String kind(byte[] b) {
        String s = new String(b, StandardCharsets.ISO_8859_1);
        if (s.startsWith("RIFF") && s.startsWith("WAVE", 8)) return "wav";
        if (s.startsWith("FORM") && s.startsWith("AIF", 8)) return "aif";
        if (s.startsWith("fLaC")) return "flac";
        if (s.startsWith("OggS")) return "ogg";
        if (s.startsWith("ftyp", 4)) return "m4a";
        if (s.startsWith("ID3")) return "mp3";
        if (b.length < 2 || (b[0] & 0xff) != 0xff || (b[1] & 0xe0) != 0xe0) return null;
        return (b[1] & 0x06) != 0 ? "mp3" : (b[1] & 0xf0) == 0xf0 ? "aac" : null;
    }

    /**
     * @param name gets the right extension when it has none that the MPC knows
     * @return 1, or 0 when the same file was there already
     */
    synchronized int add(InputStream from, String name) throws IOException {
        BufferedInputStream in = new BufferedInputStream(from);
        in.mark(12);
        String kind = kind(in.readNBytes(12));
        in.reset();
        if ("m4a".equals(kind) || "aac".equals(kind)) throw new Unplayable();
        if (!isAudio(name)) {
            if (kind == null) throw new NoAudio();
            name += "." + kind;
        }
        File part = new File(fresh(), "file");
        try {
            copy(in, part, Long.MAX_VALUE);
            return place(part, new File(root, LOOSE), clean(name)) ? 1 : 0;
        } finally {
            delete(work);
        }
    }

    /** Unpacks the audio files of a zip. @return how many were not there yet */
    synchronized int addZip(InputStream in, String pack) throws IOException {
        File zip = new File(fresh(), "zip"), files = new File(work, "files");
        try {
            copy(in, zip, Long.MAX_VALUE);
            // Names without the UTF-8 mark are read byte by byte, and decoded in name().
            try (ZipFile z = new ZipFile(zip, StandardCharsets.ISO_8859_1)) {
                List<ZipEntry> audio = new ArrayList<>();
                List<List<String>> paths = new ArrayList<>();
                long total = 0;
                for (ZipEntry e : Collections.list(z.entries())) {
                    List<String> path = path(name(e.getName()));
                    if (e.isDirectory() || path == null || !isAudio(path.get(path.size() - 1))) continue;
                    if (e.getSize() < 0) throw new ZipException("no size");
                    audio.add(e);
                    paths.add(path);
                    total += e.getSize();
                }
                if (audio.isEmpty()) throw new NoAudio();
                if (total < 0 || total > root.getUsableSpace() - SPARE_BYTES) throw new NoRoom();
                if (!files.mkdir()) throw new IOException("mkdir");
                for (int i = 0; i < audio.size(); i++) {
                    ZipEntry e = audio.get(i);
                    try (InputStream part = z.getInputStream(e)) {
                        // A wrong password or a damaged file shows up here.
                        if (copy(part, new File(files, "" + i), e.getSize()) != e.getCrc()) throw new ZipException("checksum");
                    }
                }
                int added = 0;
                File top = new File(root, clean(pack));
                for (int i = 0; i < audio.size(); i++) {
                    List<String> path = paths.get(i);
                    File dir = top;
                    for (String d : path.subList(0, path.size() - 1)) dir = new File(dir, clean(d));
                    if (place(new File(files, "" + i), dir, clean(path.get(path.size() - 1)))) added++;
                }
                return added;
            }
        } finally {
            delete(work);
        }
    }

    /** All files, in a fixed order. */
    List<File> files() {
        List<File> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    /** The folders between the storage and a file, the pack first. */
    List<String> folders(File f) {
        List<String> out = new ArrayList<>();
        for (File d = f.getParentFile(); d != null && !d.equals(root); d = d.getParentFile()) out.add(0, d.getName());
        return out;
    }

    /** Deletes one of files(), and the folders that are empty after that. */
    void remove(File f) {
        if (!f.exists()) return;
        if (!files().contains(f)) throw new IllegalArgumentException("not ours");
        if (!f.delete()) return;
        for (File d = f.getParentFile(); !d.equals(root) && d.delete(); d = d.getParentFile()) { }
    }

    private static void collect(File dir, List<File> out) {
        File[] all = dir.listFiles();
        if (all == null) return;
        java.util.Arrays.sort(all);
        for (File f : all) if (f.isDirectory()) collect(f, out); else out.add(f);
    }

    private File fresh() throws IOException {
        delete(work);
        if (!work.mkdirs() || !root.isDirectory() && !root.mkdirs()) throw new IOException("mkdir");
        return work;
    }

    private static void delete(File f) {
        File[] all = f.listFiles();
        if (all != null) for (File x : all) delete(x);
        f.delete();
    }

    /** @return the checksum */
    private long copy(InputStream in, File to, long limit) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buf = new byte[65536];
        long size = 0, room = root.getUsableSpace() - SPARE_BYTES;
        try (OutputStream out = new FileOutputStream(to)) {
            for (int n; (n = in.read(buf)) >= 0; ) {
                size += n;
                if (size > limit) throw new ZipException("larger than it says");
                if (size > room) throw new NoRoom();
                crc.update(buf, 0, n);
                out.write(buf, 0, n);
            }
        }
        return crc.getValue();
    }

    /** Gives a finished file its place, with a number if there is another one with that name. */
    private static boolean place(File part, File dir, String name) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir");
        for (int i = 1; ; i++) {
            File to = new File(dir, MpcWriter.numbered(name, i));
            if (!to.exists()) {
                Files.move(part.toPath(), to.toPath());
                return true;
            }
            if (to.isFile() && to.length() == part.length() && sha(to).equals(sha(part))) return false;
        }
    }

    private static String sha(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return Hash.sha256(in); }
    }

    /** One file or folder name; can't be a path or "..", and leaves room for a number. */
    static String clean(String name) {
        String s = MpcWriter.safeName(name);
        if (s.length() <= 80) return s;
        int dot = s.lastIndexOf('.');
        String end = dot > 0 && s.length() - dot <= 6 ? s.substring(dot) : "";
        return MpcWriter.safeName(s.substring(0, 80 - end.length()) + end);
    }

    /** The parts of a path in a zip, or null for hidden files and what macOS adds. */
    private static List<String> path(String name) {
        List<String> out = new ArrayList<>();
        for (String s : name.replace('\\', '/').split("/+")) {
            if (s.isEmpty()) continue;
            if (s.startsWith(".") || s.equals("__MACOSX")) return null;
            out.add(s);
        }
        return out.isEmpty() ? null : out;
    }

    /** Many zips hold UTF-8 names without saying so. */
    private static String name(String s) {
        if (!StandardCharsets.ISO_8859_1.newEncoder().canEncode(s)) return s;
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(s.getBytes(StandardCharsets.ISO_8859_1))).toString();
        } catch (CharacterCodingException e) {
            return s;
        }
    }
}
