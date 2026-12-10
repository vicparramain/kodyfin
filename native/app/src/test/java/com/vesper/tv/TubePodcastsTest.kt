package com.vesper.tv

import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.music.Episode
import com.vesper.tv.music.InnerTube
import com.vesper.tv.music.MusicAccount
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastEpisode
import com.vesper.tv.music.PodcastJson
import com.vesper.tv.music.PodcastKept
import com.vesper.tv.music.SongStreams
import com.vesper.tv.music.TubePodcasts
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections

/**
 * YouTube's pódcasts as Vesper reads them (music/TubePodcasts.kt): a show's card and page, its episodes in a row, on a
 * card, in a search and in a page's continuation, their days and lengths as YouTube Music writes them in Spanish, and
 * what the device keeps of them. The shapes are YouTube Music's of 10 December 2026; every show, episode, id and address
 * here is invented.
 */
class TubePodcastsTest {
    private val zone = ZoneId.of("Europe/Madrid")
    /** 10 December 2026 at noon in Madrid. */
    private val today = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    @Before
    fun clock() {
        TubePodcasts.now = { today }
        TubePodcasts.zone = { zone }
    }

    @After
    fun clockBack() {
        TubePodcasts.now = System::currentTimeMillis
        TubePodcasts.zone = ZoneId::systemDefault
    }

    // ----- the answers' shapes ----------------------------------------------------------------------------------

    private fun runs(vararg parts: Pair<String, JSONObject?>) = JSONObject().put("runs", JSONArray().apply {
        parts.forEach { (text, endpoint) -> put(JSONObject().put("text", text).apply { endpoint?.let { put("navigationEndpoint", it) } }) }
    })

    private fun words(text: String) = runs(text to null)

    private fun browse(id: String, type: String) = JSONObject().put("browseEndpoint", JSONObject().put("browseId", id)
        .put("browseEndpointContextSupportedConfigs", JSONObject().put("browseEndpointContextMusicConfig", JSONObject().put("pageType", type))))

    private fun showLink(playlist: String) = browse("MPSP$playlist", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE")
    private fun episodeLink(videoId: String) = browse("MPED$videoId", "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE")

    private fun watch(videoId: String) = JSONObject().put("watchEndpoint", JSONObject().put("videoId", videoId)
        .put("watchEndpointMusicSupportedConfigs", JSONObject().put("watchEndpointMusicConfig",
            JSONObject().put("musicVideoType", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"))))

    private fun thumbs(base: String, vararg widths: Int) = JSONObject().put("musicThumbnailRenderer", JSONObject().put("thumbnail",
        JSONObject().put("thumbnails", JSONArray().apply { widths.forEach { put(JSONObject().put("url", "$base?w=$it").put("width", it)) } })))

    private fun flex(text: JSONObject) = JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", text))

    /** An episode as a row of a page lists it (musicMultiRowListItemRenderer), its show named in its second line. */
    private fun row(videoId: String, title: String, line: String, percent: Int? = null, length: String? = null,
                    show: String? = PLAYLIST) = JSONObject()
        .put("onTap", watch(videoId))
        .put("title", words(title))
        .put("subtitle", words(line))
        .put("description", words("Notas inventadas de $title"))
        .put("thumbnail", thumbs("https://i.ytimg.invalid/vi/$videoId/hq", 400, 800, 1280))
        .apply { show?.let { put("secondTitle", runs("La tertulia inventada" to showLink(it))) } }
        .apply {
            if (percent != null || length != null) put("playbackProgress", JSONObject().put("musicPlaybackProgressRenderer",
                JSONObject().put("playbackProgressPercentage", percent ?: 0).apply { length?.let { put("durationText", words(it)) } }))
        }

    private fun multiRow(row: JSONObject) = JSONObject().put("musicMultiRowListItemRenderer", row)

    private fun day(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    // ----- the readers ------------------------------------------------------------------------------------------

    @Test
    fun anEpisodeOfARowKnowsItsShowItsDayItsLengthAndHowFarItWasSeen() {
        val found = TubePodcasts.episodeRow(row("vidInventado01", "El faro que nadie apagaba", "1,2 K visualizaciones • hace 2 d",
            percent = 40, length = "1 h 13 min"), null)!!
        assertEquals("yt:$PLAYLIST", found.podcast.id)
        assertEquals(PLAYLIST, found.podcast.playlist)
        assertTrue(found.podcast.onYouTube)
        assertEquals("La tertulia inventada", found.podcast.title)
        val episode = found.episode
        assertEquals("vidInventado01", episode.id)
        assertEquals("vidInventado01", episode.video)
        // Heard as a song is, by the songs' own way to YouTube's sound
        assertEquals("${SongStreams.SCHEME}://vidInventado01", episode.audio)
        assertEquals(today - 2 * DAY, episode.published)
        assertEquals(73 * 60, episode.seconds)
        assertEquals(.4f, episode.watched!!, .001f)
        // The largest picture up to 900 wide
        assertEquals("https://i.ytimg.invalid/vi/vidInventado01/hq?w=800", episode.cover)
        assertEquals("Notas inventadas de El faro que nadie apagaba", episode.summary)
        assertEquals("episode:yt:$PLAYLIST|vidInventado01", found.key)
    }

    @Test
    fun aPremiereStillToComeAndAnEpisodeWithNoShowAreLeftOut() {
        assertNull(TubePodcasts.episodeRow(row("vidInventado02", "Estreno", "Programado para el 12 dic, 13:30"), null))
        assertNull(TubePodcasts.episodeRow(row("vidInventado03", "Sin programa", "hace 1 d", show = null), null))
        // Not begun: no place of YouTube's
        assertNull(TubePodcasts.episodeRow(row("vidInventado04", "Nuevo", "hace 3 h", length = "24 min"), null)!!.episode.watched)
    }

    @Test
    fun aShowsPageGivesItsHeaderItsEpisodesAndTheTokenForMore() {
        val header = JSONObject().put("musicResponsiveHeaderRenderer", JSONObject()
            .put("title", words("La tertulia inventada"))
            .put("straplineTextOne", words("Estudio Inventado"))
            .put("thumbnail", thumbs("https://i.ytimg.invalid/pl_c/$PLAYLIST/square", 226, 544))
            .put("description", JSONObject().put("musicDescriptionShelfRenderer", JSONObject()
                .put("description", words("Una tertulia de sobremesa, inventada.")))))
        val shelf = JSONObject().put("musicShelfRenderer", JSONObject()
            .put("contents", JSONArray()
                .put(multiRow(row("vidInventado11", "Segundo", "hace 3 h", length = "24 min", show = null)))
                .put(multiRow(row("vidInventado10", "Primero", "28 oct 2025", percent = 100, length = "10 min 13 s", show = null))))
            .put("continuations", JSONArray().put(JSONObject().put("nextContinuationData", JSONObject()
                .put("continuation", "tokenInventado1")))))
        // A card of Episodios nuevos knows the show's name alone
        val podcast = TubePodcasts.show("MPSP$PLAYLIST", "La tertulia", "", null)!!
        val feed = TubePodcasts.showPage(podcast, JSONObject().put("contents", JSONArray().put(header).put(shelf)))
        assertEquals("La tertulia inventada", feed.title)
        assertEquals("Estudio Inventado", feed.author)
        assertEquals("Una tertulia de sobremesa, inventada.", feed.summary)
        assertEquals("https://i.ytimg.invalid/pl_c/$PLAYLIST/square?w=544", feed.cover)
        assertEquals(listOf("vidInventado11", "vidInventado10"), feed.episodes.map { it.id })
        assertEquals(today - 3 * HOUR, feed.episodes[0].published)
        assertEquals(24 * 60, feed.episodes[0].seconds)
        assertEquals(10 * 60 + 13, feed.episodes[1].seconds)
        assertEquals(1f, feed.episodes[1].watched!!, .001f)
        assertEquals(day(2025, 10, 28), feed.episodes[1].published)
        assertEquals("tokenInventado1", feed.more)

        val next = JSONObject().put("continuationContents", JSONObject().put("musicShelfContinuation", JSONObject()
            .put("contents", JSONArray().put(multiRow(row("vidInventado09", "Antes", "22 ago", length = "2 h", show = null))))))
        val (more, token) = TubePodcasts.moreEpisodes(podcast, next)
        assertEquals(listOf("vidInventado09"), more.map { it.id })
        assertEquals(2 * 3600, more[0].seconds)
        // "22 ago" with no year: this year's, as it has passed
        assertEquals(day(2026, 8, 22), more[0].published)
        assertNull(token)
    }

    @Test
    fun aRowOfCardsHoldsShowsAndEpisodesAndNothingElseOfThemPlaysAsASong() {
        val episode = JSONObject().put("musicTwoRowItemRenderer", JSONObject()
            .put("title", words("Mareas y recetas"))
            .put("subtitle", runs("La tertulia inventada" to showLink(PLAYLIST), " • " to null, "hace 1 sem." to null))
            .put("navigationEndpoint", watch("vidInventado20"))
            .put("thumbnailRenderer", thumbs("https://i.ytimg.invalid/vi/vidInventado20/hq", 400, 853)))
        val show = JSONObject().put("musicTwoRowItemRenderer", JSONObject()
            .put("title", words("Ciencia de bolsillo inventada"))
            .put("subtitle", words("Laboratorio Inventado"))
            .put("navigationEndpoint", showLink(OTHER))
            .put("thumbnailRenderer", thumbs("https://i.ytimg.invalid/pl_c/$OTHER/square", 226, 544)))
        val carousel = JSONObject().put("musicCarouselShelfRenderer", JSONObject()
            .put("header", JSONObject().put("musicCarouselShelfBasicHeaderRenderer", JSONObject().put("title", words("Ciencia"))))
            .put("contents", JSONArray().put(episode).put(show)))
        val shelf = MusicParse.shelves(JSONObject().put("contents", JSONArray().put(carousel))).single()
        assertEquals("Ciencia", shelf.title)
        val heard = shelf.items[0] as PodcastEpisode
        assertEquals("vidInventado20", heard.episode.id)
        assertEquals("yt:$PLAYLIST", heard.podcast.id)
        assertEquals(today - 7 * DAY, heard.episode.published)
        assertEquals("https://i.ytimg.invalid/vi/vidInventado20/hq?w=853", heard.cover)
        val podcast = shelf.items[1] as Podcast
        assertEquals("yt:$OTHER", podcast.id)
        assertEquals("Laboratorio Inventado", podcast.author)
        assertEquals("https://i.ytimg.invalid/pl_c/$OTHER/square?w=544", podcast.cover)
        assertEquals("", podcast.feed)
    }

    @Test
    fun aSearchsEpisodesAndShowsAreOnesVesperCanOpen() {
        val episode = JSONObject().put("musicResponsiveListItemRenderer", JSONObject()
            .put("flexColumns", JSONArray()
                .put(flex(runs("Historia de Roma, parte 3" to episodeLink("vidInventado30"))))
                .put(flex(runs("hace 5 d" to null, " • " to null, "La tertulia inventada" to showLink(PLAYLIST)))))
            .put("playlistItemData", JSONObject().put("videoId", "vidInventado30"))
            .put("thumbnail", thumbs("https://i.ytimg.invalid/vi/vidInventado30/hq", 400, 800)))
        val show = JSONObject().put("musicResponsiveListItemRenderer", JSONObject()
            .put("flexColumns", JSONArray()
                .put(flex(words("La tertulia inventada")))
                .put(flex(words("Pódcast • Estudio Inventado"))))
            .put("navigationEndpoint", showLink(PLAYLIST))
            .put("thumbnail", thumbs("https://i.ytimg.invalid/pl_c/$PLAYLIST/square", 226, 544)))
        val found = MusicParse.search(JSONObject().put("contents", JSONArray().put(JSONObject().put("musicShelfRenderer", JSONObject()
            .put("title", words("Resultados")).put("contents", JSONArray().put(episode).put(show))))))
        val heard = found.filterIsInstance<PodcastEpisode>().single()
        assertEquals("vidInventado30", heard.episode.id)
        assertEquals("Historia de Roma, parte 3", heard.title)
        assertEquals("yt:$PLAYLIST", heard.podcast.id)
        assertEquals(today - 5 * DAY, heard.episode.published)
        val podcast = found.filterIsInstance<Podcast>().single()
        assertEquals("yt:$PLAYLIST", podcast.id)
        assertEquals("La tertulia inventada", podcast.title)
        // The kind left out of who makes it
        assertEquals("Estudio Inventado", podcast.author)
    }

    @Test
    fun daysAndLengthsAreReadAsYouTubeMusicWritesThem() {
        assertEquals(today - 3 * HOUR, TubePodcasts.publishedOf("hace 3 h"))
        assertEquals(today - 45 * MINUTE, TubePodcasts.publishedOf("hace 45 min"))
        assertEquals(today - 2 * 7 * DAY, TubePodcasts.publishedOf("hace 2 sem."))
        assertEquals(today - 30 * DAY, TubePodcasts.publishedOf("hace 1 mes"))
        assertEquals(day(2026, 12, 1), TubePodcasts.publishedOf("1 dic"))
        // A day of this year still to come is last year's
        assertEquals(day(2025, 12, 24), TubePodcasts.publishedOf("24 dic"))
        assertEquals(day(2025, 9, 3), TubePodcasts.publishedOf("3 sept 2025"))
        assertEquals(0L, TubePodcasts.publishedOf("1,2 K visualizaciones"))
        assertEquals(0L, TubePodcasts.publishedOf(""))

        assertEquals(3600 + 13 * 60, TubePodcasts.lengthOf("1 h 13 min"))
        assertEquals(2 * 3600, TubePodcasts.lengthOf("2 h"))
        assertEquals(24 * 60, TubePodcasts.lengthOf("24 min"))
        assertEquals(10 * 60 + 13, TubePodcasts.lengthOf("10 min 13 s"))
        assertNull(TubePodcasts.lengthOf("hace 2 d"))
        assertNull(TubePodcasts.lengthOf("La tertulia inventada"))
        assertNull(TubePodcasts.lengthOf(""))
    }

    @Test
    fun whoMakesAShowLeavesItsKindAndCountsOut() {
        assertEquals("Estudio Inventado", TubePodcasts.authorOf("Pódcast • Estudio Inventado"))
        assertEquals("Estudio Inventado", TubePodcasts.authorOf("Estudio Inventado • 120 episodios"))
        assertEquals("Estudio Inventado", TubePodcasts.authorOf("Estudio Inventado"))
        assertEquals("", TubePodcasts.authorOf("Podcast"))
        assertNull(TubePodcasts.show("VLPLotra", "Una lista", "", null))
        assertNull(TubePodcasts.show("MPSP$PLAYLIST", "  ", "", null))
        assertEquals(PLAYLIST, TubePodcasts.playlistOf("MPSP$PLAYLIST"))
        assertEquals("MPSP$PLAYLIST", TubePodcasts.page(TubePodcasts.show("MPSP$PLAYLIST", "La tertulia", "", null)!!))
    }

    // ----- what the device keeps ----------------------------------------------------------------------------------

    @Test
    fun aYouTubeShowIsKeptWithItsPlaylistAndNoFeed() {
        val show = Podcast("yt:$PLAYLIST", "La tertulia inventada", "Estudio Inventado", "https://i.ytimg.invalid/pl_c/$PLAYLIST/square",
            "", playlist = PLAYLIST)
        assertEquals(show, PodcastJson.read(PodcastJson.write(show)))
        // An id that is not its playlist's, or one of Apple's with no HTTPS feed: neither is read
        assertNull(PodcastJson.read(PodcastJson.write(show.copy(id = "yt:otra"))))
        assertNull(PodcastJson.read(PodcastJson.write(show.copy(playlist = null))))
    }

    @Test
    fun whereYouTubeSaysTheAccountWasCountsUntilVesperKeepsAPlaceOfItsOwn() {
        val episode = Episode("vidInventado01", "El faro", today, 60 * 60, "", null, "ytm://vidInventado01", video = "vidInventado01",
            watched = .5f)
        val tube = PodcastKept.fromTube(episode)!!
        assertEquals(30 * 60_000L, tube.at)
        assertEquals(60 * 60_000L, tube.length)
        assertFalse(tube.heard)
        // It starts there, a little before
        assertEquals(30 * 60_000L - PodcastKept.REWIND_MS, PodcastKept.startAt(null, episode))
        // Vesper's own place wins
        val kept = com.vesper.tv.music.Heard(10 * 60_000L, 60 * 60_000L, false, 1L)
        assertEquals(10 * 60_000L - PodcastKept.REWIND_MS, PodcastKept.startAt(kept, episode))
        // Seen to its end on YouTube: heard, from its start
        val seen = episode.copy(watched = .97f)
        assertTrue(PodcastKept.fromTube(seen)!!.heard)
        assertEquals(0L, PodcastKept.startAt(null, seen))
        // No length, or no place of YouTube's: nothing
        assertNull(PodcastKept.fromTube(episode.copy(seconds = null)))
        assertNull(PodcastKept.fromTube(episode.copy(watched = null)))
    }

    // ----- Pódcasts' page where the account gets none ----------------------------------------------------------

    @Test
    fun thePageTheAccountLacksIsReadAsAnyonesWithoutItsCookies() {
        val heard: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val client = OkHttpClient.Builder().addInterceptor(Guard()).addInterceptor { chain ->
            val request = chain.request()
            heard += request
            // The household's account: a 404 for the page (the TV's probe, 10 December 2026); anyone: its rows
            val signed = request.header("Cookie") != null
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (signed) 404 else 200).message("Answer")
                .body((if (signed) "{}" else ANYONES).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val account = MusicAccount("SAPISID=inventedSapisid07; __Secure-3PSID=inventedSession07", "inventedVisitor07",
            "inventedSync07||inventedSync07b")
        val tube = InnerTube(client) { account }
        TubePodcasts.accountHasNoPage = false
        try {
            val page = runBlocking { TubePodcasts.pageOf(tube) }
            assertEquals("inventedAnyone07", page.getJSONObject("responseContext").getString("visitorData"))
            assertEquals(2, heard.size)
            assertEquals("SAPISID=inventedSapisid07; __Secure-3PSID=inventedSession07", heard[0].header("Cookie"))
            // Asked again as anyone: no cookies, no hash, no account named, the same page
            val anyone = heard[1]
            assertNull(anyone.header("Cookie"))
            assertNull(anyone.header("Authorization"))
            assertNull(anyone.header("X-Goog-Visitor-Id"))
            val body = JSONObject(Buffer().also { anyone.body!!.writeTo(it) }.readUtf8())
            assertEquals(TubePodcasts.PAGE, body.getString("browseId"))
            assertFalse(body.getJSONObject("context").getJSONObject("user").has("onBehalfOfUser"))
            assertFalse(body.getJSONObject("context").getJSONObject("client").has("visitorData"))
            // Remembered for the process: the account is not asked again
            heard.clear()
            runBlocking { TubePodcasts.pageOf(tube) }
            assertNull(heard.single().header("Cookie"))
            // Any other refusal is the account's own: no second request
            heard.clear()
            TubePodcasts.accountHasNoPage = false
            val refused = InnerTube(OkHttpClient.Builder().addInterceptor { chain ->
                heard += chain.request()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(500).message("Answer")
                    .body("{}".toResponseBody("application/json".toMediaType())).build()
            }.build()) { account }
            assertTrue(runCatching { runBlocking { TubePodcasts.pageOf(refused) } }.isFailure)
            assertEquals(1, heard.size)
            assertFalse(TubePodcasts.accountHasNoPage)
        } finally {
            TubePodcasts.accountHasNoPage = false
        }
    }

    private companion object {
        const val ANYONES = """{"responseContext":{"visitorData":"inventedAnyone07"},"contents":{}}"""
        const val PLAYLIST = "PLinventado0000000000000000000001"
        const val OTHER = "PLinventado0000000000000000000002"
        const val MINUTE = 60_000L
        const val HOUR = 3_600_000L
        const val DAY = 86_400_000L
    }
}
