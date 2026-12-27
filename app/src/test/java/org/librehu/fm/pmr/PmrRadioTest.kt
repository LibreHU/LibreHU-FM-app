package org.librehu.fm.pmr

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.librehu.dab.rtlsdr.RtlSdr
import org.librehu.fm.dab.FakeFocus
import org.librehu.fm.dab.FakeSound
import org.librehu.fm.dab.FakeStick
import java.io.File
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The walkie-talkies and the stick: it may come, fail, go and come back while they are listened to. */
class PmrRadioTest {
    private val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val open = AtomicInteger()
    private val tuners = CopyOnWriteArrayList<FakePmr>()
    private val log = CopyOnWriteArrayList<String>()

    @Volatile
    private var error = 0
    private var unsupported = false
    private val radio =
        PmrRadio(FakeFocus(calls), { FakeSound(calls, 24_000, 1) }, { log += it }, { error }, { error = it }, retryMs = 50, openTuner = { _, _ ->
            if (unsupported) throw RtlSdr.Unsupported("tuner")
            FakePmr(calls) { Thread.sleep(2) }.also { tuners += it }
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
    fun askedForBeforeTheStickIsThere() {
        radio.play(3)
        assertEquals(PmrState(), radio.state.value)
        radio.attach(FakeStick(open))
        await("listening") { radio.state.value.listening }
        assertEquals(listOf("focus", "play 3, error 0"), calls.toList())
        assertEquals("kept for the next time", 380, error)
    }

    @Test
    fun aStickThatFailsGoesOnByItself() {
        radio.attach(FakeStick(open))
        radio.play(0)
        await("listening") { radio.state.value.listening }
        tuners[0].gone = true
        await("back") { tuners.size == 2 && radio.state.value.listening }
        assertEquals("play 0, error 380", calls.last { it.startsWith("play") })
    }

    @Test
    fun unpluggedThenPluggedIn() {
        radio.attach(FakeStick(open))
        radio.play(7)
        await("listening") { radio.state.value.listening }
        radio.detached("another")
        assertTrue(radio.state.value.stick)
        radio.detached("usb1")
        await("closed") { radio.state.value == PmrState() && open.get() == 0 }
        radio.attach(FakeStick(open, "usb2"))
        await("the same channel again") { radio.state.value.listening && calls.count { it.startsWith("play 7") } == 2 }
    }

    @Test
    fun stoppedWhileTheStickIsAway() {
        radio.play(7)
        radio.rest()
        radio.attach(FakeStick(open))
        await("open") { radio.state.value.stick }
        Thread.sleep(30)
        assertEquals(emptyList<String>(), calls.toList())
    }

    @Test
    fun anUnknownTunerIsTriedOnce() {
        unsupported = true
        radio.attach(FakeStick(open))
        await("said") { radio.state.value.unsupported }
        Thread.sleep(200)
        assertEquals(1, log.count { it == "stick: tuner" })
        radio.detached("usb1")
        assertEquals("gone with the stick", PmrState(), radio.state.value)
    }

    @Test
    fun anOldRequestIsNotTheCurrentOne() {
        val focus = FakeFocus(calls).apply { grant = false }
        var seen: PmrTarget? = null
        val r = PmrRadio(focus, { FakeSound(calls, 24_000, 1) }, { log += it }, openTuner = { _, _ -> FakePmr(calls) { Thread.sleep(2) } })
        r.onFocusTaken = { seen = it }
        r.attach(FakeStick(open))
        r.play(1)
        await("refused") { seen != null }
        assertTrue(r.isCurrent(seen!!))
        r.play(1)
        assertTrue("asked again", !r.isCurrent(seen!!))
        r.release()!!.join(2_000)
    }

    /** librtldab.so with its made-up stick and talkies: dab/driver-rtlsdr/host/README.md. Skipped without it. */
    @Test
    fun madeUpTalkies() {
        assumeTrue(System.getenv("RTLDAB_FAKE_DIR")?.let { d -> File(d).list { _, n -> n.startsWith("446") }?.isNotEmpty() } == true)
        val sound = FakeSound(calls, 24_000, 1)
        val real = PmrRadio(FakeFocus(calls), { sound }, { println(it) }, { error }, { error = it })
        real.play(0)
        real.attach(FakeStick(open))
        val heard = LinkedHashSet<Int>()
        val end = System.currentTimeMillis() + 15_000
        while (heard.size < 2 && System.currentTimeMillis() < end) {
            real.state.value.channel.takeIf { it > 0 }?.let(heard::add)
            Thread.sleep(5)
        }
        println("$heard, error $error, ${sound.fed} pieces, ${real.state.value}")
        real.release()!!.join(3_000)
        assertEquals(2, heard.size)
        assertTrue("$error", error in 330..430)
        assertTrue(sound.fed > 0)
        assertEquals(PmrState(), real.state.value)
    }
}
