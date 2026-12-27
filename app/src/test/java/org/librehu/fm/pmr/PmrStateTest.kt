package org.librehu.fm.pmr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.librehu.fm.RadioState
import org.librehu.fm.Region
import org.librehu.fm.Source
import org.librehu.fm.hd.StickUse

class PmrStateTest {
    @Test
    fun nextGoesRoundAllThenEachChannel() {
        assertEquals(1, pmrStep(0, true))
        assertEquals(0, pmrStep(16, true))
        assertEquals(16, pmrStep(0, false))
        assertEquals(0, pmrStep(1, false))
        assertEquals((1..16).toList() + 0, generateSequence(1) { pmrStep(it, true) }.take(17).toList())
    }

    @Test
    fun theStickIsTheirsWhileTheyAreTheSource() {
        assertTrue(StickUse.forPmr(Region.EUROPE, Source.PMR, false))
        assertFalse("DAB+ stations looked for", StickUse.forPmr(Region.EUROPE, Source.PMR, true))
        for (s in Source.entries) if (s != Source.PMR) assertFalse(StickUse.forPmr(Region.EUROPE, s, false))
        for (r in Region.entries) if (r != Region.EUROPE) assertFalse("other frequencies there", StickUse.forPmr(r, Source.PMR, false))
        for (r in Region.entries) assertFalse("never two for one stick", r.pmr && StickUse.forHd(true, r, Source.PMR, false))
        assertFalse(StickUse.asleep(true, Source.PMR, false))
    }

    @Test
    fun frequencies() {
        assertEquals("446.00625 MHz", pmrMhz(1))
        assertEquals("446.09375 MHz", pmrMhz(8))
        assertEquals("446.19375 MHz", pmrMhz(16))
        assertEquals("446.0–446.2 MHz", pmrMhz(0))
    }

    @Test
    fun theChannelShown() {
        val s = RadioState(source = Source.PMR, pmrChannel = 0, pmrWanted = true)
        assertTrue(s.playing)
        assertEquals(0, s.pmrShown)
        assertEquals("the one heard", 8, s.copy(pmr = PmrState(channel = 8)).pmrShown)
        assertEquals("not while something else plays", 0, s.copy(source = Source.FM, pmr = PmrState(channel = 8)).pmrShown)
    }
}
