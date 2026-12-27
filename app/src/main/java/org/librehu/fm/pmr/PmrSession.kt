package org.librehu.fm.pmr

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.engine.FocusChange
import org.librehu.dab.rtlsdr.PmrSignal
import org.librehu.dab.rtlsdr.PmrTuner

/** What to listen to: a [channel] (1..16), 0 for all. Each request is a new object, so that a later one is told apart. */
class PmrTarget(
    val channel: Int,
)

/**
 * One connection to the stick, driven by its thread through [step]: starts and stops the receiver, passes its sound on
 * and says who speaks. Nothing is recorded. [error] / [measured]: the stick's frequency error, kept for the next time.
 */
internal class PmrSession(
    private val tuner: PmrTuner,
    private val audio: AudioOut,
    private val focus: Focus,
    private val now: () -> Long,
    private val log: (String) -> Unit,
    private val publish: (PmrState) -> Unit,
    private val focusTaken: (PmrTarget) -> Unit,
    private val error: () -> Int,
    private val measured: (Int) -> Unit,
) {
    private var target: PmrTarget? = null
    private var playing = false

    @Volatile
    private var focusLost = false
    private var last = PmrSignal()
    private var bars = 0
    private var barsAt = 0L

    /** For the log, once it stops: how many calls, how long in all, how strong. Neither when nor on which channel. */
    private var calls = 0
    private var callsMs = 0L
    private var callAt = 0L
    private var weakest = 0.0
    private var strongest = 0.0

    fun step(wanted: PmrTarget?) {
        if (wanted !== target) change(wanted)
        tuner.await(if (playing) STEP_MS else IDLE_MS)
        val t = target
        if (!playing || t == null) return
        while (true) audio.feedPcm(tuner.audio() ?: break, PmrTuner.SAMPLE_RATE, 1)
        if (focusLost) {
            stop()
            focusTaken(t)
        } else {
            report(tuner.signal())
        }
    }

    /** The end of the connection. */
    fun close() {
        audio.release()
        focus.abandon()
        tuner.close()
    }

    private fun change(to: PmrTarget?) {
        target = to
        if (to == null) {
            if (playing) stop()
        } else if (playing || takeFocus()) {
            if (!playing) log("on")
            playing = true
            tuner.play(to.channel, error())
        } else {
            focusTaken(to)
        }
    }

    private fun takeFocus(): Boolean {
        focusLost = false
        audio.setLevel(1f)
        return focus.request {
            when (it) {
                FocusChange.LOST -> focusLost = true
                FocusChange.SILENCE -> audio.setLevel(0f)
                FocusChange.DUCK -> audio.setLevel(DUCK_LEVEL)
                FocusChange.RESTORE -> audio.setLevel(1f)
            }
        }
    }

    private fun stop() {
        playing = false
        tuner.pause()
        audio.release()
        focus.abandon()
        follow(PmrSignal(), now())
        log("off: $calls calls, ${callsMs / 1000} s, $weakest to $strongest dB")
        calls = 0
        callsMs = 0
        publish(PmrState(stick = true))
    }

    private fun report(s: PmrSignal) {
        val n = now()
        if (s.stations > 0 && s.listening && !last.listening) measured(s.error)
        if (s.channel != last.channel) barsAt = n - BARS_MS
        // Not at each reading: a moving walkie-talkie fades many times a second.
        if (n - barsAt >= BARS_MS) {
            bars = if (s.channel > 0) bars(s.snr) else 0
            barsAt = n
        }
        follow(s, n)
        publish(PmrState(stick = true, listening = s.listening, busy = s.busy, channel = s.channel, bars = bars))
    }

    private fun follow(
        s: PmrSignal,
        n: Long,
    ) {
        if (s.channel != last.channel) {
            if (last.channel > 0) callsMs += n - callAt
            callAt = n
            if (s.channel > 0) calls++
            if (s.channel > 0 && calls == 1) {
                weakest = s.snr
                strongest = s.snr
            }
        }
        if (s.channel > 0) {
            weakest = minOf(weakest, s.snr)
            strongest = maxOf(strongest, s.snr)
        }
        last = s
    }

    companion object {
        const val STEP_MS = 50

        /** Paused: how long a new request may wait. */
        const val IDLE_MS = 100
        private const val BARS_MS = 500L
        private const val DUCK_LEVEL = 0.3f

        /** Bars from the signal over the noise in dB: a call begins at 8. Estimated, not measured. */
        fun bars(snr: Double): Int = 1 + listOf(13.0, 20.0, 27.0).count { snr >= it }
    }
}
