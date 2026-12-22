package org.librehu.fm.web

/** What next / previous play, and the stations heard without being saved. Pure functions (tested on the JVM). */
internal object WebQueue {
    const val RECENT_MAX = 10

    /** Stations of the list kept around the one touched. */
    private const val BEFORE = 50
    private const val AFTER = 150

    private fun same(
        a: WebStation,
        b: WebStation?,
    ) = b != null && (a.id == b.id || a.url == b.url)

    /**
     * The station after (or before) [current], in the list it was started from: [queue] (catalogue as it was shown),
     * else the [saved] stations; wraps around. Null when there is nothing to play.
     */
    fun step(
        saved: List<WebStation>,
        queue: List<WebStation>,
        current: WebStation?,
        forward: Boolean,
    ): WebStation? {
        val list = listOf(queue, saved).firstOrNull { l -> l.any { same(it, current) } } ?: return saved.firstOrNull()
        val i = list.indexOfFirst { same(it, current) }
        return list[(i + if (forward) 1 else list.size - 1) % list.size]
    }

    /** The part of [list] around [index] that next / previous go through. */
    fun around(
        list: List<CatalogEntry>,
        index: Int,
    ): List<WebStation> =
        list.subList((index - BEFORE).coerceAtLeast(0), (index + AFTER).coerceAtMost(list.size)).map { it.station.toWebStation() }

    /** [recent] with [st] first; unchanged when it is among the [saved] ones, already on the screen. */
    fun recent(
        recent: List<WebStation>,
        st: WebStation,
        saved: List<WebStation>,
    ): List<WebStation> = if (saved.any { same(it, st) }) recent else (listOf(st) + recent.filterNot { same(it, st) }).take(RECENT_MAX)
}
