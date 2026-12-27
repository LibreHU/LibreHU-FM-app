package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.DongleKind
import org.librehu.dab.rtlsdr.HdEvent
import org.librehu.fm.Region
import org.librehu.fm.Source

/** A program of an HD Radio station: [id] 0 = HD1 (the FM programme), 1 = HD2…; [type]: RBDS programme type. */
data class HdProgram(
    val id: Int,
    val type: Int = 0,
    val title: String = "",
    val artist: String = "",
) {
    val label: String get() = "HD${id + 1}"

    /** "artist – title", as the FM's RT+. */
    val nowPlaying: String get() = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" – ")
}

/** What the station on the frequency listened to has sent so far. */
data class HdStation(
    val synced: Boolean = false,
    val name: String = "",
    val slogan: String = "",
    val message: String = "",
    private val types: Map<Int, Int> = emptyMap(),
    private val songs: Map<Int, HdEvent.Song> = emptyMap(),
) {
    /** The programs announced for everyone, HD1 first. A song may come before its program is announced. */
    val programs: List<HdProgram>
        get() = types.toSortedMap().map { (id, type) -> HdProgram(id, type, songs[id]?.title.orEmpty(), songs[id]?.artist.orEmpty()) }

    /** A short fade keeps what is known of the station (the frequency is the same). */
    fun with(e: HdEvent): HdStation =
        when (e) {
            HdEvent.Sync -> copy(synced = true)
            HdEvent.Lost -> copy(synced = false)
            is HdEvent.Service -> copy(types = if (e.restricted) types - e.program else types + (e.program to e.type))
            is HdEvent.Name -> copy(name = e.text)
            is HdEvent.Slogan -> copy(slogan = e.text)
            is HdEvent.Message -> copy(message = e.text)
            is HdEvent.Song -> copy(songs = songs + (e.program to e))
        }
}

/** The HD Radio part for the screens. */
data class HdState(
    /** An RTL-SDR stick is open for HD Radio. */
    val stick: Boolean = false,
    /** A stick whose tuner this driver doesn't know. */
    val unsupported: Boolean = false,
    /** Plugged in, but it doesn't answer: tried again and again. */
    val failing: Boolean = false,
    /** Frequency listened to in kHz, 0 for none. */
    val khz: Int = 0,
    /** Looking for a digital signal on it now; false after a while without one (tried again later). */
    val searching: Boolean = false,
    val synced: Boolean = false,
    val name: String = "",
    /** What the station says of itself or of the moment. */
    val text: String = "",
    val programs: List<HdProgram> = emptyList(),
    /** Program played, and whether its sound is coming out. */
    val program: Int? = null,
    val sound: Boolean = false,
    /** Signal, 0..4. */
    val bars: Int = 0,
) {
    /** Program to offer while the FM plays on [frequency] (100 kHz): the station is received and has announced it. */
    fun offer(frequency: Int): HdProgram? = if (synced && khz == frequency * 100) programs.firstOrNull() else null
}

/** What the only RTL-SDR stick is for: DAB+, HD Radio and the walkie-talkies (PMR446) all need it, one at a time. */
object StickUse {
    /**
     * HD Radio where it is on air (the Americas' band plan), unless the user listens to DAB+ or looks for its
     * stations ([dabScan]). The other DAB+ dongles cannot receive HD Radio.
     */
    fun forHd(
        enabled: Boolean,
        region: Region,
        source: Source,
        dabScan: Boolean,
    ): Boolean = enabled && region.rbds && source != Source.DAB && !dabScan

    /** The walkie-talkies while they are the source, where the band is theirs; they wait for a scan of DAB+. */
    fun forPmr(
        region: Region,
        source: Source,
        dabScan: Boolean,
    ): Boolean = region.pmr && source == Source.PMR && !dabScan

    fun isStick(kind: DongleKind?): Boolean = kind == DongleKind.RTLSDR

    /**
     * Every USB receiver closed, its tuner off: with "one radio at a time" ([oneRadio]), unless one of them is the
     * source or the user looks for the DAB+ stations ([dabScan]).
     */
    fun asleep(
        oneRadio: Boolean,
        source: Source,
        dabScan: Boolean,
    ): Boolean = oneRadio && source != Source.DAB && source != Source.HD && source != Source.PMR && !dabScan
}

/** The RTL-SDR stick for HD Radio: none (or no access to it), given to HD Radio, or asleep ([StickUse.asleep]). */
enum class HdStick { NONE, GIVEN, ASLEEP }

/** Next / previous on an HD Radio station: its programs in turn, then the FM stations (null). */
fun hdStep(
    programs: List<HdProgram>,
    current: Int,
    forward: Boolean,
): Int? = if (forward) programs.firstOrNull { it.id > current }?.id else programs.lastOrNull { it.id < current }?.id
