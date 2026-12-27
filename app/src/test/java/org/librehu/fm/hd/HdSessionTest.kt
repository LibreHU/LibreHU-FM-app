package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.FocusChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.librehu.dab.rtlsdr.HdEvent.Lost
import org.librehu.dab.rtlsdr.HdEvent.Name
import org.librehu.dab.rtlsdr.HdEvent.Service
import org.librehu.dab.rtlsdr.HdEvent.Song
import org.librehu.dab.rtlsdr.HdEvent.Sync
import org.librehu.fm.dab.FakeFocus
import org.librehu.fm.dab.FakeSound

/** The decisions of the receiver, with a scripted station and clock: no stick, no waiting. */
class HdSessionTest {
    private var now = 1_000_000L
    private val calls = ArrayList<String>()
    private val ends = ArrayList<Pair<HdTarget, HdEnd>>()
    private var state = HdState()
    private val tuner = FakeTuner(calls) { now += it }
    private val sound = FakeSound(calls)
    private val focus = FakeFocus(calls)
    private val session = HdSession(tuner, sound, focus, { now }, {}, { state = it }, { t, why -> ends += t to why })
    private var wanted: HdTarget? = null

    private fun run(ms: Long) {
        val end = now + ms
        while (now < end) session.step(wanted)
    }

    private fun listen(khz: Int = 95_100) {
        wanted = HdTarget(khz, null)
        run(50)
    }

    private fun play(
        program: Int,
        khz: Int = 95_100,
    ) = HdTarget(khz, program).also {
        wanted = it
        run(50)
    }

    private fun found() {
        listen()
        tuner.send(Sync, Name("KFRG"), Service(1, 10, false), Service(0, 9, false))
        run(1_100)
    }

    @Test
    fun nothingIsOfferedBeforeAProgramIsAnnounced() {
        listen()
        assertNull(state.offer(951))
        assertTrue(state.searching)
        tuner.send(Sync)
        run(100)
        assertNull("a digital signal alone may carry data only", state.offer(951))
        tuner.send(Service(2, 0, true))
        run(100)
        assertNull("not for everyone", state.offer(951))
        tuner.send(Service(0, 9, false))
        run(100)
        assertEquals("HD1", state.offer(951)?.label)
        assertNull("another frequency by now", state.offer(953))
        assertFalse("no sound while the FM plays", calls.any { it == "focus" || it == "play 0" })
        tuner.send(Lost)
        run(100)
        assertNull(state.offer(951))
    }

    @Test
    fun programsInOrderWithTheirSongs() {
        listen()
        tuner.send(Sync, Song(1, "Song", "Artist", ""), Service(1, 10, false), Service(0, 9, false))
        run(100)
        assertEquals(listOf(HdProgram(0, 9), HdProgram(1, 10, "Song", "Artist")), state.programs)
        assertEquals("Artist – Song", state.programs[1].nowPlaying)
    }

    @Test
    fun aStationWithoutHdIsListenedToNowAndThenOnly() {
        listen()
        run(14_800)
        assertEquals(listOf("tune 95100"), calls)
        run(400)
        assertEquals(listOf("tune 95100", "pause"), calls)
        assertFalse(state.searching)
        run(44_000)
        assertEquals(2, calls.size)
        run(2_000)
        assertEquals(listOf("tune 95100", "pause", "tune 95100"), calls)
        assertTrue(state.searching)
    }

    @Test
    fun aFoundStationStaysReceivedForAnInstantSwitch() {
        found()
        run(300_000)
        play(0)
        assertEquals(listOf("tune 95100", "focus", "silence", "play 0"), calls)
        run(200)
        assertTrue(state.sound)
        assertEquals(0, state.program)
        assertEquals("KFRG", state.name)
        assertEquals(4, state.bars)
    }

    @Test
    fun aShortFadeIsWaitedOut() {
        found()
        play(0)
        run(1_000)
        repeat(5) {
            tuner.send(Lost)
            run(1_800)
            assertEquals("the programs stay on the screen", 2, state.programs.size)
            tuner.send(Sync)
            run(500)
        }
        assertTrue(ends.isEmpty())
        assertTrue(state.sound)
    }

    @Test
    fun aLostSignalGoesBackToFmOnceAfterTwoSeconds() {
        found()
        val t = play(1)
        run(1_000)
        tuner.send(Lost)
        run(1_900)
        assertTrue(ends.isEmpty())
        run(200)
        assertEquals(listOf(t to HdEnd.LOST), ends)
        assertFalse(focus.held)
        assertFalse(state.sound)
        assertNull(state.program)
        tuner.send(Sync)
        run(60_000)
        assertEquals("said once, and nothing plays by itself", 1, ends.size)
        assertFalse(state.sound)
    }

    @Test
    fun tuningAwayDuringAFadeEndsNothing() {
        found()
        play(0)
        tuner.send(Lost)
        run(1_900)
        listen(103_500)
        run(5_000)
        assertTrue(ends.isEmpty())
        assertFalse(focus.held)
        assertEquals("tune 103500", calls.last())
        assertTrue(state.programs.isEmpty())
        assertEquals("", state.name)
    }

    @Test
    fun aProgramThatLeftTheAirGoesBackToFm() {
        found()
        play(1)
        run(1_000)
        tuner.sound = false
        run(7_800)
        assertTrue(ends.isEmpty())
        run(400)
        assertEquals(HdEnd.LOST, ends.single().second)
    }

    @Test
    fun afterAPauseTheFirstSignalMayTakeAWhile() {
        found()
        play(0)
        wanted = null
        run(1_000)
        assertEquals("pause", calls.last())
        assertFalse(focus.held)
        play(0)
        run(8_000)
        assertTrue(ends.isEmpty())
        tuner.send(Sync, Service(0, 9, false))
        run(500)
        assertTrue(state.sound)

        wanted = null
        run(100)
        play(0)
        run(10_100)
        assertEquals(HdEnd.LOST, ends.single().second)
    }

    @Test
    fun anotherProgramKeepsTheFocus() {
        found()
        play(0)
        run(500)
        calls.clear()
        play(1)
        run(500)
        assertEquals(listOf("silence", "play 1"), calls)
        assertEquals(1, state.program)
        assertTrue(state.sound)
    }

    @Test
    fun callsPromptsAndOtherPlayers() {
        found()
        focus.grant = false
        play(0)
        assertEquals("refused", HdEnd.FOCUS, ends.single().second)
        focus.grant = true
        ends.clear()
        val t = play(0)
        focus.change(FocusChange.SILENCE)
        assertEquals(0f, sound.volume)
        focus.change(FocusChange.DUCK)
        assertEquals(0.3f, sound.volume)
        focus.change(FocusChange.RESTORE)
        assertEquals(1f, sound.volume)
        focus.change(FocusChange.SILENCE)
        focus.change(FocusChange.LOST)
        run(100)
        assertEquals(listOf(t to HdEnd.FOCUS), ends)
        play(1)
        assertEquals("not left silent by the last call", 1f, sound.volume)
    }

    @Test
    fun askedAgainAtOnceAfterAnotherPlayerTookTheSound() {
        found()
        play(0)
        run(500)
        focus.change(FocusChange.LOST)
        run(100)
        assertEquals(listOf(HdEnd.FOCUS), ends.map { it.second })
        play(0)
        run(500)
        assertEquals("it plays again", 1, ends.size)
        assertTrue(state.sound)
    }

    @Test
    fun aSignalLostDuringACallWaitsForItsEnd() {
        found()
        play(0)
        run(500)
        focus.change(FocusChange.SILENCE)
        tuner.send(Lost)
        run(60_000)
        assertTrue(ends.isEmpty())
        focus.change(FocusChange.RESTORE)
        run(1_800)
        assertTrue(ends.isEmpty())
        run(400)
        assertEquals(HdEnd.LOST, ends.single().second)
    }

    @Test
    fun nothingWantedNothingReceived() {
        listen()
        wanted = null
        run(120_000)
        assertEquals(listOf("tune 95100", "pause"), calls)
        assertEquals(HdState(stick = true), state)
    }
}
