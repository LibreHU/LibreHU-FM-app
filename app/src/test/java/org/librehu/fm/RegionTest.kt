package org.librehu.fm

import org.junit.Assert.assertEquals
import org.junit.Test

/** Automatic band plan (audit FM 21/12/2026, F1): an English (US) head unit in Europe must get the European plan. */
class RegionTest {
    @Test
    fun americanLanguageInEuropeGetsTheEuropeanPlan() {
        assertEquals(Region.EUROPE, Region.auto("US", "Europe/Paris"))
        assertEquals(Region.EUROPE, Region.auto("US", "Asia/Shanghai"))
        assertEquals(Region.EUROPE, Region.auto("CA", "Africa/Casablanca"))
    }

    @Test
    fun americanCountryInTheAmericasKeepsItsPlan() {
        assertEquals(Region.AMERICAS, Region.auto("US", "America/New_York"))
        assertEquals(Region.AMERICAS, Region.auto("US", "US/Pacific"))
        assertEquals(Region.AMERICAS, Region.auto("US", "Pacific/Honolulu"))
        assertEquals(Region.AMERICAS, Region.auto("KR", "Asia/Seoul"))
        assertEquals(Region.AMERICAS, Region.auto("CA", "Canada/Eastern"))
    }

    @Test
    fun unknownZoneKeepsTheCountryPlan() {
        assertEquals(Region.AMERICAS, Region.auto("US", "UTC"))
        assertEquals(Region.AMERICAS, Region.auto("US", "GMT"))
        assertEquals(Region.AMERICAS, Region.auto("US", "Etc/GMT+5"))
    }

    @Test
    fun otherCountriesAreUnchanged() {
        assertEquals(Region.EUROPE, Region.auto("FR", "America/New_York"))
        assertEquals(Region.JAPAN, Region.auto("JP", "Europe/Paris"))
        assertEquals(Region.BRAZIL, Region.auto("BR", "America/Sao_Paulo"))
    }
}
