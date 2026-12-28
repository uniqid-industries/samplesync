package com.uniqidindustries.samplesync

import java.io.FileNotFoundException
import org.junit.Test

/** Other apps can ask for any path: nothing outside the cards, and nothing but reading. All of this is refused before connecting. */
class MpcProviderTest {
    private val provider = MpcProvider()

    @Test fun onlyTheCards() {
        for (bad in listOf("/etc/shadow", "/media", "/media/CARD/../../etc/shadow", "/media/CARD/.hidden", "/media/CARD//x", "", "x")) {
            fails<FileNotFoundException>("won't open '$bad'", { it.message == "not on the card" }) { provider.openDocument(bad, "r", null) }
            fails<FileNotFoundException>("won't describe '$bad'", { it.message == "not on the card" }) { provider.queryDocument(bad, null) }
            fails<FileNotFoundException>("won't list '$bad'", { it.message == "not on the card" }) { provider.queryChildDocuments(bad, null, null as String?) }
        }
        fails<FileNotFoundException>("the list of cards is no file") { provider.openDocument("root", "r", null) }
    }

    @Test fun readOnly() {
        for (mode in listOf("w", "rw", "rwt", "wa", "wt", ""))
            fails<FileNotFoundException>("no mode '$mode'", { it.message == "read-only" }) { provider.openDocument("/media/CARD/a.wav", mode, null) }
    }
}
