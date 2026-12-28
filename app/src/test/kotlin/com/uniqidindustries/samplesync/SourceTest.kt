package com.uniqidindustries.samplesync

import org.junit.Test

class SourceTest {
    private val s = Source.ofDocument("primary:Download/My_Kits")!!
    private val sd = Source.ofDocument("1A2B-3C4D:Kits/")!!

    @Test fun folders() {
        check("folders from the picker", s.path == "Download/My_Kits/" && s.volume == "external_primary" && s.name() == "My_Kits" && sd.volume == "1a2b-3c4d")
        check("not a whole storage or something odd", Source.ofDocument("primary:") == null && Source.ofDocument("x") == null && Source.ofDocument("msd:") == null)
        check("folders below it", s.below("external_primary", "Download/My_Kits/A/Kicks/") == listOf("A", "Kicks") && s.below("external_primary", "Download/My_Kits/")!!.isEmpty())
        check("not elsewhere", s.below("external_primary", "Download/MyxKits/A/") == null && s.below("1a2b-3c4d", "Download/My_Kits/") == null)
        check("names on the screen", Source.SPLICE.label() == "Splice" && s.label() == "Download/My_Kits" && sd.label() == "Kits (SD card)")
    }

    @Test fun stored() {
        check("Splice by default, but it can go", Source.parse(null) == listOf(Source.SPLICE) && Source.parse("").isEmpty())
        check("stored and read back", Source.parse(Source.format(listOf(s, sd))) == listOf(s, sd))
        check("the stored text is that of 0.11.4", Source.format(listOf(Source.SPLICE, sd)) == "external_primary:Download/Splice/Samples/\n1a2b-3c4d:Kits/\n")
        check("the same folder in other capitals is one folder", Source.parse("external_primary:DOWNLOAD/my_kits/") == listOf(s))
    }
}
