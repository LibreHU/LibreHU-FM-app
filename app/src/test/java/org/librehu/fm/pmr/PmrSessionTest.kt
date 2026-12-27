package org.librehu.fm.pmr

import io.github.jvspier.dabplay.engine.FocusChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.librehu.dab.rtlsdr.PmrSignal
import org.librehu.fm.dab.FakeFocus
import org.librehu.fm.dab.FakeSound

class PmrSessionTest {
    private val calls = ArrayList<String>()
    private val log = ArrayList<String>()
    private var time = 0L
    private var state = PmrState()
    private val taken = ArrayList<PmrTarget>()
    private var error = 250
    private val measured = ArrayList<Int>()
    private val tuner = FakePmr(calls) { time += it }
    private val sound = FakeSound(calls, rate = 24_000, channels = 1)
    private val focus = FakeFocus(calls)
    private val session =
        PmrSession(tuner, sound, focus, { time }, { log += it }, { state = it }, { taken += it }, { error }, { measured += it })

    private fun quiet() = PmrSignal(listening = true, stations = 3, error = 380)

    private fun call(
        channel: Int,
        snr: Double = 25.0,
        busy: Set<Int> = setOf(channel),
    ) = quiet().copy(channel = channel, busy = busy, snr = snr)

    @Test
    fun atRestNothingIsHeldAndNothingPlays() {
        repeat(3) { session.step(null) }
        assertEquals(emptyList<String>(), calls)
        assertEquals(0, sound.fed)
        assertEquals("a request doesn't wait long", 3L * PmrSession.IDLE_MS, time)
    }

    @Test
    fun listensThenStops() {
        val t = PmrTarget(0)
        session.step(t)
        assertEquals(listOf("focus", "play 0, error 250"), calls)
        assertEquals(PmrState(stick = true, listening = true), state)
        assertEquals("the error just measured is kept once", listOf(380), measured)
        session.step(t)
        assertEquals(2, sound.fed)
        assertEquals(1, measured.size)
        calls.clear()
        session.step(null)
        assertEquals(listOf("pause", "silence", "focus back"), calls)
        assertEquals(PmrState(stick = true), state)
        session.step(null)
        assertEquals(2, sound.fed)
    }

    @Test
    fun whileTheErrorIsMeasuredNobodyIsHeard() {
        tuner.say = PmrSignal()
        val t = PmrTarget(0)
        session.step(t)
        assertFalse(state.listening)
        tuner.say = PmrSignal(listening = true, stations = 0, error = 250)
        session.step(t)
        assertTrue(state.listening)
        assertEquals("no station to measure with: nothing new", emptyList<Int>(), measured)
    }

    @Test
    fun saysWhoSpeaks() {
        val t = PmrTarget(0)
        session.step(t)
        tuner.say = call(8, busy = setOf(3, 8))
        session.step(t)
        assertEquals(PmrState(stick = true, listening = true, busy = setOf(3, 8), channel = 8, bars = 3), state)
        // The bars don't follow each fading.
        tuner.say = call(8, snr = 9.0)
        session.step(t)
        assertEquals(3, state.bars)
        repeat(10) { session.step(t) }
        assertEquals(1, state.bars)
        tuner.say = quiet()
        session.step(t)
        assertEquals(PmrState(stick = true, listening = true), state)
        tuner.say = call(3, snr = 12.0)
        repeat(20) { session.step(t) }
        session.step(null)
        assertEquals("neither the channels nor the hours", listOf("on", "off: 2 calls, 1 s, 9.0 to 25.0 dB"), log)
        session.step(PmrTarget(0))
        session.step(null)
        assertEquals("off: 1 calls, 0 s, 12.0 to 12.0 dB", log.last())
    }

    @Test
    fun anotherChannelKeepsTheSoundGoing() {
        session.step(PmrTarget(0))
        calls.clear()
        error = 380
        session.step(PmrTarget(5))
        assertEquals(listOf("play 5, error 380"), calls)
    }

    @Test
    fun aCallOrTheGuidanceOverIt() {
        val t = PmrTarget(1)
        session.step(t)
        focus.change(FocusChange.DUCK)
        assertTrue(sound.volume in 0.1f..0.5f)
        focus.change(FocusChange.SILENCE)
        assertEquals(0f, sound.volume)
        focus.change(FocusChange.RESTORE)
        assertEquals(1f, sound.volume)
        session.step(t)
        assertEquals(emptyList<PmrTarget>(), taken)
        focus.change(FocusChange.LOST)
        session.step(t)
        assertEquals(listOf(t), taken)
        assertEquals(PmrState(stick = true), state)
        calls.clear()
        session.step(t)
        assertEquals("over until asked again", emptyList<String>(), calls)
        session.step(PmrTarget(1))
        assertEquals(listOf("focus", "play 1, error 250"), calls)
    }

    @Test
    fun noFocusNoSound() {
        focus.grant = false
        val t = PmrTarget(1)
        session.step(t)
        assertEquals(listOf(t), taken)
        assertEquals(0, sound.fed)
        assertEquals(listOf("focus"), calls)
    }

    @Test
    fun closing() {
        session.step(PmrTarget(0))
        calls.clear()
        session.close()
        assertEquals(listOf("silence", "focus back", "close"), calls)
    }

    @Test
    fun signalBars() = assertEquals(listOf(1, 1, 2, 3, 4), listOf(8.0, 12.9, 13.0, 20.0, 30.3).map(PmrSession::bars))
}
