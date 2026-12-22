package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.Dongle
import io.github.jvspier.dabplay.engine.DongleKind
import io.github.jvspier.dabplay.engine.OpenDongle
import io.github.jvspier.dabplay.tuner.NativeTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.librehu.dab.rtlsdr.RtlSdr
import java.io.File
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The thread that holds the stick: opening, handing over, failures. */
class HdRadioTest {
    private val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val open = AtomicInteger()
    private val tuners = CopyOnWriteArrayList<FakeTuner>()
    private val ends = CopyOnWriteArrayList<HdEnd>()
    private val log = CopyOnWriteArrayList<String>()

    private inner class Stick(
        override val name: String = "usb1",
    ) : Dongle {
        override val kind = DongleKind.RTLSDR

        override fun open(): OpenDongle {
            assertEquals("opened twice at once", 1, open.incrementAndGet())
            return object : OpenDongle {
                override val transport =
                    object : NativeTransport {
                        override val fileDescriptor = 1

                        override fun write(
                            endpoint: Int,
                            data: ByteArray,
                            timeoutMs: Int,
                        ) = error("not used")

                        override fun read(
                            endpoint: Int,
                            buffer: ByteArray,
                            timeoutMs: Int,
                        ) = error("not used")

                        override fun close() {}
                    }

                override fun close() {
                    open.decrementAndGet()
                }
            }
        }
    }

    private var unsupported = false
    private val radio =
        HdRadio(FakeFocus(calls), { FakeSound(calls) }, { log += it }, retryMs = 50, openTuner = { _, _ ->
            if (unsupported) throw RtlSdr.Unsupported("tuner")
            FakeTuner(calls) { Thread.sleep(2) }.also { tuners += it }
        })

    private fun await(
        what: String,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            if (System.currentTimeMillis() > end) fail("$what: ${radio.state.value}, $calls, $log")
            Thread.sleep(2)
        }
    }

    @After
    fun stop() {
        radio.release()?.join(2_000)
        assertEquals("left open", 0, open.get())
    }

    @Test
    fun aRequestMadeBeforeTheStickIsThere() {
        radio.listen(95_100)
        radio.attach(Stick())
        await("tuned") { "tune 95100" in calls }
        assertTrue(radio.state.value.stick)
        radio.attach(Stick())
        Thread.sleep(50)
        assertEquals("the same stick again changes nothing", 1, tuners.size)
    }

    @Test
    fun givenUpAndTakenAgain() {
        repeat(20) { i ->
            radio.attach(Stick("usb$i"))
            if (i % 3 == 0) Thread.sleep(5)
            radio.release()
        }
        radio.attach(Stick("last"))
        await("open") { radio.state.value.stick }
        radio.release()!!.join(2_000)
        assertEquals(0, open.get())
        assertEquals(HdState(), radio.state.value)
        assertEquals(tuners.size, calls.count { it == "close" })
    }

    /** One radio at a time: closed while FM plays, opened by the request itself, closed again when FM is back. */
    @Test
    fun wokenToPlayThenAsleepAgain() {
        radio.attach(Stick())
        radio.listen(95_100)
        await("listening") { "tune 95100" in calls }
        radio.release()!!.join(2_000)
        assertEquals("the tuner is off", listOf("close"), calls.takeLast(1))
        assertEquals(HdState(), radio.state.value)
        calls.clear()
        radio.attach(Stick())
        radio.play(95_100, 0)
        await("playing") { "play 0" in calls }
        assertEquals("tune 95100", calls.first { it.startsWith("tune") })
        radio.release()
        radio.rest()
        await("closed") { calls.lastOrNull() == "close" && !radio.state.value.stick }
    }

    /** Opened for the request itself, given up before it came: said all the same, or the radio would stay silent. */
    @Test
    fun anUnknownTunerFoundBeforeTheRequest() {
        unsupported = true
        radio.onEnd = { _, why -> ends += why }
        radio.attach(Stick())
        await("given up") { radio.state.value.unsupported }
        radio.play(95_100, 0)
        await("said") { HdEnd.STICK in ends }
    }

    @Test
    fun aStickPulledOutWhilePlaying() {
        radio.onEnd = { t, why -> if (radio.isCurrent(t)) ends += why }
        radio.attach(Stick())
        radio.play(95_100, 0)
        await("playing") { "play 0" in calls }
        tuners[0].gone = true
        await("said") { ends.isNotEmpty() }
        assertEquals(HdEnd.STICK, ends[0])
        radio.rest()
        await("opened again") { tuners.size == 2 && radio.state.value.stick }
        assertFalse(radio.state.value.failing)
        radio.detached("another")
        Thread.sleep(20)
        assertTrue(radio.state.value.stick)
        radio.detached("usb1")
        await("closed") { !radio.state.value.stick }
    }

    @Test
    fun anUnknownTunerIsTriedOnce() {
        unsupported = true
        radio.attach(Stick())
        await("said") { radio.state.value.unsupported }
        Thread.sleep(200)
        assertEquals(1, log.count { it == "stick: tuner" })
        radio.detached("usb1")
        assertEquals("gone with the stick", HdState(), radio.state.value)
    }

    @Test
    fun unpluggedBeforeAnyUsbError() {
        radio.onEnd = { t, why -> if (radio.isCurrent(t)) ends += why }
        radio.attach(Stick())
        radio.play(95_100, 0)
        await("playing") { "play 0" in calls }
        radio.detached("usb1")
        assertEquals(listOf(HdEnd.STICK), ends)
        radio.detached("usb1")
        assertEquals("said once", 1, ends.size)
        await("closed") { !radio.state.value.stick }
    }

    @Test
    fun anOldRequestIsNotTheCurrentOne() {
        var seen: HdTarget? = null
        radio.onEnd = { t, _ -> seen = t }
        radio.attach(Stick())
        radio.play(95_100, 0)
        await("playing") { "play 0" in calls }
        tuners[0].gone = true
        await("said") { seen != null }
        assertTrue(radio.isCurrent(seen!!))
        radio.listen(95_100)
        assertFalse(radio.isCurrent(seen!!))
        radio.play(95_100, 0)
        assertFalse("the same program asked again is a new request", radio.isCurrent(seen!!))
    }

    /** librtldab.so with its made-up stick and a real station: dab/driver-rtlsdr/host/README.md. Skipped without it. */
    @Test
    fun aRecordedStation() {
        assumeTrue(System.getenv("RTLDAB_FAKE_DIR")?.let { File(it, "90500.iq").exists() } == true)
        val sound = FakeSound(calls)
        val real = HdRadio(FakeFocus(calls), { sound }, { println(it) })
        real.onEnd = { t, why -> if (real.isCurrent(t)) ends += why }

        fun until(
            what: String,
            ms: Long,
            cond: () -> Boolean,
        ) {
            val t = System.currentTimeMillis()
            while (!cond()) {
                if (System.currentTimeMillis() - t > ms) fail("$what: ${real.state.value}")
                Thread.sleep(10)
            }
            println("$what after ${System.currentTimeMillis() - t} ms")
        }
        real.attach(Stick())
        real.listen(90_500)
        until("offer", 15_000) { real.state.value.offer(905) != null && real.state.value.programs.size == 2 }
        assertEquals(0, sound.fed)
        real.play(90_500, 0)
        until("sound of HD1", 3_000) { real.state.value.sound }
        Thread.sleep(3_000)
        real.play(90_500, 1)
        until("sound of HD2", 3_000) { real.state.value.sound && real.state.value.program == 1 }
        assertTrue(ends.isEmpty())
        // A frequency with noise only: nothing there, and no sound.
        real.listen(95_100)
        val fed = sound.fed
        Thread.sleep(500)
        assertTrue(sound.fed - fed <= 1)
        assertTrue(real.state.value.programs.isEmpty())
        real.play(90_500, 0)
        until("sound after tuning", 9_000) { real.state.value.sound }
        println(real.state.value)
        real.release()!!.join(3_000)
        assertEquals(HdState(), real.state.value)
    }
}
