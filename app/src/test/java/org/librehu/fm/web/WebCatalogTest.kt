package org.librehu.fm.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.librehu.fm.WebQuality
import java.io.File

class WebCatalogTest {
    private fun st(
        name: String,
        state: String = "",
        codec: String = "MP3",
        bitrate: Int = 128,
        clicks: Int = 0,
        tags: List<String> = emptyList(),
    ) = CatalogStation(uuid = "$name/$codec/$bitrate/$state", name = name, url = "http://x.example/$name$codec$bitrate", state = state, codec = codec, bitrate = bitrate, clicks = clicks, tags = tags)

    @Test
    fun regionSpellingsMergedCountryIsNoRegion() {
        val list =
            listOf(
                st("A", "Île-de-France"),
                st("B", "Ile de France"),
                st("C", "Ile-de-France"),
                st("D", "Bretagne"),
                st("E", "France"),
                st("F", "Europe"),
                st("G", ""),
            )
        val regions = WebCatalog.regions(list, "France")
        assertEquals(listOf("ILE DE FRANCE" to 3, "BRETAGNE" to 1), regions.map { it.key to it.count })
        // Three spellings once each: the first one met is shown.
        assertEquals("Île-de-France", regions.first().label)
        assertEquals(3, CatalogIndex(list, countryName = "France").entries(WebQuality.BEST, region = WebCatalog.NO_REGION).size)
    }

    @Test
    fun streamsOfAStationGroupedAndQualityChosen() {
        val list =
            listOf(
                st("France Inter", codec = "MP3", bitrate = 128, clicks = 50),
                st("France Inter", codec = "AAC", bitrate = 192, clicks = 10),
                st("France Inter (AAC 64)", codec = "AAC", bitrate = 64, clicks = 5),
                st("France Inter", codec = "UNKNOWN", bitrate = 0, clicks = 1),
                st("Radio 105", codec = "MP3", bitrate = 128),
                st("Radio 101", codec = "MP3", bitrate = 128),
            )
        val best = CatalogIndex(list).entries(WebQuality.BEST)
        assertEquals(3, best.size)
        val inter = best.single { it.station.name.startsWith("France Inter") }
        assertEquals(4, inter.streams)
        assertEquals("AAC" to 192, inter.station.codec to inter.station.bitrate)
        val eco = CatalogIndex(list).entries(WebQuality.ECO).single { it.station.name.startsWith("France Inter") }
        assertEquals(64, eco.station.bitrate)
    }

    @Test
    fun flacFirstAndAacCountsMoreThanMp3() {
        val flac = st("X", codec = "FLAC", bitrate = 900)
        val aac = st("X", codec = "AAC+", bitrate = 160)
        val mp3 = st("X", codec = "MP3", bitrate = 192)
        assertEquals(flac, WebCatalog.pick(listOf(mp3, aac, flac), WebQuality.BEST))
        assertEquals(aac, WebCatalog.pick(listOf(mp3, aac), WebQuality.BEST))
    }

    @Test
    fun fmMatchNeedsTheSameName() {
        val list =
            listOf(
                st("FIP", codec = "AAC", bitrate = 192, clicks = 100),
                st("FIP", codec = "MP3", bitrate = 128, clicks = 80),
                st("FIP Rock", codec = "AAC", bitrate = 192, clicks = 30),
                st("Radio Nova", clicks = 70),
            )
        assertEquals("AAC" to 192, WebCatalog.matchFm("FIP", list, WebQuality.BEST)!!.let { it.codec to it.bitrate })
        assertEquals("MP3" to 128, WebCatalog.matchFm("FIP", list, WebQuality.ECO)!!.let { it.codec to it.bitrate })
        // A single word in common is not enough to switch the user to another station.
        assertNull(WebCatalog.matchFm("NOVA RIRE", listOf(st("Radio Nova")), WebQuality.BEST))
        assertNull(WebCatalog.matchFm("CHERIE", list, WebQuality.BEST))
    }

    @Test
    fun truncatedRdsNamesOnlyWhenNotAmbiguous() {
        val list =
            listOf(
                st("France Info", codec = "AAC", bitrate = 192, clicks = 90),
                st("France Inter", codec = "AAC", bitrate = 192, clicks = 80),
                st("Nostalgie", codec = "AAC", bitrate = 320, clicks = 60),
                st("Nostalgie Best of 80", codec = "MP3", bitrate = 128, clicks = 20),
            )
        assertNull(WebCatalog.matchFm("FRANCE I", list, WebQuality.BEST))
        assertEquals("Nostalgie", WebCatalog.matchFm("NOSTALGI", list, WebQuality.BEST)!!.name)
    }

    @Test
    fun streamTagsAreNotGenres() {
        assertEquals(listOf("jazz", "news", "pop rock"), listOf("aac", "jazz", "mp3", "128k", "news", "pop rock", "HQ").filter { WebCatalog.isGenreTag(it) })
    }

    @Test
    fun genresByUse() {
        val list =
            listOf(
                st("A", tags = listOf("jazz", "news")),
                st("B", tags = listOf("jazz")),
                st("C", tags = listOf("jazz", "rock")),
                st("D", tags = listOf("rock")),
            )
        assertEquals(listOf("jazz" to 3, "rock" to 2), WebCatalog.genres(list, min = 2))
        assertEquals(3, CatalogIndex(list).entries(WebQuality.BEST, genre = "jazz").size)
    }

    @Test
    fun tagsThatAreNotGenres() {
        assertEquals(
            listOf("pop", "80s", "nrj", "hip-hop"),
            WebCatalog.genreTags("Pop, aac,France,fr,western-europe,80's,NRJ,webradio,hip hop,pop music,United States,,Brasil"),
        )
    }

    @Test
    fun searchByNameThenGenreThenRegion() {
        val list =
            listOf(
                st("FIP", tags = listOf("jazz", "eclectic"), clicks = 900),
                st("Jazz Radio", clicks = 100, tags = listOf("jazz")),
                st("Couleur Jazz", clicks = 300),
                st("Radio Bretagne Jazz", clicks = 10, state = "Bretagne"),
                st("Alouette", state = "Pays de la Loire", tags = listOf("pop"), clicks = 500),
            )
        val index = CatalogIndex(list, countryName = "France")
        fun names(q: String) = index.entries(WebQuality.BEST, query = q).map { it.station.name }
        assertEquals(listOf("Jazz Radio", "Couleur Jazz", "Radio Bretagne Jazz", "FIP"), names("jazz"))
        // Every word, wherever it is; accents and case do not matter.
        assertEquals(listOf("Radio Bretagne Jazz"), names("JAZZ bretàgne"))
        assertEquals(listOf("Alouette"), names("pop loire"))
        assertEquals(emptyList<String>(), names("pop bretagne"))
        assertEquals(listOf("FIP", "Alouette", "Couleur Jazz", "Jazz Radio", "Radio Bretagne Jazz"), names(" "))
    }

    @Test
    fun aGenreKeepsTheBestStreamOfTheStation() {
        val list =
            listOf(
                st("France Info", codec = "MP3", bitrate = 64, tags = listOf("news"), clicks = 5),
                st("France Info", codec = "AAC", bitrate = 192, clicks = 50),
            )
        val e = CatalogIndex(list).entries(WebQuality.BEST, genre = "news").single()
        assertEquals("AAC" to 192, e.station.codec to e.station.bitrate)
    }

    /** A big country (15 000 streams): the search answers while the user types. */
    @Test
    fun bigCountryIsFast() {
        val genres = listOf("pop", "rock", "jazz", "news", "talk", "classical", "country")
        val list = List(15_000) { i -> st("Station ${i / 2} ${genres[i % 7]}", state = "Region ${i % 60}", tags = listOf(genres[i % 7], genres[(i + 3) % 7]), clicks = i % 997) }
        val index = CatalogIndex(list)
        index.entries(WebQuality.BEST, query = "warm up")
        val t = System.nanoTime()
        repeat(10) { index.entries(WebQuality.BEST, query = "jazz region ${it + 1}") }
        val ms = (System.nanoTime() - t) / 10_000_000
        println("SEARCH 15000 streams: $ms ms")
        assertEquals("$ms ms", true, ms < 150)
    }
}

class CatalogFileTest {
    private val list =
        listOf(
            CatalogStation("u1", "FIP", "http://a/fip.aac", "https://x/fip.png", "FR", "Île-de-France", listOf("jazz", "eclectic"), "french", "AAC", 192, false, 10, 99),
            CatalogStation("u2", "Радио", "https://b/x.m3u8", hls = true),
        )

    @Test
    fun sameListAfterTheDisk() {
        val file = File.createTempFile("catalog", ".bin")
        try {
            assertEquals(true, CatalogFile.write(file, list, 1234L))
            assertEquals(list to 1234L, CatalogFile.read(file))
            assertEquals(false, File(file.path + ".tmp").exists())
        } finally {
            file.delete()
        }
        assertNull(CatalogFile.read(file))
    }

    @Test
    fun damagedCopyIsIgnored() {
        val bytes = CatalogFile.encode(list, 1L)
        for (n in 0 until bytes.size) assertNull("cut at $n", CatalogFile.decode(bytes.copyOf(n)))
        assertNull(CatalogFile.decode("[{\"i\":\"u1\"}]".toByteArray()))
        assertNull(CatalogFile.decode(CatalogFile.encode(emptyList(), 1L)))
        // An address too long to be one does not lose the others.
        val long = CatalogStation("u3", "Long", "http://" + "x".repeat(70_000))
        assertEquals(list, CatalogFile.decode(CatalogFile.encode(list + long, 1L))!!.first)
    }
}

class WebQueueTest {
    private fun st(n: String) = WebStation(id = n, name = n, url = "http://$n")

    private val saved = listOf(st("a"), st("b"), st("c"))
    private val queue = listOf(st("x"), st("b"), st("y"))

    private fun next(
        q: List<WebStation>,
        current: WebStation?,
        forward: Boolean = true,
    ) = WebQueue.step(saved, q, current, forward)?.id

    @Test
    fun followsTheListItWasStartedFrom() {
        assertEquals("b", next(queue, st("x")))
        assertEquals("y", next(queue, st("b")))
        assertEquals("x", next(queue, st("y")))
        assertEquals("y", next(queue, st("x"), forward = false))
        // Without a list: the saved stations.
        assertEquals("c", next(emptyList(), st("b")))
        assertEquals("a", next(emptyList(), st("c")))
        // Played from elsewhere (FM offer): in no list, the first saved one.
        assertEquals("a", next(queue, st("z")))
        assertEquals("a", next(queue, null))
        assertNull(WebQueue.step(emptyList(), emptyList(), st("x"), true))
    }

    @Test
    fun recentStationsWithoutTheSavedOnes() {
        var r = emptyList<WebStation>()
        (1..12).forEach { r = WebQueue.recent(r, st("r$it"), saved) }
        assertEquals((12 downTo 3).map { "r$it" }, r.map { it.id })
        assertEquals(listOf("r5", "r12"), WebQueue.recent(r, st("r5"), saved).map { it.id }.take(2))
        assertEquals(r, WebQueue.recent(r, st("a"), saved))
    }

    @Test
    fun queueKeepsThePartAroundTheStation() {
        val all = List(1000) { CatalogEntry(CatalogStation("$it", "S$it", "http://s$it"), 1) }
        val q = WebQueue.around(all, 500)
        assertEquals(200, q.size)
        assertEquals("rb:450", q.first().id)
        assertEquals(2, WebQueue.around(all.take(2), 1).size)
    }
}

class CatalogStoreParseTest {
    @Test
    fun apiAnswerKeepsHttpStreamsAndTags() {
        val body =
            """
            [{"stationuuid":"u1","name":" FIP ","url":"http://a/fip.m3u","url_resolved":"http://icecast.example/fip-hifi.aac",
              "favicon":"https://x/fip.png","countrycode":"FR","state":"Île-de-France","tags":"Jazz, Eclectic,",
              "codec":"AAC","bitrate":192,"hls":0,"votes":10,"clickcount":99},
             {"stationuuid":"u2","name":"No stream","url":"","url_resolved":"","favicon":"","tags":""},
             {"stationuuid":"u3","name":"HLS","url":"https://h/x.m3u8","url_resolved":"","favicon":"data:x","tags":"","hls":1}]
            """.trimIndent()
        val list = CatalogStore.parseApi(body)
        assertEquals(listOf("u1", "u3"), list.map { it.uuid })
        val fip = list[0]
        assertEquals("FIP", fip.name)
        assertEquals("http://icecast.example/fip-hifi.aac", fip.url)
        assertEquals(listOf("jazz", "eclectic"), fip.tags)
        assertEquals("rb:u1", fip.toWebStation().id)
        assertEquals("", list[1].favicon)
        assertEquals(true, list[1].hls)
    }
}
