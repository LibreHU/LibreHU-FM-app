// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

import io.github.jvspier.dabplay.tuner.NativeTransport
import io.github.jvspier.dabplay.tuner.Transport
import java.io.IOException

/** What an HD Radio station sends beside the sound, in the order received. */
sealed interface HdEvent {
    /** The receiver follows the digital signal of the station. */
    data object Sync : HdEvent

    data object Lost : HdEvent

    /** An audio service announced: [program] 0 = HD1; [type]: programme type; [restricted]: not for everyone. */
    data class Service(val program: Int, val type: Int, val restricted: Boolean) : HdEvent

    data class Name(val text: String) : HdEvent

    data class Slogan(val text: String) : HdEvent

    data class Message(val text: String) : HdEvent

    data class Song(val program: Int, val title: String, val artist: String, val album: String) : HdEvent
}

/** Reception: [mer] of the better sideband in dB, [ber]: share of bits received wrong, [overruns]: samples lost to a slow processor. */
data class HdSignal(val synced: Boolean, val mer: Double, val ber: Double, val overruns: Int)

/** An HD Radio (NRSC-5, FM band) receiver. One thread uses it; no call takes long. */
interface HdTuner {
    val description: String

    /** Listens on [khz] from now on; nothing of an earlier tuning comes out afterwards. */
    fun tune(khz: Int)

    /** Stops the samples (3 MB/s over USB) and the decoding, until [tune]. */
    fun pause()

    /** The program whose sound is wanted (0 = HD1), null: none. */
    fun play(program: Int?)

    /** Waits until something was received, up to [timeoutMs]. Throws when the stick is gone. */
    fun await(timeoutMs: Int)

    fun events(): List<HdEvent>

    /** The next piece of sound ([SAMPLE_RATE], stereo, 16 bits little endian), null when there is none. */
    fun audio(): ByteArray?

    fun signal(): HdSignal

    fun close()

    companion object {
        const val SAMPLE_RATE = 44_100
        const val CHANNELS = 2
    }
}

/**
 * HD Radio with an RTL2832U stick: librtldab.so takes the samples and decodes them with nrsc5. The same stick as
 * [RtlSdr], never at the same time. **Untested on hardware**: checked with a recording of a real station only.
 */
class RtlHd internal constructor(
    private val native: HdReceiver,
    private var handle: Long,
    private val nativeLog: () -> String,
    private val log: (String) -> Unit,
) : HdTuner {
    override val description: String = native.description(handle)
    private val buffer = ByteArray(8192)
    private val measured = IntArray(5)

    override fun tune(khz: Int) {
        if (!native.tune(handle, khz)) throw gone()
        passLog()
    }

    override fun pause() = native.pause(handle)

    override fun play(program: Int?) = native.play(handle, program ?: -1)

    override fun await(timeoutMs: Int) {
        if (!native.await(handle, timeoutMs)) throw gone()
    }

    override fun events(): List<HdEvent> {
        val n = native.events(handle, buffer)
        if (n <= 0) return emptyList()
        passLog()
        return parse(String(buffer, 0, n, Charsets.UTF_8))
    }

    override fun audio(): ByteArray? {
        val n = native.audio(handle, buffer)
        return if (n <= 0) null else buffer.copyOf(n)
    }

    override fun signal(): HdSignal {
        native.signal(handle, measured)
        return HdSignal(measured[0] != 0, maxOf(measured[1], measured[2]) / 10.0, measured[3] / 100_000.0, measured[4])
    }

    override fun close() {
        if (handle == 0L) return
        native.close(handle)
        handle = 0
        passLog()
    }

    private fun passLog() = nativeLog().lineSequence().filter { it.isNotBlank() }.forEach(log)

    private fun gone(): IOException { passLog(); return IOException("HD Radio: the stick doesn't send any more") }

    companion object {
        fun open(t: Transport, log: (String) -> Unit = {}): HdTuner {
            RtlSdr.loadError?.let { throw RtlSdr.Unsupported("RTL-SDR: librtldab.so doesn't load: ${it.message}") }
            return open(HdNative, t, RtlNative::log, log)
        }

        internal fun open(native: HdReceiver, t: Transport, nativeLog: () -> String, log: (String) -> Unit): RtlHd {
            val fd = (t as? NativeTransport)?.fileDescriptor ?: throw RtlSdr.Unsupported("RTL-SDR: this connection has no file descriptor")
            val handle = native.open(fd)
            nativeLog().lineSequence().filter { it.isNotBlank() }.forEach(log)
            if (handle == -1L) throw RtlSdr.Unsupported("RTL-SDR: tuner chip not supported")
            if (handle == 0L) throw IOException("RTL-SDR: the stick doesn't open")
            return RtlHd(native, handle, nativeLog, log)
        }

        /** The receiver's lines (hd_receiver.h, readEvents); what isn't understood is left out. */
        internal fun parse(lines: String): List<HdEvent> =
            lines.split('\n').mapNotNull { line ->
                val f = line.split('\t')
                fun text(i: Int) = f.getOrNull(i).orEmpty().trim()
                fun number(i: Int) = f.getOrNull(i)?.toIntOrNull()
                when (f[0]) {
                    "sync" -> HdEvent.Sync
                    "lost" -> HdEvent.Lost
                    "service" -> number(1)?.let { HdEvent.Service(it, number(2) ?: 0, number(3) != 0) }
                    "name" -> HdEvent.Name(text(1))
                    "slogan" -> HdEvent.Slogan(text(1))
                    "message" -> HdEvent.Message(text(1))
                    "id3" -> number(1)?.let { HdEvent.Song(it, text(2), text(3), text(4)) }
                    else -> null
                }
            }
    }
}
