// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

import io.github.jvspier.dabplay.core.Crc
import io.github.jvspier.dabplay.tuner.NativeTransport
import io.github.jvspier.dabplay.tuner.Transport
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RtlSdrTest {
    private class Native : RtlReceiver {
        val calls = ArrayList<String>()
        var handle = 7L
        var tuneResult = 1
        val fic = ArrayDeque<ByteArray>()
        val msc = ArrayDeque<ByteArray>()
        var signal = intArrayOf(1, 0, 200, 0, 0, 297, 0)
        var gone = false
        var logged = ""

        override fun open(fd: Int): Long { calls += "open $fd"; return handle }
        override fun close(handle: Long) { calls += "close $handle" }
        override fun description(handle: Long) = "RTL-SDR R820T"
        override fun log() = logged.also { logged = "" }
        override fun tune(handle: Long, khz: Int, timeoutMs: Int): Int { calls += "tune $khz"; fic.clear(); return if (gone) -1 else tuneResult }
        private fun next(q: ArrayDeque<ByteArray>, out: ByteArray): Int {
            if (gone) return -1
            val b = q.removeFirstOrNull() ?: return 0
            b.copyInto(out); return b.size
        }
        override fun readFic(handle: Long, out: ByteArray) = next(fic, out)
        override fun readMsc(handle: Long, out: ByteArray) = next(msc, out)
        override fun startAudio(handle: Long, startCu: Int, sizeCu: Int, option: Int, level: Int): Boolean {
            calls += "start $startCu $sizeCu $option $level"; return true
        }
        override fun stopAudio(handle: Long) { calls += "stop" }
        override fun antennaPower(handle: Long, on: Boolean) { calls += "power $on" }
        override fun signal(handle: Long, out: IntArray) { signal.copyInto(out) }
    }

    private object Usb : NativeTransport {
        override val fileDescriptor = 42
        override fun write(endpoint: Int, data: ByteArray, timeoutMs: Int) = error("not used")
        override fun read(endpoint: Int, buffer: ByteArray, timeoutMs: Int) = error("not used")
        override fun close() {}
    }

    private val native = Native()
    private var now = 0L
    private val log = ArrayList<String>()
    private fun dongle() = RtlSdr.open(native, Usb, { log += it }, { now })

    /** A FIB with FIG 0/1 for one sub-channel in the long form (EEP). */
    private fun layout(id: Int, start: Int, size: Int, option: Int, level: Int): ByteArray {
        val fib = ByteArray(32)
        fib[0] = 5; fib[1] = 1                                          // type 0, 5 bytes, extension 1
        fib[2] = (id shl 2 or (start shr 8)).toByte(); fib[3] = start.toByte()
        fib[4] = (0x80 or (option shl 4) or (level shl 2) or (size shr 8)).toByte(); fib[5] = size.toByte()
        fib[6] = 0xFF.toByte()
        val crc = Crc.crc16Ccitt(fib, 0, 30).inv()
        fib[30] = (crc shr 8).toByte(); fib[31] = crc.toByte()
        return fib
    }

    @Test fun opensThroughTheFileDescriptorAndClosesOnce() {
        val d = dongle()
        assertEquals("RTL-SDR R820T", d.description)
        d.close(); d.close()
        assertEquals(listOf("open 42", "close 7"), native.calls)
    }

    @Test fun aTunerItCannotDriveIsNotTriedAgain() {
        native.handle = -1
        native.logged = "RTL-SDR: no supported tuner"
        assertFailsWith<RtlSdr.Unsupported> { dongle() }
        assertEquals(listOf("RTL-SDR: no supported tuner"), log)
        native.handle = 0
        assertFalse(assertFailsWith<IOException> { dongle() } is RtlSdr.Unsupported)
        val plain = object : Transport by Usb {}
        assertFailsWith<RtlSdr.Unsupported> { RtlSdr.open(native, plain, {}, { 0 }) }
    }

    @Test fun startsTheSubchannelOnceItsLayoutIsKnown() {
        val d = dongle()
        d.tune(223_936, true)
        d.startAudio(5, 88)
        assertEquals(0, d.mscRead().size)
        assertFalse(native.calls.any { it.startsWith("start") })
        native.fic += layout(5, 96, 66, option = 0, level = 2)
        native.msc += ByteArray(264) { it.toByte() }
        assertEquals(264, d.mscRead().size)
        assertEquals("start 96 66 0 2", native.calls.last())
        // the engine still gets what was read for our own use
        assertContentEquals(layout(5, 96, 66, 0, 2), d.ficRead())
        assertNull(d.ficRead())
        // the same again: nothing to do; moved: started anew
        native.fic += layout(5, 96, 66, option = 0, level = 2)
        d.mscRead()
        assertEquals(1, native.calls.count { it.startsWith("start") })
        native.fic += layout(5, 200, 66, option = 0, level = 2)
        d.mscRead()
        assertEquals("start 200 66 0 2", native.calls.last())
        d.stopAudio()
        assertEquals(0, d.mscRead().size)
    }

    @Test fun anotherChannelForgetsTheLayout() {
        val d = dongle()
        d.tune(223_936, true)
        native.fic += layout(5, 96, 66, 0, 2)
        d.ficRead()
        d.tune(227_360, true)
        d.startAudio(5, 88)
        assertFalse(native.calls.any { it.startsWith("start") })
    }

    @Test fun barsFollowTheErrors() {
        val d = dongle()
        fun bars(errors: Int): Int { native.signal[1] = errors; return d.signal!!.bars }
        assertEquals(listOf(4, 3, 2, 1, 0), listOf(100, 1000, 3000, 5000, 9000).map(::bars))
        assertTrue(d.signal!!.weak); assertFalse(d.signal!!.none)
        native.signal[0] = 0; native.signal[1] = 0
        now += 500; assertFalse(d.signal!!.none)
        now += 500; assertTrue(d.signal!!.none); assertEquals(0, d.signal!!.bars)
    }

    @Test fun antennaPowerOnlyOnRequest() {
        val d = dongle()
        d.tune(223_936, true); d.mscRead()
        assertFalse(native.calls.any { it.startsWith("power") })
        var on = true
        d.antennaPower = { on }
        d.mscRead(); d.mscRead(); on = false; d.mscRead()
        assertEquals(listOf("power true", "power false"), native.calls.filter { it.startsWith("power") })
    }

    @Test fun aDongleGoneIsAnError() {
        val d = dongle()
        native.gone = true
        assertFailsWith<IOException> { d.tune(223_936, true) }
        assertFailsWith<IOException> { d.ficRead() }
        assertFailsWith<IOException> { d.mscRead() }
    }

    /** Android opens the app for the dongles of this list: it must hold every stick the driver knows. */
    @Test fun theAppsUsbListIsComplete() {
        val xml = java.io.File("../../app/src/main/res/xml/dab_dongles.xml").readText()
        val listed = Regex("""vendor-id="(\d+)" product-id="(\d+)"""").findAll(xml)
            .map { (it.groupValues[1].toInt() shl 16) or it.groupValues[2].toInt() }.toSet()
        assertEquals(emptySet(), RtlSdr.IDS - listed)
    }
}
