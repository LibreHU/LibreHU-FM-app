package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.engine.FocusChange
import org.librehu.dab.rtlsdr.HdSignal
import org.librehu.dab.rtlsdr.HdTuner
import kotlin.math.abs

/**
 * What the receiver has to do: [program] null, only find out whether the station is in HD Radio, without a sound. Each
 * request is a new object: what an earlier one leads to is recognised by it and dropped.
 */
class HdTarget(
    val khz: Int,
    val program: Int?,
)

/** Why the sound of a target ended by itself. */
enum class HdEnd {
    /** No digital signal (or no sound of the program) any more: back to FM. */
    LOST,

    /** The stick went away or failed: back to FM. */
    STICK,

    /** Another app has the sound: pause. */
    FOCUS,
}

/**
 * One connection to the stick, driven by its thread through [step] (every [STEP_MS]): tunes, follows what the station
 * sends, plays. Without a digital signal it listens for [LISTEN_MS] and leaves the stick at rest for [REST_MS], since
 * the decoding costs processor time and most stations have none.
 */
internal class HdSession(
    private val tuner: HdTuner,
    private val audio: AudioOut,
    private val focus: Focus,
    private val now: () -> Long,
    private val log: (String) -> Unit,
    private val publish: (HdState) -> Unit,
    private val ended: (HdTarget, HdEnd) -> Unit,
) {
    private var target: HdTarget? = null
    private var station = HdStation()

    /** Tuned frequency, 0: at rest. */
    private var khz = 0

    /** Start of this tuning or of the rest. */
    private var since = 0L

    /** Last time there was something to offer, or a digital signal while playing; and the last sound. */
    private var usefulAt = 0L
    private var soundAt = 0L
    private var locked = false
    private var heard = false

    /** The sound of [target] ended: nothing more until the next one. */
    private var over = false

    @Volatile
    private var focusLost = false

    /** Silenced by a call: a signal lost meanwhile (a car park) is given its time after it, the FM could not start. */
    @Volatile
    private var silenced = false
    private var signal = HdSignal(false, 0.0, 0.0, 0)
    private var measuredAt = 0L
    private var loggedAt = 0L
    private var peak = 0

    fun step(wanted: HdTarget?) {
        if (wanted !== target) change(wanted)
        tuner.await(if (khz == 0) IDLE_MS else STEP_MS)
        val t = target ?: return
        val n = now()
        if (khz == 0) {
            if (!over && t.program == null && n - since >= REST_MS) tune(t.khz)
            return
        }
        receive(n)
        if (t.program != null && !over) play(t, n) else if (n - usefulAt >= LISTEN_MS) rest("nothing in HD Radio")
        measure(t, n)
        report(t, n)
    }

    /** The end of the connection. */
    fun close() {
        silence()
        tuner.close()
    }

    private fun change(to: HdTarget?) {
        val from = target
        // Ended by itself, then asked again: started again even if the request in between was not seen here.
        val restart = over
        target = to
        over = false
        if (from?.program != null && to?.program == null) silence()
        if (to == null) {
            if (khz != 0) rest("not needed")
            station = HdStation()
            publish(HdState(stick = true))
            return
        }
        // The same frequency goes on without a break: the sound starts at once after the offer.
        if (to.khz != khz) {
            if (to.khz != from?.khz) station = HdStation()
            tune(to.khz)
        }
        if (to.program != null && (restart || to.program != from?.program)) start(to)
    }

    private fun tune(to: Int) {
        tuner.tune(to)
        khz = to
        val n = now()
        since = n
        usefulAt = n
        locked = false
        station = station.copy(synced = false)
    }

    private fun rest(why: String) {
        log("${mhz(khz)}: $why, at rest after ${(now() - since) / 1000} s")
        tuner.pause()
        khz = 0
        since = now()
        station = HdStation()
        target?.let { report(it, since) }
    }

    private fun start(t: HdTarget) {
        focusLost = false
        silenced = false
        audio.setLevel(1f)
        val granted =
            focus.request {
                silenced = it == FocusChange.SILENCE
                when (it) {
                    FocusChange.LOST -> focusLost = true
                    FocusChange.SILENCE -> audio.setLevel(0f)
                    FocusChange.DUCK -> audio.setLevel(DUCK_LEVEL)
                    FocusChange.RESTORE -> audio.setLevel(1f)
                }
            }
        if (!granted) return end(t, HdEnd.FOCUS)
        log("${mhz(khz)}: HD${t.program!! + 1} plays")
        val n = now()
        usefulAt = n
        soundAt = n
        heard = false
        peak = 0
        // From one program to another the focus stays: given back, a paused player would start for a moment.
        audio.release()
        tuner.play(t.program)
    }

    private fun silence() {
        tuner.play(null)
        audio.release()
        focus.abandon()
        heard = false
    }

    private fun end(
        t: HdTarget,
        why: HdEnd,
    ) {
        log("${mhz(khz)}: HD${t.program?.plus(1)} ended ($why), ${quality()}")
        over = true
        silence()
        ended(t, why)
    }

    private fun receive(n: Long) {
        for (e in tuner.events()) {
            val before = station
            station = station.with(e)
            if (station.synced && !before.synced) {
                log("${mhz(khz)}: digital signal, ${(n - since) / 100 / 10.0} s after tuning")
                if (!locked) soundAt = n
                locked = true
            } else if (!station.synced && before.synced) {
                log("${mhz(khz)}: digital signal lost, ${quality()}")
            }
            if (station.programs.map { it.id } != before.programs.map { it.id }) log("${mhz(khz)}: ${station.programs.joinToString { it.label }}")
        }
        // While it plays the lock alone counts: the programs were announced before.
        if (station.synced && (station.programs.isNotEmpty() || target?.program != null)) usefulAt = n
        // Gone for longer than a fade: what was announced may be from another station by the next signal.
        if (!station.synced && n - usefulAt >= LOST_MS && station != HdStation()) station = HdStation()
    }

    private fun play(
        t: HdTarget,
        n: Long,
    ) {
        while (true) {
            val pcm = tuner.audio() ?: break
            audio.feedPcm(pcm, HdTuner.SAMPLE_RATE, HdTuner.CHANNELS)
            // One value in eight is enough for a level in the log.
            for (i in 0 until pcm.size - 1 step 16) peak = maxOf(peak, abs((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)))
            soundAt = n
            heard = true
        }
        if (silenced) {
            usefulAt = n
            soundAt = n
        }
        when {
            focusLost -> end(t, HdEnd.FOCUS)
            // A first signal takes several seconds; one that was there and went away is given LOST_MS.
            !station.synced && n - usefulAt >= (if (locked) LOST_MS else FIRST_MS) -> end(t, HdEnd.LOST)
            station.synced && n - soundAt >= NO_SOUND_MS -> end(t, HdEnd.LOST)
        }
    }

    private fun measure(
        t: HdTarget,
        n: Long,
    ) {
        if (khz == 0 || n - measuredAt < MEASURE_MS) return
        measuredAt = n
        signal = tuner.signal()
        if (!station.synced || n - loggedAt < LOG_MS) return
        loggedAt = n
        log("${mhz(khz)}: ${quality()}" + if (t.program != null) ", peak $peak" else "")
        peak = 0
    }

    private fun quality() = "MER ${signal.mer} dB, wrong bits ${"%.5f".format(java.util.Locale.ROOT, signal.ber)}, overruns ${signal.overruns}"

    private fun report(
        t: HdTarget,
        n: Long,
    ) = publish(
        HdState(
            stick = true,
            khz = t.khz,
            searching = khz != 0,
            synced = station.synced,
            name = station.name,
            text = station.message.ifBlank { station.slogan },
            programs = station.programs,
            program = if (over) null else t.program,
            sound = !over && t.program != null && heard && n - soundAt < SOUND_GAP_MS,
            bars = if (station.synced) bars(signal.mer) else 0,
        ),
    )

    companion object {
        const val STEP_MS = 50

        /** At rest: how long a new request may wait. */
        const val IDLE_MS = 150
        const val LISTEN_MS = 15_000L
        const val REST_MS = 45_000L

        /** A signal lost for this long while playing: back to FM. Shorter fades are waited out. */
        const val LOST_MS = 2_000L

        /** Played without a signal yet (after a pause): how long to wait for the first one. */
        const val FIRST_MS = 10_000L

        /** Signal there, but no sound of the program: it has left the air. */
        const val NO_SOUND_MS = 8_000L
        private const val SOUND_GAP_MS = 1_000L
        private const val MEASURE_MS = 1_000L
        private const val LOG_MS = 10_000L
        private const val DUCK_LEVEL = 0.3f

        fun mhz(khz: Int): String = "${khz / 1000}.${khz % 1000 / 100}"

        /** Bars from the modulation error ratio in dB: a recording of a well received station has 13. Estimated, not measured. */
        fun bars(mer: Double): Int = listOf(2.0, 5.0, 8.0, 11.0).count { mer >= it }
    }
}
