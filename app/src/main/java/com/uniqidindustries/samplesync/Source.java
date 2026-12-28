package com.uniqidindustries.samplesync;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** A folder on the phone that is searched for samples, as Android's media index names it: a volume and a path that ends in a slash. */
public final class Source {
    static final Source SPLICE = new Source("external_primary", "Download/Splice/Samples/");

    public final String volume, path;

    private Source(String volume, String path) { this.volume = volume; this.path = path; }

    /** From the document id of Android's folder picker, such as "primary:Music/Kits"; null when it isn't a folder below a storage's top level. */
    public static Source ofDocument(String id) {
        int colon = id.indexOf(':');
        if (colon < 1) return null;
        String volume = id.substring(0, colon), path = id.substring(colon + 1).replaceAll("^/+|/+$", "");
        if (path.isEmpty() || !volume.matches("[A-Za-z0-9-]+")) return null;
        return new Source(volume.equals("primary") ? "external_primary" : volume.toLowerCase(Locale.ROOT), path + "/");
    }

    /** One line per folder. Nothing stored yet means the default; an empty text means the user removed them all. */
    public static List<Source> parse(String stored) {
        List<Source> out = new ArrayList<>();
        if (stored == null) { out.add(SPLICE); return out; }
        for (String line : stored.split("\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) out.add(new Source(line.substring(0, colon), line.substring(colon + 1)));
        }
        return out;
    }

    public static String format(List<Source> all) {
        StringBuilder s = new StringBuilder();
        for (Source f : all) s.append(f.volume).append(':').append(f.path).append('\n');
        return s.toString();
    }

    /** The folders between this one and a file in it, outermost first; null when the file is somewhere else. */
    public List<String> below(String fileVolume, String filePath) {
        if (!volume.equalsIgnoreCase(fileVolume) || !filePath.regionMatches(true, 0, path, 0, path.length())) return null;
        String rest = filePath.substring(path.length()).replaceAll("/+$", "");
        return rest.isEmpty() ? new ArrayList<>() : Arrays.asList(rest.split("/+"));
    }

    /** The name of the folder itself. */
    public String name() { return path.substring(path.lastIndexOf('/', path.length() - 2) + 1, path.length() - 1); }

    /** For the list of folders on the screen. */
    public String label() {
        return equals(SPLICE) ? "Splice" : path.substring(0, path.length() - 1) + (volume.equals("external_primary") ? "" : " (SD card)");
    }

    @Override public boolean equals(Object o) {
        return o instanceof Source && volume.equals(((Source) o).volume) && path.equalsIgnoreCase(((Source) o).path);
    }
    @Override public int hashCode() { return path.toLowerCase(Locale.ROOT).hashCode(); }
}
