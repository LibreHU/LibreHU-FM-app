package org.librehu.fm.dab

import io.github.jvspier.dabplay.engine.Dongle
import io.github.jvspier.dabplay.engine.UnsupportedDongle
import io.github.jvspier.dabplay.tuner.Transport
import org.librehu.dab.rtlsdr.RtlSdr

/**
 * A receiver of its own behind the RTL-SDR stick, beside the DAB+ engine (HD Radio, PMR446): one thread opens the
 * stick, uses it until it is given up, and tries again when it fails. [attach], [release] and [detached] come from the
 * main thread.
 */
abstract class StickReceiver(
    private val threadName: String,
    protected val log: (String) -> Unit,
    private val threadSetup: () -> Unit,
    private val retryMs: Long,
    protected val now: () -> Long,
) {
    /** What the screens are told when no connection is there to tell it. */
    protected enum class Trouble { NONE, FAILING, UNSUPPORTED }

    @Volatile
    private var device: Dongle? = null
    private var thread: Thread? = null

    /** Uses the stick (on its thread) as long as [held]; an exception: it failed. */
    protected abstract fun use(
        stick: Transport,
        held: () -> Boolean,
    )

    protected abstract fun report(trouble: Trouble)

    /** The stick failed or was unplugged: the sound that came from it is over. */
    protected abstract fun lost()

    fun attach(dongle: Dongle) {
        if (thread?.isAlive == true && device?.name == dongle.name) return
        val old = release()
        device = dongle
        thread =
            Thread({
                old?.join(CLOSE_MS)
                run(dongle)
            }, threadName).apply {
                isDaemon = true
                start()
            }
    }

    /** Gives the stick up. The thread to wait for before anything else opens it. */
    fun release(): Thread? {
        device = null
        // Its thread is over (an unknown tuner): what it said goes with the stick.
        if (thread?.isAlive != true) report(Trouble.NONE)
        return thread
    }

    /** Unplugged: the thread may end without an error, so the end of the sound is said here. */
    fun detached(name: String?) {
        if (device == null || (name != null && name != device?.name)) return
        release()
        lost()
    }

    private fun run(dongle: Dongle) {
        threadSetup()
        log("stick: ${dongle.details}")
        var failures = 0
        while (device === dongle) {
            val opened = now()
            try {
                val conn = dongle.open()
                try {
                    use(conn.transport) { device === dongle }
                } finally {
                    conn.close()
                }
            } catch (e: Exception) {
                val unsupported = e is RtlSdr.Unsupported || e is UnsupportedDongle
                log("stick: ${e.message}")
                val ours = device === dongle
                // Before the request is looked at: one made meanwhile sees this state.
                if (ours) report(if (unsupported) Trouble.UNSUPPORTED else Trouble.FAILING)
                lost()
                if (!ours) break
                if (unsupported) return // trying again won't change what it is
                failures = if (now() - opened > STEADY_MS) 0 else failures + 1
                pause(retryMs shl minOf(failures, 3), dongle)
            }
        }
        report(Trouble.NONE)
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
