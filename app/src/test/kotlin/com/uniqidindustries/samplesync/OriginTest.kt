package com.uniqidindustries.samplesync

import org.junit.Test

class OriginTest {
    private val hash = "a".repeat(64)

    private fun origin(source: String, pack: String) = Origin(hash, 1, "", source, pack, "x")

    @Test fun labels() {
        check("labels", origin("Splice", "Pack").label() == "Splice" && origin("Music/My Kits", "808").label() == "My Kits" && origin("Shared", "Zip").label() == "Zip"
                && origin("Music/My Kits", "808").full() == "Music/My Kits · 808" && origin("Shared", "Zip").full() == "Shared · Zip"
                && origin("Shared", "Shared").full() == "Shared" && origin("Music/Kits", "Kits").full() == "Music/Kits")
        check("long names are cut", origin("s", "x".repeat(500)).pack.length == 200)
        check("not in the middle of a character", origin("s", "x".repeat(199) + "\uD83C\uDFB5").pack == "x".repeat(199))
    }

    /** The file on the card is read by every version of the app. */
    @Test fun file() {
        check("junk is skipped", Origin.parse("x\n\t\t\t\t\t\t.\n\u0000\u0000\u0000\n".toByteArray()).isEmpty() && Origin.parse(ByteArray(0)).isEmpty())
        val line = "$hash\t5\t2026-01-02\tSplice\tPåck\tkick.wav\t.\n"
        check("the lines are those of 0.11.4", String(Origin.more(ByteArray(0), listOf(Origin(hash, 5, "2026-01-02", "Splice", "Påck", "kick.wav")))) == line)
        check("closes a line that was cut off", String(Origin.more("abc".toByteArray(), listOf(Origin(hash, 5, "2026-01-02", "Splice", "Påck", "kick.wav")))) == "\n$line")
        val later = Origin.parse("$hash\t5\t\tSplice\tP\tkick.wav\tnew field\t.\n${line.dropLast(3)}".toByteArray())
        check("fields of a later version are no problem, a cut line is", later.size == 1 && later[0].name == "kick.wav" && later[0].date == "")
    }
}
