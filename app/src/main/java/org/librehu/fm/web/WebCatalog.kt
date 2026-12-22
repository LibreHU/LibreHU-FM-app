package org.librehu.fm.web

import org.librehu.fm.StationLogos
import org.librehu.fm.WebQuality
import org.librehu.fm.lruMap
import java.util.Locale

/** A station of the Radio Browser catalogue (fields of its API, "json/stations"). */
data class CatalogStation(
    val uuid: String,
    val name: String,
    /** Stream after the playlists and redirects (url_resolved), else the address given. */
    val url: String,
    val favicon: String = "",
    val country: String = "",
    /** Region as written by the community ("state"), "" when none. */
    val state: String = "",
    val tags: List<String> = emptyList(),
    val language: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
    val hls: Boolean = false,
    val votes: Int = 0,
    val clicks: Int = 0,
) {
    fun toWebStation(): WebStation =
        WebStation(
            id = "rb:$uuid",
            name = name.trim(),
            url = url,
            logoUrl = favicon,
            country = country,
            region = state.trim(),
            codec = codec.takeUnless { it.equals("UNKNOWN", true) }.orEmpty(),
            bitrate = bitrate,
            rbUuid = uuid,
        )
}

/** One station of the list: its stream chosen for the quality setting, and how many streams it has. */
data class CatalogEntry(
    val station: CatalogStation,
    val streams: Int,
)

/** A region of the list, its label (most common spelling) and its number of stations. */
data class CatalogRegion(
    val key: String,
    val label: String,
    val count: Int,
)

/**
 * The catalogue of a country with what the filters and the search compare, worked out once when the list is read
 * (names, genres and regions without case nor accents, the streams of a station together): a filter or a letter
 * typed then only goes through it. Tested on the JVM.
 */
class CatalogIndex(
    val stations: List<CatalogStation>,
    /** Time of the download (ms). */
    val savedAt: Long = 0,
    countryName: String = "",
) {
    private class Item(
        val station: CatalogStation,
        val region: String,
        val name: String,
        /** Genres and region. */
        val words: String,
    )

    /** The streams of each station. */
    private val groups: List<List<Item>> =
        stations
            .groupBy { WebCatalog.nameKey(it.name) }
            .values
            .map { streams ->
                streams.map { s ->
                    Item(
                        s,
                        WebCatalog.regionKey(s.state, countryName),
                        StationLogos.normalize(s.name),
                        (s.tags + s.state).joinToString(" ") { StationLogos.normalize(it) },
                    )
                }
            }

    /** The choices of the two filters: a longer list is slow to open, and the search finds the rare ones. */
    val regions: List<CatalogRegion> = WebCatalog.regions(stations, countryName).take(MAX_CHOICES)
    val genres: List<Pair<String, Int>> = WebCatalog.genres(stations, max = MAX_CHOICES)

    /**
     * One entry per station, its stream chosen for [quality], the most listened first: those of the [region]
     * (null = all, [WebCatalog.NO_REGION] = without one), with the [genre] (null = all), and with every word of
     * [query] in their name, genres or region. Names that start with the query come first, then those with it, then
     * the genres and regions ("jazz": Jazz Radio, then the stations that play jazz).
     */
    fun entries(
        quality: WebQuality,
        region: String? = null,
        genre: String? = null,
        query: String = "",
    ): List<CatalogEntry> {
        val q = StationLogos.normalize(query)
        val words = q.split(' ').filter { it.isNotEmpty() }
        return groups
            .mapNotNull { group ->
                val streams = if (region == null) group else group.filter { it.region == region }
                if (streams.isEmpty() || (genre != null && streams.none { genre in it.station.tags })) return@mapNotNull null
                val rank = streams.minOf { rank(it, q, words) }
                if (rank == NOT_FOUND) return@mapNotNull null
                val all = streams.map { it.station }
                Triple(rank, all.sumOf { it.clicks }, CatalogEntry(WebCatalog.pick(all, quality), all.size))
            }.sortedWith(compareBy<Triple<Int, Int, CatalogEntry>> { it.first }.thenByDescending { it.second })
            .map { it.third }
    }

    private fun rank(
        item: Item,
        query: String,
        words: List<String>,
    ): Int =
        when {
            words.isEmpty() || item.name.startsWith(query) -> 0
            words.all { it in item.name } -> 1
            words.all { it in item.name || it in item.words } -> 2
            else -> NOT_FOUND
        }

    private companion object {
        const val NOT_FOUND = 3
        const val MAX_CHOICES = 60
    }
}

/**
 * The catalogue of a country, as the app shows it: grouped by region, filtered by genre and name, one entry per
 * station. Pure functions (tested on the JVM).
 *
 * Regions come from the "state" field, filled by the community: about one French station in five has one (count of
 * 02/11/2026: 760 of 3 547), with several spellings of the same region ("Ile de France", "Île-de-France"), merged
 * here. The others, national networks first, are in [NO_REGION].
 */
object WebCatalog {
    /** Key of the stations without a region (national, or region not given). */
    const val NO_REGION = ""

    /** Same region whatever the accents, case and dashes; the country itself or "Europe" counts as no region. */
    fun regionKey(
        state: String,
        countryName: String = "",
    ): String {
        val k = StationLogos.normalize(state)
        if (k.isEmpty() || k == StationLogos.normalize(countryName) || k in NOT_REGIONS) return NO_REGION
        return k
    }

    /** Regions of [list] with a station, the biggest first; the stations without a region are not listed. */
    fun regions(
        list: List<CatalogStation>,
        countryName: String = "",
    ): List<CatalogRegion> =
        list
            .groupBy { regionKey(it.state, countryName) }
            .filterKeys { it != NO_REGION }
            .map { (key, stations) ->
                val label = stations.groupingBy { it.state.trim() }.eachCount().maxByOrNull { it.value }!!.key
                CatalogRegion(key, label, stations.map { nameKey(it.name) }.distinct().size)
            }.sortedWith(compareByDescending<CatalogRegion> { it.count }.thenBy { it.label })

    /** Tags given to at least [min] stations, the most used first (genres, and networks such as "nrj"). */
    fun genres(
        list: List<CatalogStation>,
        min: Int = 3,
        max: Int = 60,
    ): List<Pair<String, Int>> =
        list
            .flatMap { s -> nameKey(s.name).let { name -> s.tags.map { it to name } } }
            .distinct()
            .groupingBy { it.first }
            .eachCount()
            .filter { it.value >= min }
            .toList()
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(max)

    /**
     * Name of a station without the words that tell its stream apart ("France Inter (AAC 192)", "FIP HiFi"): the
     * streams of a station share it.
     */
    fun nameKey(name: String): String {
        nameKeys[name]?.let { return it }
        val k =
            StationLogos
                .normalize(name)
                .split(' ')
                .filter { it.isNotEmpty() && it !in STREAM_WORDS && !it.matches(BITRATE) }
                .joinToString(" ")
                .ifEmpty { StationLogos.normalize(name) }
        nameKeys[name] = k
        return k
    }

    /** Keys of the last names (each station name is keyed by the regions, the list and the search). */
    private val nameKeys = lruMap<String, String>(8192)

    /**
     * Sound quality of a stream, for the choice among a station's streams: lossless first, then the bitrate, AAC and
     * Opus counted 1.5 times (same sound for less data than MP3); unknown bitrate taken as a common 96 kbit/s.
     */
    fun quality(s: CatalogStation): Int {
        val codec = s.codec.uppercase(Locale.ROOT)
        if ("FLAC" in codec) return 100_000
        val kbps = if (s.bitrate > 0) s.bitrate else 96
        val factor = if ("AAC" in codec || "OPUS" in codec || "OGG" in codec) 1.5 else 1.0
        return (kbps * factor).toInt()
    }

    /** The stream played for [quality]: the best sound, or the least data (at least 48 kbit/s when there is one). */
    fun pick(
        streams: List<CatalogStation>,
        quality: WebQuality,
    ): CatalogStation =
        when (quality) {
            WebQuality.BEST -> streams.maxWith(compareBy<CatalogStation> { quality(it) }.thenBy { it.clicks })
            WebQuality.ECO ->
                streams.filter { it.bitrate >= ECO_MIN_KBPS }.minByOrNull { it.bitrate }
                    ?: streams.maxWith(compareBy<CatalogStation> { quality(it) }.thenBy { it.clicks })
        }

    /**
     * Internet stream of the FM station named [rdsName] (RDS name, or US call letters) among [candidates]: a match of
     * at least 2 with the logo matcher (same name, or the name it starts with), never a word in common only; the
     * stream for [quality]. Null when nothing matches well enough to switch to it.
     */
    fun matchFm(
        rdsName: String,
        candidates: List<CatalogStation>,
        quality: WebQuality,
    ): CatalogStation? {
        val wanted = StationLogos.normalize(rdsName)
        if (wanted.length < 2) return null
        val scored = candidates.map { it to StationLogos.score(wanted, StationLogos.normalize(it.name)) }
        val best = scored.maxOfOrNull { it.second } ?: return null
        if (best < MIN_FM_SCORE) return null
        val top = scored.filter { it.second == best }.map { it.first }
        val groups = top.groupBy { nameKey(it.name) }
        // The station whose name adds the fewest letters to the RDS name (cut at 8 characters): "NOSTALGI" is
        // Nostalgie, not "Nostalgie Best of 80". Without an exact match, two stations about as close are a doubt
        // ("FRANCE I": France Info or France Inter?): nothing is offered rather than the wrong station.
        val wantedLength = wanted.replace(" ", "").length
        val byExtra = groups.keys.sortedBy { it.replace(" ", "").length - wantedLength }
        if (best < EXACT_SCORE && byExtra.size > 1) {
            val first = byExtra[0].replace(" ", "").length
            val second = byExtra[1].replace(" ", "").length
            if (second - first <= AMBIGUOUS_LETTERS) return null
        }
        return pick(groups.getValue(byExtra[0]), quality)
    }

    /** The genres and networks of a station from its Radio Browser tags ("Pop,aac,France,80's" → pop, 80s). */
    fun genreTags(tags: String): List<String> =
        tags
            .split(',')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { isGenreTag(it) }
            .map { SAME_GENRE[it] ?: it }
            .distinct()

    /** A tag that tells a genre or a network: neither the stream ("aac", "128k"), nor a place, nor "webradio". */
    fun isGenreTag(tag: String): Boolean {
        val t = StationLogos.normalize(tag)
        return t.isNotEmpty() && t !in NOT_GENRES && t !in COUNTRIES && t.split(' ').none { it in STREAM_WORDS || it.matches(BITRATE) }
    }

    /** The countries as stations write them in their tags: English names and ISO codes. */
    private val COUNTRIES: Set<String> by lazy {
        Locale.getISOCountries().flatMapTo(HashSet()) { listOf(it, StationLogos.normalize(Locale.Builder().setRegion(it).build().getDisplayCountry(Locale.ENGLISH))) }
    }

    /** Seen on many stations of the big countries, and no help to choose one. */
    private val NOT_GENRES =
        setOf(
            "EUROPE", "WESTERN EUROPE", "EASTERN EUROPE", "NORTHERN EUROPE", "SOUTHERN EUROPE", "CENTRAL EUROPE", "SOUTH AMERICA",
            "NORTH AMERICA", "CENTRAL AMERICA", "LATIN AMERICA", "ASIA", "AFRICA", "OCEANIA", "USA", "UK", "BRASIL", "ITALIA",
            "DEUTSCHLAND", "ESPANA", "POLSKA", "NEDERLAND", "RADIO", "WEBRADIO", "WEB RADIO", "INTERNET", "INTERNET RADIO",
            "ONLINE", "ONLINE RADIO", "MUSIC", "MUSIQUE", "MUSIK", "MUSICA", "FREE", "LIVE", "MISC", "FM", "AM",
        )

    /** One genre written in several ways: one line of the menu. */
    private val SAME_GENRE =
        mapOf(
            "60's" to "60s", "70's" to "70s", "80's" to "80s", "90's" to "90s", "60er" to "60s", "70er" to "70s", "80er" to "80s", "90er" to "90s",
            "hip hop" to "hip-hop", "hiphop" to "hip-hop", "r&b" to "rnb", "r'n'b" to "rnb", "top40" to "top 40", "pop music" to "pop",
            "rock music" to "rock", "jazz music" to "jazz", "classical music" to "classical", "news talk" to "news",
        )

    private const val ECO_MIN_KBPS = 48
    private const val MIN_FM_SCORE = 2
    private const val EXACT_SCORE = 3
    private const val AMBIGUOUS_LETTERS = 1
    /** Usual stream bitrates only: "Radio 105" keeps its number. */
    private val BITRATE = Regex("(24|32|48|56|64|96|112|128|160|192|256|320)(K|KB|KBPS|KBIT)?")
    private val STREAM_WORDS =
        setOf(
            "AAC", "MP3", "OGG", "OPUS", "FLAC", "HLS", "HD", "HQ", "LQ", "HIFI", "KBPS", "KBIT", "KB",
            "LOW", "HIGH", "MID", "MOBILE", "STREAM", "SD", "320K", "AACP", "LOSSLESS",
        )
    private val NOT_REGIONS = setOf("EUROPE", "WORLD", "INTERNATIONAL", "NATIONAL", "NATIONWIDE", "INTERNET", "ONLINE")
}
