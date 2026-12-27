package com.uniqidindustries.samplesync;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Looking around on the card, against the same server as WriterTest. Runs before it: that one checks that nothing else changes. */
public class ReadTest {
    static void check(String what, boolean ok) { WriterTest.check(what, ok); }
    static void put(Path p, byte[] b, long time) throws Exception {
        Files.createDirectories(p.getParent());
        Files.write(p, b);
        Files.setLastModifiedTime(p, FileTime.fromMillis(time * 1000));
    }
    static List<String> names(List<MpcClient.Entry> l) { List<String> o = new ArrayList<>(); for (MpcClient.Entry e : l) o.add(e.name); return o; }

    public static void main(String[] a) throws Exception {
        Path card = Paths.get("/media/CARD"), export = WriterTest.USER.resolve("Export");
        Files.setLastModifiedTime(export.resolve("mix.wav"), FileTime.fromMillis(1_000_000));
        byte[] big = WriterTest.bytes(9_000_001, 5);
        put(export.resolve("Song/Stems/dr [1]*?.wav"), big, 3000);
        put(export.resolve("Song/Stems/.hidden.wav"), new byte[1], 9000);
        put(export.resolve("Song/notes.txt"), new byte[1], 9000);
        put(export.resolve("é.WAV"), new byte[2], 2000);
        put(card.resolve("MPC-Sample/Projects/A/A.xpj"), new byte[3], 1);
        put(card.resolve("System Volume Information/x"), new byte[1], 1);
        Path stems = export.resolve("Song/Stems/dr [1]*?.wav");

        try (MpcClient c = WriterTest.connect(null)) {
            List<String> got = new ArrayList<>();
            for (Map.Entry<MpcClient.Entry, String> e : c.exports().entrySet()) got.add(e.getValue() + ":" + e.getKey().name + ":" + e.getKey().time);
            check("exports: audio only, newest first, with their folder " + got, got.equals(Arrays.asList("Song/Stems:dr [1]*?.wav:3000", ":é.WAV:2000", ":mix.wav:1000")));
            check("places " + names(c.places()), names(c.places()).equals(Arrays.asList("Exports", "Projects", "Samples", "SD card CARD")));
            check("a folder: no hidden files or junk " + names(c.visible("/media/CARD")), names(c.visible("/media/CARD")).equals(Arrays.asList("MPC-Sample")));
            check("folders first " + names(c.visible(export.toString())), names(c.visible(export.toString())).equals(Arrays.asList("Song", "mix.wav", "é.WAV")));
            for (String bad : new String[] {"/etc", "/media/CARD/../../etc", "/media/CARD/.x", "/media"})
                try { c.visible(bad); check("won't list " + bad, false); } catch (IllegalArgumentException e) { check("won't list " + bad, true); }
            for (String bad : new String[] {"/etc/passwd", export.toString(), export + "/none.wav"})
                try { c.new Reader(bad); check("won't open " + bad, false); } catch (java.io.IOException e) { check("won't open " + bad, true); }
        }
        try (MpcClient c = WriterTest.connect(null)) {
            MpcClient.Reader r = c.new Reader(stems.toString());
            byte[] all = new byte[big.length], buf = new byte[131072];
            for (int p = 0; p < all.length; ) { int n = r.read(p, buf, 0, buf.length); System.arraycopy(buf, 0, all, p, n); p += n; }
            check("streams a whole file unchanged", r.size == big.length && Arrays.equals(all, big));
            Random rnd = new Random(1);
            boolean ok = true;
            for (int i = 0; i < 60; i++) {
                int off = i % 3 == 0 ? big.length - 1 - rnd.nextInt(300000) : rnd.nextInt(big.length), len = 1 + rnd.nextInt(buf.length);
                int n = r.read(off, buf, 0, len);
                ok &= n == Math.min(len, big.length - off) && Arrays.equals(Arrays.copyOf(buf, n), Arrays.copyOfRange(big, off, off + n));
            }
            check("jumping around gives the right bytes", ok);
            byte[] part = new byte[30];
            r.read(1000, part, 10, 15);
            check("reads into the middle of a buffer", part[9] == 0 && part[25] == 0 && Arrays.equals(Arrays.copyOfRange(part, 10, 25), Arrays.copyOfRange(big, 1000, 1015)));
            check("past the end: nothing", r.read(big.length, buf, 0, 10) == 0 && r.read(big.length + 5L, buf, 0, 10) == 0);
        }
        int[] made = {0};
        Spare spare = new Spare(() -> { made[0]++; return WriterTest.connect(null); });
        byte[][] got = new byte[1][];
        String small = export + "/mix.wav";
        Resume.Job read = c -> got[0] = c.read(small, 100);
        spare.run(read);
        spare.run(read);
        check("not kept while the app is away", made[0] == 2 && spare.take() == null);
        spare.keep(true);
        spare.ready();
        spare.ready();
        boolean same = true;
        for (int i = 0; i < 50; i++) { got[0] = null; spare.run(read); same &= Arrays.equals(got[0], new byte[] {'3'}); }
        spare.run(c -> got[0] = c.read(stems.toString(), big.length));
        check("one connection for many reads, whole files " + made[0], same && made[0] == 3 && Arrays.equals(got[0], big));
        try { spare.run(c -> c.read(stems.toString(), 100)); check("too long to read at once", false); } catch (java.io.IOException e) { check("too long to read at once", true); }
        spare.ready();
        MpcClient mine = spare.take();
        check("taken: nobody else has it", mine != null && spare.take() == null && !spare.quick(read));
        mine.close();
        spare.give(mine);
        check("a dead one isn't kept", spare.take() == null);
        spare.ready();
        MpcClient dead = spare.take();
        spare.give(dead);
        dead.close();
        got[0] = null;
        spare.run(read);
        check("a dead one is replaced", Arrays.equals(got[0], new byte[] {'3'}));
        spare.keep(false);
        check("closed when the app goes away", spare.take() == null);
        boolean safe = MpcClient.isCardPath("/media/CARD") && MpcClient.isCardPath(stems.toString());
        for (String bad : new String[] {"/etc/shadow", "/media", "/media/", "/media/../etc/shadow", "/media/CARD/.hidden", "/media/CARD//x", "/media/CARD/", "media/CARD/x", "root", ""}) safe &= !MpcClient.isCardPath(bad);
        check("only paths on a card", safe);
        System.out.println("READ PASS");
        System.exit(0);
    }
}
