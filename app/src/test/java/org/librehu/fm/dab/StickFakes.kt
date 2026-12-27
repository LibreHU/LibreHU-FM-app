package org.librehu.fm.dab

import io.github.jvspier.dabplay.engine.AudioOut
import io.github.jvspier.dabplay.engine.Dongle
import io.github.jvspier.dabplay.engine.DongleKind
import io.github.jvspier.dabplay.engine.Focus
import io.github.jvspier.dabplay.engine.FocusChange
import io.github.jvspier.dabplay.engine.OpenDongle
import io.github.jvspier.dabplay.tuner.NativeTransport
import org.junit.Assert.assertEquals
import java.util.concurrent.atomic.AtomicInteger

/** A stick that is only opened and closed; [open]: how many hold it now. */
internal class FakeStick(
    private val open: AtomicInteger,
    override val name: String = "usb1",
) : Dongle {
    override val kind = DongleKind.RTLSDR

    override fun open(): OpenDongle {
        assertEquals("opened twice at once", 1, open.incrementAndGet())
        return object : OpenDongle {
            override val transport =
                object : NativeTransport {
                    override val fileDescriptor = 1

                    override fun write(
                        endpoint: Int,
                        data: ByteArray,
                        timeoutMs: Int,
                    ) = error("not used")

                    override fun read(
                        endpoint: Int,
                        buffer: ByteArray,
                        timeoutMs: Int,
                    ) = error("not used")

                    override fun close() {}
                }

            override fun close() {
                open.decrementAndGet()
            }
        }
    }
}

internal class FakeSound(
    private val calls: MutableList<String>,
    private val rate: Int = 44_100,
    private val channels: Int = 2,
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
        check(rate == this.rate && channels == this.channels)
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
