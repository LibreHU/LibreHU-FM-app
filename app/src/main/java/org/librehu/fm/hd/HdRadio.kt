package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Dongle
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.engine.UnsupportedDongle
import io.github.jvspier.dabplay.tuner.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.librehu.dab.rtlsdr.HdTuner
import org.librehu.dab.rtlsdr.RtlHd
import org.librehu.dab.rtlsdr.RtlSdr

/**
 * HD Radio (NRSC-5) through an RTL-SDR stick: one thread holds the stick and does what the last request asked
 * ([listen], [play], [rest]). Beside the FM chip, which plays the analogue sound meanwhile. Requests and
 * [attach] / [release] come from the main thread.
 */
class HdRadio(
    private val focus: Focus,
    private val newAudio: () -> AudioOut,
    private val log: (String) -> Unit,
    private val threadSetup: () -> Unit = {},
    private val openTuner: (Transport, (String) -> Unit) -> HdTuner = { t, l -> RtlHd.open(t, l) },
    private val retryMs: Long = 1_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val _state = MutableStateFlow(HdState())
    val state: StateFlow<HdState> = _state.asStateFlow()

    @Volatile
    private var target: HdTarget? = null

    @Volatile
    private var device: Dongle? = null
    private var thread: Thread? = null

    /** The sound of a request ended by itself (on the stick's thread): only acted upon if it [isCurrent]. */
    @Volatile
    var onEnd: (HdTarget, HdEnd) -> Unit = { _, _ -> }

    fun isCurrent(t: HdTarget): Boolean = target === t

    /** Finds out, without a sound, whether the station on [khz] is in HD Radio. */
    fun listen(khz: Int) {
        val t = target
        if (t == null || t.khz != khz || t.program != null) target = HdTarget(khz, null)
    }

    fun play(
        khz: Int,
        program: Int,
    ) {
        val t = HdTarget(khz, program)
        target = t
        // A stick opened just now for this, and given up before the request came.
        if (_state.value.unsupported) onEnd(t, HdEnd.STICK)
    }

    /** Silence, and the stick at rest. */
    fun rest() {
        target = null
    }

    fun attach(dongle: Dongle) {
        if (thread?.isAlive == true && device?.name == dongle.name) return
        val old = release()
        device = dongle
        thread =
            Thread({
                old?.join(CLOSE_MS)
                run(dongle)
            }, "hd-radio").apply {
                isDaemon = true
                start()
            }
    }

    /** Gives the stick up. The thread to wait for before anything else opens it. */
    fun release(): Thread? {
        device = null
        // Its thread is over (an unknown tuner): what it said goes with the stick.
        if (thread?.isAlive != true) _state.value = HdState()
        return thread
    }

    /** Unplugged: the thread may end without an error, so the end of the sound is said here. */
    fun detached(name: String?) {
        if (device == null || (name != null && name != device?.name)) return
        val t = target
        release()
        if (t?.program != null) onEnd(t, HdEnd.STICK)
    }

    private fun run(dongle: Dongle) {
        threadSetup()
        log("stick: ${dongle.details}")
        var failures = 0
        while (device === dongle) {
            val opened = now()
            try {
                connection(dongle)
            } catch (e: Exception) {
                val unsupported = e is RtlSdr.Unsupported || e is UnsupportedDongle
                log("stick: ${e.message}")
                val ours = device === dongle
                // Before the request is looked at: one made meanwhile sees this state ([play]).
                if (ours) _state.value = HdState(unsupported = unsupported, failing = !unsupported)
                val t = target
                if (t?.program != null) onEnd(t, HdEnd.STICK)
                if (!ours) break
                if (unsupported) return // trying again won't change what it is
                failures = if (now() - opened > STEADY_MS) 0 else failures + 1
                pause(retryMs shl minOf(failures, 3), dongle)
            }
        }
        _state.value = HdState()
    }

    private fun connection(dongle: Dongle) {
        val conn = dongle.open()
        try {
            val session = HdSession(openTuner(conn.transport, log), newAudio(), focus, now, log, { _state.value = it }, { t, why -> onEnd(t, why) })
            try {
                _state.value = HdState(stick = true)
                while (device === dongle) session.step(target)
            } finally {
                session.close()
            }
        } finally {
            conn.close()
        }
    }

    private fun pause(
        ms: Long,
        dongle: Dongle,
    ) {
        val end = now() + ms
        while (device === dongle && now() < end) Thread.sleep(20)
    }

    private companion object {
        /** Longest wait for the last user of the stick to close it. */
        const val CLOSE_MS = 3_000L

        /** A connection that lasted this long worked. */
        const val STEADY_MS = 30_000L
    }
}
