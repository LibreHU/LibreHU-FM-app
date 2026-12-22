// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

import io.github.jvspier.dabplay.core.fic.FicDecoder
import io.github.jvspier.dabplay.core.fic.Subchannel
import io.github.jvspier.dabplay.tuner.NativeTransport
import io.github.jvspier.dabplay.tuner.RawTuner
import io.github.jvspier.dabplay.tuner.SignalReading
import io.github.jvspier.dabplay.tuner.Transport
import io.github.jvspier.dabplay.tuner.Tuned
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * RTL2832U television and SDR sticks. They have no DAB decoder: they send the plain radio samples, and librtldab.so
 * makes the ensemble's FIC and one sub-channel out of them, so that the engine sees a dongle like the others.
 * **Untested on hardware**: checked with generated signals only.
 */
class RtlSdr internal constructor(
    private val native: RtlReceiver,
    private var handle: Long,
    private val log: (String) -> Unit,
    private val clockMs: () -> Long,
) : RawTuner {
    /** This stick can't work with this driver (its tuner chip), however often it is tried. */
    class Unsupported(message: String) : IOException(message)

    override val description: String = native.description(handle)

    /**
     * Whether to feed an active antenna through its cable (4.5 V, on the sticks that can: RTL-SDR Blog V3 and V4…).
     * Asked again and again, so that a change of the setting works at once.
     */
    var antennaPower: () -> Boolean = { false }
    private var fed = false

    private var fic = FicDecoder()                     // the layout of the sub-channels
    private val ficOut = ByteArrayOutputStream()       // read for ourselves while playing, not yet by the engine
    private val buffer = ByteArray(8192)
    private var wanted: Int? = null                    // the sub-channel to play
    private var playing: Subchannel? = null            // as it was started
    private val measured = IntArray(7)
    private var followedAt = Long.MIN_VALUE / 2        // when the ensemble was last there
    private var everFollowed = false

    override fun tune(khz: Int, retries: Boolean): Tuned {
        feed()
        fic = FicDecoder(); ficOut.reset()
        playing = null; everFollowed = false
        val r = native.tune(handle, khz, if (retries) 1500 else 1000)
        passLog()
        if (r < 0) throw gone()
        // the measurement comes with the first FIBs, at the latest with the next frame
        val s = signal
        return Tuned(r == 1, if (r == 1) maxOf(1, s?.bars ?: 1) else 0, details())
    }

    override fun ficRead(): ByteArray? {
        pumpFic()
        if (ficOut.size() == 0) return null
        return ficOut.toByteArray().also { ficOut.reset() }
    }

    /**
     * Decoding needs the sub-channel's place and protection (FIG 0/1), which may not have been read yet: it then starts
     * from [mscRead], and again when the ensemble is rearranged.
     */
    override fun startAudio(subchannel: Int, bitrateKbps: Int) {
        wanted = subchannel
        playing = null
        pumpFic()
        startWanted()
    }

    override fun stopAudio() {
        wanted = null; playing = null
        native.stopAudio(handle)
    }

    override fun mscRead(): ByteArray {
        feed()
        pumpFic()
        startWanted()
        if (playing == null) return EMPTY
        val n = native.readMsc(handle, buffer)
        if (n < 0) throw gone()
        return if (n == 0) EMPTY else buffer.copyOf(n)
    }

    /**
     * From the share of bits received wrong (per 100 000, before the error correction). Measured with generated
     * signals: 1000 at 13 dB, 4700 at 8 to 9 dB, where the first audible errors come, 6600 at 6 dB.
     */
    override val signal: SignalReading?
        get() {
            native.signal(handle, measured)
            val now = clockMs()
            if (measured[0] != 0) { followedAt = now; everFollowed = true }
            // a passing gap is caught up with in a fifth of a second: not "no signal" yet
            val none = !everFollowed || now - followedAt > 800
            val errors = measured[1]
            val bars = if (none) 0 else when { errors <= 500 -> 4; errors <= 2000 -> 3; errors <= 4200 -> 2; errors <= 6000 -> 1; else -> 0 }
            return SignalReading(bars, none, weak = none || errors > 4200, raw = errors)
        }

    override fun close() {
        if (handle == 0L) return
        log("RTL-SDR: closing, ${details()}")
        native.close(handle)
        handle = 0
        passLog()
    }

    // ---------------------------------------------------------------------------------------------------------------

    private fun pumpFic() {
        while (true) {
            val n = native.readFic(handle, buffer)
            if (n < 0) throw gone()
            if (n == 0) return
            fic.feed(buffer, 0, n)
            if (ficOut.size() > FIC_KEPT) ficOut.reset()          // nobody reads it: the newest is worth most
            ficOut.write(buffer, 0, n)
        }
    }

    private fun startWanted() {
        val sc = fic.subchannels[wanted ?: return] ?: return
        val size = sc.sizeCu ?: return
        if (sc == playing) return
        playing = sc
        log("RTL-SDR: sub-channel ${sc.id}, ${sc.startCu} + $size CU, ${sc.protection}")
        val uep = sc.uepIndex
        val ok = if (uep != null) native.startAudio(handle, sc.startCu, size, 2, uep)
                 else native.startAudio(handle, sc.startCu, size, sc.eepOption ?: 0, sc.level)
        if (!ok) passLog()
    }

    private fun feed() {
        val on = antennaPower()
        if (on == fed) return
        fed = on
        native.antennaPower(handle, on)
        passLog()
    }

    private fun details(): String {
        native.signal(handle, measured)
        val (followed, errors, snr, hz, ppm) = measured
        return "followed ${followed != 0}, bit errors ${errors / 1000.0} %, ${snr / 10.0} dB, $hz Hz off, clock ${ppm / 10.0} ppm, " +
            "gain ${if (measured[5] < 0) "automatic" else "${measured[5] / 10.0} dB"}, overruns ${measured[6]}"
    }

    private fun passLog() { native.log().lineSequence().filter { it.isNotBlank() }.forEach(log) }

    private fun gone(): IOException { passLog(); return IOException("RTL-SDR: the dongle doesn't send any more") }

    companion object {
        const val EP_IN = 0x81
        private const val FIC_KEPT = 32 * 12 * 64
        private val EMPTY = ByteArray(0)

        /** USB ids (vendor shl 16 or product) of the sticks with an RTL2832U, from librtlsdr's list. */
        val IDS: Set<Int> = setOf(
            0x0bda2832, 0x0bda2838, 0x04136680, 0x04136f0f, 0x0458707f, 0x0ccd00a9, 0x0ccd00b3, 0x0ccd00b4, 0x0ccd00b5,
            0x0ccd00b7, 0x0ccd00b8, 0x0ccd00b9, 0x0ccd00c0, 0x0ccd00c6, 0x0ccd00d3, 0x0ccd00d7, 0x0ccd00e0, 0x15545020,
            0x15f40131, 0x15f40133, 0x185b0620, 0x185b0650, 0x185b0680, 0x1b80d393, 0x1b80d394, 0x1b80d395, 0x1b80d397,
            0x1b80d398, 0x1b80d39d, 0x1b80d3a4, 0x1b80d3a8, 0x1b80d3af, 0x1b80d3b0, 0x1d191101, 0x1d191102, 0x1d191103,
            0x1d191104, 0x1f4da803, 0x1f4db803, 0x1f4dc803, 0x1f4dd286, 0x1f4dd803,
        )

        /** Loads librtldab.so once; the reason when that fails (an APK without this processor's build). */
        internal val loadError: Throwable? by lazy { runCatching { System.loadLibrary("rtldab") }.exceptionOrNull() }

        fun open(t: Transport, log: (String) -> Unit = {}): RtlSdr {
            loadError?.let { throw Unsupported("RTL-SDR: librtldab.so doesn't load: ${it.message}") }
            return open(RtlNative, t, log) { System.nanoTime() / 1_000_000 }
        }

        internal fun open(native: RtlReceiver, t: Transport, log: (String) -> Unit, clockMs: () -> Long): RtlSdr {
            val fd = (t as? NativeTransport)?.fileDescriptor ?: throw Unsupported("RTL-SDR: this connection has no file descriptor")
            val handle = native.open(fd)
            native.log().lineSequence().filter { it.isNotBlank() }.forEach(log)
            if (handle == -1L) throw Unsupported("RTL-SDR: tuner chip not supported")
            if (handle == 0L) throw IOException("RTL-SDR: the dongle doesn't open")
            return RtlSdr(native, handle, log, clockMs)
        }
    }
}
