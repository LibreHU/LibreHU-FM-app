package org.librehu.fm.hd

import android.content.Context
import org.librehu.fm.Band
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source

/** What the HD Radio part does, in words: the line under the station when it sends no title. */
fun hdLine(
    context: Context,
    s: RadioState,
): String {
    val mhz = Band.format(s.frequency)
    return when {
        s.hd.unsupported -> context.getString(R.string.hd_unsupported)
        s.hd.failing -> context.getString(R.string.hd_not_responding)
        !s.hd.stick && s.hdStick == HdStick.NONE -> context.getString(R.string.hd_no_stick)
        s.source == Source.HD && s.hdWanted -> if (s.hd.sound) s.hd.text else context.getString(R.string.hd_searching, mhz)
        s.source == Source.HD -> context.getString(R.string.off)
        s.hdStick == HdStick.ASLEEP -> if (s.hdMissing == s.frequency) context.getString(R.string.hd_none, mhz) else context.getString(R.string.hd_asleep, mhz)
        s.source != Source.FM || !s.poweredOn -> context.getString(R.string.hd_idle)
        s.hd.khz == s.frequency * 100 && s.hd.synced && s.hd.programs.isNotEmpty() -> s.hd.text
        s.hd.khz != s.frequency * 100 || s.hd.searching -> context.getString(R.string.hd_searching, mhz)
        else -> context.getString(R.string.hd_none, mhz)
    }
}
