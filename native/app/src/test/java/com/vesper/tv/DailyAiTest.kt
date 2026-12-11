package com.vesper.tv

import com.vesper.tv.ai.AiEntry
import com.vesper.tv.ai.DailyAi
import com.vesper.tv.ai.DailyInput
import com.vesper.tv.ai.DailyResult
import com.vesper.tv.ai.Gemini
import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.Reply
import com.vesper.tv.ai.Said
import com.vesper.tv.ai.Taste
import com.vesper.tv.ai.Transport
import com.vesper.tv.ai.keyOf
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.UUID

/**
 * The daily request (ai/DailyAi): what goes to Gemini, and what of its answer reaches Inicio; Gemini
 * stood in by a fake transport, every title made up.
 */
class DailyAiTest {
    private fun entry(n: Long, name: String, year: Int, kind: Kind, genres: List<String>, rating: Float? = null, said: Said? = null) =
        AiEntry(keyOf(name, year), name, year, kind, genres, rating, id = UUID(0xDA1L, n), said = said)

    private val history = listOf(
        entry(101, "Hielo fino", 2019, Kind.MOVIE, listOf("Suspense"), said = Said.UP),
        entry(102, "Orilla Norte", 2022, Kind.SERIES, listOf("Comedia")),
        entry(103, "Bruma", 2018, Kind.MOVIE, listOf("Suspense"), said = Said.DOWN),
    )
    private val tide = entry(1, "Marea alta", 2021, Kind.MOVIE, listOf("Suspense", "Drama"), 7.8f)
    private val lighthouse = entry(2, "Faro sur", 2025, Kind.MOVIE, listOf("Suspense"), 7.6f)
    private val echo = entry(3, "Casa del eco", 2019, Kind.SERIES, listOf("Comedia"), 7.9f)
    private val dune = entry(4, "Duna", 2020, Kind.MOVIE, listOf("Drama"), 6.5f)
    private val jungle = entry(5, "Selva", 2017, Kind.SERIES, listOf("Aventura"), 7.9f)

    private fun input() = DailyInput(20_000L, 2026, history, listOf(tide, lighthouse, echo, dune), emptyList(), listOf(jungle), emptyList())

    /** The model's answer: a reason said twice, one of praise, a number twice, one outside the list, one as text, a rating not sent. */
    private val answerText = """{"elegidas": [
        {"n": 1, "motivo": "Si te gustó «Hielo fino», más suspense"},
        {"n": 2, "motivo": "Si te gustó «Hielo fino», más suspense"},
        {"n": 3, "motivo": "Otra comedia, como «Orilla Norte»"},
        {"n": 4, "motivo": "Un drama premiado"},
        {"n": 1, "motivo": "Otra vez"},
        {"n": 9, "motivo": "Fuera"},
        {"n": "2", "motivo": "Texto"}],
        "motivos": [{"n": 5, "motivo": "Un 9,9 en TMDb"}]}"""

    private class Fake(vararg val replies: Reply) : Transport {
        val sent = mutableListOf<Triple<String, Map<String, String>, JSONObject?>>()
        override fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): Reply {
            sent += Triple("$method $path", headers, body?.let { JSONObject(String(it, Charsets.UTF_8)) })
            return replies[minOf(sent.size - 1, replies.size - 1)]
        }
    }

    private fun answer(json: String) = Reply(200, emptyMap(), JSONObject()
        .put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP")
            .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", json))))))
        .put("usageMetadata", JSONObject().put("promptTokenCount", 2400).put("candidatesTokenCount", 700))
        .put("modelVersion", "gemini-3.5-flash-lite-001").toString().toByteArray())

    private fun client(fake: Fake): Gemini {
        var now = 0L
        return Gemini("k3y-made-up", fake, sleep = { now += it }, clock = { now }, random = { .5 })
    }

    /** A JSON value as text with its keys sorted, to compare two whatever their order. */
    private fun canonical(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") { "\"$it\":" + canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    @Test
    fun onlyWholeNumbersOfTheListCountEachOnce() {
        assertEquals(3, DailyAi.whole(3))
        assertEquals(3, DailyAi.whole(3L))
        assertEquals(3, DailyAi.whole(3.0))
        assertEquals(13, DailyAi.whole(BigDecimal("13.0")))
        assertNull(DailyAi.whole(3.5))
        assertNull(DailyAi.whole("3"))
        assertNull(DailyAi.whole(true))
        assertNull(DailyAi.whole(null))
        val picks = JSONArray("""[{"n": 6, "motivo": "B"}, {"n": 5, "motivo": "A"}, {"n": 6, "motivo": "C"}, {"n": 4}, {"n": 8}, {"motivo": "D"}]""")
        assertEquals(listOf(1 to "B", 0 to "A"), DailyAi.numbered(picks, 5, listOf(tide, lighthouse)))
    }

    @Test
    fun thePromptNamesTitlesByNumberWithTheirFactsAlone() {
        val (system, prompt, schema) = DailyAi.prompt(input())
        assertEquals(DailyAi.SYSTEM, system)
        assertTrue(prompt.contains("- Hielo fino (2019) · película · Suspense · Me gusta\n"))
        assertTrue(prompt.contains("- Bruma (2018) · película · Suspense · No me gusta\n"))
        assertTrue(prompt.contains("\n1. Marea alta (2021) · película · Suspense, Drama · nota 7,8 en TMDb\n"))
        assertTrue(prompt.contains("\n3. Casa del eco (2019) · serie · Comedia · nota 7,9 en TMDb\n"))
        assertTrue(prompt.contains("Hoy, en el carrusel de Inicio:\n5. Selva (2017) · serie · Aventura · nota 7,9 en TMDb"))
        assertTrue(prompt.contains("- «Elegidas para ti»: elige unos 4 títulos del 1 al 4 "))
        assertTrue(prompt.contains("- «Carrusel»: un motivo para cada título del 5 al 5,"))
        assertTrue(prompt.contains("- «Para esta noche»: elige del 1 al 4 el título que mejor siga a lo que ha visto estos días"))
        // No id, no premise of the library's, no themes with so few titles
        assertFalse(Regex("[0-9a-f]{8}-[0-9a-f]{4}-").containsMatchIn(prompt))
        assertFalse(prompt.contains("de qué va"))
        assertFalse(prompt.contains("Filas temáticas"))
        val properties = schema.getJSONObject("properties")
        assertEquals(setOf("elegidas", "noche", "motivos"), properties.keys().asSequence().toSet())
        assertEquals(DailyAi.CHOSEN + DailyAi.SPARE, properties.getJSONObject("elegidas").getInt("maxItems"))
        val number = properties.getJSONObject("elegidas").getJSONObject("items").getJSONObject("properties").getJSONObject("n")
        assertEquals(1 to 4, number.getInt("minimum") to number.getInt("maximum"))
        val pick = properties.getJSONObject("motivos").getJSONObject("items").getJSONObject("properties").getJSONObject("n")
        assertEquals(5 to 5, pick.getInt("minimum") to pick.getInt("maximum"))
        // Para esta noche: one of Elegidas para ti's candidates, never a carousel pick
        val night = properties.getJSONObject("noche").getJSONObject("properties").getJSONObject("n")
        assertEquals(1 to 4, night.getInt("minimum") to night.getInt("maximum"))
        assertEquals("[\"elegidas\",\"noche\",\"motivos\"]", schema.getJSONArray("required").toString())
    }

    @Test
    fun aServicesTitleGoesWithItsPremiseAndTheThemesWithTheLastDaysNames() {
        val series = (1L..20L).map { entry(10 + it, "Serie $it", 2015, Kind.SERIES, listOf("Misterio", "Drama"), 7.5f) }
        val card = OutsideCard(TmdbRef(Kind.SERIES, 9303), "Puerto gris", 2023, "/pg.jpg", null, "Una mujer vuelve a su pueblo. " +
            "Allí descubre un secreto que su familia guardó durante décadas y que lo cambia todo para siempre.",
            listOf("Mystery", "Drama"), null, 2, 7.2f, "netflix", false)
        val input = DailyInput(20_000L, 2026, history, series, listOf(AiEntry.of(card)), emptyList(), listOf("Para una noche de lluvia"))
        assertTrue(input.themed)
        val (_, prompt, schema) = DailyAi.prompt(input)
        assertTrue(prompt.contains("\n21. Puerto gris (2023) · serie · Misterio, Drama · nota 7,2 en TMDb · de qué va: Una mujer vuelve a su pueblo."))
        assertEquals(1, Regex("· de qué va:").findAll(prompt).count())
        assertTrue(prompt.contains("nota de TMDb; de algunos, también de qué va):\n1. Serie 1 (2015) · serie · Misterio, Drama · nota 7,5 en TMDb\n"))
        assertTrue(prompt.contains("- «Elegidas para ti»: elige unos 15 títulos del 1 al 20 "))
        assertTrue(prompt.contains("de 12 a 15 títulos del 1 al 21, el que mejor encaje primero"))
        assertTrue(prompt.contains("que no debes repetir: «Para una noche de lluvia»."))
        val properties = schema.getJSONObject("properties")
        assertEquals(setOf("elegidas", "noche", "temas"), properties.keys().asSequence().toSet())
        val titles = properties.getJSONObject("temas").getJSONObject("items").getJSONObject("properties").getJSONObject("titulos")
        assertEquals(21, titles.getJSONObject("items").getInt("maximum"))
        // Elegidas para ti chooses among the library's alone, and Para esta noche too
        val number = properties.getJSONObject("elegidas").getJSONObject("items").getJSONObject("properties").getJSONObject("n")
        assertEquals(20, number.getInt("maximum"))
        assertEquals(20, properties.getJSONObject("noche").getJSONObject("properties").getJSONObject("n").getInt("maximum"))
    }

    @Test
    fun theAnswerKeepsWhatIsTrueAndGivesWayToTheData() {
        val result = DailyAi.result(JSONObject(answerText), input())
        assertEquals(listOf(
            tide.id to "Si te gustó «Hielo fino», más suspense",
            // Said twice: the second gives way to one made of the data
            lighthouse.id to "Más suspense, como en «Hielo fino»",
            echo.id to "Otra comedia, como «Orilla Norte»",
            // Praise, and nothing in the data to say instead: the title is left out
        ), result.chosen)
        // A rating not sent gives way to the one sent
        assertEquals(mapOf(jungle.id to "Aventuras con un 7,9 en TMDb"), result.reasons)
        assertTrue(result.themes.isEmpty())
        assertNull(result.tonight)
        assertFalse(result.empty)
        assertTrue(DailyAi.result(JSONObject("{}"), input()).chosen.isEmpty())
    }

    @Test
    fun paraEstaNocheIsOneOfTheCandidatesWithItsReasonChecked() {
        fun answered(night: String) = DailyAi.result(JSONObject(answerText.dropLast(1) + ", \"noche\": $night}"), input())
        fun night(json: String) = answered(json).tonight
        assertEquals(echo.id!! to "Otra comedia, como «Orilla Norte»", night("""{"n": 3, "motivo": "Otra comedia, como «Orilla Norte»"}"""))
        // A carousel pick's number (5), a fraction, a number as text: none
        assertNull(night("""{"n": 5, "motivo": "Aventuras con un 7,9 en TMDb"}"""))
        assertNull(night("""{"n": 2.5, "motivo": "Más suspense, como en «Hielo fino»"}"""))
        assertNull(night("""{"n": "1", "motivo": "Si te gustó «Hielo fino», más suspense"}"""))
        // A rating not sent gives way to one made of the data
        val fixed = night("""{"n": 1, "motivo": "Un 9,9 en TMDb"}""")
        assertEquals(tide.id, fixed?.first)
        assertTrue(fixed!!.second in setOf("Más suspense, como en «Hielo fino»", "Suspense con un 7,8 en TMDb"))
        // The night said again after "Para esta noche" gives way too, a watched title's name aside
        assertTrue(night("""{"n": 1, "motivo": "Un 7,8 en TMDb para una noche de suspense"}""")!!.second in
            setOf("Más suspense, como en «Hielo fino»", "Suspense con un 7,8 en TMDb"))
        val nightly = DailyInput(20_000L, 2026, history + entry(104, "Noche cerrada", 2020, Kind.MOVIE, listOf("Comedia")),
            listOf(echo), emptyList(), emptyList(), emptyList())
        assertEquals(echo.id!! to "Otra comedia, como «Noche cerrada»", DailyAi.result(JSONObject(
            """{"noche": {"n": 1, "motivo": "Otra comedia, como «Noche cerrada»"}}"""), nightly).tonight)
        // Praise, and nothing in Duna's data to say instead: none
        assertNull(night("""{"n": 4, "motivo": "Un drama premiado"}"""))
        // Elegidas para ti keeps it (Inicio leaves it out of the row only while it leads the carousel)
        val result = answered("""{"n": 1, "motivo": "Si te gustó «Hielo fino», más suspense"}""")
        assertEquals(tide.id, result.chosen.first().first)
        assertEquals(tide.id, result.tonight?.first)
        assertFalse(DailyResult(emptyList(), emptyMap(), emptyList(), tide.id!! to "Suspense con un 7,8 en TMDb").empty)
    }

    @Test
    fun aThemeLeavesOutParaEstaNoche() {
        val series = (1L..20L).map { entry(10 + it, "Serie $it", 2015, Kind.SERIES, listOf("Misterio", "Drama"), 7.5f) }
        val comedies = (21L..25L).map { entry(10 + it, "Película $it", 2015, Kind.MOVIE, listOf("Comedia"), 7.1f) }
        val input = DailyInput(20_000L, 2026, history, series, comedies, emptyList(), emptyList())
        val answer = JSONObject("""{"elegidas": [{"n": 1, "motivo": "Un 7,5 en TMDb para una noche de misterio"}],
            "noche": {"n": 2, "motivo": "Misterio con un 7,5 en TMDb"},
            "temas": [{"nombre": "Series de misterio para maratonear", "titulos": [1,2,3,4,5,6,7,8,9,10,11,12,13,14]}]}""")
        val result = DailyAi.result(answer, input)
        assertEquals(series[1].id, result.tonight?.first)
        assertEquals(series.subList(2, 14).map { it.id }, result.themes.single().ids)
    }

    @Test
    fun aThemeRepeatsNoTitleOfElegidas() {
        val series = (1L..20L).map { entry(10 + it, "Serie $it", 2015, Kind.SERIES, listOf("Misterio", "Drama"), 7.5f) }
        val comedies = (21L..25L).map { entry(10 + it, "Película $it", 2015, Kind.MOVIE, listOf("Comedia"), 7.1f) }
        val input = DailyInput(20_000L, 2026, history, series, comedies, emptyList(), emptyList())
        val answer = JSONObject("""{"elegidas": [{"n": 1, "motivo": "Un 7,5 en TMDb para una noche de misterio"}],
            "temas": [{"nombre": "Series de misterio para maratonear", "titulos": [1,2,3,4,5,6,7,8,9,10,11,12,13]}]}""")
        val result = DailyAi.result(answer, input)
        assertEquals(listOf(series[0].id to "Un 7,5 en TMDb para una noche de misterio"), result.chosen)
        assertEquals("Series de misterio para maratonear", result.themes.single().name)
        assertEquals(series.subList(1, 13).map { it.id }, result.themes.single().ids)
        assertTrue(result.reasons.isEmpty())
    }

    @Test
    fun theDailyRequestAsksForTextAtFourTenthsAndStoresNothing() = runBlocking {
        val fake = Fake(answer(answerText))
        val input = input()
        val (result, answer) = DailyAi.ask(client(fake), input)
        assertEquals(listOf(tide.id, lighthouse.id, echo.id), result.chosen.map { it.first })
        assertEquals(2400, answer.usage.prompt)
        val (_, headers, body) = fake.sent.single()
        assertEquals("k3y-made-up", headers["x-goog-api-key"])
        val config = body!!.getJSONObject("generationConfig")
        assertEquals(.4, config.getDouble("temperature"), 1e-9)
        assertEquals(DailyAi.OUTPUT, config.getInt("maxOutputTokens"))
        assertFalse(body.getBoolean("store"))
        val (system, prompt, schema) = DailyAi.prompt(input)
        assertEquals(system, body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals(prompt, body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals(canonical(schema), canonical(config.getJSONObject("responseFormat").getJSONObject("text").getJSONObject("schema")))
    }

    @Test
    fun theDayLeavesOutWhatWasWatchedPickedOrSkipped() {
        val now = 1_800_000_000L
        fun title(n: Long, name: String, year: Int, genres: List<String>, rating: Float, kind: Kind = Kind.MOVIE, played: Boolean = false) =
            LibraryTitle(UUID(0xF11L, n), kind, name, year, rating, genres, played = played, lastPlayed = if (played) now - 86_400 else null)
        val anchor = title(1, "Ancla rota", 2020, listOf("Suspense", "Drama"), 7.5f, played = true)
        val history = Taste.history(listOf(anchor), emptyList(), emptyList(), emptyList(), emptyList(), now)
        val library = listOf(
            title(2, "Faro sur", 2025, listOf("Suspense"), 7.6f),
            title(3, "Eco final", 2024, listOf("Drama"), 7.4f),
            title(4, "Selva", 2017, listOf("Suspense"), 7.9f, Kind.SERIES),  // today's pick
            title(5, "Kilo", 2022, listOf("Suspense"), 7.2f),  // skipped
            title(6, "Ancla rota", 2020, listOf("Suspense", "Drama"), 7.5f),  // another copy of one finished
        )
        fun card(id: Int, name: String, year: Int, overview: String = "") = OutsideCard(TmdbRef(Kind.MOVIE, id), name, year,
            "/$id.jpg", null, overview, listOf("Thriller"), 100, null, 7.3f, "netflix", false)
        // The library's copy, one finished, today's pick, and one of their own
        val outside = listOf(card(9401, "Faro sur", 2025), card(9402, "Ancla rota", 2020), card(9403, "Selva", 2017),
            card(9404, "Puerto gris", 2023, "Una mujer vuelve a su pueblo."))
        val picks = listOf(AiEntry.of(library[2]))
        val input = DailyAi.input(20_000L, 2026, history, library, outside, picks, listOf("Para una noche de lluvia"),
            skip = setOf(UUID(0xF11L, 5)))
        assertEquals(setOf("Faro sur", "Eco final"), input.candidates.map { it.name }.toSet())
        assertEquals(listOf("Puerto gris"), input.more.map { it.name })
        assertEquals("Una mujer vuelve a su pueblo.", input.more.single().premise)
        assertNull(input.more.single().id)
        assertEquals(listOf("Ancla rota"), input.history.map { it.name })
        assertEquals(picks, input.picks)
        assertEquals(listOf("Para una noche de lluvia"), input.avoid)
        assertFalse(input.themed)
        assertTrue(DailyAi.worthAsking(input))
        // Twelve of the services' at most
        val many = (1..14).map { card(9500 + it, "Otra $it", 2020) }
        assertEquals(DailyAi.THEIRS, DailyAi.input(20_000L, 2026, history, library, many, picks, emptyList()).more.size)
    }

    @Test
    fun aRequestIsWorthItWithEnoughTitlesOrAPick() {
        assertFalse(DailyAi.worthAsking(DailyInput(1, 2026, history, listOf(tide, lighthouse, echo), emptyList(), emptyList(), emptyList())))
        assertTrue(DailyAi.worthAsking(DailyInput(1, 2026, history, listOf(tide, lighthouse, echo, dune), emptyList(), emptyList(), emptyList())))
        assertTrue(DailyAi.worthAsking(DailyInput(1, 2026, history, emptyList(), emptyList(), listOf(jungle), emptyList())))
    }
}
