package com.uniqidindustries.samplesync

/** Finds the origin of files on the card, without reading more of them than needed. */
object Origins {
    fun interface Hasher {
        @Throws(Exception::class) fun hash(e: MpcClient.Entry): String
    }

    /**
     * Goes by name and size. Only when that isn't conclusive, for a renamed file or two with the same name and size, by content.
     * @param known by hash
     */
    @JvmStatic
    @Throws(Exception::class)
    fun match(files: Collection<MpcClient.Entry>, known: Map<String, Origin>, hasher: Hasher): Map<MpcClient.Entry, Origin> {
        val byKey = HashMap<String, Origin>()
        val twice = HashSet<String>()
        for (o in known.values) MpcWriter.key(o.name, o.size).let { if (byKey.put(it, o) != null) twice.add(it) }
        val seen = HashSet<String>()
        for (e in files) MpcWriter.key(e.name, e.size).let { if (!seen.add(it)) twice.add(it) }
        val sizes = known.values.mapTo(HashSet()) { it.size }
        val out = HashMap<MpcClient.Entry, Origin>()
        for (e in files) {
            if (e.size !in sizes) continue
            val key = MpcWriter.key(e.name, e.size)
            val o = (if (key in twice) null else byKey[key]) ?: known[hasher.hash(e)]
            if (o != null) out[e] = o
        }
        return out
    }
}
