package com.uniqidindustries.samplesync;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Where a sample goes on the card: One Shots or Loops, then a category. Guessed from the file name only. */
public final class Category {
    public static final String ONE_SHOTS = "One Shots", LOOPS = "Loops";
    static final List<String> ONE_SHOT_NAMES = Collections.unmodifiableList(Arrays.asList(
            "Kicks", "Snares", "Claps", "Hats", "Cymbals", "Percussion", "Bass", "Melodic", "Vocals", "FX"));
    static final List<String> LOOP_NAMES = Collections.unmodifiableList(Arrays.asList(
            "Drums", "Hats", "Percussion", "Bass", "Melodic", "Vocals", "FX"));

    private enum Word { KICKS, SNARES, CLAPS, HATS, CYMBALS, PERCUSSION, BASS, MELODIC, VOCALS, FX, DRUMS }

    private static final Map<String, Word> WORDS = new HashMap<>();
    static {
        add(Word.KICKS, "kick kicks kik bd");
        add(Word.SNARES, "snare snares snr sd rim rims rimshot sidestick");
        add(Word.CLAPS, "clap claps clp snap snaps");
        add(Word.HATS, "hat hats hihat hihats hh openhat closedhat");
        add(Word.CYMBALS, "cymbal cymbals crash crashes ride rides splash");
        add(Word.PERCUSSION, "perc percs percussion percussive shaker shakers tambourine tamb conga congas bongo bongos tom toms "
                + "triangle cowbell clave claves woodblock cabasa maraca maracas guiro timbale timbales djembe agogo");
        add(Word.BASS, "bass basses bassline sub reese 808 808s");
        add(Word.MELODIC, "melodic melody melodies music musical piano keys rhodes wurli wurlitzer guitar gtr synth synths pad pads "
                + "chord chords pluck plucks lead leads arp arpeggio strings string violin cello brass sax saxophone trumpet "
                + "trombone horn horns flute clarinet erhu organ bell bells stab stabs harp marimba vibraphone kalimba mallet "
                + "koto sitar ensemble epiano key clav clavinet moog");
        add(Word.VOCALS, "vocal vocals vox voice voices acapella acappella phrase phrases shout shouts choir adlib adlibs");
        add(Word.FX, "fx efx sfx riser risers uplifter downlifter impact impacts sweep sweeps noise atmos atmosphere "
                + "atmospheres ambience texture textures foley crackle vinyl whoosh laser");
        add(Word.DRUMS, "drum drums break breaks breakbeat top tops beat beats fill fills groove snareroll drumfill");
    }
    private static final Set<Word> KIT = EnumSet.of(Word.KICKS, Word.SNARES, Word.CLAPS, Word.HATS, Word.CYMBALS,
            Word.PERCUSSION, Word.DRUMS);

    private static void add(Word w, String words) { for (String s : words.split(" ")) WORDS.put(s, w); }

    public final boolean loop;
    /** One of the names above, or null when the file name doesn't settle it. */
    public final String name;

    public Category(boolean loop, String name) {
        if (name != null && !names(loop).contains(name)) throw new IllegalArgumentException(name);
        this.loop = loop;
        this.name = name;
    }

    public static List<String> names(boolean loop) { return loop ? LOOP_NAMES : ONE_SHOT_NAMES; }

    /** The folder below Splice, such as "One Shots/Kicks"; only when name is known. */
    public String folder() {
        if (name == null) throw new IllegalStateException("undecided");
        return (loop ? LOOPS : ONE_SHOTS) + "/" + name;
    }

    /** The reverse of folder(), or null for anything else. */
    public static Category parse(String folder) {
        for (boolean loop : new boolean[] {false, true})
            for (String n : names(loop)) {
                Category c = new Category(loop, n);
                if (c.folder().equals(folder)) return c;
            }
        return null;
    }

    public static Category guess(String fileName) {
        List<String> t = tokens(fileName);
        int marker = -1; // where "loop" or "one shot" stands
        boolean loop = false, tempo = false;
        for (int i = 0; i < t.size() && marker < 0; i++) {
            String s = t.get(i);
            if (s.equals("loop") || s.equals("loops")) { marker = i; loop = true; }
            else if (s.equals("oneshot") || s.equals("oneshots") || s.equals("shot") || s.equals("shots")) marker = i;
            else if (isTempo(s)) tempo = true;
        }
        if (marker < 0) loop = tempo;
        // "percussion_loop_wonky_snare": what comes before the marker names the kind, the rest describes the sound.
        Word w = marker < 0 ? null : pick(t.subList(0, marker), loop);
        if (w == null) w = pick(t, loop);
        return new Category(loop, w == null ? null : name(w, loop));
    }

    private static Word pick(List<String> tokens, boolean loop) {
        List<Word> found = new ArrayList<>();
        for (String s : tokens) {
            Word w = word(s);
            if (w != null && !found.contains(w)) found.add(w);
        }
        if (found.isEmpty()) return null;
        if (found.contains(Word.VOCALS)) return Word.VOCALS;
        if (found.contains(Word.FX)) return Word.FX;
        if (found.size() == 1) return found.get(0);
        if (loop && KIT.containsAll(found) && (found.contains(Word.DRUMS) || !found.contains(Word.PERCUSSION))) return Word.DRUMS;
        if (found.get(0) == Word.PERCUSSION) return Word.PERCUSSION;                       // percussion_high_bell
        if (found.size() == 2 && found.contains(Word.BASS)) {
            if (found.contains(Word.MELODIC)) return Word.BASS;                          // synth_bass_stab
            if (found.contains(Word.KICKS)) return Word.KICKS;                           // 808_kick
        }
        return null;
    }

    private static String name(Word w, boolean loop) {
        if (loop && EnumSet.of(Word.KICKS, Word.SNARES, Word.CLAPS, Word.CYMBALS).contains(w)) w = Word.DRUMS;
        if (!loop && w == Word.DRUMS) return null;
        if (w == Word.FX) return "FX";
        return w.name().charAt(0) + w.name().substring(1).toLowerCase(Locale.ROOT);
    }

    private static Word word(String s) {
        Word w = WORDS.get(s);
        return w != null ? w : WORDS.get(s.replaceAll("(?<=[a-z])\\d+$", "")); // DRUMS15
    }

    private static boolean isTempo(String s) {
        if (!s.matches("\\d{2,3}(bpm)?")) return false;
        int n = Integer.parseInt(s.replace("bpm", ""));
        return n >= 60 && n <= 180;
    }

    private static List<String> tokens(String fileName) {
        String s = fileName.replaceFirst("\\.[^.]*$", "").replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String t : s.split("[^\\p{L}\\p{N}]+")) if (!t.isEmpty()) out.add(t);
        return out;
    }
}
