// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.jvspier.dabplay.engine

import io.github.jvspier.dabplay.core.Reception
import io.github.jvspier.dabplay.data.StationStore
import io.github.jvspier.dabplay.tuner.NativeTransport
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.Assume.assumeTrue

/**
 * The engine on radio samples: scan and play through librtldab.so built with its made-up dongle. Only where
 * dab/driver-rtlsdr/host/README.md has prepared the library and the recordings (RTLDAB_FAKE_DIR); skipped elsewhere.
 */
class RtlSdrEngineTest {
    private val store = StationStore(File(Files.createTempDirectory("engine").toFile(), "stations.json"))
    private val audios = CopyOnWriteArrayList<Counting>()
    private val log = TestLog()
    private var engine: DabEngine? = null

    private class Counting(private val inner: FakeAudio = FakeAudio()) : AudioOut by inner {
        @Volatile var mp2 = 0
        val aus get() = inner.aus
        val silenceMs get() = inner.silenceMs
        override fun feedMp2(frame: ByteArray) { mp2++ }
    }

    private object Stick : Dongle {
        override val name = "rtl-1"
        override val kind = DongleKind.RTLSDR
        override fun open() = object : OpenDongle {
            override val transport = object : NativeTransport {
                override val fileDescriptor = 1
                override fun write(endpoint: Int, data: ByteArray, timeoutMs: Int) = error("not used")
                override fun read(endpoint: Int, buffer: ByteArray, timeoutMs: Int) = error("not used")
                override fun close() {}
            }
            override fun close() {}
        }
    }

    private fun await(what: String, ms: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            if (System.currentTimeMillis() > end) fail("timed out waiting for $what; log:\n" + log.lines.takeLast(40).joinToString("\n"))
            Thread.sleep(20)
        }
    }

    @AfterTest fun stop() { engine?.detached(null); println(log.lines.joinToString("\n")) }

    @Test fun findsAndPlaysWhatIsOnTheAir() {
        assumeTrue(System.getenv("RTLDAB_FAKE_DIR") != null)
        val e = DabEngine(store, FakeFocus(), newAudio = { Counting().also { audios += it } }, events = log, resumeOnStart = { false })
        engine = e
        val t0 = System.currentTimeMillis()
        e.attach(Stick)                                              // no stations yet: scans by itself
        await("the scan", 60_000) { log.lines.any { it.startsWith("Scan done") } }
        println("scan: ${System.currentTimeMillis() - t0} ms")
        val stations = store.state.value.stations
        assertEquals(listOf("Test DAB+", "Test DAB+ EEP-B", "Test MP2", "Test MP2 UEP"), stations.map { it.label.trim() }.sorted())
        for (st in stations + stations.first()) {
            val before = audios.sumOf { it.aus + it.mp2 }
            val t = System.currentTimeMillis()
            e.play(st.key)
            await("${st.label}'s audio", 10_000) { e.state.value.current?.key == st.key && audios.sumOf { it.aus + it.mp2 } > before }
            println("${st.label}: sound after ${System.currentTimeMillis() - t} ms")
            Thread.sleep(4_500)                                      // past the reception monitor's grace
            assertEquals(Reception.GOOD, e.state.value.reception)
            assertTrue(e.state.value.signalBars >= 2, "bars ${e.state.value.signalBars}")
        }
        val s = audios.sumOf { it.silenceMs }
        println("aus ${audios.sumOf { it.aus }} mp2 ${audios.sumOf { it.mp2 }} silence $s ms")
        assertTrue(s <= 200, "$s ms of silence")
        e.pause()
        Thread.sleep(4_500)                                          // the samples stop
        val aus = audios.sumOf { it.aus + it.mp2 }
        e.play(e.state.value.current!!.key)
        await("sound again after a pause", 5_000) { audios.sumOf { it.aus + it.mp2 } > aus }
    }
}
