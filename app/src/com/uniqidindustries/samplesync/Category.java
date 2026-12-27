package com.uniqidindustries.samplesync;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Where a sample goes on the card: One Shots or Loops, then a category. Guessed from the file name, then from the folders it is in. */
public final class Category {
    public static final String ONE_SHOTS = "One Shots", LOOPS = "Loops";
    static final List<String> ONE_SHOT_NAMES = Collections.unmodifiableList(Arrays.asList(
            "Kicks", "Snares", "Claps", "Hats", "Cymbals", "Percussion", "Bass", "Melodic", "Vocals", "FX"));
    static final List<String> LOOP_NAMES = Collections.unmodifiableList(Arrays.asList(
            "Drums", "Hats", "Percussion", "Bass", "Melodic", "Vocals", "FX"));

    /** Words that say nothing about the sound, but may be in the name of a folder that does. */
    private static final Set<String> PLAIN = new HashSet<>(Arrays.asList(("loop loops one shot shots oneshot oneshots hit hits "
            + "sample samples sound sounds wav wavs aif aiff audio bpm and").split(" ")));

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

    /** The folder on the card, such as "One Shots/Kicks"; only when name is known. */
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

    public static Category guess(String fileName) { return guess(fileName, Collections.emptyList()); }

    /** @param folders the file's folders, outermost first. Only those with a plain name count: "Drum Loops", not "Lofi Drums by X". */
    public static Category guess(String fileName, List<String> folders) {
        List<List<String>> hints = new ArrayList<>(); // innermost first
        for (String f : folders) {
            List<String> t = tokens(f);
            boolean plain = true;
            for (String s : t) plain &= PLAIN.contains(s) || word(s) != null || s.matches("\\d+(bpm)?");
            if (plain) hints.add(0, t);
        }
        List<String> t = tokens(fileName.replaceFirst("\\.[^.]*$", ""));
        int marker = -1; // where "loop" or "one shot" stands
        boolean loop = false, tempo = false;
        for (int i = 0; i < t.size() && marker < 0; i++) {
            String s = t.get(i);
            if (isLoop(s)) { marker = i; loop = true; }
            else if (isShot(s)) marker = i;
            else if (isTempo(s)) tempo = true;
        }
        if (marker < 0) {
            loop = tempo;
            for (List<String> h : hints) {
                boolean l = false, o = false;
                for (String s : h) { l |= isLoop(s); o |= isShot(s); }
                if (l != o) { loop = l; break; }
            }
        }
        // "percussion_loop_wonky_snare": what comes before the marker names the kind, the rest describes the sound.
        Word w = marker < 0 ? null : pick(t.subList(0, marker), loop);
        if (w == null) w = pick(t, loop);
        String name = w == null ? null : name(w, loop);
        for (List<String> h : hints) {
            if (name != null) break;
            w = pick(h, loop);
            if (w != null) name = name(w, loop);
        }
        return new Category(loop, name);
    }

    /** @return where the name says this sample belongs, or null when it doesn't contradict the folder it is in */
    public static Category doubt(String fileName, Category here) {
        Category there = guess(fileName);
        if (there.name == null || there.folder().equals(here.folder())) return null;
        for (String s : tokens(fileName)) if (isLoop(s) || isShot(s)) return there;
        // Without such a word, one shot or loop is only a guess: not worth a doubt by itself.
        Category same = guess(fileName, Collections.singletonList(here.loop ? LOOPS : ONE_SHOTS));
        return same.name == null || same.name.equals(here.name) ? null : there;
    }

    private static boolean isLoop(String s) { return s.equals("loop") || s.equals("loops"); }
    private static boolean isShot(String s) { return s.equals("oneshot") || s.equals("oneshots") || s.equals("shot") || s.equals("shots"); }

    private static Word pick(List<String> tokens, boolean loop) {
        List<Word> found = new ArrayList<>();
        boolean machine = false;
        for (String s : tokens) {
            if (s.equals("808") || s.equals("808s")) { machine = true; continue; }
            Word w = word(s);
            if (w != null && !found.contains(w)) found.add(w);
        }
        if (found.isEmpty() && machine) return Word.BASS; // next to another word it is only the drum machine: TR-808 Snare
        if (found.isEmpty()) return null;
        if (found.contains(Word.VOCALS)) return Word.VOCALS;
        if (found.contains(Word.FX)) return Word.FX;
        if (found.size() == 1) return found.get(0);
        if (loop && KIT.containsAll(found) && (found.contains(Word.DRUMS) || !found.contains(Word.PERCUSSION))) return Word.DRUMS;
        if (found.get(0) == Word.PERCUSSION) return Word.PERCUSSION;                       // percussion_high_bell
        if (found.size() == 2 && found.contains(Word.BASS)) {
            if (found.contains(Word.MELODIC)) return Word.BASS;                          // synth_bass_stab
            if (found.contains(Word.KICKS)) return Word.KICKS;                           // sub_kick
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

    private static List<String> tokens(String name) {
        String s = name.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String t : s.split("[^\\p{L}\\p{N}]+")) if (!t.isEmpty()) out.add(t);
        return out;
    }
}
