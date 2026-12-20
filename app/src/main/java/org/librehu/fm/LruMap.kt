package org.librehu.fm

import java.util.Collections

/**
 * A least-recently-used map of at most [max] entries, locked for use from several threads (like android.util.LruCache).
 * Plain JVM code so the unit tests run it too: android.util.LruCache is only a stub there (7 tests failed from
 * 18/11/2026).
 */
internal fun <K : Any, V : Any> lruMap(max: Int): MutableMap<K, V> =
    Collections.synchronizedMap(
        object : LinkedHashMap<K, V>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
        },
    )
