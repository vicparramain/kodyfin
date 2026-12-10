package com.vesper.tv

import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.Cue
import com.vesper.tv.ai.Gemini
import com.vesper.tv.ai.Recap
import com.vesper.tv.ai.RecapEpisode
import com.vesper.tv.ai.Reply
import com.vesper.tv.ai.Singular
import com.vesper.tv.ai.SubtitleText
import com.vesper.tv.ai.TextTrack
import com.vesper.tv.ai.Transport
import com.vesper.tv.jellyfin.Guard
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/** Ponme al día and ¿Qué me he perdido? on the computer: Gemini faked, every title, line and id made up. */
class RecapTest {

    // ----- Gemini's client ------------------------------------------------------------------------------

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
        .put("usageMetadata", JSONObject().put("promptTokenCount", 900).put("candidatesTokenCount", 120))
        .put("modelVersion", "gemini-3.5-flash-lite-001").toString().toByteArray())

    private fun error(status: Int, state: String, details: JSONArray = JSONArray(), message: String = "") =
        Reply(status, emptyMap(), JSONObject().put("error", JSONObject().put("code", status).put("status", state)
            .put("message", message).put("details", details)).toString().toByteArray())

    private fun client(fake: Fake, waits: MutableList<Long> = mutableListOf()): Gemini {
        var now = 0L
        return Gemini("k3y-made-up", fake, sleep = { waits += it; now += it }, clock = { now }, random = { .5 })
    }

    @Test
    fun aQuestionAsksForJsonWithTheKeyInAHeaderAndNothingStored() = runBlocking {
        val fake = Fake(answer("""{"parrafos":["Uno.","Dos."]}"""))
        val got = client(fake).generate("sistema", "pregunta", Recap.paragraphsSchema(), maxOutput = 768, temperature = .4)
        assertEquals(2, got.data.getJSONArray("parrafos").length())
        assertEquals(900, got.usage.prompt)
        assertEquals("gemini-3.5-flash-lite-001", got.model)
        val (target, headers, body) = fake.sent.single()
        assertEquals("POST /v1beta/models/gemini-3.5-flash-lite:generateContent", target)
        assertEquals("k3y-made-up", headers["x-goog-api-key"])
        assertFalse(target.contains("k3y"))
        val config = body!!.getJSONObject("generationConfig")
        assertEquals("APPLICATION_JSON", config.getJSONObject("responseFormat").getJSONObject("text").getString("mimeType"))
        assertEquals(.4, config.getDouble("temperature"), 1e-9)
        assertEquals(768, config.getInt("maxOutputTokens"))
        assertFalse(body.getBoolean("store"))
        assertEquals("sistema", body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test
    fun aBusyGeminiIsAskedAgainAfterItsWaitAndAMinutesQuotaAfterGooglesOwn() = runBlocking {
        val waits = mutableListOf<Long>()
        val busy = Fake(error(503, "UNAVAILABLE"), answer("""{"parrafos":["Sí."]}"""))
        assertEquals(2, client(busy, waits).generate("s", "p", Recap.paragraphsSchema()).tries)
        assertEquals(listOf(1_000L), waits)

        waits.clear()
        val minute = JSONArray().put(JSONObject().put("@type", "type.googleapis.com/google.rpc.RetryInfo").put("retryDelay", "7s"))
            .put(JSONObject().put("@type", "type.googleapis.com/google.rpc.QuotaFailure")
                .put("violations", JSONArray().put(JSONObject().put("quotaId", "GenerateRequestsPerMinutePerProjectPerModel-FreeTier"))))
        val quota = Fake(error(429, "RESOURCE_EXHAUSTED", minute), answer("""{"parrafos":["Sí."]}"""))
        assertEquals(2, client(quota, waits).generate("s", "p", Recap.paragraphsSchema()).tries)
        assertEquals(listOf(7_500L), waits)
    }

    @Test
    fun theDaysQuotaAWrongKeyAndTheRegionAreSaidAtOnce() = runBlocking {
        val day = JSONArray().put(JSONObject().put("@type", "type.googleapis.com/google.rpc.QuotaFailure")
            .put("violations", JSONArray().put(JSONObject().put("quotaId", "GenerateRequestsPerDayPerProjectPerModel-FreeTier"))))
        val cases = listOf(
            error(429, "RESOURCE_EXHAUSTED", day) to AiKind.QUOTA,
            error(400, "INVALID_ARGUMENT", JSONArray().put(JSONObject().put("reason", "API_KEY_INVALID"))) to AiKind.KEY,
            error(400, "FAILED_PRECONDITION", message = "User location is not supported for the API use.") to AiKind.REGION,
            error(404, "NOT_FOUND") to AiKind.MODEL,
            error(400, "INVALID_ARGUMENT", message = "Invalid JSON payload") to AiKind.REQUEST,
        )
        for ((reply, kind) in cases) {
            val fake = Fake(reply)
            try {
                client(fake).generate("s", "p", Recap.paragraphsSchema())
                fail("no error for $kind")
            } catch (e: AiError) {
                assertEquals(kind, e.kind)
                assertEquals(1, fake.sent.size)
                assertFalse(e.message.orEmpty().contains("k3y"))
            }
        }
        val daily = try { client(Fake(cases[0].first)).generate("s", "p", Recap.paragraphsSchema()); null } catch (e: AiError) { e }
        assertTrue(daily!!.daily)
    }

    @Test
    fun theTriesStopWhereTheBudgetEnds() = runBlocking {
        val waits = mutableListOf<Long>()
        try {
            client(Fake(error(503, "UNAVAILABLE")), waits).generate("s", "p", Recap.paragraphsSchema(), budgetMs = 2_000)
            fail("no error")
        } catch (e: AiError) {
            assertEquals(AiKind.BUSY, e.kind)
        }
        assertEquals(listOf(1_000L), waits) // the next wait, 3 s, would end past the budget
    }

    @Test
    fun aBlockedOrBrokenAnswerIsNoAnswer() {
        val blocked = JSONObject().put("promptFeedback", JSONObject().put("blockReason", "SAFETY"))
        assertEquals(AiKind.BLOCKED, runCatching { Gemini.parseAnswer(blocked) }.exceptionOrNull().let { (it as AiError).kind })
        val broken = JSONObject(String(answer("""{"parrafos": ["sin cerrar""").body))
        assertEquals(AiKind.ANSWER, runCatching { Gemini.parseAnswer(broken) }.exceptionOrNull().let { (it as AiError).kind })
        val list = JSONObject(String(answer("""["no es un objeto"]""").body))
        assertEquals(AiKind.ANSWER, runCatching { Gemini.parseAnswer(list) }.exceptionOrNull().let { (it as AiError).kind })
    }

    @Test
    fun theGuardLetsOnlyGeminisQuestionOut() {
        assertNull(Guard.verdict("POST", "/v1beta/models/gemini-3.5-flash-lite:generateContent", Guard.GEMINI_HOST))
        assertNotNull(Guard.verdict("POST", "/v1beta/models/gemini-3.5-flash-lite:generateContent", "jellyfin.example.org"))
        assertNotNull(Guard.verdict("POST", "/v1beta/files", Guard.GEMINI_HOST))
        assertNotNull(Guard.verdict("DELETE", "/v1beta/models/gemini-3.5-flash-lite:generateContent", Guard.GEMINI_HOST))
        assertNotNull(Guard.verdict("POST", "/Sessions/Playing", Guard.GEMINI_HOST))
    }

    // ----- the subtitles --------------------------------------------------------------------------------

    @Test
    fun srtCuesComeWithoutTheirNumbersTagsEntitiesOrSounds() {
        val srt = "1\r\n00:00:01,000 --> 00:00:03,500\r\n<i>¿Dónde está</i> Arnau?\r\n\r\n2\r\n00:00:04,000 --> 00:00:05,000\r\n" +
            "Sal &amp; pimienta\r\n\r\n3\r\n00:00:06,000 --> 00:00:07,000\r\n{\\an8}Línea uno\\NLínea dos\r\n"
        val cues = SubtitleText.parse(srt)
        assertEquals(listOf("¿Dónde está Arnau?", "Sal & pimienta", "Línea uno\nLínea dos"), cues.map { it.text })
        assertEquals(1.0, cues[0].start, 1e-9)
        assertEquals(3.5, cues[0].end, 1e-9)
    }

    @Test
    fun webVttLeavesItsHeaderNotesAndCueIdsOut() {
        val vtt = "WEBVTT\n\nNOTE hecho a mano\n\nintro\n00:01.000 --> 00:02.000 align:start\nHola, Vera.\n\n" +
            "00:00:03.000 --> 00:00:04.000\nAdiós.\n"
        assertEquals("vtt", SubtitleText.sniff(vtt))
        assertEquals(listOf("Hola, Vera.", "Adiós."), SubtitleText.parse(vtt).map { it.text })
    }

    @Test
    fun assKeepsTheDialogueAndLeavesSignsAndSongsOut() {
        val ass = """
            [Script Info]
            Title: inventado

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Te espero en el faro.
            Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Te espero en el faro.
            Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,Vale,\Nallí estaré.
            Dialogue: 0,0:00:03.00,0:00:04.00,Signs,,0,0,0,,FARO DE ESTE
            Dialogue: 0,0:00:05.00,0:00:06.00,Default,,0,0,0,,{\k20}la{\k20}la
            Dialogue: 0,0:00:07.00,0:00:08.00,Default,,0,0,0,,Mañana.
        """.trimIndent()
        assertEquals("ass", SubtitleText.sniff(ass))
        assertEquals(listOf("Te espero en el faro.", "Vale,\nallí estaré.", "Mañana."), SubtitleText.parse(ass).map { it.text })
    }

    @Test
    fun oldFilesReadInWindowsWesternCodepage() {
        val bytes = byteArrayOf(0x41, 0xF1.toByte(), 0x6F) // "Año" in Windows-1252, not UTF-8
        assertEquals("Año", SubtitleText.decode(bytes))
        assertEquals("Año", SubtitleText.decode("﻿Año".toByteArray()))
    }

    @Test
    fun spanishIsReadFirstThenEnglishThenAnyOtherNeverTheSigns() {
        val tracks = listOf(
            TextTrack(4, "fr", "subrip"), TextTrack(5, null, "subrip"), TextTrack(6, "en", "subrip", impaired = true),
            TextTrack(7, "en", "subrip"), TextTrack(8, "es", "ass", forced = true), TextTrack(9, "es", "subrip"),
        )
        assertEquals(listOf(9, 7, 6, 4, 5), SubtitleText.ranked(tracks).map { it.index })
        assertEquals("ass", SubtitleText.fetchFormat(TextTrack(1, "es", "ssa")))
        assertEquals("srt", SubtitleText.fetchFormat(TextTrack(1, "es", "webvtt")))
        val cues = (0 until 30).map { Cue(it * 60.0, it * 60.0 + 2, "línea $it") }
        assertTrue(SubtitleText.full(cues, 0.0))
        assertFalse(SubtitleText.full(cues, 100.0)) // 150 needed for 100 minutes: only the signs
    }

    // ----- where they left it, and what is sent ---------------------------------------------------------

    private val episodes = listOf(
        RecapEpisode("e1", 1, 1, "El faro", "Vera llega al pueblo y encuentra el faro cerrado.", played = true, runtime = 2700.0,
            lastPlayed = "2026-11-20T21:00:00.0000000Z"),
        RecapEpisode("e2", 1, 2, "La marea", "Arnau esconde una carta en la barca.", played = true, runtime = 2700.0,
            lastPlayed = "2026-11-21T21:00:00.0000000Z"),
        RecapEpisode("e3", 1, 3, "Niebla", "Lo que pasa en el tercero no se cuenta.", position = 1500.0, runtime = 2700.0,
            lastPlayed = "2026-11-22T21:00:00.0000000Z"),
        RecapEpisode("e4", 1, 4, "Faro apagado", "Ni lo que pasa en el cuarto.", runtime = 2700.0),
        RecapEpisode("s1", 0, 1, "Especial", "Un especial.", played = true),
    )

    @Test
    fun aSeriesIsLeftAtTheFurthestEpisodeBegun() {
        val point = Recap.seriesPoint(episodes, "serie-1")!!
        assertEquals("e3", point.item)
        assertEquals(1500.0, point.position, 1e-9)
        assertFalse(point.finished)
        assertEquals("2026-11-22T21:00:00.0000000Z", point.lastPlayed)
        assertEquals("e3@1500", Recap.pointKey(point))
        val whole = Recap.seriesPoint(episodes.map { if (it.id == "e3") it.copy(position = 60.0) else it }, "serie-1")!!
        assertEquals("e2", whole.item)
        assertTrue(whole.finished)
        assertEquals("e3", whole.next)
        assertNull(Recap.seriesPoint(episodes.map { it.copy(played = false, position = 0.0) }, "serie-1"))
    }

    @Test
    fun anEpisodeLeftPartWayWithoutSubtitlesClosesAtTheOneBefore() {
        val point = Recap.seriesPoint(episodes, "serie-1")!!
        val data = Recap.recapInput(point, episodes, null)!!
        assertEquals("T1 · E2", data.last.ref)
        assertNull(data.last.until)
        assertEquals("Arnau esconde una carta en la barca.", data.summary)
        assertEquals(listOf("T1 · E1"), data.older.map { it.ref })
        val (_, prompt) = Recap.recapPrompt(data)
        assertFalse("the third's summary tells what comes after", prompt.contains("tercero"))
        assertFalse(prompt.contains("cuarto"))
    }

    @Test
    fun theSubtitlesStopAtThePointAndTheOverviewOfThePointNeverGoes() {
        val point = Recap.seriesPoint(episodes, "serie-1")!!
        val cues = listOf(Cue(10.0, 12.0, "[Gaviotas]"), Cue(20.0, 22.0, "♪ La la ♪"), Cue(30.0, 32.0, "- Vera, espera."),
            Cue(31.0, 33.0, "- Vera, espera."), Cue(400.0, 402.0, "El faro está cerrado."), Cue(1499.0, 1501.0, "Lo último que se oye."),
            Cue(1500.0, 1502.0, "Esto ya no se ha visto."))
        val data = Recap.recapInput(point, episodes, cues)!!
        assertEquals("[0:00]\nVera, espera.\n[5:00]\nEl faro está cerrado.\n[20:00]\nLo último que se oye.", data.text)
        assertEquals(25, data.last.until)
        assertEquals("", data.summary)
        val (system, prompt) = Recap.recapPrompt(data)
        assertTrue(system.contains("de Vesper"))
        assertTrue(prompt.contains("Lo dejó en el minuto 25"))
        assertFalse(prompt.contains("tercero"))
        assertFalse(prompt.contains("Esto ya no"))
    }

    @Test
    fun aFilmNeedsItsSubtitlesAndIsTakenUpToTheMinute() {
        assertNull(Recap.moviePoint("p1", 60.0, 6000.0, false, ""))
        assertNull(Recap.moviePoint("p1", 3000.0, 6000.0, true, ""))
        val point = Recap.moviePoint("p1", 5640.0, 7200.0, false, "2026-12-01T20:00:00Z")!!
        assertNull(Recap.recapInput(point, cues = null))
        val data = Recap.recapInput(point, cues = listOf(Cue(5.0, 7.0, "Empieza."), Cue(5650.0, 5652.0, "Después.")))!!
        assertEquals(94, data.last.until)
        assertEquals("[0:00]\nEmpieza.", data.text)
        assertTrue(Recap.recapPrompt(data).second.startsWith("Una película. La dejó en el minuto 94."))
    }

    @Test
    fun theLastMinutesAreToldOnlyWhenSomethingIsSaid() {
        val talk = (0 until 40).map { Cue(1000.0 + it * 15, 1002.0 + it * 15, "Frase inventada número $it del diálogo.") }
        val data = Recap.missedInput(talk, 1600.0)!!
        assertEquals(1000, data.from)
        assertEquals(1600, data.to)
        assertTrue(data.text.isNotEmpty())
        assertTrue(Recap.missedPrompt(data).second.contains("del minuto 16 al 26"))
        val quiet = Recap.missedInput(listOf(Cue(1590.0, 1591.0, "¡Eh!")), 1600.0)!!
        assertEquals("", quiet.text)
        assertNull(Recap.missedInput(null, 1600.0))
    }

    @Test
    fun aLongDialogueIsCutFromItsStart() {
        val text = (1..50).joinToString("\n") { "línea $it" }
        val cut = Recap.cutStart(text, 40)
        assertTrue(cut.startsWith("[…]\n"))
        assertTrue(cut.endsWith("línea 50"))
        assertEquals(text, Recap.cutStart(text, 10_000))
    }

    // ----- the answer -----------------------------------------------------------------------------------

    @Test
    fun aSentenceNamingSomeoneTheTextNeverNamesOrTalkingAboutTheSubtitlesIsDropped() {
        val known = Recap.sourceWords("Vera llega al pueblo de Tokyo y Arnau esconde una carta.")
        val (kept, dropped) = Recap.checked(listOf(
            "Vera llega al pueblo. Allí la espera Bartolomé. Lo dejasteis cuando Arnau esconde la carta.",
            "Según los subtítulos, nadie habla. Vera viaja a Tokio.",
            "**Arnau** calla",
        ), known)
        assertEquals(listOf("Vera llega al pueblo. Lo dejaste cuando Arnau esconde la carta.", "Vera viaja a Tokio.", "Arnau calla."), kept)
        assertEquals(2, dropped)
    }

    @Test
    fun aModelsEntitiesAndQuotesAreCleaned() {
        assertEquals("Inés vuelve a casa", Recap.clean("“In&eacute;s vuelve   a casa”"))
        assertEquals("Vera duda", Recap.clean("- Vera duda"))
    }

    @Test
    fun theTextIsCutToTheViewKeepingWhereItEnds() {
        val fits = { paragraphs: List<String> -> paragraphs.sumOf { it.length } <= 60 }
        val paragraphs = listOf("Primera frase larga de antes. Segunda frase de antes.", "Lo dejaste cuando Vera abre el faro.")
        val fitted = Recap.fitted(paragraphs, fits)
        assertEquals("Lo dejaste cuando Vera abre el faro.", fitted.last())
        assertTrue(fits(fitted))
        assertEquals(paragraphs, Recap.fitted(paragraphs) { true })
    }

    @Test
    fun anAnswerWithNothingLeftIsNoAnswer() {
        val known = Recap.sourceWords("Vera")
        val none = JSONObject().put("parrafos", JSONArray().put("Según los subtítulos, Bartolomé llega."))
        assertEquals(AiKind.ANSWER, (runCatching { Recap.answered(none, known) { true } }.exceptionOrNull() as AiError).kind)
        assertEquals(AiKind.ANSWER, (runCatching { Recap.answered(JSONObject(), known) { true } }.exceptionOrNull() as AiError).kind)
        val (paragraphs, _) = Recap.answered(JSONObject().put("parrafos", JSONArray().put("Vera llega")), known) { true }
        assertEquals(listOf("Vera llega."), paragraphs)
    }

    @Test
    fun theViewerIsSpokenToInTheSingular() {
        assertEquals("Lo dejaste cuando Vera abre el faro.", Singular.of("Lo dejasteis cuando Vera abre el faro."))
        assertEquals("Si te gustó, sigue contigo.", Singular.of("Si os gustó, sigue con vosotros."))
        assertEquals("Estabas en «Lo que visteis»", Singular.of("Estabais en «Lo que visteis»"))
        assertEquals("No os perdáis nada.", Singular.of("No os perdáis nada.")) // a verb not known: left whole
        assertEquals("Vera viaja a París.", Singular.of("Vera viaja a París."))
    }

    @Test
    fun howLongAgoReadsInDaysThenWeeksThenMonths() {
        val now = Instant.parse("2026-12-08T20:00:00Z")
        assertEquals(Recap.Ago.TODAY to 0, Recap.ago("2026-12-08T10:00:00.0000000Z", now))
        assertEquals(Recap.Ago.YESTERDAY to 1, Recap.ago("2026-12-07T10:00:00", now))
        assertEquals(Recap.Ago.DAYS to 12, Recap.ago("2026-11-26T19:00:00Z", now))
        assertEquals(Recap.Ago.WEEKS to 3, Recap.ago("2026-11-17T19:00:00Z", now))
        assertEquals(Recap.Ago.MONTHS to 3, Recap.ago("2026-09-01T19:00:00Z", now))
        assertNull(Recap.ago("", now))
    }

    @Test
    fun theOfferComesWhereThePlaybackGoesOnAfterAWeek() {
        val now = Instant.parse("2026-12-11T21:00:00Z")
        val film = Recap.moviePoint("film", 1_800.0, 6_000.0, false, "2026-12-01T20:00:00Z")!!
        assertTrue(Recap.offers(film, "film", 1_790.0, now))
        assertTrue(Recap.offers(film, "film", 1_855.0, now))
        // From the start, far from the point, or another title: no offer
        assertFalse(Recap.offers(film, "film", 0.0, now))
        assertFalse(Recap.offers(film, "film", 1_900.0, now))
        assertFalse(Recap.offers(film, "other", 1_800.0, now))
        // Left six days ago: too soon
        assertFalse(Recap.offers(film.copy(lastPlayed = "2026-12-05T22:00:00Z"), "film", 1_800.0, now))
        assertFalse(Recap.offers(film.copy(lastPlayed = ""), "film", 1_800.0, now))
        val episodes = listOf(
            RecapEpisode("e1", 1, 1, "Uno", "", played = true, position = 0.0, runtime = 1_500.0, lastPlayed = "2026-11-20T21:00:00Z"),
            RecapEpisode("e2", 1, 2, "Dos", "", played = true, position = 0.0, runtime = 1_500.0, lastPlayed = "2026-11-21T21:00:00Z"),
            RecapEpisode("e3", 1, 3, "Tres", "", played = false, position = 0.0, runtime = 1_500.0, lastPlayed = ""))
        val seen = Recap.seriesPoint(episodes, "series")!!
        // The episode after the last one seen whole, from its start
        assertTrue(Recap.offers(seen, "e3", 0.0, now))
        assertFalse(Recap.offers(seen, "e3", 300.0, now))
        assertFalse(Recap.offers(seen, "e2", 0.0, now))
        // An episode left part way, resumed where it was left
        val partWay = Recap.seriesPoint(episodes.map { if (it.id == "e3") it.copy(position = 600.0, lastPlayed = "2026-11-22T21:00:00Z") else it },
            "series")!!
        assertTrue(Recap.offers(partWay, "e3", 600.0, now))
        assertFalse(Recap.offers(partWay, "e3", 0.0, now))
    }
}
