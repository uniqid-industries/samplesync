package com.uniqidindustries.samplesync

import org.junit.Test

/**
 * The rules may not change by accident, or samples that were synced before would be judged differently. These run thousands of made-up names
 * through them and compare a hash of all answers with that of version 0.11.4. After a change on purpose, the message has the new one.
 */
class UnchangedTest {
    private var seed = 1L

    /** Not java.util.Random: the names have to stay the same. */
    private fun next(n: Int): Int {
        seed = (seed * 6364136223846793005L + 1442695040888963407L)
        return ((seed ushr 33) % n).toInt()
    }

    private val words = ("kick kicks snare rim clap snap hat HiHat crash ride perc shaker Tom bass sub 808 synth pad Piano gtr vocal Vox choir fx riser noise "
            + "drum break top beat fill loop Loops one shot OneShot oneshots shots hits samples 90 120bpm 180 181 59 60 07 Am C#m DRUMS15 kick2 KickSnare "
            + "Acme Lofi veit é ß İ ＦＸ and & by Pack wav").split(" ")
    private val joins = listOf("_", " ", "-", " - ", "", ".", "__", "(", ")")

    private fun name() = buildString { repeat(1 + next(6)) { if (it > 0) append(joins[next(joins.size)]); append(words[next(words.size)]) } }

    private fun unchanged(what: String, want: String, answers: Sequence<String>) = same("$what are unchanged", want, sha(answers.joinToString("\n").toByteArray()))

    private fun text(c: Category?) = if (c == null) "-" else "${c.loop}/${c.name}"

    @Test fun categories() = unchanged("guesses", "09c1cf9377f1dedfdf3bfe8313a1b6c01d20ae558e1c295e60729f9fd447fa73", generateSequence {
        val file = name() + listOf(".wav", ".AIFF", "", ".x.wav")[next(4)]
        "$file ${text(Category.guess(file))} ${text(Category.guess(file, List(next(4)) { name() }))}"
    }.take(20_000))

    @Test fun doubts() {
        val all = listOf(false, true).flatMap { loop -> Category.names(loop).map { Category(loop, it) } }
        unchanged("doubts", "7ac3b53e7a8d85f1beecb89faa8054ee06d7e35ed8847a7a56fa20195f775eec", generateSequence { name().let { "$it ${text(Category.doubt(it, all[next(all.size)]))}" } }.take(20_000))
    }

    @Test fun fileNames() {
        val parts = listOf("a", "kick", "é", ".", "..", " ", "/", "\\", ":", "*", "?", "\"", "<", "|", "\t", "\u007f", "\u0085", "\u00a0", "\u2028", "(2)", " (3)", ".wav", ".samplesync-", "🎵", "")
        unchanged("file names", "aa68b38327c555e3a662f6c1ed5eb62fddb43d608f8db5b7a8589fa94790c7d8", generateSequence {
            val n = List(next(7)) { parts[next(parts.size)] }.joinToString("")
            listOf(n, MpcWriter.safeName(n), MpcWriter.numbered(n, 2), MpcWriter.key(n, 5), MpcWriter.isFolder(n), Inbox.clean(n), Inbox.isAudio(n), MpcClient.quote(n), MpcClient.isCardPath("/media/$n"),
                Origin("0".repeat(64), 1, n, n, n, n).run { "$date|${label()}|${full()}" }, Source.ofDocument("primary:$n")?.run { "$path|${name()}|${label()}|${below("external_primary", "$path$n/x//")}" }).joinToString("\u0001")
        }.take(20_000))
    }
}
