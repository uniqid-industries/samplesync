package com.uniqidindustries.samplesync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RulesTest {
    private fun text(c: Category) = (if (c.loop) "Loops/" else "One Shots/") + (c.name ?: "?")

    private fun guess(file: String, want: String) = text(Category.guess(file)).let { same("$file -> $it", want, it) }

    private fun guessIn(folders: String, file: String, want: String) =
        text(Category.guess(file, folders.split("/"))).let { same("$folders/$file -> $it", want, it) }

    private fun doubt(folder: String, file: String, want: String) =
        (Category.doubt(file, Category.parse(folder)!!)?.folder() ?: "fine").let { same("$file in $folder: $it", want, it) }

    @Test fun oneShots() {
        guess("ES_UGRUND_TR-808 Snare.wav", "One Shots/Snares")
        guess("808_kick_long.wav", "One Shots/Kicks")
        guess("808 Bass.wav", "One Shots/Bass")
        guess("deep_808_C.wav", "One Shots/Bass")
        guess("OS_GS3_kick_boost.wav", "One Shots/Kicks")
        guess("TA_MK_KICK_14.wav", "One Shots/Kicks")
        guess("rhh_hat_one_shot_closed_high_soft_veit.wav", "One Shots/Hats")
        guess("STCR2_ML_Kit_One_Shot_Tallgrass_RevCrash.wav", "One Shots/Cymbals")
        guess("STCR2_ML_Bass_One_Shot_Acoustica_A.wav", "One Shots/Bass")
        guess("LBN_erhu_hanoi_C.wav", "One Shots/Melodic")
        guess("PMAL_Vocal_one_shot_back_to_the_old_school.wav", "One Shots/Vocals")
        guess("TL_snare_lofi_clap_layer.wav", "One Shots/?") // two kinds: ask
        guess("drum_hit.wav", "One Shots/?") // One Shots has no Drums
        guess("Untitled.wav", "One Shots/?")
        guess("", "One Shots/?")
    }

    @Test fun loops() {
        guess("STCR2_ML_80_Drum_Loop_Serenade_KickSnare.wav", "Loops/Drums")
        guess("LEX_JBD_92_kick_hat_gentle.wav", "Loops/Drums")
        guess("TA_MK_DRUMS15_124bpm_Em.wav", "Loops/Drums")
        guess("some_snare_loop.wav", "Loops/Drums")
        guess("BEATDOWNS_hihat_loop_04_70.wav", "Loops/Hats")
        guess("DECAP_DTKX_94_percussion_loop_wonky_snare.wav", "Loops/Percussion")
        guess("LEX_JBD_90_saxophone_tame_Gmaj.wav", "Loops/Melodic")
        guess("synth_bass_loop_90.wav", "Loops/Bass")
        guess("TRKTRN_PASHAGUD_115_VOCAL_JUMP_OFF.wav", "Loops/Vocals")
        guess("OLIVER_90_fx_uppers_block_pitcher.wav", "Loops/FX")
        guess("dhh2_reworked_loop_fuego_100.wav", "Loops/?")
    }

    @Test fun folders() {
        guessIn("Kicks", "01.wav", "One Shots/Kicks")
        guessIn("Acme Pack/One Shots/03 - Snares", "AC_punchy.wav", "One Shots/Snares")
        guessIn("Acme Pack/Drum Loops", "dusty_01.wav", "Loops/Drums")
        guessIn("Acme Pack/Loops 120 BPM/Bass", "wobble.wav", "Loops/Bass")
        guessIn("Acme Pack/One Shots/Bass", "growl_120.wav", "One Shots/Bass") // the folder beats a loose number
        guessIn("Acme Pack/Loops", "warm_keys.wav", "Loops/Melodic")
        guessIn("Acme Pack/Percussion", "kick_01.wav", "One Shots/Kicks") // the file name comes first
        guessIn("Acme Pack/Kicks", "drum_01.wav", "One Shots/Kicks")
        guessIn("Acme Pack/Snares & Claps", "x1.wav", "One Shots/?")
        guessIn("Timeless Drums and Kicks by Someone", "x1.wav", "One Shots/?") // the name of a pack is no hint
        guessIn("Vintage Loops by Someone", "crackly.wav", "One Shots/?")
    }

    @Test fun doubts() {
        doubt("Loops/Bass", "ES_UGRUND_TR-808 Snare.wav", "One Shots/Snares")
        doubt("One Shots/Snares", "ES_UGRUND_TR-808 Snare.wav", "fine")
        doubt("Loops/Drums", "dusty snare.wav", "fine") // nothing says it isn't a loop
        doubt("One Shots/Kicks", "kick_90.wav", "fine") // a number may be anything
        doubt("One Shots/Hats", "hihat_loop_04_70.wav", "Loops/Hats")
        doubt("One Shots/Percussion", "drum_90.wav", "fine")
        doubt("One Shots/FX", "Untitled.wav", "fine")
        doubt("One Shots/Kicks", "snare_01.wav", "One Shots/Snares")
    }

    @Test fun parsing() {
        for (loop in listOf(false, true)) for (n in Category.names(loop)) {
            val c = Category(loop, n)
            val p = Category.parse(c.folder())!!
            assertEquals(c.folder(), loop, p.loop)
            assertEquals(c.folder(), n, p.name)
        }
        assertNull(Category.parse("One Shots/Drums"))
        assertNull(Category.parse("../x"))
    }
}
