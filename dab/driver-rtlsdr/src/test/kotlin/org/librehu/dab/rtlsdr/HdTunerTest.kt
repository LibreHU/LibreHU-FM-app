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

class HdTunerTest {
    private class Native : HdReceiver {
        val calls = ArrayList<String>()
        var handle = 7L
        var gone = false
        var events = ""
        var sound = ByteArray(0)

        override fun open(fd: Int): Long { calls += "open $fd"; return handle }
        override fun close(handle: Long) { calls += "close $handle" }
        override fun description(handle: Long) = "RTL-SDR R820T"
        override fun tune(handle: Long, khz: Int): Boolean { calls += "tune $khz"; return !gone }
        override fun pause(handle: Long) { calls += "pause" }
        override fun play(handle: Long, program: Int) { calls += "play $program" }
        override fun await(handle: Long, timeoutMs: Int) = !gone
        override fun events(handle: Long, out: ByteArray) = events.toByteArray().also { it.copyInto(out); events = "" }.size
        override fun audio(handle: Long, out: ByteArray) = sound.also { it.copyInto(out); sound = ByteArray(0) }.size
        override fun signal(handle: Long, out: IntArray) { intArrayOf(1, 121, 133, 12, 0).copyInto(out) }
    }

    private object Usb : NativeTransport {
        override val fileDescriptor = 42
        override fun write(endpoint: Int, data: ByteArray, timeoutMs: Int) = error("not used")
        override fun read(endpoint: Int, buffer: ByteArray, timeoutMs: Int) = error("not used")
        override fun close() {}
    }

    private val native = Native()
    private fun stick() = RtlHd.open(native, Usb, { "" }, {})

    @Test fun opensTunesPlaysAndClosesOnce() {
        val t = stick()
        t.tune(95_100); t.play(1); t.play(null); t.pause(); t.close(); t.close()
        assertEquals(listOf("open 42", "tune 95100", "play 1", "play -1", "pause", "close 7"), native.calls)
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
        assertFailsWith<IOException> { t.tune(95_100) }
    }

    @Test fun whatTheStationSends() {
        val t = stick()
        native.events = "sync\t-120\nservice\t0\t1\t0\nservice\t1\t22\t1\nname\tKUT-FM\nslogan\t  \nmessage\tHello\nid3\t1\tTítulo\tArtist\t\nlost\n"
        assertEquals(
            listOf(
                HdEvent.Sync, HdEvent.Service(0, 1, false), HdEvent.Service(1, 22, true), HdEvent.Name("KUT-FM"),
                HdEvent.Slogan(""), HdEvent.Message("Hello"), HdEvent.Song(1, "Título", "Artist", ""), HdEvent.Lost,
            ),
            t.events(),
        )
        assertEquals(emptyList(), t.events())
    }

    @Test fun badLinesAreLeftOut() = assertEquals(listOf(HdEvent.Name("")), RtlHd.parse("\nservice\nservice\tx\t1\t0\nid3\nother\t1\nname"))

    @Test fun soundAndSignal() {
        val t = stick()
        assertNull(t.audio())
        native.sound = byteArrayOf(1, 2, 3, 4)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), t.audio())
        assertEquals(HdSignal(true, 13.3, 0.00012, 0), t.signal())
    }

    /** Through librtldab.so with its made-up stick: host/README.md, HD Radio. Skipped without its recording. */
    @Test fun aRecordedStation() {
        if (System.getenv("RTLDAB_FAKE_DIR")?.let { java.io.File(it, "90500.iq").exists() } != true) return println("no recording: skipped")
        val t = RtlHd.open(Usb) { println(it) }
        val seen = ArrayList<HdEvent>()
        t.tune(90_500)
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end && seen.count { it is HdEvent.Service } < 2) { t.await(100); seen += t.events() }
        assertTrue(HdEvent.Sync in seen)
        assertEquals(listOf(0, 1), seen.filterIsInstance<HdEvent.Service>().map { it.program }.distinct().sorted())
        t.play(1)
        var bytes = 0
        var peak = 0
        val stop = System.currentTimeMillis() + 4_000
        while (System.currentTimeMillis() < stop) {
            t.await(100)
            while (true) {
                val pcm = t.audio() ?: break
                bytes += pcm.size
                for (i in 0 until pcm.size - 1 step 2) peak = maxOf(peak, abs((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)))
            }
        }
        println("$bytes bytes of sound, peak $peak, ${t.signal()}")
        assertTrue(bytes > 2 * 4 * HdTuner.SAMPLE_RATE && peak > 1000)
        t.close()
    }
}
