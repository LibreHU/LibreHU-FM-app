package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.tuner.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.librehu.dab.rtlsdr.HdTuner
import org.librehu.dab.rtlsdr.RtlHd
import org.librehu.fm.dab.StickReceiver

/**
 * HD Radio (NRSC-5) through an RTL-SDR stick: one thread holds the stick and does what the last request asked
 * ([listen], [play], [rest]). Beside the FM chip, which plays the analogue sound meanwhile. Requests come from the main
 * thread.
 */
class HdRadio(
    private val focus: Focus,
    private val newAudio: () -> AudioOut,
    log: (String) -> Unit,
    threadSetup: () -> Unit = {},
    private val openTuner: (Transport, (String) -> Unit) -> HdTuner = { t, l -> RtlHd.open(t, l) },
    retryMs: Long = 1_000,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
) : StickReceiver("hd-radio", log, threadSetup, retryMs, now) {
    private val _state = MutableStateFlow(HdState())
    val state: StateFlow<HdState> = _state.asStateFlow()

    @Volatile
    private var target: HdTarget? = null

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

    override fun report(trouble: Trouble) {
        _state.value = HdState(unsupported = trouble == Trouble.UNSUPPORTED, failing = trouble == Trouble.FAILING)
    }

    override fun lost() {
        val t = target
        if (t?.program != null) onEnd(t, HdEnd.STICK)
    }

    override fun use(
        stick: Transport,
        held: () -> Boolean,
    ) {
        val session = HdSession(openTuner(stick, log), newAudio(), focus, now, log, { _state.value = it }, { t, why -> onEnd(t, why) })
        try {
            _state.value = HdState(stick = true)
            while (held()) session.step(target)
        } finally {
            session.close()
        }
    }
}
