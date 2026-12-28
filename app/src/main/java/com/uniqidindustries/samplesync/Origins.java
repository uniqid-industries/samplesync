package com.uniqidindustries.samplesync;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Finds the origin of files on the card, without reading more of them than needed. */
final class Origins {
    interface Hasher { String hash(MpcClient.Entry e) throws Exception; }

    /**
     * Goes by name and size. Only when that isn't conclusive, for a renamed file or two with the same name and size, by content.
     * @param known by hash
     */
    static Map<MpcClient.Entry, Origin> match(Collection<MpcClient.Entry> files, Map<String, Origin> known, Hasher hasher) throws Exception {
        Map<String, Origin> byKey = new HashMap<>();
        Set<String> twice = new HashSet<>(), seen = new HashSet<>();
        Set<Long> sizes = new HashSet<>();
        for (Origin o : known.values()) {
            String key = MpcWriter.key(o.name, o.size);
            if (byKey.put(key, o) != null) twice.add(key);
            sizes.add(o.size);
        }
        for (MpcClient.Entry e : files) if (!seen.add(MpcWriter.key(e.name, e.size))) twice.add(MpcWriter.key(e.name, e.size));
        Map<MpcClient.Entry, Origin> out = new HashMap<>();
        for (MpcClient.Entry e : files) {
            if (!sizes.contains(e.size)) continue;
            String key = MpcWriter.key(e.name, e.size);
            Origin o = twice.contains(key) ? null : byKey.get(key);
            if (o == null) o = known.get(hasher.hash(e));
            if (o != null) out.put(e, o);
        }
        return out;
    }
}
