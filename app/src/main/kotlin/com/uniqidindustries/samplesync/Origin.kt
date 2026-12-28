package com.uniqidindustries.samplesync

/**
 * Where a sample came from: one line in a text file on the card, and in a copy of that file on the phone.
 * Lines are only added. One that was cut off, by a lost connection, has no end mark and is ignored.
 * @param date of the sync, or empty when it was on the card before the app kept this
 * @param name on the phone
 */
class Origin(@JvmField val hash: String, @JvmField val size: Long, date: String, source: String, pack: String, name: String) {
    @JvmField val date = clean(date)
    @JvmField val source = clean(source)
    @JvmField val pack = clean(pack)
    @JvmField val name = clean(name)

    init { require(HASH.matches(hash) && size >= 0) { "origin" } }

    /** One short text for a list. */
    fun label(): String = if (source == SHARED) pack else source.substringAfterLast('/')

    /** Everything there is to tell; the pack is left out when it says the same as the source. */
    fun full(): String = if (pack.isEmpty() || pack == source || pack == label() && source != SHARED) source else "$source \u00B7 $pack"

    companion object {
        /** The source of what other apps shared; its pack is the name of the zip. */
        const val SHARED = "Shared"
        private const val END = "."
        private const val LONGEST = 200
        private val HASH = Regex("[0-9a-f]{64}")
        private val SIZE = Regex("\\d{1,18}")
        private val CONTROL = Regex("[\\p{Cntrl}\u2028\u2029]")

        /** Reads the whole lines of a file; the rest is skipped. */
        @JvmStatic fun parse(file: ByteArray): List<Origin> = String(file, Charsets.UTF_8).split("\n").map { it.split("\t") }
            // Later versions may add fields before the end mark.
            .filter { f -> f.size >= 7 && f.last() == END && SIZE.matches(f[1]) && HASH.matches(f[0]) }
            .map { f -> Origin(f[0], f[1].toLong(), f[2], f[3], f[4], f[5]) }

        /** What to put behind a file to add these. */
        @JvmStatic fun more(file: ByteArray, add: Collection<Origin>): ByteArray = buildString {
            if (file.isNotEmpty() && file.last() != '\n'.code.toByte()) append('\n') // closes a line that was cut off
            for (o in add) append(listOf(o.hash, o.size, o.date, o.source, o.pack, o.name, END).joinToString("\t")).append('\n')
        }.toByteArray()

        private fun clean(text: String): String {
            val s = CONTROL.replace(text, " ").trim { it <= ' ' } // not trim(), which also takes spaces that earlier versions kept
            return if (s.length <= LONGEST) s else s.substring(0, if (s[LONGEST - 1].isHighSurrogate()) LONGEST - 1 else LONGEST)
        }
    }
}
