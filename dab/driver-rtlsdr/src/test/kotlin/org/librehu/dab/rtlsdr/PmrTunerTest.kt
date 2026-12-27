// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

import io.github.jvspier.dabplay.tuner.NativeTransport
import java.io.IOException
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PmrTunerTest {
    private class Native : PmrReceiver {
        val calls = ArrayList<String>()
        var handle = 7L
        var gone = false
        var sound = ByteArray(0)
        var signal = intArrayOf(0, 0, -1, 0, 0, 0, 0)

        override fun open(fd: Int): Long { calls += "open $fd"; return handle }
        override fun close(handle: Long) { calls += "close $handle" }
        override fun description(handle: Long) = "RTL-SDR R820T"
        override fun play(handle: Long, channel: Int, tenths: Int): Boolean { calls += "play $channel $tenths"; return !gone }
        override fun pause(handle: Long) { calls += "pause" }
        override fun await(handle: Long, timeoutMs: Int) = !gone
        override fun audio(handle: Long, out: ByteArray) = sound.also { it.copyInto(out); sound = ByteArray(0) }.size
        override fun signal(handle: Long, out: IntArray) { signal.copyInto(out) }
    }

    private object Usb : NativeTransport {
        override val fileDescriptor = 42
        override fun write(endpoint: Int, data: ByteArray, timeoutMs: Int) = error("not used")
        override fun read(endpoint: Int, buffer: ByteArray, timeoutMs: Int) = error("not used")
        override fun close() {}
    }

    private val native = Native()
    private fun stick() = RtlPmr.open(native, Usb, { "" }, {})

    @Test fun opensPlaysAndClosesOnce() {
        val t = stick()
        t.play(PmrTuner.ALL, 125); t.play(16, -3); t.pause(); t.close(); t.close()
        assertEquals(listOf("open 42", "play -1 125", "play 15 -3", "pause", "close 7"), native.calls)
    }

    @Test fun aStickItCannotUse() {
        native.handle = -1
        assertFailsWith<RtlSdr.Unsupported> { stick() }
        native.handle = 0
        assertFailsWith<IOException> { stick() }
    }

    @Test fun aStickPulledOut() {
        val t = stick()
        native.gone = true
        assertFailsWith<IOException> { t.await(10) }
        assertFailsWith<IOException> { t.play(1, 0) }
    }

    @Test fun soundAndSignal() {
        val t = stick()
        assertNull(t.audio())
        native.sound = byteArrayOf(1, 2, 3, 4)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), t.audio())
        assertEquals(PmrSignal(), t.signal())
        native.signal = intArrayOf(1, 0x8005, 2, 234, 381, 3, 1)
        assertEquals(PmrSignal(true, setOf(1, 3, 16), 3, 23.4, 381, 3, 1), t.signal())
    }

    @Test fun theChannels() {
        assertEquals(446_006_250, PmrTuner.hz(1))
        assertEquals(446_093_750, PmrTuner.hz(8))
        assertEquals(446_193_750, PmrTuner.hz(16))
    }

    /** Through librtldab.so with its made-up stick and the talkies of host/pmr_test. Skipped without its samples. */
    @Test fun madeUpTalkies() {
        if (System.getenv("RTLDAB_FAKE_DIR")?.let { java.io.File(it, "446350.iq").exists() } != true) return println("no samples: skipped")
        val t = RtlPmr.open(Usb) { println(it) }
        val heard = LinkedHashSet<Int>()
        var bytes = 0
        var peak = 0
        t.play(PmrTuner.ALL, 0)
        val end = System.currentTimeMillis() + 14_000
        while (System.currentTimeMillis() < end && 8 !in heard) {
            t.await(50)
            while (true) {
                val pcm = t.audio() ?: break
                bytes += pcm.size
                for (i in 0 until pcm.size - 1 step 2) peak = maxOf(peak, abs((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)))
            }
            t.signal().channel.let { if (it > 0) heard += it }
        }
        println("$bytes bytes of sound, peak $peak, heard $heard, ${t.signal()}")
        assertEquals(listOf(3, 8), heard.toList())
        assertTrue(peak > 3000 && abs(t.signal().error - 380) < 30)
        t.close()
    }
}
