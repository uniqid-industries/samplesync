package com.uniqidindustries.samplesync

import java.util.Locale

/** A folder on the phone that is searched for samples, as Android's media index names it: a volume and a path that ends in a slash. */
class Source private constructor(@JvmField val volume: String, @JvmField val path: String) {
    /** The folders between this one and a file in it, outermost first; null when the file is somewhere else. */
    fun below(fileVolume: String, filePath: String): List<String>? {
        if (!volume.equals(fileVolume, ignoreCase = true) || !filePath.startsWith(path, ignoreCase = true)) return null
        val rest = filePath.substring(path.length).trimEnd('/')
        return if (rest.isEmpty()) emptyList() else rest.split(SLASHES)
    }

    /** The name of the folder itself. */
    fun name(): String = path.dropLast(1).substringAfterLast('/')

    /** For the list of folders on the screen. */
    fun label(): String = if (this == SPLICE) "Splice" else path.dropLast(1) + (if (volume == PHONE) "" else " (SD card)")

    override fun equals(other: Any?) = other is Source && volume == other.volume && path.equals(other.path, ignoreCase = true)
    override fun hashCode() = path.lowercase(Locale.ROOT).hashCode()

    companion object {
        private const val PHONE = "external_primary"
        private val SLASHES = Regex("/+")
        private val OUTER_SLASHES = Regex("^/+|/+$")
        private val VOLUME = Regex("[A-Za-z0-9-]+")
        @JvmField val SPLICE = Source(PHONE, "Download/Splice/Samples/")

        /** From the document id of Android's folder picker, such as "primary:Music/Kits"; null when it isn't a folder below a storage's top level. */
        @JvmStatic fun ofDocument(id: String): Source? {
            val colon = id.indexOf(':')
            if (colon < 1) return null
            val volume = id.substring(0, colon)
            val path = OUTER_SLASHES.replace(id.substring(colon + 1), "")
            if (path.isEmpty() || !VOLUME.matches(volume)) return null
            return Source(if (volume == "primary") PHONE else volume.lowercase(Locale.ROOT), "$path/")
        }

        /** One line per folder. Nothing stored yet means the default; an empty text means the user removed them all. */
        @JvmStatic fun parse(stored: String?): MutableList<Source> {
            if (stored == null) return mutableListOf(SPLICE)
            return stored.split("\n").filter { it.indexOf(':') > 0 }.mapTo(ArrayList()) { Source(it.substringBefore(':'), it.substringAfter(':')) }
        }

        @JvmStatic fun format(all: List<Source>): String = all.joinToString("") { "${it.volume}:${it.path}\n" }
    }
}
