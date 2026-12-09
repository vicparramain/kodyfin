package com.vesper.tv

import com.vesper.tv.ai.Gemini
import com.vesper.tv.ai.Reply
import com.vesper.tv.ai.ResumenAi
import com.vesper.tv.ai.Transport
import com.vesper.tv.resumen.LoggedPlay
import com.vesper.tv.resumen.Resumen
import com.vesper.tv.resumen.Resumen.Period
import com.vesper.tv.resumen.Resumen.PeriodKind
import com.vesper.tv.resumen.Resumen.Watched
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Tu resumen's rules (Kodyfin's tests/test_wrapped.py, without Trakt). Every title, id and play here is invented. */
class ResumenTest {
    private val utc = ZoneOffset.UTC
    private val november = Period(PeriodKind.MONTH, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1))
    private val orilla = UUID(0, 101)
    private val kaze = UUID(0, 102)
    private val series = mapOf(
        orilla to Resumen.Show(orilla, "Orilla Norte", 2024, listOf("Drama"), "7001"),
        kaze to Resumen.Show(kaze, "Kaze no Michi", 2025, listOf("Animation"), "7002"),
    )

    private fun at(text: String) = Instant.parse(text).epochSecond

    private fun film(id: Long, name: String, year: Int, tmdb: String?, genres: List<String>, minutes: Int, last: String,
                     favourite: Boolean = false, played: Boolean = true, position: Double = 0.0) =
        Watched(UUID(0, id), false, name, year, genres, minutes.toDouble(), tmdb, played = played, lastPlayed = at(last),
            position = position, favourite = favourite, rating = 7.1)

    private fun episode(id: Long, show: UUID, number: Int, minutes: Int, last: String, played: Boolean = true, position: Double = 0.0) =
        Watched(UUID(0, id), true, "Episodio $number", 2026, emptyList(), minutes.toDouble(), seriesId = show,
            seriesName = series.getValue(show).name, season = 1, number = number, played = played, lastPlayed = at(last), position = position)

    private val faro = film(1, "Faro del Norte", 2021, "9001", listOf("Drama", "Mystery"), 120, "2026-11-06T21:00:00Z", favourite = true)
    private val started = episode(206, orilla, 6, 45, "2026-11-21T20:20:00Z", played = false, position = 20.0)

    private fun plays(): List<Resumen.Play> {
        val played = listOf(faro,
            film(2, "Cobalto", 2019, "9002", listOf("Science Fiction"), 100, "2026-11-13T22:00:00Z"),
            film(3, "Marea", 2020, "9003", listOf("Comedy"), 90, "2026-12-01T10:00:00Z"), // after it
            episode(201, orilla, 1, 45, "2026-11-14T20:00:00Z"),
            episode(202, orilla, 2, 45, "2026-11-14T21:00:00Z"),
            episode(203, orilla, 3, 45, "2026-11-15T20:00:00Z"),
            episode(204, orilla, 4, 45, "2026-11-16T20:00:00Z"),
            episode(205, orilla, 5, 45, "2026-11-21T19:00:00Z"),
            episode(301, kaze, 1, 24, "2026-11-17T20:00:00Z"),
            episode(302, kaze, 2, 24, "2026-11-18T20:00:00Z"),
            episode(303, kaze, 3, 24, "2026-11-18T20:30:00Z"))
        val logged = listOf(
            // Faro del Norte the first time, which Jellyfin's one date (its last play) hides
            LoggedPlay(faro.id, at("2026-11-01T21:00:00Z"), at("2026-11-01T23:00:00Z"), 118.0) to faro,
            LoggedPlay(started.id, at("2026-11-21T20:00:00Z"), at("2026-11-21T20:20:00Z"), 20.0) to started,
            LoggedPlay(UUID(0, 999), at("2026-11-02T20:00:00Z"), at("2026-11-02T21:00:00Z"), 60.0) to null, // gone from the library
        )
        return Resumen.playsOf(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), played, listOf(started), series, logged,
            anime = setOf(kaze))
    }

    private fun summary() = Resumen.summarize(plays(), november, utc)!!

    @Test
    fun oneViewingToldByTheLogAndJellyfinIsOnePlayAndOnlyThePeriodCounts() {
        val plays = plays()
        assertEquals(listOf(1 to Resumen.Source.LOG, 6 to Resumen.Source.JELLYFIN),
            plays.filter { it.title.name == "Faro del Norte" }.map { Instant.ofEpochSecond(it.at).atZone(utc).dayOfMonth to it.source })
        val begun = plays.filter { it.key.endsWith(":1:6") }
        assertEquals(listOf(Triple(Resumen.Source.LOG, 20.0, false)), begun.map { Triple(it.source, it.minutes, it.complete) })
        assertEquals(setOf("Faro del Norte", "Cobalto", "Orilla Norte", "Kaze no Michi"), plays.mapTo(HashSet()) { it.title.name })
        assertEquals(655.0, plays.sumOf { it.minutes }, 1e-9)
    }

    @Test
    fun theSummaryOfAMonth() {
        val summary = summary()
        assertEquals(listOf(11, 2, 8, 2), listOf(summary.hours, summary.films, summary.episodes, summary.series))
        assertEquals("Orilla Norte", summary.topSeries!!.brief.name)
        assertEquals(listOf(5, 4, 245), listOf(summary.topSeries!!.episodes, summary.topSeries!!.hours, summary.topSeries!!.minutes))
        assertEquals(Triple("Faro del Norte", 2, "again"), summary.topFilm!!.let { Triple(it.brief.name, it.plays, it.why) })
        assertEquals(listOf(Resumen.GenreShare("Drama", 56), Resumen.GenreShare("Misterio", 18), Resumen.GenreShare("Ciencia ficción", 15),
            Resumen.GenreShare("Animación", 11)), summary.genres)
        assertEquals(4 to 34, summary.weekday to summary.weekdayShare) // Friday
        assertEquals(Triple(6, LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 18)), Triple(summary.streak, summary.streakFrom, summary.streakTo))
        assertEquals(9 to 11, summary.activeDays to summary.animeShare)
        assertEquals(30, summary.periodDays)
        assertEquals(listOf("hours", "top", "favourites", "genres", "days", "anime", "closing"), Resumen.cards(summary))
        assertEquals(listOf("Orilla Norte", "Faro del Norte", "Cobalto", "Kaze no Michi"), summary.titles.map { it.brief.name })
        assertEquals(orilla to kaze, summary.genreTitle to summary.animeTitle)
        assertEquals(listOf("Cobalto", "Kaze no Michi"), summary.others.map { it.name })
        assertEquals(Resumen.AiState(), summary.ai)
    }

    @Test
    fun tooLittleWatchedMakesNoSummary() {
        assertNull(Resumen.summarize(emptyList(), november, utc))
        assertNull(Resumen.summarize(plays().take(3).map { it.copy(minutes = 10.0) }, november, utc))
    }

    @Test
    fun theMonthsOfferedAndTheYearInDecember() {
        assertEquals(listOf("2026", "2026-11"), Resumen.offered(LocalDate.of(2026, 12, 2)).map { it.key })
        assertEquals(listOf("2026-12"), Resumen.offered(LocalDate.of(2027, 1, 1)).map { it.key })
        val year = Resumen.offered(LocalDate.of(2026, 12, 31)).first()
        assertEquals(LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 1), year.start to year.end)
        val kept = summary()
        val record = Resumen.Record(mapOf("2026-10" to null, "2026-11" to kept), setOf("2026-10"))
        val today = LocalDate.of(2026, 12, 2)
        val offered = Resumen.keepOffered(record, today)
        assertEquals(Resumen.Record(mapOf("2026-11" to kept), emptySet()), offered)
        assertEquals(listOf("2026"), Resumen.missing(offered, today).map { it.key })
        assertEquals(listOf(kept), Resumen.ready(offered, today))
    }

    @Test
    fun theFileRoundTripsAndABadOneStartsFresh() {
        val record = Resumen.Record(mapOf("2026-11" to summary().copy(texts = mapOf("hours" to "11 horas")), "2026" to null), setOf("2026-11"))
        assertEquals(record, Resumen.read(Resumen.write(record)))
        assertEquals(Resumen.Record(), Resumen.read("{"))
        assertEquals(Resumen.Record(), Resumen.read(null))
    }

    @Test
    fun aSeriesMarkedWatchedAtOnceIsNoPlayButCopiesOfOneFilmAreOne() {
        val marked = (1..8).map { episode(400L + it, orilla, it, 45, "2026-11-20T10:00:%02dZ".format(it)) }
        val copies = listOf(4L, 5L).map { film(it, "Bruma", 2022, "9004", listOf("Drama"), 100, "2026-11-25T21:40:00Z") }
        val plays = Resumen.playsOf(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), marked + copies, series = series)
        assertEquals(listOf("Bruma" to 100.0), plays.map { it.title.name to it.minutes })
    }

    @Test
    fun aCopySwitchedMidFilmIsOneViewingOfTheTitle() {
        // Info's Versión: the player ends the first copy's play and starts the other's (two entries in the log)
        val copies = listOf(4L, 5L).map { film(it, "Bruma", 2022, "9004", listOf("Drama"), 110, "2026-11-25T21:45:00Z") }
        val logged = listOf(
            LoggedPlay(copies[0].id, at("2026-11-25T20:00:00Z"), at("2026-11-25T20:40:00Z"), 40.0) to copies[0],
            LoggedPlay(copies[1].id, at("2026-11-25T20:41:00Z"), at("2026-11-25T21:45:00Z"), 64.0) to copies[1],
        )
        val plays = Resumen.playsOf(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), listOf(copies[1]), logged = logged)
        assertEquals(listOf(Triple("Bruma", 104.0, true)), plays.map { Triple(it.title.name, it.minutes, it.complete) })
    }

    @Test
    fun aFilmBegunMeetsItsLogEntryByItsJellyfinIdThoughListedWithoutIds() {
        val begun = film(4, "Bruma", 2022, "9004", listOf("Drama"), 100, "2026-11-25T21:40:00Z")
        val listed = begun.copy(tmdb = null, genres = emptyList(), played = false, position = 40.0)
        val entry = LoggedPlay(begun.id, at("2026-11-25T21:00:00Z"), at("2026-11-25T21:40:00Z"), 40.0)
        val plays = Resumen.playsOf(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), inProgress = listOf(listed),
            logged = listOf(entry to begun))
        assertEquals(listOf(listOf("movie:tmdb:9004", Resumen.Source.LOG, 40.0, false)),
            plays.map { listOf(it.key, it.source, it.minutes, it.complete) })
    }

    @Test
    fun theRequestSendsOnlyTitlesYearsGenresTypesAndNumbers() {
        val (_, text, schema) = ResumenAi.prompt(summary())
        assertTrue(text, "«Orilla Norte» (2024; serie; drama): 5 episodios, 4 horas" in text)
        assertTrue(text, "«Faro del Norte» (2021; película; drama, misterio), vista 2 veces" in text)
        assertTrue(text, "- Géneros: drama 56 %, misterio 18 %, ciencia ficción 15 %, animación 11 %" in text)
        assertTrue(text, "viernes (34 % de las horas)" in text && "hasta diciembre" in text)
        assertTrue(text, "«Kaze no Michi» (2025; serie de anime; animación)" in text)
        for (private in listOf("00000000-", "9001", "7001", "2026-11-0", "T2")) assertFalse(private, private in text)
        val required = schema.getJSONArray("required")
        assertEquals(listOf("hours", "favourites", "genres", "days", "anime", "closing"), (0 until required.length()).map { required.getString(it) })
    }

    @Test
    fun aLineMustSayOnlyWhatTheSummarySays() {
        val summary = summary()
        fun check(text: String) = ResumenAi.check(text, summary)
        assertEquals("11 horas en Vesper, y «Orilla Norte» se llevó 4 de ellas", check("11 horas en Vesper, y «Orilla Norte» se llevó 4 de ellas."))
        assertEquals("Los viernes son lo tuyo: 34 % de tus horas", check("los viernes son lo tuyo: 34 % de tus horas"))
        assertEquals("", check("Casi 3 días enteros de tele")) // a number it worked out
        assertEquals("", check("«Cobalto Rojo» te atrapó")) // a title it was not given
        assertEquals("", check("Los sábados son lo tuyo")) // another weekday
        assertEquals("", check("Mejor que en octubre")) // another month
        assertEquals("", check("Mucho terror este mes")) // a genre the summary does not have
        assertEquals("", check("Habéis visto mucho drama")) // the plural
        assertEquals("", check("Os ha gustado el drama"))
        assertEquals("Hasta diciembre, con más «Orilla Norte»", check("Hasta diciembre, con más «Orilla Norte»"))
        assertEquals("Un poco de anime entre tanto drama", check("Un poco de anime entre tanto drama"))
        assertEquals("", check("El drama domina, con títulos como «Cobalto»")) // a genre said of a title not of it
        assertEquals("Drama a tope con «Orilla Norte»", check("Drama a tope con «Orilla Norte»"))
        assertEquals("", check("El anime llegó con «Orilla Norte»")) // not anime
        assertEquals("El anime llegó con «Kaze no Michi»", check("El anime llegó con «Kaze no Michi»"))
        assertEquals("", check("Tu lista de noviembre")) // words the UI never says
        assertEquals("", check("«Orilla Norte» y «Cobalto»»"))
        assertEquals("", check("x".repeat(95)))
    }

    @Test
    fun aLineSaysItPlainlyWithItsGenresInLowerCase() {
        val summary = summary()
        fun check(text: String) = ResumenAi.check(text, summary)
        // Flash-Lite's line of 8 December 2026, with this summary's share
        assertEquals("", check("El peso gordo ha sido para Ciencia ficción con el 15 %"))
        assertEquals("", check("La reina del mes fue «Orilla Norte»"))
        assertEquals("", check("El drama, indiscutible, con «Orilla Norte»"))
        assertEquals("Mucha ciencia ficción este mes, con «Cobalto»", check("Mucha Ciencia ficción este mes, con «Cobalto»"))
        assertEquals("Drama y más drama con «Orilla Norte»", check("Drama y más Drama con «Orilla Norte»"))
        // A title keeps its own capitals, and so does a genre that opens a sentence
        assertEquals("Viste «Drama Total» y mucho drama", ResumenAi.lowerGenres("Viste «Drama Total» y mucho Drama", listOf("Drama")))
        assertEquals("Mucho cine. Drama a tope", ResumenAi.lowerGenres("Mucho cine. Drama a tope", listOf("Drama")))
        assertEquals("Tu mes: ciencia ficción", ResumenAi.lowerGenres("Tu mes: Ciencia Ficción", listOf("Ciencia ficción")))
    }

    @Test
    fun aNumberSaidWithItsUnitMustBeThatUnits() {
        val summary = summary()
        fun check(text: String) = ResumenAi.check(text, summary)
        // The 9 days with something watched are no streak: the streak is 6
        assertEquals("", check("Menuda racha de 9 días este noviembre, nos vemos en diciembre"))
        assertEquals("", check("Sumaste 9 días seguidos de tele"))
        assertEquals("Tu racha más larga fue de 6 días seguidos", check("Tu racha más larga fue de 6 días seguidos"))
        assertEquals("", check("Viste 4 episodios de «Orilla Norte»")) // its 4 are hours
        assertEquals("", check("Pasaste 5 horas con «Orilla Norte»")) // its 5 are episodes
        assertEquals("Has visto 5 episodios y 4 horas de «Orilla Norte»", check("Has visto 5 episodios y 4 horas de «Orilla Norte»"))
        assertEquals("El viernes manda con el 34 por ciento y 9 días con algo visto",
            check("El viernes manda con el 34 por ciento y 9 días con algo visto"))
    }

    @Test
    fun flashLitesAnswerToTheAdjustedPromptKeepsItsPlainLines() {
        // gemini-3.5-flash-lite's answer to this summary's prompt after «Ajusta» (9 December 2026, one live request)
        val answer = JSONObject()
            .put("hours", "Tus 11 horas de tele se fueron sobre todo al drama")
            .put("favourites", "Tu serie del mes fue «Orilla Norte» con 5 episodios")
            .put("genres", "El drama mandó con el 56 %, como en «Cobalto»")
            .put("days", "El viernes fue tu día fuerte y sumaste 6 días seguidos")
            .put("anime", "El anime ocupó el 11 %, con «Kaze no Michi»")
            .put("closing", "Menuda racha de 9 días este noviembre, nos vemos en diciembre")
        val kept = ResumenAi.settle(answer, summary())
        // «Cobalto» is science fiction, not drama; the 9 days are no streak
        assertEquals(listOf("hours", "favourites", "days", "anime"), kept.keys.toList())
    }

    @Test
    fun flashLitesAnswerOfThisSummaryLosesOnlyItsWrongClaim() {
        // gemini-3.5-flash-lite's answer to this summary's prompt, 8 December 2026 (one live request)
        val answer = JSONObject()
            .put("hours", "El drama se ha llevado tu tiempo este mes entre tanta pantalla")
            .put("favourites", "Has visto 5 episodios y 4 horas de «Orilla Norte» y «Faro del Norte» dos veces")
            .put("genres", "El drama manda con el 56 por ciento y «Cobalto» de protagonista")
            .put("days", "El viernes es tu gran día de tele y has clavado seis jornadas seguidas")
            .put("anime", "El anime se queda con el 11 por ciento gracias a «Kaze no Michi»")
            .put("closing", "Viernes de misterio y buen drama que se despiden hasta diciembre")
        val kept = ResumenAi.settle(answer, summary())
        // «Cobalto» is science fiction, not drama
        assertEquals(listOf("hours", "favourites", "days", "anime", "closing"), kept.keys.toList())
        assertEquals("El anime se queda con el 11 por ciento gracias a «Kaze no Michi»", kept["anime"])
    }

    @Test
    fun theAnswerKeepsWhatPassesAndAFailedRequestTriesAgainADayLater() {
        val summary = summary()
        val answer = JSONObject().put("hours", "11 horas de buena compañía").put("counts", "99 películas").put("closing", "Hasta diciembre")
        assertEquals(mapOf("hours" to "11 horas de buena compañía", "closing" to "Hasta diciembre"), ResumenAi.settle(answer, summary))
        assertTrue(Resumen.aiDue(summary, 0))
        val failed = Resumen.settleAi(summary, 1000, error = "quota")
        assertEquals(Resumen.AiState(Resumen.PENDING, 1, 1000 + Resumen.AI_RETRY, "quota"), failed.ai)
        assertFalse(Resumen.aiDue(failed, 2000))
        assertTrue(Resumen.aiDue(failed, 1000 + Resumen.AI_RETRY))
        val done = Resumen.settleAi(failed, 3000, texts = mapOf("hours" to "11 horas"))
        assertEquals(Resumen.OK to mapOf("hours" to "11 horas"), done.ai.state to done.texts)
        assertFalse(Resumen.aiDue(done, Long.MAX_VALUE))
        var last = summary
        repeat(Resumen.AI_TRIES) { last = Resumen.settleAi(last, 0, error = "busy") }
        assertEquals(Resumen.FAILED, last.ai.state)
    }

    private class Fake(val reply: Reply) : Transport {
        val sent = mutableListOf<JSONObject?>()
        override fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): Reply {
            sent += body?.let { JSONObject(String(it, Charsets.UTF_8)) }
            return reply
        }
    }

    @Test
    fun askSendsThePromptAtTemperatureFourTenths() = runBlocking {
        val lines = JSONObject().put("anime", "Un 11 % de anime, con «Kaze no Michi»").put("days", "Los sábados son lo tuyo")
        val fake = Fake(Reply(200, emptyMap(), JSONObject()
            .put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP")
                .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", lines.toString()))))))
            .put("usageMetadata", JSONObject().put("promptTokenCount", 600).put("candidatesTokenCount", 90))
            .put("modelVersion", "gemini-3.5-flash-lite-001").toString().toByteArray()))
        var now = 0L
        val client = Gemini("k3y-made-up", fake, sleep = { now += it }, clock = { now }, random = { .5 })
        val (texts, _) = ResumenAi.ask(client, summary())
        assertEquals(mapOf("anime" to "Un 11 % de anime, con «Kaze no Michi»"), texts)
        assertEquals(.4, fake.sent.single()!!.getJSONObject("generationConfig").getDouble("temperature"), 1e-9)
    }
}
