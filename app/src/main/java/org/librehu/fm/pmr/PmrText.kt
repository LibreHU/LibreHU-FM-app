package org.librehu.fm.pmr

import android.content.Context
import org.librehu.dab.rtlsdr.PmrTuner
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source
import org.librehu.fm.dab.DabStatus
import org.librehu.fm.dab.dabLine
import java.util.Locale

/** The channel heard, else the one chosen (0: all of them). */
val RadioState.pmrShown: Int get() = pmr.channel.takeIf { source == Source.PMR && it > 0 } ?: pmrChannel

fun pmrChannelName(
    context: Context,
    channel: Int,
): String = if (channel == PmrTuner.ALL) context.getString(R.string.pmr_all) else context.getString(R.string.pmr_channel, channel)

/** "446.03125 MHz", or the band for all the channels. */
fun pmrMhz(channel: Int): String =
    if (channel == PmrTuner.ALL) "446.0–446.2 MHz" else "%.5f MHz".format(Locale.ROOT, PmrTuner.hz(channel) / 1e6)

/** Title of the media card, the notification and the widget. */
fun pmrTitle(
    context: Context,
    s: RadioState,
): String = "PMR · " + pmrChannelName(context, s.pmrShown)

/** What the PMR part does, in words. */
fun pmrLine(
    context: Context,
    s: RadioState,
): String {
    // Waiting for the end of a scan of the DAB+ band, which needs the stick.
    if (s.source == Source.PMR && s.dabStatus == DabStatus.SCANNING) return dabLine(context, s)
    return context.getString(
        when {
            s.pmr.unsupported -> R.string.hd_unsupported
            s.pmr.failing -> R.string.hd_not_responding
            !s.pmrStick -> R.string.hd_no_stick
            s.source != Source.PMR || !s.pmrWanted -> R.string.off
            !s.pmr.listening -> R.string.pmr_starting
            s.pmr.channel > 0 -> R.string.pmr_talking
            else -> R.string.pmr_quiet
        },
    )
}
