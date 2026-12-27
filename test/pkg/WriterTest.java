package com.uniqidindustries.samplesync;

import java.io.*;
import java.net.Socket;
import java.nio.file.*;
import java.util.*;

/** Against an OpenSSH server set up like the MPC; it runs on the same machine, so files are checked directly. */
public class WriterTest {
    static final Path USER = Paths.get("/media/CARD/MPC-Sample/Samples/User"), OURS = USER.resolve("SampleSync");
    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) System.exit(1);
    }
    static MpcClient connect(String key) throws Exception { return new MpcClient(() -> new Socket("127.0.0.1", 2222), key); }
    static byte[] bytes(int size, int seed) { byte[] b = new byte[size]; new Random(seed).nextBytes(b); return b; }
    static String sha(byte[] b) throws Exception { return Hash.sha256(new ByteArrayInputStream(b)); }
    static String send(MpcWriter w, byte[] b, String name, String folder) throws Exception {
        return w.send(() -> new ByteArrayInputStream(b), b.length, sha(b), name, Category.parse(folder));
    }
    static List<String> tree(Path root) throws IOException {
        List<String> out = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.walk(root)) {
            s.filter(Files::isRegularFile).sorted().forEach(p -> { try { out.add(root.relativize(p) + " " + sha(Files.readAllBytes(p))); } catch (Exception e) { throw new RuntimeException(e); } });
        }
        return out;
    }

    public static void main(String[] a) throws Exception {
        String key;
        try (MpcClient c = connect(null)) { key = c.hostKey(); check("host key as the server has it", key.equals(a[0])); }
        try { connect("x y"); check("changed key refused", false); } catch (MpcClient.HostKeyChanged e) { check("changed key refused", true); }
        List<String> before = tree(USER);
        byte[] kick = bytes(3_000_001, 1), other = bytes(3_000_001, 2);

        try (MpcClient c = connect(key)) {
            check("only cards with the MPC folder " + c.cards(), c.cards().equals(Arrays.asList("CARD")));
            for (String bad : new String[] {"EMPTY", "NOPE", "../etc", ""})
                try { new MpcWriter(c, bad, "SampleSync"); check("refuses card '" + bad + "'", false); } catch (IOException e) { check("refuses card '" + bad + "'", true); }
            MpcWriter w = new MpcWriter(c, "CARD", "SampleSync");
            w.cleanUp();
            check("nothing is made before a sample is sent", !Files.exists(OURS.resolve("One Shots")));

            Path p = Paths.get(send(w, kick, "kick.wav", "One Shots/Kicks"));
            check("copied unchanged to its folder", p.equals(OURS.resolve("One Shots/Kicks/kick.wav")) && Arrays.equals(Files.readAllBytes(p), kick));
            check("only the folder that is needed", new File(OURS + "/One Shots").list().length == 1 && !Files.exists(OURS.resolve("Loops")));
            Object time = Files.getLastModifiedTime(p);
            Object inode = Files.getAttribute(p, "unix:ino");
            check("same file again changes nothing", Paths.get(send(w, kick, "kick.wav", "One Shots/Kicks")).equals(p)
                    && Files.getLastModifiedTime(p).equals(time) && Files.getAttribute(p, "unix:ino").equals(inode));
            Path p2 = Paths.get(send(w, other, "kick.wav", "One Shots/Kicks"));
            check("other content with the same name and size gets a number", p2.endsWith("kick (2).wav")
                    && Arrays.equals(Files.readAllBytes(p), kick) && Arrays.equals(Files.readAllBytes(p2), other));
            check("and is recognised next time", Paths.get(send(w, other, "kick.wav", "One Shots/Kicks")).equals(p2)
                    && new File(p.getParent().toString()).list().length == 2);
            Path odd = Paths.get(send(w, kick, "é [1]*?\\ #&'.wav", "Loops/FX"));
            check("odd names " + odd.getFileName(), odd.endsWith("é [1]___ #&'.wav") && Arrays.equals(Files.readAllBytes(odd), kick));
            Path sneaky = Paths.get(send(w, kick, "../../../../../../etc/x", "Loops/FX"));
            check("a name can't leave the folder", sneaky.getParent().equals(OURS.resolve("Loops/FX")) && Files.exists(sneaky));

            Map<String, Object[]> ask = new HashMap<>();
            ask.put(sha(kick), new Object[] {"kick.wav", (long) kick.length});
            ask.put(sha(other), new Object[] {"kick.wav", (long) other.length});
            byte[] fresh = bytes(3_000_001, 3);
            ask.put(sha(fresh), new Object[] {"kick.wav", (long) fresh.length});
            Map<String, Category> on = w.present(ask);
            check("knows what is on the card already, and where", on.size() == 2
                    && on.get(sha(kick)).folder().equals("One Shots/Kicks") && on.get(sha(other)).folder().equals("One Shots/Kicks"));

            // Cleaning up the phone relies on this: what is gone from the card, or changed there, isn't "present".
            Files.delete(p2);
            byte[] changed = kick.clone();
            changed[1_500_000]++;
            Files.write(p, changed);
            Files.delete(odd); Files.delete(sneaky);
            check("deleted or changed on the card: not present", w.present(ask).isEmpty());
            Files.write(p, kick);

            try {
                w.send(() -> new ByteArrayInputStream(kick, 0, 1000), kick.length, sha(kick), "short.wav", Category.parse("Loops/Bass"));
                check("short copy refused", false);
            } catch (IOException e) { check("short copy refused, nothing left", new File(OURS + "/Loops/Bass").list().length == 0); }
            try { w.send(() -> new ByteArrayInputStream(kick), 1L << 50, sha(kick), "big.wav", Category.parse("Loops/Drums")); check("full card", false); }
            catch (MpcWriter.CardFull e) { check("full card: refused before writing", !Files.exists(OURS.resolve("Loops/Drums"))); }
            try { w.send(() -> new ByteArrayInputStream(kick), 5, sha(kick), "x.wav", new Category(false, null)); check("undecided refused", false); }
            catch (IllegalStateException e) { check("undecided refused", true); }
        }

        // Moving to another category.
        try (MpcClient c = connect(key)) {
            MpcWriter w = new MpcWriter(c, "CARD", "SampleSync");
            Category kicks = Category.parse("One Shots/Kicks"), snares = Category.parse("One Shots/Snares");
            byte[] m1 = bytes(5000, 11), m2 = bytes(5000, 12);
            Path p1 = Paths.get(send(w, m1, "mv [x]*.wav", "One Shots/Kicks")), p2 = Paths.get(send(w, m2, "mv [x]*.wav", "One Shots/Snares"));
            Object inode = Files.getAttribute(p1, "unix:ino");
            MpcWriter.Move m = new MpcWriter.Move(p1.toString(), kicks, snares, p1.getFileName().toString(), m1.length);
            w.move(m);
            Path to = Paths.get(m.target);
            check("moved, not copied; the other file keeps its name " + to.getFileName(), !Files.exists(p1) && to.equals(OURS.resolve("One Shots/Snares/mv [x]_ (2).wav"))
                    && Files.getAttribute(to, "unix:ino").equals(inode) && Arrays.equals(Files.readAllBytes(p2), m2) && Arrays.equals(Files.readAllBytes(to), m1));
            w.move(m);
            check("again, after a lost answer: nothing happens", Files.exists(to) && !Files.exists(p1));
            boolean listed = false;
            for (Map.Entry<MpcClient.Entry, Category> e : w.samples().entrySet()) listed |= e.getKey().path.equals(m.target) && e.getValue().folder().equals("One Shots/Snares");
            check("listed in its new folder", listed);
            MpcWriter.Move back = m.back();
            w.move(back);
            check("undo: back with its own name", Paths.get(back.target).equals(p1) && Arrays.equals(Files.readAllBytes(p1), m1) && !Files.exists(to));
            Path n2 = Paths.get(send(w, m2, "num.wav", "One Shots/Snares"));
            send(w, m1, "num.wav", "One Shots/Kicks");
            byte[] m3 = bytes(5000, 13), m4 = bytes(5000, 14);
            Path k2 = Paths.get(send(w, m3, "num.wav", "One Shots/Kicks"));
            send(w, m4, "num.wav", "One Shots/Snares"); // both folders have num.wav and num (2).wav now
            MpcWriter.Move num = new MpcWriter.Move(k2.toString(), kicks, snares, k2.getFileName().toString(), m3.length);
            w.move(num);
            check("one number only", num.target.endsWith("/num (3).wav") && Arrays.equals(Files.readAllBytes(n2), m2));
            Map<String, Object[]> find = new HashMap<>();
            find.put(sha(m3), new Object[] {"num.wav", (long) m3.length});
            check("and still recognised", w.present(find).get(sha(m3)).folder().equals("One Shots/Snares"));
            Map<String, Object[]> ask3 = new HashMap<>();
            ask3.put(sha(m3), new Object[] {"num.wav", (long) m3.length});
            ask3.put(sha(m2), new Object[] {"renamed on a computer.wav", (long) m2.length});
            ask3.put("gone", new Object[] {"gone.wav", 4321L});
            check("missing: only what is really gone", w.missing(ask3).keySet().equals(java.util.Collections.singleton("gone")));
            MpcWriter.Move same = new MpcWriter.Move(p1.toString(), kicks, kicks, "mv.wav", m1.length);
            w.move(same);
            check("to its own folder: stays", same.target.equals(p1.toString()) && Files.exists(p1));
            try { w.move(new MpcWriter.Move(p1.toString(), kicks, snares, "x.wav", 1)); check("changed file refused", false); }
            catch (MpcWriter.SampleGone e) { check("changed file refused", Files.exists(p1)); }
            try { w.move(new MpcWriter.Move(p1 + "x", kicks, snares, "x.wav", 1)); check("missing file refused", false); }
            catch (MpcWriter.SampleGone e) { check("missing file refused", true); }
            for (String bad : new String[] {USER + "/mine.wav", USER + "/Splice/Loops/FX/old.wav", OURS + "/loose.wav", "/etc/passwd"})
                try { w.move(new MpcWriter.Move(bad, kicks, snares, "x.wav", 1)); check("won't move " + bad, false); }
                catch (IllegalArgumentException e) { check("won't move " + bad, Files.exists(Paths.get(bad))); }
        }

        // The cable is pulled halfway: the connection drops during a copy.
        MpcClient c1 = connect(key);
        MpcWriter w1 = new MpcWriter(c1, "CARD", "SampleSync");
        try {
            w1.send(() -> new InputStream() {
                int n;
                @Override public int read() { return 7; }
                @Override public int read(byte[] b, int at, int len) {
                    if ((n += len) > 1_000_000) c1.close();
                    return len;
                }
            }, 50_000_000, sha(other), "cut.wav", Category.parse("Loops/Vocals"));
            check("interrupted copy reported", false);
        } catch (Exception e) { check("interrupted copy reported", true); }
        String[] left = new File(OURS + "/Loops/Vocals").list();
        check("no half sample under its real name " + Arrays.toString(left), left.length == 1 && left[0].startsWith(".samplesync-"));
        Path keep = OURS.resolve("Loops/Vocals/.samplesync-mine.part"), hidden = OURS.resolve("Loops/Vocals/.other");
        Files.write(keep, new byte[1]); Files.write(hidden, new byte[1]);
        try (MpcClient c = connect(key)) { new MpcWriter(c, "CARD", "SampleSync").cleanUp(); }
        check("only its own leftover is cleaned up", new File(OURS + "/Loops/Vocals").list().length == 2 && Files.exists(keep) && Files.exists(hidden));

        List<String> after = tree(USER);
        after.removeIf(s -> s.startsWith("SampleSync/One Shots/") || s.startsWith("SampleSync/Loops/"));
        check("everything that was on the card is untouched", after.equals(before));

        try (MpcClient c = connect(key)) {
            Path q = Paths.get(send(new MpcWriter(c, "CARD", "My Packs/From phone"), kick, "kick.wav", "One Shots/Kicks"));
            check("another folder, made when needed", q.equals(USER.resolve("My Packs/From phone/One Shots/Kicks/kick.wav")) && Arrays.equals(Files.readAllBytes(q), kick));
            for (String bad : new String[] {"", "/", "..", "a/../..", "../x", "/etc", "a//b", "a/", ".x", "a\\b", " a", "a:b"})
                try { new MpcWriter(c, "CARD", bad); check("refuses folder '" + bad + "'", false); } catch (IllegalArgumentException e) { check("refuses folder '" + bad + "'", true); }
        }

        String r = OURS.toString();
        boolean safe = MpcWriter.isAllowed(r, r + "/Loops/FX/a.wav") && MpcWriter.isAllowed(r, r + "/Loops/FX/.samplesync-0123456789abcdef.part");
        for (String bad : new String[] {r, r + "/a.wav", r + "/Loops/a.wav", r + "/Loops/Kicks/a.wav", r + "/Loops/FX/.a", r + "/Loops/FX/..",
                r + "/Loops/FX/../FX/a.wav", r + "/Loops/FX/sub/a.wav", r + "Backup/a.wav", USER + "/a.wav", USER + "/Splice/Loops/FX/a.wav", "/etc/passwd", ""}) safe &= !MpcWriter.isAllowed(r, bad);
        safe &= !MpcWriter.isAllowed(USER.toString(), USER + "/Loops/FX/a.wav") && !MpcWriter.isAllowed(USER + "/../x", USER + "/../x/Loops/FX/a.wav");
        safe &= !MpcWriter.isAllowed("/etc", "/etc/Loops/FX/a.wav") && !MpcWriter.isAllowed("/media/../MPC-Sample/Samples/User/SampleSync", "/media/../MPC-Sample/Samples/User/SampleSync/Loops/FX/a.wav");
        check("only files in the category folders may be written", safe);
        System.out.println("ALL PASS");
        System.exit(0);
    }
}
