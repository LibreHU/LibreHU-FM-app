package org.librehu.fm.pmr

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.tuner.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.librehu.dab.rtlsdr.PmrTuner
import org.librehu.dab.rtlsdr.RtlPmr
import org.librehu.fm.dab.StickReceiver

/**
 * The walkie-talkies of the PMR446 band through an RTL-SDR stick, to listen only: one thread holds the stick and does
 * what the last request asked ([play], [rest]). A stick that fails or is plugged in later goes on with it by itself.
 */
class PmrRadio(
    private val focus: Focus,
    private val newAudio: () -> AudioOut,
    log: (String) -> Unit,
    /** The stick's frequency error found last time (0.1 ppm), and the one just found. */
    private val error: () -> Int = { 0 },
    private val measured: (Int) -> Unit = {},
    threadSetup: () -> Unit = {},
    private val openTuner: (Transport, (String) -> Unit) -> PmrTuner = { t, l -> RtlPmr.open(t, l) },
    retryMs: Long = 1_000,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
) : StickReceiver("pmr-radio", log, threadSetup, retryMs, now) {
    private val _state = MutableStateFlow(PmrState())
    val state: StateFlow<PmrState> = _state.asStateFlow()

    @Volatile
    private var target: PmrTarget? = null

    /** Another app has the sound (on the stick's thread): only acted upon if the request [isCurrent]. */
    @Volatile
    var onFocusTaken: (PmrTarget) -> Unit = {}

    fun isCurrent(t: PmrTarget): Boolean = target === t

    /** Listens to a [channel] (1..16), or with 0 to whichever somebody speaks on. */
    fun play(channel: Int) {
        target = PmrTarget(channel)
    }

    /** Silence, and the stick at rest. */
    fun rest() {
        target = null
    }

    override fun report(trouble: Trouble) {
        _state.value = PmrState(unsupported = trouble == Trouble.UNSUPPORTED, failing = trouble == Trouble.FAILING)
    }

    /** Nothing to end: it goes on once the stick is back. */
    override fun lost() = Unit

    override fun use(
        stick: Transport,
        held: () -> Boolean,
    ) {
        val session = PmrSession(openTuner(stick, log), newAudio(), focus, now, log, { _state.value = it }, { onFocusTaken(it) }, error, measured)
        try {
            _state.value = PmrState(stick = true)
            while (held()) session.step(target)
        } finally {
            session.close()
        }
    }
}
