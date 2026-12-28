package com.uniqidindustries.samplesync

import org.junit.Test

class LedgerTest {
    private val disk = HashMap<String, String>()
    private val guess = Category.guess("kick.wav")
    private val loop = Category.parse("Loops/Drums")!!

    private fun open() = Ledger(object : Ledger.Store {
        override fun get(key: String): String? = disk[key]
        override fun put(key: String, value: String?) { if (value == null) disk.remove(key) else disk[key] = value }
    })

    @Test fun choicesAndWhatWasSent() {
        var l = open()
        check("unknown sample is new, with the guess", l.state("h") == Ledger.State.NEW && l.category("h", guess) === guess)
        l.choose("h", loop)
        check("choice wins and it stays new", l.state("h") == Ledger.State.NEW && l.category("h", guess)!!.folder() == "Loops/Drums")
        l.sent("h", l.category("h", guess)!!)
        l = open()
        check("sent stays sent after a restart, whatever is on the card", l.state("h") == Ledger.State.SENT && l.category("h", guess)!!.folder() == "Loops/Drums")
        l.renew("h")
        check("send again: new, same folder, marked", l.state("h") == Ledger.State.NEW && l.renewed("h") && l.category("h", guess)!!.folder() == "Loops/Drums")
        l.choose("h", guess)
        check("still marked after another choice", l.renewed("h") && l.category("h", null)!!.folder() == "One Shots/Kicks")
        l.skip("s")
        check("skipped", l.state("s") == Ledger.State.SKIPPED && l.category("s", guess) === guess)
        l.renew("s")
        check("skipped can come back", l.state("s") == Ledger.State.NEW && l.category("s", guess) === guess)
        disk["f"] = "sent:"
        check("sent by 0.2 without a folder: sent, but looked up again", l.state("f") == Ledger.State.SENT && l.unplaced("f"))
        l.sent("f", loop)
        check("then it has the folder from the card", !l.unplaced("f") && l.category("f", guess)!!.folder() == "Loops/Drums")
        l.renew("f")
        check("only new samples that were not asked for again are looked up", l.unplaced("x") && !l.unplaced("f") && !l.unplaced("h"))
        l.choose("k", loop)
        l.skip("k")
        check("skipped with its category", l.state("k") == Ledger.State.SKIPPED && l.category("k", guess)!!.folder() == "Loops/Drums")
        l.renew("k")
        check("which it still has when it comes back", l.state("k") == Ledger.State.NEW && l.category("k", guess)!!.folder() == "Loops/Drums")
        l.settle(loop, "a.wav", 5)
        l = open()
        check("settled: this file in this folder only", l.isSettled(loop, "a.wav", 5) && !l.isSettled(loop, "a.wav", 6) && !l.isSettled(guess, "a.wav", 5))
    }

    /** What earlier versions stored has to be read, and written the same way: people update the app and keep their data. */
    @Test fun storedAsBefore() {
        val l = open()
        l.choose("chosen", loop)
        l.sent("sent", guess)
        l.skip("skipped")
        l.choose("both", loop)
        l.skip("both")
        l.renew("skipped")
        l.sent("again", loop)
        l.renew("again")
        l.settle(loop, "a b.wav", 5)
        check("the stored texts are those of 0.11.4", disk == mapOf("chosen" to "Loops/Drums", "sent" to "sent:One Shots/Kicks", "skipped" to "again:",
            "both" to "skipped:Loops/Drums", "again" to "again:Loops/Drums", "settled:5:Loops/Drums/a b.wav" to "yes"))
        l.skip("plain")
        check("skipped without a category", disk["plain"] == "skipped")
    }
}
