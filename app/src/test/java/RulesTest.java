import com.uniqidindustries.samplesync.Category;

public class RulesTest {
    static void check(String file, String want) {
        Category c = Category.guess(file);
        String got = (c.loop ? "Loops/" : "One Shots/") + (c.name == null ? "?" : c.name);
        System.out.println((got.equals(want) ? "ok   " : "FAIL ") + file + " -> " + got);
        if (!got.equals(want)) System.exit(1);
    }
    static void in(String folders, String file, String want) {
        Category c = Category.guess(file, java.util.Arrays.asList(folders.split("/")));
        String got = (c.loop ? "Loops/" : "One Shots/") + (c.name == null ? "?" : c.name);
        System.out.println((got.equals(want) ? "ok   " : "FAIL ") + folders + "/" + file + " -> " + got);
        if (!got.equals(want)) System.exit(1);
    }
    static void doubt(String folder, String file, String want) {
        Category c = Category.doubt(file, Category.parse(folder));
        String got = c == null ? "fine" : c.folder();
        System.out.println((got.equals(want) ? "ok   " : "FAIL ") + file + " in " + folder + ": " + got);
        if (!got.equals(want)) System.exit(1);
    }
    public static void main(String[] a) {
        check("ES_UGRUND_TR-808 Snare.wav", "One Shots/Snares");
        check("808_kick_long.wav", "One Shots/Kicks");
        check("808 Bass.wav", "One Shots/Bass");
        check("deep_808_C.wav", "One Shots/Bass");
        doubt("Loops/Bass", "ES_UGRUND_TR-808 Snare.wav", "One Shots/Snares");
        doubt("One Shots/Snares", "ES_UGRUND_TR-808 Snare.wav", "fine");
        doubt("Loops/Drums", "dusty snare.wav", "fine");                  // nothing says it isn't a loop
        doubt("One Shots/Kicks", "kick_90.wav", "fine");                  // a number may be anything
        doubt("One Shots/Hats", "hihat_loop_04_70.wav", "Loops/Hats");
        doubt("One Shots/Percussion", "drum_90.wav", "fine");
        doubt("One Shots/FX", "Untitled.wav", "fine");
        doubt("One Shots/Kicks", "snare_01.wav", "One Shots/Snares");
        check("OS_GS3_kick_boost.wav", "One Shots/Kicks");
        check("TA_MK_KICK_14.wav", "One Shots/Kicks");
        check("rhh_hat_one_shot_closed_high_soft_veit.wav", "One Shots/Hats");
        check("STCR2_ML_Kit_One_Shot_Tallgrass_RevCrash.wav", "One Shots/Cymbals");
        check("STCR2_ML_Bass_One_Shot_Acoustica_A.wav", "One Shots/Bass");
        check("LBN_erhu_hanoi_C.wav", "One Shots/Melodic");
        check("PMAL_Vocal_one_shot_back_to_the_old_school.wav", "One Shots/Vocals");
        check("TL_snare_lofi_clap_layer.wav", "One Shots/?");           // two kinds: ask
        check("drum_hit.wav", "One Shots/?");                            // One Shots has no Drums
        check("Untitled.wav", "One Shots/?");
        check("STCR2_ML_80_Drum_Loop_Serenade_KickSnare.wav", "Loops/Drums");
        check("LEX_JBD_92_kick_hat_gentle.wav", "Loops/Drums");
        check("TA_MK_DRUMS15_124bpm_Em.wav", "Loops/Drums");
        check("some_snare_loop.wav", "Loops/Drums");
        check("BEATDOWNS_hihat_loop_04_70.wav", "Loops/Hats");
        check("DECAP_DTKX_94_percussion_loop_wonky_snare.wav", "Loops/Percussion");
        check("LEX_JBD_90_saxophone_tame_Gmaj.wav", "Loops/Melodic");
        check("synth_bass_loop_90.wav", "Loops/Bass");
        check("TRKTRN_PASHAGUD_115_VOCAL_JUMP_OFF.wav", "Loops/Vocals");
        check("OLIVER_90_fx_uppers_block_pitcher.wav", "Loops/FX");
        check("dhh2_reworked_loop_fuego_100.wav", "Loops/?");
        check("", "One Shots/?");
        in("Kicks", "01.wav", "One Shots/Kicks");
        in("Acme Pack/One Shots/03 - Snares", "AC_punchy.wav", "One Shots/Snares");
        in("Acme Pack/Drum Loops", "dusty_01.wav", "Loops/Drums");
        in("Acme Pack/Loops 120 BPM/Bass", "wobble.wav", "Loops/Bass");
        in("Acme Pack/One Shots/Bass", "growl_120.wav", "One Shots/Bass");   // the folder beats a loose number
        in("Acme Pack/Loops", "warm_keys.wav", "Loops/Melodic");
        in("Acme Pack/Percussion", "kick_01.wav", "One Shots/Kicks");         // the file name comes first
        in("Acme Pack/Kicks", "drum_01.wav", "One Shots/Kicks");
        in("Acme Pack/Snares & Claps", "x1.wav", "One Shots/?");
        in("Timeless Drums and Kicks by Someone", "x1.wav", "One Shots/?"); // the name of a pack is no hint
        in("Vintage Loops by Someone", "crackly.wav", "One Shots/?");
        for (boolean loop : new boolean[] {false, true}) for (String n : Category.names(loop)) {
            Category c = new Category(loop, n), p = Category.parse(c.folder());
            if (p.loop != loop || !p.name.equals(n)) throw new AssertionError(c.folder());
        }
        if (Category.parse("One Shots/Drums") != null || Category.parse("../x") != null) throw new AssertionError();
        System.out.println("RULES PASS");
    }
}
