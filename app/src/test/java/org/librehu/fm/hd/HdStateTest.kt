package org.librehu.fm.hd

import io.github.jvspier.dabplay.engine.DongleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.librehu.fm.Region
import org.librehu.fm.Source

class HdStateTest {
    @Test
    fun oneStickForOneReceiver() {
        assertTrue(StickUse.forHd(true, Region.AMERICAS, Source.FM, false))
        assertTrue(StickUse.forHd(true, Region.AMERICAS, Source.HD, false))
        assertFalse("DAB+ played", StickUse.forHd(true, Region.AMERICAS, Source.DAB, false))
        assertFalse("DAB+ stations looked for", StickUse.forHd(true, Region.AMERICAS, Source.FM, true))
        assertFalse("switched off", StickUse.forHd(false, Region.AMERICAS, Source.FM, false))
        for (r in listOf(Region.EUROPE, Region.JAPAN, Region.BRAZIL)) assertFalse("no HD Radio there", StickUse.forHd(true, r, Source.FM, false))
        assertTrue(StickUse.isStick(DongleKind.RTLSDR))
        for (k in DongleKind.entries) if (k != DongleKind.RTLSDR) assertFalse(StickUse.isStick(k))
    }

    @Test
    fun oneRadioAtATime() {
        for (s in Source.entries) assertFalse("the option is off", StickUse.asleep(false, s, false))
        assertTrue("FM alone", StickUse.asleep(true, Source.FM, false))
        assertTrue("nothing to receive", StickUse.asleep(true, Source.WEB, false))
        assertFalse("DAB+ played", StickUse.asleep(true, Source.DAB, false))
        assertFalse("HD Radio played", StickUse.asleep(true, Source.HD, false))
        assertFalse("DAB+ stations looked for", StickUse.asleep(true, Source.FM, true))
    }

    @Test
    fun nextGoesThroughTheProgramsThenTheStations() {
        val p = listOf(HdProgram(0), HdProgram(1), HdProgram(3))
        assertEquals(1, hdStep(p, 0, true))
        assertEquals(3, hdStep(p, 1, true))
        assertNull(hdStep(p, 3, true))
        assertEquals(1, hdStep(p, 3, false))
        assertNull(hdStep(p, 0, false))
        assertNull(hdStep(emptyList(), 0, true))
    }

    @Test
    fun signalBars() = assertEquals(listOf(0, 1, 2, 3, 4), listOf(1.0, 2.0, 7.9, 8.0, 13.3).map(HdSession::bars))
}
