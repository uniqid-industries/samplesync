package com.uniqidindustries.samplesync;

import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public class InboxTest {
    static void check(String what, boolean ok) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    static File root, work;

    static byte[] zip(Charset names, String... files) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b, names)) {
            for (String f : files) { z.putNextEntry(new ZipEntry(f)); if (!f.endsWith("/")) z.write(("sound of " + f).getBytes("UTF-8")); z.closeEntry(); }
        }
        return b.toByteArray();
    }
    static List<String> tree(Inbox x) {
        List<String> out = new ArrayList<>();
        for (File f : x.files()) out.add(String.join("/", x.folders(f)) + "/" + f.getName());
        return out;
    }
    static void refused(Inbox x, byte[] zip, Class<?> why, String title) throws Exception {
        List<String> before = tree(x);
        try { x.addZip(new ByteArrayInputStream(zip), "Bad"); check(title, false); }
        catch (IOException e) { check(title + " " + e, why.isInstance(e) && Problem.adding(e).title.equals(title) && tree(x).equals(before) && !work.exists()); }
    }

    public static void main(String[] a) throws Exception {
        File base = Files.createTempDirectory("inbox").toFile();
        root = new File(base, "shared"); work = new File(base, "work");
        Inbox x = new Inbox(root, work);
        check("empty at first", x.files().isEmpty());

        byte[] pack = zip(StandardCharsets.UTF_8, "Acme/", "Acme/Kicks/01.wav", "Acme/Loops\\b.AIFF", "Acme/readme.txt", "__MACOSX/Acme/Kicks/._01.wav", "Acme/.hid/x.wav", "Acme/caf\u00e9.wav");
        check("only the audio of a zip", x.addZip(new ByteArrayInputStream(pack), "Acme Pack") == 3);
        check("with its folders " + tree(x), tree(x).equals(Arrays.asList("Acme Pack/Acme/Kicks/01.wav", "Acme Pack/Acme/Loops/b.AIFF", "Acme Pack/Acme/caf\u00e9.wav")));
        check("the same zip again adds nothing", x.addZip(new ByteArrayInputStream(pack), "Acme Pack") == 0 && x.files().size() == 3);
        x.addZip(new ByteArrayInputStream(zip(StandardCharsets.ISO_8859_1, "caf\u00e9.wav")), "Latin");
        check("old name encoding", tree(x).contains("Latin/caf\u00e9.wav"));

        check("loose file", x.add(new ByteArrayInputStream(new byte[] {1}), "a.wav") == 1 && tree(x).contains("Shared/a.wav"));
        check("same again", x.add(new ByteArrayInputStream(new byte[] {1}), "a.wav") == 0);
        check("other content, same name", x.add(new ByteArrayInputStream(new byte[] {2}), "a.wav") == 1 && tree(x).contains("Shared/a (2).wav"));
        x.add(new ByteArrayInputStream(new byte[] {3}), "../../../evil.wav");
        x.addZip(new ByteArrayInputStream(pack), "../../out");
        StringBuilder longName = new StringBuilder(); for (int i = 0; i < 300; i++) longName.append('\u00e9');
        x.add(new ByteArrayInputStream(new byte[] {4}), longName + ".wav");
        check("nothing outside its own folder", Arrays.equals(base.list(), new String[] {"shared"}) && x.files().size() == 11);

        List<String> had = tree(x);
        for (byte[] b : new byte[][] {"\0\0\0 ftypM4A \0".getBytes("ISO-8859-1"), {(byte) 0xff, (byte) 0xf1, 1}})
            for (String m4a : new String[] {"x.m4a", "x.m4a.mp3"})
                try { x.add(new ByteArrayInputStream(b), m4a); check("no M4A or AAC", false); }
                catch (IOException e) { check("no M4A or AAC as " + m4a, Problem.adding(e).title.equals("NOT FOR THE MPC") && tree(x).equals(had)); }
        try { x.add(new ByteArrayInputStream(new byte[] {1, 2}), "x.bin"); check("no other files", false); }
        catch (IOException e) { check("no other files", Problem.adding(e).title.equals("NO SAMPLES") && tree(x).equals(had)); }
        String[][] kinds = {{"RIFF1234WAVE", "wav"}, {"FORM1234AIFC", "aif"}, {"fLaC", "flac"}, {"OggS", "ogg"}, {"ID3", "mp3"}, {"\u00ff\u00fb\u0090", "mp3"}};
        for (String[] k : kinds) {
            check("content makes it ." + k[1], x.add(new ByteArrayInputStream(k[0].getBytes("ISO-8859-1")), "kind " + k[0].length()) == 1);
            File made = null;
            for (File f : x.files()) if (f.getName().equals("kind " + k[0].length() + "." + k[1])) made = f;
            check("and leaves it whole", made != null && Arrays.equals(Files.readAllBytes(made.toPath()), k[0].getBytes("ISO-8859-1")));
            x.remove(made);
        }

        int n = x.files().size();
        refused(x, zip(StandardCharsets.UTF_8, "a.txt"), Inbox.NoAudio.class, "NO SAMPLES");
        refused(x, new byte[] {'P', 'K', 3, 4, 0}, ZipException.class, "CAN'T OPEN ZIP");
        byte[] broken = zip(StandardCharsets.UTF_8, "ok.wav", "b.wav");
        broken[45] ^= 0x55;
        refused(x, broken, ZipException.class, "CAN'T OPEN ZIP");
        byte[] locked = zip(StandardCharsets.UTF_8, "l.wav"); // as if encrypted: the flag in both headers
        locked[6] |= 1;
        for (int i = 0; i < locked.length - 4; i++) if (locked[i] == 'P' && locked[i + 1] == 'K' && locked[i + 2] == 1) locked[i + 8] |= 1;
        refused(x, locked, ZipException.class, "CAN'T OPEN ZIP");
        byte[] huge = zip(StandardCharsets.UTF_8, "h.wav"); // says it is 4 GB, 1 byte short
        for (int i = 0; i < huge.length - 4; i++) if (huge[i] == 'P' && huge[i + 1] == 'K' && huge[i + 2] == 1) { huge[i + 24] = -2; huge[i + 25] = huge[i + 26] = huge[i + 27] = -1; }
        Inbox small = new Inbox(new File(base, "shared") { @Override public long getUsableSpace() { return 1L << 30; } }, work);
        refused(small, huge, Inbox.NoRoom.class, "PHONE FULL");
        check("nothing added by those", x.files().size() == n);

        File one = new File(root, "Latin/caf\u00e9.wav");
        x.remove(one);
        check("removed, with its empty folder", !one.getParentFile().exists() && x.files().size() == n - 1);
        try { x.remove(new File("/etc/hostname")); check("only its own files", false); } catch (IllegalArgumentException e) { check("only its own files", new File("/etc/hostname").exists()); }

        Source s = Source.ofDocument("primary:Download/My_Kits"), sd = Source.ofDocument("1A2B-3C4D:Kits/");
        check("folders from the picker", s.path.equals("Download/My_Kits/") && s.volume.equals("external_primary") && s.name().equals("My_Kits") && sd.volume.equals("1a2b-3c4d"));
        check("not a whole storage or something odd", Source.ofDocument("primary:") == null && Source.ofDocument("x") == null && Source.ofDocument("msd:") == null);
        check("folders below it", s.below("external_primary", "Download/My_Kits/A/Kicks/").equals(Arrays.asList("A", "Kicks")) && s.below("external_primary", "Download/My_Kits/").isEmpty());
        check("not elsewhere", s.below("external_primary", "Download/MyxKits/A/") == null && s.below("1a2b-3c4d", "Download/My_Kits/") == null);
        check("Splice by default, but it can go", Source.parse(null).equals(Arrays.asList(Source.SPLICE)) && Source.parse("").isEmpty());
        check("stored and read back", Source.parse(Source.format(Arrays.asList(s, sd))).equals(Arrays.asList(s, sd)));
        System.out.println("INBOX PASS");
    }
}
