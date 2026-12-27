// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

import io.github.jvspier.dabplay.tuner.NativeTransport
import io.github.jvspier.dabplay.tuner.Transport
import java.io.IOException

/** What is on the air. */
data class PmrSignal(
    /** False: not yet, the stick's frequency error is being measured. */
    val listening: Boolean = false,
    /** Channels (1..16) somebody speaks on, whether heard or not. */
    val busy: Set<Int> = emptySet(),
    /** The channel heard now, 0: none. */
    val channel: Int = 0,
    /** dB over the noise, of that one. */
    val snr: Double = 0.0,
    /** The stick's frequency error (0.1 ppm) and the number of broadcast stations it comes from, 0: not measured. */
    val error: Int = 0,
    val stations: Int = 0,
    /** Samples lost to a slow processor. */
    val overruns: Int = 0,
)

/** A receiver for the 16 analogue channels of PMR446 (446.0 to 446.2 MHz). One thread uses it; no call takes long. */
interface PmrTuner {
    val description: String

    /**
     * Listens to [channel] (1..16), or with 0 to whichever somebody speaks on. [error]: the stick's frequency error
     * found last time (0.1 ppm), in case it cannot be measured now.
     */
    fun play(channel: Int, error: Int)

    /** Stops the samples (2 MB/s over USB), until [play]. */
    fun pause()

    /** Waits until there is sound, up to [timeoutMs]. Throws when the stick is gone. */
    fun await(timeoutMs: Int)

    /** The next piece of sound ([SAMPLE_RATE], mono, 16 bits little endian; silence while nobody speaks), null when there is none. */
    fun audio(): ByteArray?

    fun signal(): PmrSignal

    fun close()

    companion object {
        const val SAMPLE_RATE = 24_000
        const val CHANNELS = 16
        const val ALL = 0

        /** The frequency of a channel (1..16) in Hz. */
        fun hz(channel: Int): Int = 446_006_250 + (channel - 1) * 12_500
    }
}

/**
 * PMR446 with an RTL2832U stick: librtldab.so takes the samples and does the rest. The same stick as [RtlSdr] and
 * [RtlHd], never at the same time. **Untested on hardware**: checked with generated signals only.
 */
class RtlPmr internal constructor(
    private val native: PmrReceiver,
    private var handle: Long,
    private val nativeLog: () -> String,
    private val log: (String) -> Unit,
) : PmrTuner {
    override val description: String = native.description(handle)
    private val buffer = ByteArray(8192)
    private val measured = IntArray(7)

    override fun play(channel: Int, error: Int) {
        if (!native.play(handle, channel - 1, error)) throw gone()
        passLog()
    }

    override fun pause() = native.pause(handle)

    override fun await(timeoutMs: Int) {
        if (!native.await(handle, timeoutMs)) throw gone()
    }

    override fun audio(): ByteArray? {
        val n = native.audio(handle, buffer)
        return if (n <= 0) null else buffer.copyOf(n)
    }

    override fun signal(): PmrSignal {
        native.signal(handle, measured)
        passLog()
        return PmrSignal(
            listening = measured[0] != 0,
            busy = (1..PmrTuner.CHANNELS).filterTo(LinkedHashSet()) { measured[1] shr (it - 1) and 1 != 0 },
            channel = measured[2] + 1,
            snr = measured[3] / 10.0,
            error = measured[4],
            stations = measured[5],
            overruns = measured[6],
        )
    }

    override fun close() {
        if (handle == 0L) return
        native.close(handle)
        handle = 0
        passLog()
    }

    private fun passLog() = nativeLog().lineSequence().filter { it.isNotBlank() }.forEach(log)

    private fun gone(): IOException { passLog(); return IOException("PMR: the stick doesn't send any more") }

    companion object {
        fun open(t: Transport, log: (String) -> Unit = {}): PmrTuner {
            RtlSdr.loadError?.let { throw RtlSdr.Unsupported("RTL-SDR: librtldab.so doesn't load: ${it.message}") }
            return open(PmrNative, t, RtlNative::log, log)
        }

        internal fun open(native: PmrReceiver, t: Transport, nativeLog: () -> String, log: (String) -> Unit): RtlPmr {
            val fd = (t as? NativeTransport)?.fileDescriptor ?: throw RtlSdr.Unsupported("RTL-SDR: this connection has no file descriptor")
            val handle = native.open(fd)
            nativeLog().lineSequence().filter { it.isNotBlank() }.forEach(log)
            if (handle == -1L) throw RtlSdr.Unsupported("RTL-SDR: tuner chip not supported")
            if (handle == 0L) throw IOException("RTL-SDR: the stick doesn't open")
            return RtlPmr(native, handle, nativeLog, log)
        }
    }
}
