package org.librehu.fm.pmr

import org.librehu.dab.rtlsdr.PmrSignal
import org.librehu.dab.rtlsdr.PmrTuner
import java.io.IOException

/** A scripted receiver: [say] is what the band is like, [await] moves the clock. */
internal class FakePmr(
    private val calls: MutableList<String>,
    private val wait: (Int) -> Unit = {},
) : PmrTuner {
    override val description = "fake"

    @Volatile
    var gone = false

    @Volatile
    var say = PmrSignal(listening = true, stations = 3, error = 380)
    private var on = false
    private var fed = true

    override fun play(
        channel: Int,
        error: Int,
    ) {
        calls += "play $channel, error $error"
        on = true
    }

    override fun pause() {
        calls += "pause"
        on = false
    }

    override fun await(timeoutMs: Int) {
        if (gone) throw IOException("gone")
        wait(timeoutMs)
        fed = false
    }

    override fun audio(): ByteArray? {
        if (!on || fed) return null
        fed = true
        return ByteArray(64)
    }

    override fun signal() = if (on) say else PmrSignal()

    override fun close() {
        calls += "close"
    }
}
