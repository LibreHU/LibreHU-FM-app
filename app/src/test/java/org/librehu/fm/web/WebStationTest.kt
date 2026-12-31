package org.librehu.fm.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebStationTest {
    private val one = WebStation(id = "1", name = "One", url = "http://stream.example.org/one.mp3")
    private val two = WebStation(id = "2", name = "Two", url = "http://stream.example.org/two.mp3")
    private val catalogue =
        WebStation(
            id = "rb:abc",
            name = "Catalogue",
            url = "https://stream.example.org/cat.aac",
            logoUrl = "https://example.org/logo.png",
            country = "FR",
            region = "Bretagne",
            codec = "AAC",
            bitrate = 128,
            rbUuid = "abc",
        )

    @Test
    fun unsavedStationPlayedLastIsFoundAgain() {
        val kept = WebStation.listFromJson(WebStation.listToJson(listOf(catalogue))).firstOrNull()
        assertEquals(catalogue, kept)
        assertEquals(catalogue, WebStation.playedLast(listOf(one, two), "rb:abc", kept))
        assertEquals(catalogue, WebStation.playedLast(emptyList(), "rb:abc", kept))
    }

    @Test
    fun savedStationWinsAndFirstOneIsTheFallback() {
        assertEquals(two, WebStation.playedLast(listOf(one, two), "2", two.copy(name = "Old name")))
        assertEquals(one, WebStation.playedLast(listOf(one, two), "gone", null))
        assertEquals(one, WebStation.playedLast(listOf(one, two), "gone", catalogue))
        assertNull(WebStation.playedLast(emptyList(), "", null))
    }
}
