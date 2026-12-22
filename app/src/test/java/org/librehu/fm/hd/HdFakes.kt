package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.engine.FocusChange
import org.librehu.dab.rtlsdr.HdEvent
import org.librehu.dab.rtlsdr.HdSignal
import org.librehu.dab.rtlsdr.HdTuner
import java.io.IOException

/** A scripted receiver: [await] moves the clock, [station] says what is on the air. */
internal class FakeTuner(
    private val calls: MutableList<String>,
    private val wait: (Int) -> Unit = {},
) : HdTuner {
    override val description = "fake"
    private val queue = ArrayDeque<HdEvent>()
    var gone = false
    var sound = true
    var synced = false
    private var program: Int? = null

    fun send(vararg e: HdEvent) {
        for (x in e) if (x == HdEvent.Sync) synced = true else if (x == HdEvent.Lost) synced = false
        queue += e
    }

    override fun tune(khz: Int) {
        calls += "tune $khz"
        queue.clear()
        synced = false
    }

    override fun pause() {
        calls += "pause"
        synced = false
    }

    override fun play(program: Int?) {
        calls += "play $program"
        this.program = program
        fed = false
    }

    private var fed = false

    override fun await(timeoutMs: Int) {
        if (gone) throw IOException("gone")
        wait(timeoutMs)
        fed = false
    }

    override fun events(): List<HdEvent> = queue.toList().also { queue.clear() }

    override fun audio(): ByteArray? {
        if (!sound || !synced || program == null || fed) return null
        fed = true
        return ByteArray(64) { 1 }
    }

    override fun signal() = HdSignal(synced, 12.0, 0.0001, 0)

    override fun close() {
        calls += "close"
    }
}

internal class FakeSound(
    private val calls: MutableList<String>,
) : AudioOut {
    var fed = 0
    var volume = 1f

    override fun feedAac(
        asc: ByteArray,
        au: ByteArray,
        outputRate: Int,
    ) = error("not used")

    override fun feedMp2(frame: ByteArray) = error("not used")

    override fun feedPcm(
        data: ByteArray,
        rate: Int,
        channels: Int,
    ) {
        check(rate == 44_100 && channels == 2)
        fed++
    }

    override fun feedSilence(ms: Int) = error("not used")

    override fun setLevel(level: Float) {
        volume = level
    }

    override fun release() {
        calls += "silence"
    }
}

internal class FakeFocus(
    private val calls: MutableList<String>,
) : Focus {
    var grant = true
    var held = false
    var change: (FocusChange) -> Unit = {}

    override fun request(onChange: (FocusChange) -> Unit): Boolean {
        change = onChange
        if (!held) calls += "focus"
        held = grant
        return grant
    }

    override fun abandon() {
        if (held) calls += "focus back"
        held = false
    }
}
