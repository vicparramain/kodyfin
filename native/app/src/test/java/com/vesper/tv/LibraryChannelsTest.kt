package com.vesper.tv

import com.vesper.tv.live.Genre
import com.vesper.tv.live.LibraryArt
import com.vesper.tv.live.LibraryChannel
import com.vesper.tv.live.LibraryDays
import com.vesper.tv.live.LibraryFiles
import com.vesper.tv.live.LibraryItem
import com.vesper.tv.live.LibraryKind
import com.vesper.tv.live.LibraryPool
import com.vesper.tv.live.LibraryPools
import com.vesper.tv.live.LibrarySchedule
import com.vesper.tv.live.LibrarySeries
import com.vesper.tv.live.LibraryShow
import com.vesper.tv.live.PlayedEpisode
import com.vesper.tv.live.PlayedFilm
import com.vesper.tv.live.Programme
import com.vesper.tv.player.LibraryStreams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Vesper's own channels (live/Library.kt): what each may air (only what the household has seen), a day's timeline (the
 * same every time, one day after another with no gap), tuning in at the minute it has reached, and the files. Invented
 * titles and ids.
 */
class LibraryChannelsTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    /** 8 December 2026, the day the channels were asked for. */
    private val day = LocalDate.of(2026, 12, 8).toEpochDay()
    private val sixAm = LibrarySchedule.startOf(day, madrid)
    private val min = 60L

    private fun episodes(series: String, count: Int, minutes: Long = 22, season: Int = 1) = (1..count).map {
        PlayedEpisode("$series-s${season}e$it", series, season, it, "Episodio $it", seconds = minutes * min)
    }

    private fun item(show: String, n: Int, minutes: Long = 22) = LibraryItem("$show-$n", show, 1, n, seconds = minutes * min)

    /** A comedy channel of four invented sitcoms, 30 episodes each: 44 hours. */
    private val comedy = LibraryChannel(LibraryKind.COMEDY,
        listOf("faro", "mendieta", "portal", "taller").associateWith { LibraryShow(it, it.replaceFirstChar(Char::uppercase), null) },
        listOf("faro", "mendieta", "portal", "taller").flatMap { show -> (1..30).map { item(show, it) } })

    private val subtitle: (LibraryItem) -> String? = { "T${it.season} · E${it.number}" }

    @Test
    fun onlyWhatTheHouseholdHasSeenAirs() {
        val series = listOf(
            LibrarySeries("faro", "El faro de los Mendieta", listOf("Comedy")),
            LibrarySeries("portal", "Portal 7", listOf("Comedia", "Drama")),
            LibrarySeries("taller", "El taller", listOf("Comedia")),
            LibrarySeries("nuevo", "Recién llegados", listOf("Comedia")),
            LibrarySeries("estrella", "Brigada Estrella", listOf("Animation", "Action"), anime = true),
            LibrarySeries("kaito", "Kaito y el dragón", listOf("Anime")),
            LibrarySeries("sora", "Sora no michi", listOf("Animación"), anime = true),
            LibrarySeries("bosques", "Bosques del norte", listOf("Documentary")),
        )
        // Portal 7 under way: three episodes played, the fourth begun and left (not played), the rest unseen. Recién
        // llegados never started: none of its episodes is in what Jellyfin says was played
        val played = episodes("faro", 40) + episodes("portal", 3) + episodes("taller", 40) +
            episodes("estrella", 26, minutes = 24) + episodes("kaito", 26, minutes = 24) + episodes("sora", 26, minutes = 24) +
            episodes("bosques", 12, minutes = 50)
        val films = listOf(
            PlayedFilm("cometa", "Polvo de cometa", listOf("Ciencia ficción"), seconds = 132 * min, liked = true),
            PlayedFilm("tanger", "Ocho noches en Tánger", listOf("Suspense"), seconds = 111 * min, liked = false),
        )
        val pool = LibraryPools.build(1L, day, series, played, films)
        val comedia = pool.channels.single { it.kind == LibraryKind.COMEDY }
        // The episodes played, and nothing past where the household is: Portal 7 airs its first three alone
        assertEquals(listOf(1, 2, 3), comedia.items.filter { it.show == "portal" }.map { it.number })
        assertTrue(comedia.items.none { it.show == "nuevo" })
        assertEquals(setOf("faro", "portal", "taller"), comedia.shows.keys)
        // Anime by its library or its genre; an anime never goes to Animación
        val anime = pool.channels.single { it.kind == LibraryKind.ANIME }
        assertEquals(setOf("estrella", "kaito", "sora"), anime.shows.keys)
        assertEquals(78, anime.items.size)
        assertTrue(pool.channels.none { it.kind == LibraryKind.ANIMATION })
        // Too little to fill a day and a little more: no Documentales (one series, 10 h), no Cine (one film liked)
        assertTrue(pool.channels.none { it.kind == LibraryKind.DOCUMENTARY })
        assertTrue(pool.channels.none { it.kind == LibraryKind.FILMS })
    }

    @Test
    fun aSeriesNeverStartedAirsItsFirstEpisodeAlone() {
        val series = listOf(LibrarySeries("faro", "El faro", listOf("Comedia"), rating = 8f)) +
            (1..12).map { LibrarySeries("nueva$it", "Nueva $it", listOf("Comedy"), rating = 7f + it / 10f) } +
            listOf(LibrarySeries("floja", "Floja", listOf("Comedia"), rating = 5f),
                LibrarySeries("peques", "Los peques", listOf("Animación", "Kids"), rating = 9f),
                LibrarySeries("portal", "Portal 7", listOf("Comedia"), rating = 9f))
        val firsts = (1..12).map { PlayedEpisode("nueva$it-1", "nueva$it", 1, 1, seconds = 30 * min) } + listOf(
            PlayedEpisode("floja-1", "floja", 1, 1, seconds = 30 * min),
            PlayedEpisode("peques-1", "peques", 1, 1, seconds = 30 * min),
            // A series begun: its first episode is in what was played, never a first episode
            PlayedEpisode("portal-s1e1", "portal", 1, 1, seconds = 30 * min),
            // Not a first episode at all
            PlayedEpisode("nueva1-2", "nueva1", 1, 2, seconds = 30 * min),
        )
        val played = episodes("faro", 40, minutes = 45) + episodes("portal", 2)
        val pool = LibraryPools.build(1L, day, series, played, emptyList(), firsts)
        val comedia = pool.channels.single { it.kind == LibraryKind.COMEDY }
        val pilots = comedia.items.filter { it.pilot }
        assertEquals((1..12).map { "nueva$it-1" }.toSet(), pilots.map { it.id }.toSet())
        // Seen, not first episodes: the series begun keeps its two, played
        assertEquals(listOf("portal-s1e1", "portal-s1e2"), comedia.items.filter { it.show == "portal" }.map { it.id })
        assertTrue(comedia.items.filter { it.show == "portal" }.none { it.pilot })
        // A day of it: what was seen (30 h) can fill the day, so a quarter or so of first episodes
        val until = LibrarySchedule.startOf(day + 1, madrid)
        val programmes = LibrarySchedule.day(comedia, day, sixAm, until, emptySet(), subtitle)
        val share = programmes.count { it.item?.endsWith("-1") == true && it.item?.startsWith("nueva") == true }.toDouble() / programmes.size
        assertTrue("first episodes $share", share in .08..0.5)
        // A channel of first episodes alone (no anime seen): each once
        val anime = LibraryChannel(LibraryKind.ANIME, (1..60).associate { "a$it" to LibraryShow("a$it", "Anime $it", null) },
            (1..60).map { LibraryItem("a$it-1", "a$it", 1, 1, seconds = 24 * min, pilot = true) })
        val only = LibrarySchedule.day(anime, day, sixAm, until, emptySet(), subtitle)
        assertEquals(only.size, only.map { it.item }.toSet().size)
    }

    @Test
    fun cineTakesTheFilmsLikedThenTheBestRatedNeverOneDisliked() {
        val liked = (1..8).map { PlayedFilm("gusta$it", "Película $it", listOf("Drama"), seconds = 120 * min, liked = true) }
        val others = (1..20).map { PlayedFilm("otra$it", "Otra $it", listOf("Drama"), seconds = 100 * min, rating = it.toFloat() / 2) }
        val disliked = PlayedFilm("nogusta", "No me gustó", listOf("Drama"), seconds = 100 * min, liked = false, rating = 9.9f)
        val pool = LibraryPools.build(1L, day, emptyList(), emptyList(), liked + others + disliked)
        val cine = pool.channels.single { it.kind == LibraryKind.FILMS }
        val ids = cine.items.map { it.id }.toSet()
        assertTrue(liked.all { it.id in ids })
        assertFalse("nogusta" in ids)
        // The liked fall short of 40 hours (16): the best rated others follow until they reach it, the worst left out
        assertTrue("otra20" in ids && "otra19" in ids)
        assertFalse("otra1" in ids)
        assertTrue(cine.items.sumOf { it.seconds } >= LibraryPools.FILMS_HOURS * 3600)
    }

    @Test
    fun aDayIsTheSameEveryTimeAndRunsPastTheNextDaysStart() {
        val until = LibrarySchedule.startOf(day + 1, madrid)
        val one = LibrarySchedule.day(comedy, day, sixAm, until, emptySet(), subtitle)
        val again = LibrarySchedule.day(comedy, day, sixAm, until, emptySet(), subtitle)
        assertEquals(one, again)
        assertNotEquals(one, LibrarySchedule.day(comedy, day + 1, sixAm, until, emptySet(), subtitle))
        // From the day's start, one after another with no gap, the last one past the next day's start
        assertEquals(sixAm, one.first().start)
        one.zipWithNext().forEach { (a, b) -> assertEquals(a.stop, b.start) }
        assertTrue(one.last().stop >= until && one.last().start < until)
        // A title never follows itself; nothing comes back before every other has aired once (66 of 120 here)
        one.zipWithNext().forEach { (a, b) -> assertNotEquals(a.title, b.title) }
        assertEquals(one.size, one.map { it.item }.toSet().size)
        assertTrue(one.all { it.genre == Genre.COMEDY && it.item != null && it.subtitle?.startsWith("T1 · E") == true })
    }

    @Test
    fun yesterdaysProgrammesComeLast() {
        val until = LibrarySchedule.startOf(day + 1, madrid)
        val first = LibrarySchedule.day(comedy, day, sixAm, until, emptySet(), subtitle)
        val next = LibrarySchedule.day(comedy, day + 1, until, until + 24 * 3600, first.mapNotNull { it.item }.toSet(), subtitle)
        // Each title airs what it did not air the day before first, then the rest
        val aired = first.mapNotNull { it.item }.toSet()
        for ((show, items) in comedy.items.groupBy { it.show }) {
            val unaired = items.count { it.id !in aired }
            val order = next.filter { it.title.equals(show, ignoreCase = true) }.map { it.item in aired }
            assertTrue("$show: yesterday's first", order.take(unaired).none { it })
        }
    }

    @Test
    fun theDaysFollowOneAnotherAndAreKeptAsMade() {
        val pool = LibraryPool(1L, day, listOf(comedy))
        val noon = sixAm + 6 * 3600
        val days = LibraryDays.ensure(pool, LibraryDays.NONE, noon, madrid, subtitle)
        val programmes = days.of(LibraryKind.COMEDY.key)
        assertEquals(setOf(day, day + 1), days.days.keys)
        // Today from 6:00, tomorrow from where today's last programme ends: no gap, no overlap
        assertEquals(sixAm, programmes.first().start)
        programmes.zipWithNext().forEach { (a, b) -> assertEquals(a.stop, b.start) }
        // A pool made again later changes no day already made
        val other = LibraryPool(2L, day, listOf(comedy.copy(items = comedy.items.take(40))))
        assertEquals(days, LibraryDays.ensure(other, days, noon, madrid, subtitle))
        // The next morning: yesterday kept for the hour behind, the day after made, the day before yesterday let go
        val later = LibraryDays.ensure(pool, days, noon + 24 * 3600, madrid, subtitle)
        assertEquals(setOf(day, day + 1, day + 2), later.days.keys)
        val after = LibraryDays.ensure(pool, later, noon + 48 * 3600, madrid, subtitle)
        assertFalse(day in after.days.keys)
    }

    @Test
    fun tuningInJoinsAtTheMinuteReached() {
        val programmes = listOf(
            Programme(sixAm, sixAm + 22 * min, "Faro", item = "a"),
            Programme(sixAm + 22 * min, sixAm + 44 * min, "Portal", item = "b"),
            Programme(sixAm + 44 * min, sixAm + 66 * min, "Taller", item = "c"),
        )
        val (on, offset) = LibrarySchedule.tuneIn(programmes, sixAm + 30 * min) ?: error("nothing on")
        assertEquals("b", on.item)
        assertEquals(8 * min, offset)
        // Its file ended a little early: the next one from its start, not again at the clock's minute
        assertEquals("c" to 0L, LibrarySchedule.tuneIn(programmes, sixAm + 43 * min, ended = sixAm + 22 * min)?.let { it.first.item to it.second })
        // It ended late: the next one where the clock has reached
        assertEquals("c" to 2 * min, LibrarySchedule.tuneIn(programmes, sixAm + 46 * min, ended = sixAm + 22 * min)?.let { it.first.item to it.second })
        assertNull(LibrarySchedule.tuneIn(programmes, sixAm + 70 * min))
    }

    @Test
    fun aBroadcastDayStartsAtSix() {
        val local = LocalDate.of(2026, 12, 8)
        fun at(hour: Int, minute: Int) = local.atTime(hour, minute).atZone(madrid).toEpochSecond()
        assertEquals(day - 1, LibrarySchedule.dayOf(at(5, 59), madrid))
        assertEquals(day, LibrarySchedule.dayOf(at(6, 0), madrid))
        assertEquals(day, LibrarySchedule.dayOf(at(23, 30), madrid))
        // The spring's lost hour moves nothing: 6:30 is still that day's
        val spring = LocalDate.of(2027, 3, 28)
        assertEquals(spring.toEpochDay(), LibrarySchedule.dayOf(spring.atTime(6, 30).atZone(madrid).toEpochSecond(), madrid))
        assertEquals(23 * 3600L, LibrarySchedule.startOf(spring.toEpochDay(), madrid) - LibrarySchedule.startOf(spring.toEpochDay() - 1, madrid))
    }

    @Test
    fun thePoolAndTheDaysAreKeptAsTheyWere() {
        val pool = LibraryPool(1796760000L, day, listOf(comedy.copy(shows = comedy.shows + ("faro" to LibraryShow("faro", "Faro", "https://shots.invalid/x")))))
        assertEquals(pool, LibraryFiles.readPool(LibraryFiles.writePool(pool)))
        val days = LibraryDays.ensure(pool, LibraryDays.NONE, sixAm + 3600, madrid, subtitle)
        assertEquals(days, LibraryFiles.readDays(LibraryFiles.writeDays(days)))
        assertNull(LibraryFiles.readPool("not json"))
        assertEquals(LibraryDays.NONE, LibraryFiles.readDays(null))
    }

    @Test
    fun aPictureIsAskedAtItsSizeAndTheTokenGoesToJellyfinAlone() {
        val art = "https://jellyfin.example/Items/abc/Images/Backdrop?tag=t&fillWidth=1920&fillHeight=1080&quality=90"
        assertEquals("https://jellyfin.example/Items/abc/Images/Backdrop?tag=t&fillWidth=380&fillHeight=214&quality=90",
            LibraryArt.sized(art, 380, 214))
        assertTrue(LibraryStreams.sameServer("https://jellyfin.example/Videos/abc/stream?static=true", "https://jellyfin.example"))
        assertTrue(LibraryStreams.sameServer("https://jellyfin.example/jf/Videos/abc/stream", "https://jellyfin.example/jf/"))
        assertFalse(LibraryStreams.sameServer("https://rtvelivestream.rtve.es/la1/main.m3u8", "https://jellyfin.example"))
        assertFalse(LibraryStreams.sameServer("http://jellyfin.example/Videos/abc/stream", "https://jellyfin.example"))
        assertFalse(LibraryStreams.sameServer("https://jellyfin.example:8443/Videos/abc", "https://jellyfin.example"))
        assertNotNull(LibraryPools.kindOf(listOf("Documental"), anime = false))
    }
}
