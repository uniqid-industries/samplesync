package com.uniqidindustries.samplesync

import java.util.Locale

/**
 * Where a sample goes on the card: One Shots or Loops, then a category. Guessed from the file name, then from the folders it is in.
 * @param name one of names(), or null when the file name doesn't settle it
 */
class Category(@JvmField val loop: Boolean, @JvmField val name: String?) {
    init { require(name == null || name in names(loop)) { "$name" } }

    /** The folder on the card, such as "One Shots/Kicks"; only when name is known. */
    fun folder(): String = (if (loop) LOOPS else ONE_SHOTS) + "/" + checkNotNull(name) { "undecided" }

    private enum class Word(val category: String) {
        KICKS("Kicks"), SNARES("Snares"), CLAPS("Claps"), HATS("Hats"), CYMBALS("Cymbals"), PERCUSSION("Percussion"), BASS("Bass"),
        MELODIC("Melodic"), VOCALS("Vocals"), FX("FX"), DRUMS("Drums")
    }

    companion object {
        const val ONE_SHOTS = "One Shots"
        const val LOOPS = "Loops"
        private val ONE_SHOT_NAMES = listOf("Kicks", "Snares", "Claps", "Hats", "Cymbals", "Percussion", "Bass", "Melodic", "Vocals", "FX")
        private val LOOP_NAMES = listOf("Drums", "Hats", "Percussion", "Bass", "Melodic", "Vocals", "FX")

        /** Words that say nothing about the sound, but may be in the name of a folder that does. */
        private val PLAIN = ("loop loops one shot shots oneshot oneshots hit hits "
                + "sample samples sound sounds wav wavs aif aiff audio bpm and").split(" ").toSet()

        private val WORDS: Map<String, Word> = mapOf(
            Word.KICKS to "kick kicks kik bd",
            Word.SNARES to "snare snares snr sd rim rims rimshot sidestick",
            Word.CLAPS to "clap claps clp snap snaps",
            Word.HATS to "hat hats hihat hihats hh openhat closedhat",
            Word.CYMBALS to "cymbal cymbals crash crashes ride rides splash",
            Word.PERCUSSION to ("perc percs percussion percussive shaker shakers tambourine tamb conga congas bongo bongos tom toms "
                    + "triangle cowbell clave claves woodblock cabasa maraca maracas guiro timbale timbales djembe agogo"),
            Word.BASS to "bass basses bassline sub reese 808 808s",
            Word.MELODIC to ("melodic melody melodies music musical piano keys rhodes wurli wurlitzer guitar gtr synth synths pad pads "
                    + "chord chords pluck plucks lead leads arp arpeggio strings string violin cello brass sax saxophone trumpet "
                    + "trombone horn horns flute clarinet erhu organ bell bells stab stabs harp marimba vibraphone kalimba mallet "
                    + "koto sitar ensemble epiano key clav clavinet moog"),
            Word.VOCALS to "vocal vocals vox voice voices acapella acappella phrase phrases shout shouts choir adlib adlibs",
            Word.FX to ("fx efx sfx riser risers uplifter downlifter impact impacts sweep sweeps noise atmos atmosphere "
                    + "atmospheres ambience texture textures foley crackle vinyl whoosh laser"),
            Word.DRUMS to "drum drums break breaks breakbeat top tops beat beats fill fills groove snareroll drumfill",
        ).flatMap { (word, all) -> all.split(" ").map { it to word } }.toMap()

        private val KIT = setOf(Word.KICKS, Word.SNARES, Word.CLAPS, Word.HATS, Word.CYMBALS, Word.PERCUSSION, Word.DRUMS)
        private val DRUM_LOOPS = setOf(Word.KICKS, Word.SNARES, Word.CLAPS, Word.CYMBALS)

        private val EXTENSION = Regex("\\.[^.]*$")
        private val NUMBER = Regex("\\d+(bpm)?")
        private val TEMPO = Regex("\\d{2,3}(bpm)?")
        private val LAST_DIGITS = Regex("(?<=[a-z])\\d+$")
        private val NEW_WORD = Regex("([a-z])([A-Z])")
        private val BETWEEN = Regex("[^\\p{L}\\p{N}]+")

        @JvmStatic fun names(loop: Boolean): List<String> = if (loop) LOOP_NAMES else ONE_SHOT_NAMES

        /** The reverse of folder(), or null for anything else. */
        @JvmStatic fun parse(folder: String): Category? {
            for (loop in listOf(false, true)) for (n in names(loop)) Category(loop, n).let { if (it.folder() == folder) return it }
            return null
        }

        /** @param folders the file's folders, outermost first. Only those with a plain name count: "Drum Loops", not "Lofi Drums by X". */
        @JvmStatic
        @JvmOverloads
        fun guess(fileName: String, folders: List<String> = emptyList()): Category {
            val hints = folders.map(::tokens).filter { t -> t.all { it in PLAIN || word(it) != null || NUMBER.matches(it) } }.reversed() // innermost first
            val t = tokens(EXTENSION.replaceFirst(fileName, ""))
            val marker = t.indexOfFirst { isLoop(it) || isShot(it) } // where "loop" or "one shot" stands
            val loop = if (marker >= 0) isLoop(t[marker])
                else hints.firstOrNull { h -> h.any(::isLoop) != h.any(::isShot) }?.any(::isLoop) ?: t.any(::isTempo)
            // "percussion_loop_wonky_snare": what comes before the marker names the kind, the rest describes the sound.
            val word = (if (marker < 0) null else pick(t.subList(0, marker), loop)) ?: pick(t, loop)
            return Category(loop, word?.let { name(it, loop) } ?: hints.firstNotNullOfOrNull { h -> pick(h, loop)?.let { name(it, loop) } })
        }

        /** @return where the name says this sample belongs, or null when it doesn't contradict the folder it is in */
        @JvmStatic fun doubt(fileName: String, here: Category): Category? {
            val there = guess(fileName)
            if (there.name == null || there.folder() == here.folder()) return null
            if (tokens(fileName).any { isLoop(it) || isShot(it) }) return there
            // Without such a word, one shot or loop is only a guess: not worth a doubt by itself.
            val same = guess(fileName, listOf(if (here.loop) LOOPS else ONE_SHOTS))
            return if (same.name == null || same.name == here.name) null else there
        }

        private fun isLoop(s: String) = s == "loop" || s == "loops"
        private fun isShot(s: String) = s == "oneshot" || s == "oneshots" || s == "shot" || s == "shots"
        private fun isTempo(s: String) = TEMPO.matches(s) && s.replace("bpm", "").toInt() in 60..180

        private fun pick(tokens: List<String>, loop: Boolean): Word? {
            val (machine, others) = tokens.partition { it == "808" || it == "808s" }
            val found = others.mapNotNull(::word).distinct()
            return when {
                found.isEmpty() -> if (machine.isEmpty()) null else Word.BASS // next to another word it is only the drum machine: TR-808 Snare
                Word.VOCALS in found -> Word.VOCALS
                Word.FX in found -> Word.FX
                found.size == 1 -> found[0]
                loop && KIT.containsAll(found) && (Word.DRUMS in found || Word.PERCUSSION !in found) -> Word.DRUMS
                found[0] == Word.PERCUSSION -> Word.PERCUSSION // percussion_high_bell
                found.size > 2 || Word.BASS !in found -> null
                Word.MELODIC in found -> Word.BASS // synth_bass_stab
                Word.KICKS in found -> Word.KICKS // sub_kick
                else -> null
            }
        }

        private fun name(w: Word, loop: Boolean): String? = when {
            loop && w in DRUM_LOOPS -> Word.DRUMS.category
            !loop && w == Word.DRUMS -> null
            else -> w.category
        }

        private fun word(s: String): Word? = WORDS[s] ?: WORDS[LAST_DIGITS.replace(s, "")] // DRUMS15

        private fun tokens(name: String): List<String> = NEW_WORD.replace(name, "$1 $2").lowercase(Locale.ROOT).split(BETWEEN).filter { it.isNotEmpty() }
    }
}
