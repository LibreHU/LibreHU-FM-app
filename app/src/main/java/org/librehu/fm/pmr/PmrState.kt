package org.librehu.fm.pmr

import org.librehu.dab.rtlsdr.PmrTuner

/** The PMR446 part for the screens: the 16 channels of the licence-free walkie-talkies, heard with an RTL-SDR stick. */
data class PmrState(
    /** An RTL-SDR stick is open for it. */
    val stick: Boolean = false,
    /** A stick whose tuner this driver doesn't know. */
    val unsupported: Boolean = false,
    /** Plugged in, but it doesn't answer: tried again and again. */
    val failing: Boolean = false,
    /** The channels are watched; false for a second or two at the start, while the stick's frequency error is measured. */
    val listening: Boolean = false,
    /** Channels (1..16) somebody speaks on, and the one heard (0: none). */
    val busy: Set<Int> = emptySet(),
    val channel: Int = 0,
    /** Signal of the one heard, 0..4. */
    val bars: Int = 0,
)

/** The last call heard, for the screen only: never saved. */
data class PmrCall(
    val channel: Int,
    val time: Long,
)

/** Next / previous: all the channels (0), then each of them, and round. */
fun pmrStep(
    channel: Int,
    forward: Boolean,
): Int = (channel + if (forward) 1 else PmrTuner.CHANNELS) % (PmrTuner.CHANNELS + 1)
