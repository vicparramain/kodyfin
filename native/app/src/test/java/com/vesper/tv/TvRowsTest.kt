package com.vesper.tv

import com.vesper.tv.apps.PreviewProgram
import com.vesper.tv.apps.TvChannel
import com.vesper.tv.apps.TvListings
import com.vesper.tv.apps.WatchNextRow
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.ContinueOrder
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.VideoMark
import com.vesper.tv.services.Services
import com.vesper.tv.ui.CardChoices
import com.vesper.tv.ui.Choice
import com.vesper.tv.ui.ContinueHidden
import com.vesper.tv.ui.MenuAt
import com.vesper.tv.ui.TvCards
import com.vesper.tv.ui.filledRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Seguir viendo with the household's services' cards (Kodyfin's rule 10) and Recomendado en YouTube (Kodyfin's L20): which
 * of the TV's apps' rows become cards, how the row mixes them by the last activity, their menu and their Ocultar record.
 * Every title, channel and address here is invented.
 */
class TvRowsTest {
    private val now = 1_765_400_000_000L
    private val day = 86_400_000L
    private val netflix = Services.of("netflix")!!
    private val prime = Services.of("prime")!!
    private val byPackage = TvCards.servicesByPackage(listOf(netflix, prime), mapOf("com.netflix.ninja" to "Netflix"))

    private fun row(title: String, packageName: String = "com.netflix.ninja", type: Int = TvListings.CONTINUE,
                    engaged: Long = now - day, position: Long = 600_000L, duration: Long = 2_400_000L,
                    intent: String? = "intent://watch#Intent;package=$packageName;end", thumbnail: String? = null,
                    season: String? = null, episode: String? = null) =
        WatchNextRow(packageName, type, title, season = season, episode = episode, thumbnail = thumbnail, intent = intent,
            engagedMs = engaged, positionMs = position, durationMs = duration)

    private fun id(n: Int) = UUID(0L, n.toLong())
    private fun own(n: Int, name: String, activity: Long?) = Title(id(n), Kind.EPISODE, name, activity = activity)

    @Test
    fun theServicesCardsAreTheirAppsContinueAndNextOfTheHouseholdsServices() {
        val rows = listOf(
            row("El faro del norte", engaged = now - 2 * day, season = "1", episode = "3",
                thumbnail = "https://example.invalid/faro.jpg"),
            row("Bruma", type = TvListings.NEXT, engaged = now - day, position = 0L, season = " 2 ", episode = "08"),
            // Prime Video's app, found by its own package though not in [installed]
            row("Cometa", packageName = "com.amazon.amazonvideo.livingroom", engaged = now - 3 * day),
            // New and the watchlist are not Seguir viendo's
            row("Lo nuevo", type = 2), row("Para luego", type = 3),
            // YouTube's, a Jellyfin app's and an app of no service of the household's
            row("Un vídeo", packageName = TvListings.YOUTUBE), row("Del servidor", packageName = "org.jellyfin.androidtv"),
            row("Ajena", packageName = "com.example.other"),
            // No way back to it, finished, or untouched for months
            row("Sin camino", intent = null), row("Acabada", position = 2_390_000L), row("Olvidada", engaged = now - 200 * day),
            // An older card of the same title in another app: one card a title, the latest
            row("el faro del norte", packageName = "com.amazon.amazonvideo.livingroom", engaged = now - 10 * day),
        )
        val cards = TvCards.services(rows, byPackage, mapOf(8 to "/netflix.png"), now)
        assertEquals(listOf("Bruma", "El faro del norte", "Cometa"), cards.map { it.name })
        val bruma = cards[0]
        assertTrue(bruma.nextUp)
        assertNull(bruma.progress)
        assertEquals(2 to 8, bruma.season to bruma.episode)
        assertEquals((now - day) / 1000, bruma.activity)
        val faro = cards[1]
        assertEquals(0.25f, faro.progress!!, 0.001f)
        assertEquals(30, faro.remainingMinutes)
        assertEquals("https://example.invalid/faro.jpg", faro.art)
        val mark = faro.special as AppCard
        assertEquals("netflix" to "Netflix", mark.service to mark.serviceName)
        assertEquals("/netflix.png", mark.logo)
        assertEquals("com.netflix.ninja", mark.packageName)
        assertEquals(Kind.OTHER, faro.kind)
        assertEquals("prime", (cards[2].special as AppCard).service)
    }

    @Test
    fun aCardsPictureIsAnHttpsAddressAndItsIdHoldsAcrossReads() {
        val content = row("Bruma", thumbnail = "content://com.netflix.ninja.provider/art/1")
        assertNull(TvCards.services(listOf(content), byPackage, emptyMap(), now).single().art)
        val plain = row("Bruma", thumbnail = "http://example.invalid/a.jpg")
        assertNull(TvCards.services(listOf(plain), byPackage, emptyMap(), now).single().art)
        val again = row("BRUMA", engaged = now - 5 * day)
        assertEquals(TvCards.services(listOf(content), byPackage, emptyMap(), now).single().id,
            TvCards.services(listOf(again), byPackage, emptyMap(), now).single().id)
    }

    @Test
    fun atMostTwelveOfTheServicesCards() {
        val rows = (1..20).map { row("Serie $it", engaged = now - it * 1000L) }
        assertEquals(TvCards.SERVICES_MOST, TvCards.services(rows, byPackage, emptyMap(), now).size)
    }

    @Test
    fun aNextEpisodeIsDatedByItsSeriesLastPlayOrItsArrivalAfterIt() {
        assertEquals(100L, ContinueOrder.nextActivity(100L, 50L))
        assertEquals(150L, ContinueOrder.nextActivity(100L, 150L))
        assertEquals(100L, ContinueOrder.nextActivity(100L, null))
        assertNull(ContinueOrder.nextActivity(null, 150L))
    }

    @Test
    fun jellyfinsCardsGoByTheirLastActivityTheUndatedLast() {
        val sorted = ContinueOrder.byActivity(listOf(own(1, "A", 10L), own(2, "B", null), own(3, "C", 30L), own(4, "D", 30L),
            own(5, "E", null), own(6, "F", 20L)))
        assertEquals(listOf("C", "D", "F", "A", "B", "E"), sorted.map { it.name })
    }

    @Test
    fun theRowMixesBothByTheLastActivityJellyfinFirstOnATie() {
        val mine = listOf(own(1, "Bruma", 300L), own(2, "Cometa", 200L), own(3, "Faro", 100L))
        val theirs = listOf(own(11, "Ébano", 250L), own(12, "Niebla", 200L), own(13, "Olivos", 50L))
        assertEquals(listOf("Bruma", "Ébano", "Cometa", "Niebla", "Faro", "Olivos"),
            ContinueOrder.merge(mine, theirs).map { it.name })
        // Twenty at most
        val many = (1..25).map { own(100 + it, "Suya $it", 1000L - it) }
        assertEquals(ContinueOrder.MOST, ContinueOrder.merge(mine, many).size)
        // Nothing of the services': Jellyfin's row as it was
        assertEquals(mine, ContinueOrder.merge(mine, emptyList()))
    }

    @Test
    fun anUndatedCardGoesAfterEveryDatedOneOfTheOtherSide() {
        val mine = listOf(own(1, "Bruma", 300L), own(2, "Cometa", null))
        val theirs = listOf(own(11, "Ébano", 100L), own(12, "Niebla", null))
        assertEquals(listOf("Bruma", "Ébano", "Cometa", "Niebla"), ContinueOrder.merge(mine, theirs).map { it.name })
    }

    @Test
    fun aServicesCardOfATitleJellyfinsRowShowsStaysOut() {
        val mine = listOf(own(1, "Dune (2021)", 100L))
        val theirs = listOf(own(11, "DUNE", 500L), own(12, "Blade Runner 2049", 400L), own(13, "Él, ¿quién?", 300L))
        assertEquals(listOf("Blade Runner 2049", "Él, ¿quién?", "Dune (2021)"), ContinueOrder.merge(mine, theirs).map { it.name })
        assertEquals("el quien", ContinueOrder.sameName("Él, ¿quién?"))
        assertEquals("dune", ContinueOrder.sameName(" Dune (2021) "))
        assertEquals("blade runner 2049", ContinueOrder.sameName("Blade Runner 2049"))
    }

    @Test
    fun seguirViendoTakesTheServicesCardsAndYoutubesRowItsVideos() {
        val mine = listOf(own(1, "Bruma", 300L))
        val theirs = listOf(own(11, "Ébano", 400L))
        val continuing = Row(InicioRows.CONTINUE, "Seguir viendo", RowShape.LANDSCAPE, mine)
        assertEquals(listOf("Ébano", "Bruma"), filledRow(continuing, emptyMap(), null, emptyMap(), theirs).titles.map { it.name })
        assertEquals(mine, filledRow(continuing, emptyMap(), null, emptyMap()).titles)
        // Nothing of Jellyfin's in progress: the services' alone
        assertEquals(theirs, filledRow(continuing.copy(titles = emptyList()), emptyMap(), null, emptyMap(), theirs).titles)
        val youtube = Row(InicioRows.YOUTUBE, "Recomendado en YouTube", RowShape.LANDSCAPE, emptyList(), pending = true)
        val videos = listOf(own(21, "Un vídeo", null))
        val filled = filledRow(youtube, emptyMap(), null, emptyMap(), videos = videos)
        assertEquals(videos, filled.titles)
        assertTrue(!filled.pending)
        // No videos yet: the row keeps its place and takes no room
        assertTrue(filledRow(youtube, emptyMap(), null, emptyMap()).pending)
    }

    @Test
    fun youtubesRowIsItsRecommendedChannelInItsOrder() {
        val channels = listOf(TvChannel(1, TvListings.YOUTUBE, "Suscripciones"), TvChannel(2, TvListings.YOUTUBE, "Recomendados"),
            TvChannel(3, "com.example.other", "Recomendados"))
        fun video(id: Long, channel: Long, title: String, weight: Int = 0, packageName: String = TvListings.YOUTUBE,
                  thumbnail: String? = "https://i.ytimg.com/vi/vid$id/maxresdefault.jpg") =
            PreviewProgram(id, packageName, channel, title, thumbnail = thumbnail, intent = "https://www.youtube.com/watch?v=vid$id",
                weight = weight, durationMs = 754_000L, author = " Un canal ")
        val programs = listOf(video(10, 1, "De suscripciones"), video(20, 2, "Segundo", weight = 5), video(21, 2, "Primero", weight = 9),
            video(22, 2, "Tercero", weight = 5), video(23, 2, "Repetido", weight = 1, thumbnail = "https://i.ytimg.com/vi/vid20/hqdefault.jpg"),
            video(30, 3, "De otra app", packageName = "com.example.other"))
        val videos = TvCards.videos(channels, programs, mapOf(TvCards.YOUTUBE_PROVIDER to "/youtube.png"))
        assertEquals(listOf("Primero", "Segundo", "Tercero"), videos.map { it.name })
        val first = videos.first()
        assertEquals("https://i.ytimg.com/vi/vid21/hqdefault.jpg", first.art)
        val mark = first.special as VideoMark
        assertEquals("Un canal", mark.author)
        assertEquals(754_000L, mark.durationMs)
        assertEquals("/youtube.png", mark.logo)
        assertEquals(TvListings.YOUTUBE, mark.packageName)
        // Without a recommended channel, its first with videos
        assertEquals(listOf("De suscripciones"), TvCards.videos(channels.take(1), programs).map { it.name })
        assertTrue(TvCards.videos(emptyList(), programs).isEmpty())
    }

    @Test
    fun aServicesCardsMenuGoesOnInItsAppOrTakesItOff() {
        val card = TvCards.services(listOf(row("Bruma")), byPackage, emptyMap(), now).single()
        assertEquals(listOf(Choice.CONTINUE_ON, Choice.HIDE_SERVICE_CARD),
            CardChoices.of(card, MenuAt.CONTINUE, favourite = false, played = false, saved = false, resumable = false))
    }

    @Test
    fun aServicesCardTakenOffComesBackWhenItsAppDatesItAnew() {
        val card = TvCards.services(listOf(row("Bruma")), byPackage, emptyMap(), now).single()
        assertEquals("app:com.netflix.ninja:bruma", ContinueHidden.keyOf(card))
        val hidden = listOf(ContinueHidden.Mark(ContinueHidden.keyOf(card), ContinueHidden.markerOf(card), 10L))
        assertTrue(!ContinueHidden.shows(hidden, card))
        val later = TvCards.services(listOf(row("Bruma", engaged = now - 1000L)), byPackage, emptyMap(), now).single()
        assertTrue(ContinueHidden.shows(hidden, later))
    }
}
