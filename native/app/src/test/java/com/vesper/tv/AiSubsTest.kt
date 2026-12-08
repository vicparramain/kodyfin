package com.vesper.tv

import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.AiPacer
import com.vesper.tv.ai.AiSubs
import com.vesper.tv.ai.AiSubsRecord
import com.vesper.tv.ai.AiSubsWhy
import com.vesper.tv.ai.Cue
import com.vesper.tv.ai.Gemini
import com.vesper.tv.ai.Reply
import com.vesper.tv.ai.Run
import com.vesper.tv.ai.SubtitleText
import com.vesper.tv.ai.TextTrack
import com.vesper.tv.ai.Translation
import com.vesper.tv.ai.Transport
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Subtítulos traducidos con IA on the computer: Gemini faked, every title and line made up. */
class AiSubsTest {

    private fun track(index: Int, language: String?, title: String = "", forced: Boolean = false, impaired: Boolean = false,
                      default: Boolean = false, codec: String = "subrip") =
        TextTrack(index, language, codec, title, forced, impaired, default)

    /** A line every 4 s, 2 s long: cue n from 4n to 4n + 2. */
    private fun cues(count: Int, text: (Int) -> String = { "Line number $it." }) =
        (0 until count).map { Cue(4.0 * it, 4.0 * it + 2, text(it)) }

    // ----- whether to offer it ---------------------------------------------------------------------

    @Test
    fun spanishIsThereWhenATrackSaysSoOrReadsWhole() {
        val english = track(3, "en")
        // None in Spanish: missing
        assertEquals(false, AiSubs.hasSpanish(listOf(english), emptyList(), emptyMap()))
        // An image track cannot be read, but it is there
        assertEquals(true, AiSubs.hasSpanish(listOf(english), listOf("es"), emptyMap()))
        // A forced one is only the signs
        assertEquals(false, AiSubs.hasSpanish(listOf(english, track(4, "es", forced = true)), emptyList(), emptyMap()))
        // A lone one not read yet leaves it open, and is the one to read
        val lone = track(5, "es", "Castellano")
        assertNull(AiSubs.hasSpanish(listOf(english, lone), emptyList(), emptyMap()))
        assertEquals(listOf(lone), AiSubs.toCheck(listOf(english, lone), emptyMap()))
        // Read: only signs, or whole
        assertEquals(false, AiSubs.hasSpanish(listOf(english, lone), emptyList(), mapOf(5 to false)))
        assertEquals(true, AiSubs.hasSpanish(listOf(english, lone), emptyList(), mapOf(5 to true)))
        assertTrue(AiSubs.toCheck(listOf(english, lone), mapOf(5 to false)).isEmpty())
        // Two, or one titled whole, count unread
        assertEquals(true, AiSubs.hasSpanish(listOf(lone, track(6, "es")), emptyList(), emptyMap()))
        assertEquals(true, AiSubs.hasSpanish(listOf(track(7, "es", "Castellano Completos")), emptyList(), emptyMap()))
    }

    @Test
    fun theSourceIsEnglishFirstThenTheAudiosThenTheRest() {
        val tracks = listOf(track(2, "fr"), track(3, "ja"), track(4, "en", "SDH", impaired = true), track(5, "en"),
            track(6, null), track(7, "es"), track(8, "en", forced = true), track(9, "de", default = true), track(10, "de"))
        assertEquals(listOf("en", "ja", "fr", "de", null), AiSubs.sourceOrder(tracks, "ja"))
        // Within a language the plain one before the one for the deaf, the default first; never forced, never Spanish
        assertEquals(listOf(5, 4, 3, 2, 9, 10, 6), AiSubs.sources(tracks, "ja").map { it.index })
        // Spanish audio adds nothing to the order
        assertEquals(listOf("en", "fr", "ja", "de", null), AiSubs.sourceOrder(tracks, "es"))
    }

    @Test
    fun itStartsByItselfOnlyWithAudioKnownInAnotherLanguage() {
        assertTrue(AiSubs.startsByItself("en"))
        assertTrue(AiSubs.startsByItself("ja"))
        assertFalse(AiSubs.startsByItself("es"))
        assertFalse(AiSubs.startsByItself(null))
    }

    @Test
    fun theTitleIsNamedAndNothingElse() {
        assertEquals("«Agua mansa», película de 1994", AiSubs.titleOf("Agua mansa", 1994, false, null, null, null))
        assertEquals("«Agua mansa», película", AiSubs.titleOf("Agua mansa", null, false, null, null, null))
        assertEquals("«Orilla Norte», serie: episodio 2x6, «La niebla»", AiSubs.titleOf("Orilla Norte", 2021, true, 2, 6, "La niebla"))
        assertEquals("«Orilla Norte», serie", AiSubs.titleOf("Orilla Norte", 2021, true, null, 6, " "))
        assertEquals("", AiSubs.titleOf(" ", 2021, false, null, null, null))
    }

    // ----- the runs ------------------------------------------------------------------------------

    @Test
    fun aSmallRunWherePlaybackIsThenLargeOnesThenWhatCameBefore() {
        val translation = Translation(cues(2000), 8000.0)
        // Where playback is: a small run from the line on screen (a line begun 2 s ago still counts)
        assertEquals(Run(250, AiSubs.FIRST), translation.run(1001.0))
        (250 until 280).forEach { translation.done[it] = "x" }
        // The next one starts in 119 s: a large run
        assertEquals(Run(280, AiSubs.CHUNK), translation.run(1001.0))
        (280 until 750).forEach { translation.done[it] = "x" }
        // 30 minutes of film done ahead: nothing to ask yet
        assertNull(translation.run(1001.0))
        // At the end, what came before the start
        (750 until 2000).forEach { translation.done[it] = "x" }
        assertEquals(Run(0, AiSubs.CHUNK), translation.run(7990.0))
        (0 until 250).forEach { translation.done[it] = "x" }
        assertTrue(translation.complete())
        assertNull(translation.run(10.0))
    }

    @Test
    fun aRunStopsAtALineAlreadyDone() {
        val translation = Translation(cues(100), 400.0, done = mapOf(10 to "Hecho."))
        assertEquals(Run(0, 10), translation.run(0.0))
    }

    @Test
    fun thePromptNumbersTheLinesAcrossTheTrackAfterTheThreeBefore() {
        val translation = Translation(cues(10) { "Line \"$it\"" }, 40.0, "en", done = mapOf(3 to "Línea 3", 4 to "Línea 4"))
        val (system, prompt, schema) = translation.prompt(Run(5, 2), "«Agua mansa», película de 1994")
        assertTrue(system.startsWith("Traduces subtítulos al español de España"))
        assertEquals(listOf(
            "Es de: «Agua mansa», película de 1994",
            AiSubs.CONTEXT_HEADING,
            "{\"i\":3,\"t\":\"Line \\\"2\\\"\"}",
            "{\"i\":4,\"t\":\"Line \\\"3\\\"\",\"es\":\"Línea 3\"}",
            "{\"i\":5,\"t\":\"Line \\\"4\\\"\",\"es\":\"Línea 4\"}",
            "Traduce estos 2 subtítulos, del 6 al 7:",
            "{\"i\":6,\"t\":\"Line \\\"5\\\"\"}",
            "{\"i\":7,\"t\":\"Line \\\"6\\\"\"}",
        ), prompt.split("\n"))
        val number = schema.getJSONObject("properties").getJSONObject("subtitulos").getJSONObject("items")
            .getJSONObject("properties").getJSONObject("i")
        assertEquals(6, number.getInt("minimum"))
        assertEquals(7, number.getInt("maximum"))
        // Each line is JSON the model reads back
        prompt.split("\n").filter { it.startsWith("{") }.forEach { JSONObject(it) }
    }

    private fun answer(vararg entries: Pair<Any, String>) = JSONObject().put("subtitulos",
        JSONArray().apply { entries.forEach { (number, text) -> put(JSONObject().put("i", number).put("t", text)) } })

    @Test
    fun anAnswerTakesItsLinesAndWhatItLeftOutIsAskedAgain() {
        val translation = Translation(cues(10), 40.0)
        val run = Run(2, 4)
        // Lines 3 to 6 asked: 4 twice, 9 outside the run, "5" as text, 6 left out
        val missing = translation.take(answer(3 to "Tres.", 4 to "Cuatro.", 4 to "Otra vez.", 9 to "Fuera.", "5" to "Cinco."), run)
        assertEquals(listOf(5), missing)
        assertEquals(mapOf(2 to "Tres.", 3 to "Cuatro.", 4 to "Cinco."), translation.done)
        // Left out a second time: it keeps its original
        assertEquals(listOf(5), translation.take(answer(), Run(5, 1)))
        assertEquals("Line number 5.", translation.done[5])
    }

    @Test
    fun aBrokenAnswerHalvesTheRunsAndAGoodOneDoublesThemBack() {
        val translation = Translation(cues(600), 2400.0)
        translation.broke(Run(0, 250))
        assertEquals(125, translation.limit)
        translation.broke(Run(0, 125))
        assertEquals(62, translation.limit)
        assertEquals(Run(0, 30), translation.run(0.0))
        translation.take(answer(1 to "Uno."), Run(0, 1))
        assertEquals(124, translation.limit)
        // A line alone that breaks twice keeps its original
        translation.broke(Run(7, 1))
        translation.broke(Run(7, 1))
        assertEquals("Line number 7.", translation.done[7])
    }

    // ----- the lines ------------------------------------------------------------------------------

    @Test
    fun aTranslationKeepsTheOriginalsLines() {
        // The model's own lines when they match
        assertEquals("¿Dónde estabas?\nTe he buscado.", AiSubs.tidy("¿Dónde estabas?\nTe he buscado.", "Where were you?\nI looked for you."))
        // Its "\n" written out, spaces evened
        assertEquals("¿Dónde estabas?\nTe he buscado.", AiSubs.tidy("¿Dónde  estabas?\\nTe he buscado. ", "Where were you?\nI looked for you."))
        // One line where the original had one
        assertEquals("¿Dónde estabas? Te he buscado.", AiSubs.tidy("¿Dónde estabas?\nTe he buscado.", "Where were you? I looked."))
        // A dialogue: one speaker a line
        assertEquals("-¿Vienes?\n-Ahora no.", AiSubs.tidy("-¿Vienes? -Ahora no.", "-Coming?\n-Not now."))
        // Else cut at the space nearest the original's proportions
        assertEquals("Nunca pensé que volvería\na ver este lugar.", AiSubs.tidy("Nunca pensé que volvería a ver este lugar.",
            "I never thought I would\nsee this place again."))
        // Quotes the model put around a line that had none go
        assertEquals("Vale.", AiSubs.tidy("«Vale.»", "Okay."))
        assertEquals("\"Vale.\"", AiSubs.tidy("\"Vale.\"", "\"Okay.\""))
        assertEquals("", AiSubs.tidy("  ", "Okay."))
    }

    @Test
    fun theScreenShowsTheLinesOnItTranslated() {
        val lines = listOf(Cue(1.0, 3.0, "A"), Cue(2.5, 4.0, "B"), Cue(6.0, 8.0, "C"))
        val done = mapOf(0 to "Una", 1 to "Dos")
        assertNull(AiSubs.textAt(lines, done, 0.5))
        assertEquals("Una", AiSubs.textAt(lines, done, 1.0))
        assertEquals("Una\nDos", AiSubs.textAt(lines, done, 2.7))
        // Not translated yet: nothing
        assertNull(AiSubs.textAt(lines, done, 7.0))
        assertEquals(0.5, AiSubs.nextChange(lines, 0.5)!!, 1e-9)
        assertEquals(.3, AiSubs.nextChange(lines, 2.7)!!, 1e-9)
        assertEquals(2.0, AiSubs.nextChange(lines, 4.0)!!, 1e-9)
        assertNull(AiSubs.nextChange(lines, 9.0))
        assertEquals(0, SubtitleText.indexAt(lines, 0.0))
        assertEquals(1, SubtitleText.indexAt(lines, 3.0))
        assertEquals(3, SubtitleText.indexAt(lines, 8.0))
    }

    @Test
    fun whatIsDoneAheadIsMeasuredToTheFirstGap() {
        val translation = Translation(cues(10), 50.0, done = (0 until 5).associateWith { "x" })
        assertEquals(20.0 - 1.0, translation.reach(1.0), 1e-9)
        (5 until 10).forEach { translation.done[it] = "x" }
        assertEquals(49.0, translation.reach(1.0), 1e-9)
        assertTrue(Translation.original(cues(3)).complete())
    }

    // ----- pacing -----------------------------------------------------------------------------

    @Test
    fun requestsGoApartAndWaitLongerWhenGeminiFails() {
        var now = 0L
        val pacer = AiPacer { now }
        assertEquals(0L, pacer.waitMs())
        pacer.went()
        assertEquals(AiSubs.GAP_MS, pacer.waitMs())
        pacer.failed(AiError(AiKind.BUSY, "503", 503))
        assertEquals(20_000L, pacer.waitMs())
        assertEquals(AiSubsWhy.BUSY, pacer.paused)
        pacer.failed(AiError(AiKind.NETWORK, "network"))
        assertEquals(60_000L, pacer.waitMs())
        assertEquals(AiSubsWhy.NETWORK, pacer.paused)
        now += 60_000L
        pacer.went()
        assertNull(pacer.paused)
        pacer.failed(AiError(AiKind.QUOTA, "429", 429, retryAfter = 17.0))
        assertEquals(18_000L, pacer.waitMs())
        pacer.failed(AiError(AiKind.QUOTA, "429", 429, daily = true))
        assertEquals(AiSubs.DAY_WAIT_MS, pacer.waitMs())
        assertEquals(AiSubsWhy.DAILY, pacer.paused)
        pacer.failed(AiError(AiKind.KEY, "403", 403))
        assertNull(pacer.waitMs())
        assertEquals(AiSubsWhy.KEY, pacer.stopped)
    }

    // ----- kept ----------------------------------------------------------------------------------

    @Test
    fun aTranslationIsKeptForItsTrackAndItsFileLength() {
        val source = cues(5)
        val translation = Translation(source, 20.0, "en", done = mapOf(0 to "Uno.", 3 to "Cuatro."))
        val text = AiSubsRecord.write(translation, "gemini-3.5-flash-lite-001", 1_700_000_000_000L)
        val read = AiSubsRecord.read(text, source, 21.5, null)
        assertEquals(mapOf(0 to "Uno.", 3 to "Cuatro."), read.done)
        assertEquals("en", read.language)
        // Another file length, or another track's timing, start over
        assertTrue(AiSubsRecord.read(text, source, 30.0, null).done.isEmpty())
        assertTrue(AiSubsRecord.read(text, source.dropLast(1), 20.0, null).done.isEmpty())
        assertTrue(AiSubsRecord.read("not json", source, 20.0, null).done.isEmpty())
        assertTrue(AiSubsRecord.read(null, source, 20.0, null).done.isEmpty())
    }

    @Test
    fun aTrackOfUnknownLanguageIsReadForIt() {
        val spanish = cues(40) { "No sé qué es eso, pero ya está aquí con nosotros." }
        val english = cues(40) { "I don't know what that is, but it's here with us now." }
        assertEquals("es", SubtitleText.detectLanguage(spanish))
        assertEquals("en", SubtitleText.detectLanguage(english))
        assertNull(SubtitleText.detectLanguage(cues(3) { "Sí." }))
    }

    // ----- with Gemini (faked) ------------------------------------------------------------------

    private class Fake(val reply: (JSONObject) -> String) : Transport {
        val prompts = mutableListOf<String>()
        override fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): Reply {
            val request = JSONObject(String(body!!, Charsets.UTF_8))
            val prompt = request.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
            prompts += prompt
            return Reply(200, emptyMap(), JSONObject()
                .put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP")
                    .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", reply(request)))))))
                .put("usageMetadata", JSONObject().put("promptTokenCount", 400).put("candidatesTokenCount", 300))
                .toString().toByteArray())
        }
    }

    @Test
    fun aRunGoesToGeminiAndComesBackOnScreen() = runBlocking {
        val source = cues(40) { "Line $it.\nSecond half $it." }
        val translation = Translation(source, 160.0, "en")
        // The fake translates every line it is asked for, in two lines as the original's
        val fake = Fake { request ->
            val prompt = request.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
            val asked = prompt.split("\n").dropWhile { !it.startsWith("Traduce estos") }.drop(1).map { JSONObject(it).getInt("i") }
            JSONObject().put("subtitulos", JSONArray().apply {
                asked.forEach { put(JSONObject().put("i", it).put("t", "Línea ${it - 1},\ny su segunda mitad.")) }
            }).toString()
        }
        val gemini = Gemini("k3y-made-up", fake, sleep = {}, clock = { 0L }, random = { .5 })
        val run = translation.run(0.0)!!
        assertEquals(Run(0, AiSubs.FIRST), run)
        val (system, prompt, schema) = translation.prompt(run, "«Agua mansa», película de 1994")
        val answer = gemini.generate(system, prompt, schema, translation.maxOutput(run), AiSubs.BUDGET_MS, AiSubs.TEMPERATURE)
        assertTrue(translation.take(answer.data, run).isEmpty())
        assertEquals(AiSubs.FIRST, translation.done.size)
        // Its two lines, as the original's
        assertEquals("Línea 0,\ny su segunda mitad.", translation.done[0])
        assertEquals("Línea 0,\ny su segunda mitad.", AiSubs.textAt(source, translation.done, 1.0))
        // Nothing of the item but its name and year
        val sent = fake.prompts.single()
        assertTrue(sent.startsWith("Es de: «Agua mansa», película de 1994\nTraduce estos 30 subtítulos, del 1 al 30:"))
    }
}
