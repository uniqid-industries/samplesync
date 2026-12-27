package com.uniqidindustries.samplesync;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Where a sample came from: one line in a text file on the card, and in a copy of that file on the phone.
 * Lines are only added. One that was cut off, by a lost connection, has no end mark and is ignored.
 */
public final class Origin {
    /** The source of what other apps shared; its pack is the name of the zip. */
    static final String SHARED = "Shared";
    private static final String END = ".";
    private static final int LONGEST = 200;

    public final String hash, date, source, pack, name;
    public final long size;

    /**
     * @param date of the sync, or empty when it was on the card before the app kept this
     * @param name on the phone
     */
    public Origin(String hash, long size, String date, String source, String pack, String name) {
        if (!hash.matches("[0-9a-f]{64}") || size < 0) throw new IllegalArgumentException("origin");
        this.hash = hash;
        this.size = size;
        this.date = clean(date);
        this.source = clean(source);
        this.pack = clean(pack);
        this.name = clean(name);
    }

    /** One short text for a list. */
    public String label() { return source.equals(SHARED) ? pack : source.substring(source.lastIndexOf('/') + 1); }

    /** Everything there is to tell; the pack is left out when it says the same as the source. */
    public String full() { return pack.isEmpty() || pack.equals(source) || pack.equals(label()) && !source.equals(SHARED) ? source : source + " \u00B7 " + pack; }

    /** Reads the whole lines of a file; the rest is skipped. */
    public static List<Origin> parse(byte[] file) {
        List<Origin> out = new ArrayList<>();
        for (String line : new String(file, StandardCharsets.UTF_8).split("\n")) {
            String[] f = line.split("\t", -1);
            // Later versions may add fields before the end mark.
            if (f.length < 7 || !f[f.length - 1].equals(END) || !f[1].matches("\\d{1,18}") || !f[0].matches("[0-9a-f]{64}")) continue;
            out.add(new Origin(f[0], Long.parseLong(f[1]), f[2], f[3], f[4], f[5]));
        }
        return out;
    }

    /** What to put behind a file to add these. */
    public static byte[] more(byte[] file, Collection<Origin> add) {
        StringBuilder s = new StringBuilder(file.length > 0 && file[file.length - 1] != '\n' ? "\n" : ""); // closes a line that was cut off
        for (Origin o : add)
            s.append(String.join("\t", o.hash, "" + o.size, o.date, o.source, o.pack, o.name, END)).append('\n');
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String clean(String s) {
        s = s.replaceAll("[\\p{Cntrl}\u2028\u2029]", " ").trim();
        if (s.length() <= LONGEST) return s;
        return s.substring(0, Character.isHighSurrogate(s.charAt(LONGEST - 1)) ? LONGEST - 1 : LONGEST);
    }
}
