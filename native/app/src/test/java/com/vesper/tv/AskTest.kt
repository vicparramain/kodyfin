package com.vesper.tv

import com.vesper.tv.ai.AiEntry
import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.Ask
import com.vesper.tv.ai.AskCache
import com.vesper.tv.ai.AskGate
import com.vesper.tv.ai.AskInput
import com.vesper.tv.ai.AskPool
import com.vesper.tv.ai.Gemini
import com.vesper.tv.ai.History
import com.vesper.tv.ai.KnownTitle
import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.Plain
import com.vesper.tv.ai.Reasons
import com.vesper.tv.ai.Reply
import com.vesper.tv.ai.Said
import com.vesper.tv.ai.Transport
import com.vesper.tv.ai.Wish
import com.vesper.tv.ai.Wishes
import com.vesper.tv.ai.keyOf
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.Found
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Buscar con IA (ai/Ask, AskPool, AskWish): when a query goes to Gemini, what a request reads and sends, and
 * what of the answer reaches the row; Gemini stood in by a fake transport, every title and id made up.
 */
class AskTest {
    private val year = 2026

    // The library's titles never begun (each list its own ids)
    private fun title(n: Long, kind: Kind, name: String, year: Int, rating: Float, genres: List<String>, minutes: Int?) =
        LibraryTitle(UUID(0xA5C1L, n), kind, name, year, rating, genres, minutes = minutes)

    private val mountain = title(1, Kind.MOVIE, "Terror en la montaña", 1985, 8.0f, listOf("Terror"), 95)
    private val echo = title(2, Kind.MOVIE, "Casa del eco", 2019, 7.0f, listOf("Terror"), 88)
    private val short = title(3, Kind.MOVIE, "Corto de miedo", 2020, 6.5f, listOf("Terror"), 30)
    private val valley = title(4, Kind.SERIES, "Niebla en el valle", 2021, 7.5f, listOf("Misterio"), 25)
    private val night = title(5, Kind.MOVIE, "Noche sin fin", 2023, 6.0f, listOf("Terror"), null)
    private val tide = title(6, Kind.MOVIE, "Marea alta", 2021, 7.8f, listOf("Drama"), 125)
    private val lift = title(7, Kind.MOVIE, "Risas en el ascensor", 2015, 6.8f, listOf("Comedia"), 92)
    private val fox = title(8, Kind.MOVIE, "El zorro y la luna", 2018, 7.0f, listOf("Animación", "Familia"), 80)
    private val lighthouse = title(9, Kind.MOVIE, "Faro sur", 2025, 7.6f, listOf("Suspense"), 101)

    private fun entry(n: Long, name: String, year: Int, kind: Kind, genres: List<String>) =
        AiEntry(keyOf(name, year), name, year, kind, genres, id = UUID(0xA5C2L, n))

    private val ice = entry(1, "Hielo fino", 2019, Kind.MOVIE, listOf("Suspense", "Misterio"))
    private val shore = entry(2, "Orilla Norte", 2022, Kind.SERIES, listOf("Comedia"))

    private fun pool() = AskPool(20_000L, listOf(mountain, echo, short, valley, night, tide, lift, fox, lighthouse),
        setOf(fox.id), listOf(ice), listOf(shore),
        listOf(KnownTitle("Hielo fino", 2019, Kind.MOVIE, listOf("Suspense", "Misterio"), seen = true),
            KnownTitle("Orilla Norte", 2022, Kind.SERIES, listOf("Comedia"), seen = true)),
        emptyMap())

    private val woods = OutsideCard(TmdbRef(Kind.MOVIE, 9401), "Bosque hueco", 2022, "/bh.jpg", null,
        "Unos amigos acampan en un bosque. Algo los sigue de noche.", listOf("Horror"), 97, null, 6.9f, "netflix", false)

    // ----- when a query goes -----

    @Test
    fun aQueryGoesOnlyWhenItReadsAsARequestAndIsNotHalfTyped() {
        for (request in listOf("Una serie como Hielo fino pero más adulta", "algo de miedo cortito", "pelis de los 80",
                "series de anime de deportes", "Algo para ver con niños", "una pelicula de miedo",
                "dos hermanos que roban un banco", "una de dibujos animados")) {
            assertTrue(request, Ask.wantsAi(request))
        }
        // One word, a title's words, a request still being typed
        for (typed in listOf("terror", "marea alta", "la casa del eco", "algo de", "una serie como", "una peli de los",
                "Faro sur")) {
            assertFalse(typed, Ask.wantsAi(typed))
        }
        assertTrue(Ask.opens("Algo de miedo"))
        assertFalse(Ask.opens("dos hermanos que roban un banco"))
    }

    @Test
    fun aTitleOrANameOfTheLibraryOrOneTmdbKnowsWellStaysHere() {
        // Words that read as a request but begin a title the library found
        assertTrue(Ask.wantsAi("lo que el mar"))
        assertTrue(Ask.knownTitle("lo que el mar", listOf("Lo que el mar guarda")))
        assertTrue(Ask.knownTitle("los hombres del faro", listOf("Faro 2: Los hombres del faro")))
        assertFalse(Ask.knownTitle("algo de miedo", listOf("Marea alta", "Casa del eco")))
        assertFalse(Ask.knownTitle("", listOf("Marea alta")))
        // TMDb: the whole name with a few votes, its start only with many, its original name too
        val gulls = Found(TmdbRef(Kind.MOVIE, 9501), "La isla de las gaviotas", 2001, null, 12.0, votes = 25, original = "Gull Island")
        assertTrue(Ask.famousTitle(listOf(gulls), "la isla de las gaviotas"))
        assertFalse(Ask.famousTitle(listOf(gulls), "la isla de"))
        assertTrue(Ask.famousTitle(listOf(gulls.copy(votes = 150)), "la isla de"))
        assertTrue(Ask.famousTitle(listOf(gulls), "Gull Island"))
        // A film that happens to be called as the request is, nearly unknown, does not stop it
        assertFalse(Ask.famousTitle(listOf(Found(TmdbRef(Kind.MOVIE, 9502), "Algo de miedo", 2014, null, .6, votes = 3)),
            "algo de miedo"))
        assertTrue(Ask.same("Algo de MIEDO ", "algo de miedo"))
    }

    // ----- what a request wants -----

    @Test
    fun aRequestReadsAsKindsGenresYearsAndLength() {
        val scary = Wishes.read("algo de miedo cortito", year = year)
        assertEquals(Wish.BOTH, scary.kinds)
        assertEquals(listOf("Terror"), scary.genres)
        assertTrue(scary.short)
        assertNull(scary.minutes)
        val eighties = Wishes.read("pelis de los 80", year = year)
        assertEquals(setOf(Kind.MOVIE), eighties.kinds)
        assertEquals(1980..1989, eighties.years)
        assertEquals(1980..1989, Wishes.read("una serie de los ochenta", year = year).years)
        assertEquals(setOf(Kind.SERIES), Wishes.read("una serie de los ochenta", year = year).kinds)
        val kids = Wishes.read("Algo para ver con niños", year = year)
        assertTrue(kids.kids)
        assertEquals(listOf("Familia"), kids.genres)
        assertEquals(listOf("Acción", "Animación", "Anime"), Wishes.read("anime de acción", year = year).genres)
        val sports = Wishes.read("series de anime de deportes", year = year)
        assertEquals(listOf("depor"), sports.words)
        assertEquals(setOf(Kind.SERIES), sports.kinds)
        // "Como …": the title named, and its words say nothing more
        val like = Wishes.read("una serie como Hielo fino pero más adulta", mapOf("hielo fino" to "hielo fino|2019"), year)
        assertEquals("hielo fino|2019", like.like)
        assertEquals(setOf(Kind.SERIES), like.kinds)
    }

    @Test
    fun aLengthSaidSetsTheLongestATitleMayRun() {
        assertEquals(60, Wishes.read("una peli de menos de una hora", year = year).minutes)
        assertEquals(33, Wishes.minutesIn(Plain.of("algo de media hora")))
        assertEquals(90, Wishes.minutesIn(Plain.of("una de hora y media como mucho")))
        assertEquals(90, Wishes.minutesIn(Plain.of("una peli de menos de hora y media")))
        assertEquals(49, Wishes.minutesIn(Plain.of("una serie de 45 minutos")))
        assertNull(Wishes.minutesIn(Plain.of("algo de más de una hora")))
        assertNull(Wishes.minutesIn(Plain.of("algo de miedo")))
    }

    @Test
    fun aLongOneOrALeastSaidSetsTheShortestATitleMayRun() {
        val long = Wishes.read("una peli larga", year = year)
        assertTrue(long.long)
        assertEquals(setOf(Kind.MOVIE), long.kinds)
        assertNull(long.least)
        assertTrue(long.words.isEmpty())
        // A series said long: its kind, and nothing of its episodes (AskPool.timed)
        val series = Wishes.read("una serie larga", year = year)
        assertTrue(series.long)
        assertEquals(setOf(Kind.SERIES), series.kinds)
        // Words of a length that ask for none, or for the other
        for (none in listOf("algo para un fin de semana largo", "una peli no muy larga", "ni muy larga ni muy corta",
                "una serie a lo largo de la historia", "una peli corta o una larga", "una de una hora larga")) {
            val wish = Wishes.read(none, year = year)
            assertFalse(none, wish.long)
            assertFalse(none, wish.short)
        }
        // The shortest said: before or after the length, never a most
        assertEquals(120, Wishes.read("una peli de más de dos horas", year = year).least)
        assertNull(Wishes.minutesIn(Plain.of("una peli de más de dos horas")))
        assertEquals(120, Wishes.leastIn(Plain.of("dos horas o más")))
        assertNull(Wishes.minutesIn(Plain.of("dos horas o más")))
        assertEquals(90, Wishes.leastIn(Plain.of("al menos hora y media")))
        assertEquals(90, Wishes.leastIn(Plain.of("hora y media como mínimo")))
        assertEquals(100, Wishes.leastIn(Plain.of("una peli de más de 100 minutos")))
        // "Una hora larga": an hour and more
        assertEquals(60, Wishes.leastIn(Plain.of("una de una hora larga")))
        for (most in listOf("menos de dos horas", "no más de dos horas", "dos horas o menos", "más o menos dos horas",
                "algo de miedo")) {
            assertNull(most, Wishes.leastIn(Plain.of(most)))
        }
        assertEquals(120, Wishes.minutesIn(Plain.of("no más de dos horas")))
    }

    // ----- what a request sends -----

    @Test
    fun theTitlesSentFitTheRequestTheLikeliestFirst() {
        val pool = pool()
        // Terror and short: films of 100 minutes at most, episodes of 30; a series by what TMDb files it under, last
        val scary = pool.wish("algo de miedo cortito", year)
        assertEquals(listOf(mountain, echo, short, valley), pool.candidates(scary, year))
        // Without a length, a film whose runtime is unknown comes in too
        assertTrue(night in pool.candidates(pool.wish("una de miedo", year), year))
        // A length said: films within it and no short subject
        assertEquals(listOf(echo), pool.candidates(pool.wish("una peli de menos de hora y media", year), year))
        // Children: the children's libraries come in; for cartoons, only when nothing else fits
        assertEquals(listOf(fox), pool.candidates(pool.wish("Algo para ver con niños", year), year))
        assertEquals(listOf(fox), pool.candidates(pool.wish("una de dibujos animados", year), year))
        assertFalse(fox in pool.candidates(pool.wish("una de miedo", year), year))
        // "Como" a title the household knows: its kind and genres
        val like = pool.wish("algo como hielo fino", year)
        assertEquals("hielo fino|2019", like.like)
        assertEquals(setOf(Kind.MOVIE), pool.kinds(like))
        assertEquals(mapOf("Suspense" to AskPool.LIKED, "Misterio" to AskPool.LIKED), pool.wanted(like))
        assertEquals(listOf(lighthouse), pool.candidates(like, year))
        // Más ideas: without what is on show
        assertEquals(listOf(echo, short, valley), pool.candidates(scary, year, exclude = setOf(mountain.key)))
        assertEquals(setOf("hielo fino|2019", "orilla norte|2022"), pool.seen)
    }

    @Test
    fun aLongFilmOrALeastSendsOnlyTitlesThatRunSoLong() {
        val pool = pool()
        // A long film: two hours or more, its runtime known
        assertEquals(listOf(tide), pool.candidates(pool.wish("una peli larga", year), year))
        // A least: films and episodes no shorter, none of unknown length
        assertEquals(setOf(mountain, tide, lift, lighthouse),
            pool.candidates(pool.wish("algo de más de hora y media", year), year).toSet())
        // A series said long: its episodes of any length
        assertEquals(listOf(valley), pool.candidates(pool.wish("una serie larga de misterio", year), year))
        // The services' titles: none a length is set for (only the library's runtimes are known); a long series' come
        val film = pool.wish("una peli larga", year)
        assertTrue(AskPool.theirs(listOf(woods), film, pool.wanted(film), pool.kinds(film), pool.seen, { false }, emptySet(),
            year).isEmpty())
        val show = woods.copy(ref = TmdbRef(Kind.SERIES, 9408), name = "Valle largo", genres = listOf("Mystery"))
        val series = pool.wish("una serie larga de misterio", year)
        assertEquals(listOf("Valle largo"), AskPool.theirs(listOf(woods, show), series, pool.wanted(series), pool.kinds(series),
            pool.seen, { false }, emptySet(), year).map { it.name })
    }

    @Test
    fun aLibraryTitleGoesWithItsNameYearKindAndGenresAlone() {
        val many = LibraryTitle(UUID(0xA5C3L, 1), Kind.MOVIE, "Calle sur (2017)", 2017, 8.4f,
            listOf("Drama", "Misterio", "Suspense", "Crimen"), minutes = 110)
        val sent = Ask.entry(many, setOf("Crimen"))
        assertEquals("Calle sur", sent.name)
        assertEquals(listOf("Crimen", "Drama", "Misterio"), sent.genres)
        assertNull(sent.rating)
        val theirs = Ask.entry(woods, setOf("Terror"))
        assertNull(theirs.rating)
        assertEquals(listOf("Terror"), theirs.genres)
        assertEquals("Unos amigos acampan en un bosque. Algo los sigue de noche.", theirs.premise)
        assertEquals("una \"serie\" como esa", Ask.clean("  una «serie»\n como   esa "))
        assertEquals(Ask.REQUEST_LIMIT, Ask.clean("a".repeat(300)).length)
    }

    private fun input(request: String = "algo de miedo cortito"): AskInput {
        val pool = pool()
        val wish = pool.wish(request, year)
        val first = pool.wanted(wish).keys
        return AskInput(request, wish, pool.history, pool.watching, pool.candidates(wish, year).map { Ask.entry(it, first) },
            listOf(Ask.entry(woods, first)))
    }

    @Test
    fun thePromptNumbersTheTitlesAndSendsNoIdNorRating() {
        val (system, prompt, schema) = Ask.prompt(input())
        assertEquals(Ask.SYSTEM, system)
        assertTrue(prompt.startsWith("Lo que ha visto hace poco, lo más reciente primero:\n- Hielo fino (2019) · película · Suspense, Misterio\n\n"))
        assertTrue(prompt.contains("Lo que está viendo ahora, series a medias:\n- Orilla Norte (2022) · serie · Comedia\n\n"))
        assertTrue(prompt.contains("de los que están en sus plataformas, también de qué va):\n" +
            "1. Terror en la montaña (1985) · película · Terror\n2. Casa del eco (2019) · película · Terror\n" +
            "3. Corto de miedo (2020) · película · Terror\n4. Niebla en el valle (2021) · serie · Misterio\n" +
            "5. Bosque hueco (2022) · película · Terror · de qué va: Unos amigos acampan en un bosque. Algo los sigue de noche.\n\n"))
        assertTrue(prompt.contains("Lo que pide: «algo de miedo cortito»\n\nElige de los numerados los 4 que mejor encajen"))
        assertTrue(prompt.contains("Los títulos del 5 al 5 no están aquí: están en sus plataformas. En «titulos» elige solo del 1 al 4, " +
            "y aparte, en «servicios», hasta 1 del 5 al 5"))
        // Terror asked, a series among the titles: the series' stand-ins said
        assertTrue(prompt.endsWith("Las series no llevan nunca el género «Terror» en sus datos: TMDb no se lo da a ninguna, " +
            "y las archiva como «Misterio» o «Ciencia ficción». Decide si una serie es de «Terror» por lo que sabes de ella, " +
            "no por los géneros que lleva, y elige todas las que lo sean y solo esas."))
        assertFalse(Regex("[0-9a-f]{8}-[0-9a-f]{4}-").containsMatchIn(prompt))
        assertFalse(prompt.contains("nota"))
        assertFalse(prompt.contains("minutos"))
        val properties = schema.getJSONObject("properties")
        val titles = properties.getJSONObject("titulos")
        assertEquals(Ask.LIMIT, titles.getInt("maxItems"))
        val number = titles.getJSONObject("items").getJSONObject("properties").getJSONObject("n")
        assertEquals(1 to 4, number.getInt("minimum") to number.getInt("maximum"))
        val services = properties.getJSONObject("servicios")
        assertEquals(1, services.getInt("maxItems"))
        val theirs = services.getJSONObject("items").getJSONObject("properties").getJSONObject("n")
        assertEquals(5 to 5, theirs.getInt("minimum") to theirs.getInt("maximum"))
        assertEquals("[\"titulos\",\"servicios\"]", schema.getJSONArray("required").toString())
        // Without the services' titles: neither their part of the task nor their list
        val mine = input().let { AskInput(it.request, it.wish, it.history, it.watching, it.mine, emptyList()) }
        val (_, alone, schemaAlone) = Ask.prompt(mine)
        assertFalse(alone.contains("plataformas"))
        assertFalse(schemaAlone.getJSONObject("properties").has("servicios"))
        // No series among the titles, no note
        val films = input("una peli de miedo cortita")
        assertTrue(films.mine.none { it.kind == Kind.SERIES })
        assertFalse(Ask.prompt(films).second.contains("Las series no llevan"))
    }

    // ----- the answer -----

    private class Fake(val reply: Reply) : Transport {
        val sent = mutableListOf<JSONObject>()
        override fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): Reply {
            sent += JSONObject(String(body!!, Charsets.UTF_8))
            return reply
        }
    }

    private fun answer(json: String) = Reply(200, emptyMap(), JSONObject()
        .put("candidates", JSONArray().put(JSONObject().put("finishReason", "STOP")
            .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", json))))))
        .put("usageMetadata", JSONObject().put("promptTokenCount", 1900).put("candidatesTokenCount", 300))
        .put("modelVersion", "gemini-3.5-flash-lite-001").toString().toByteArray())

    @Test
    fun theAnswerKeepsTheListsTitlesOnceAndTheReasonsTheDataBacks() = runBlocking {
        // A pick said twice, one out of the list, a rating never sent, a watched title that shares a genre
        val fake = Fake(answer("""{"titulos": [
            {"n": 2, "motivo": "Una casa que guarda un eco de otra época."},
            {"n": 2, "motivo": "Otra vez"},
            {"n": 9, "motivo": "Fuera"},
            {"n": 1, "motivo": "Un 8,1 en TMDb"},
            {"n": 4, "motivo": "Si viste «Hielo fino», otra niebla que esconde algo"}],
            "servicios": [{"n": 5, "motivo": "Una acampada que se tuerce de noche"}, {"n": 1, "motivo": "Nada"}]}"""))
        var now = 0L
        val client = Gemini("k3y-made-up", fake, sleep = { now += it }, clock = { now }, random = { .5 })
        val (picks, said) = Ask.ask(client, input())
        assertEquals(listOf("Casa del eco" to "Una casa que guarda un eco de otra época", "Terror en la montaña" to "",
            "Niebla en el valle" to "Si viste «Hielo fino», otra niebla que esconde algo"),
            picks.mine.map { it.first.name to it.second })
        assertEquals(listOf(echo.id, mountain.id, valley.id), picks.ids)
        assertEquals(listOf("Bosque hueco" to "Una acampada que se tuerce de noche"), picks.theirs.map { it.first.name to it.second })
        assertEquals(woods, picks.theirs.single().first.card)
        assertEquals(1900, said.usage.prompt)
        // What went: the household's text at 0.4, kept out of Google's logs
        val body = fake.sent.single()
        val config = body.getJSONObject("generationConfig")
        assertEquals(Ask.TEMPERATURE, config.getDouble("temperature"), 1e-9)
        assertEquals(Ask.OUTPUT, config.getInt("maxOutputTokens"))
        assertFalse(body.getBoolean("store"))
        assertEquals(Ask.SYSTEM, body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test
    fun aReasonSaysMoreThanTheRequestAndNamesOnlyWhatWasWatchedOrAsked() {
        val forest = AiEntry(keyOf("Selva", 2017), "Selva", 2017, Kind.MOVIE, listOf("Aventura", "Suspense"), id = UUID(0xA5C4L, 1))
        val history = listOf(ice)
        // A title the request names may be named; without the request it may not
        val asked = "una peli como Río negro"
        val named = "Como en «Río negro», una huida sin descanso"
        assertEquals(named, Reasons.check(named, forest, history, asked))
        assertEquals("", Reasons.check(named, forest, history))
        assertEquals("", Reasons.check("Como «Bosque negro», una huida sin descanso", forest, history, asked))
        // No more than genres, the request's own words or a promise
        assertEquals("", Reasons.check("Terror y misterio para esta noche", forest, history, "algo de miedo"))
        assertEquals("", Reasons.check("Miedo en casa para esta noche", forest, history, "algo de miedo en una casa"))
        // Its own title, never; a word of its own, enough
        assertEquals("", Reasons.check("Una huida por la selva sin descanso", forest, history, "algo"))
        assertEquals("Una huida entre lianas sin descanso", Reasons.check("Una huida entre lianas sin descanso", forest, history, "algo"))
        // Long, said: only of a film sent for a request that asked a long one (its films all run two hours or more)
        val epic = "Una aventura larga entre lianas"
        assertEquals(epic, Reasons.check(epic, forest, history, "una peli larga"))
        assertEquals(epic, Reasons.check(epic, forest, history, "algo de más de dos horas"))
        assertEquals("", Reasons.check(epic, forest, history, "algo de aventura"))
        assertEquals("", Reasons.check(epic, forest, history, "una peli no muy larga"))
        assertEquals("", Reasons.check(epic, forest.copy(kind = Kind.SERIES), history, "una serie larga"))
        assertEquals("A lo largo de un río, una huida entre lianas",
            Reasons.check("A lo largo de un río, una huida entre lianas", forest, history, "algo de aventura"))
        // The prompt's own example, copied (Flash-Lite's, 8 December 2026): dropped; its form alone is no copy
        assertEquals(5, Ask.EXAMPLES.size)
        assertTrue(Ask.copied("Un faro, una tormenta y un secreto familiar"))
        assertFalse(Ask.copied("Si viste «Hielo fino», otro misterio bajo la nieve"))
        assertFalse(Ask.copied("Una casa que guarda un eco de otra época"))
        // The task's example too, which has two such words
        assertTrue(Ask.copied("Una familia y algo oscuro en el desván"))
        assertFalse(Ask.copied("Una familia que se muda junto al mar"))
        assertEquals(listOf(""), Ask.reasons(listOf(forest to "Un faro, una tormenta y un secreto familiar"), history, "algo")
            .map { it.second })
        // A watched title once more than twice, a reason said twice: dropped, the cards kept
        val one = AiEntry(keyOf("Uno", 2020), "Uno", 2020, Kind.MOVIE, listOf("Suspense"), id = UUID(0xA5C4L, 2))
        val two = one.copy(key = keyOf("Dos", 2021), name = "Dos", year = 2021, id = UUID(0xA5C4L, 3))
        val three = one.copy(key = keyOf("Tres", 2022), name = "Tres", year = 2022, id = UUID(0xA5C4L, 4))
        val four = one.copy(key = keyOf("Cuatro", 2023), name = "Cuatro", year = 2023, id = UUID(0xA5C4L, 5))
        val checked = Ask.reasons(listOf(one to "Si viste «Hielo fino», otra intriga helada",
            two to "Tras «Hielo fino», más secretos bajo la nieve", three to "Como en «Hielo fino», un secreto bajo el hielo",
            four to "Si viste «Hielo fino», otra intriga helada"), history, "algo de intriga")
        assertEquals(listOf("Si viste «Hielo fino», otra intriga helada", "Tras «Hielo fino», más secretos bajo la nieve", "", ""),
            checked.map { it.second })
        assertEquals(listOf(one, two, three, four), checked.map { it.first })
    }

    // ----- how often, and kept -----

    @Test
    fun requestsGoApartAndStopForTheDayOrTheKey() {
        var now = 0L
        val gate = AskGate { now }
        assertEquals(0L, gate.waitMs())
        now = 1_000L
        gate.sent()
        now = 2_000L
        assertEquals(Ask.GAP_MS - 1_000L, gate.waitMs())
        now = 4_500L
        assertEquals(0L, gate.waitMs())
        assertFalse(gate.stopped("k3y-one", 20_000L))
        gate.failed(AiError(AiKind.QUOTA, "429", 429, retryAfter = 20.0), "k3y-one", 20_000L)
        assertFalse(gate.stopped("k3y-one", 20_000L))
        gate.failed(AiError(AiKind.QUOTA, "429", 429, daily = true), "k3y-one", 20_000L)
        assertTrue(gate.stopped("k3y-one", 20_000L))
        assertFalse(gate.stopped("k3y-one", 20_001L))
        gate.failed(AiError(AiKind.KEY, "403", 403), "k3y-one", 20_001L)
        assertTrue(gate.stopped("k3y-one", 20_001L))
        assertFalse(gate.stopped("k3y-two", 20_001L))
        gate.failed(AiError(AiKind.NETWORK, "timeout"), "k3y-two", 20_001L)
        assertFalse(gate.stopped("k3y-two", 20_001L))
    }

    @Test
    fun anAnswerIsKeptAWhileByItsPlainWords() {
        var now = 0L
        val cache = AskCache<String>({ now }, keep = 2, keepMs = 1_000L)
        cache.put("Algo de MIEDO", "a")
        assertEquals("a", cache.get("algo de miedo "))
        now = 1_000L
        assertNull(cache.get("algo de miedo"))
        cache.put("uno uno", "1")
        cache.put("dos dos", "2")
        cache.put("tres tres", "3")
        assertNull(cache.get("uno uno"))
        assertEquals("2", cache.get("dos dos"))
        assertEquals("3", cache.get("tres tres"))
    }

    // ----- the pool the daily pass keeps -----

    @Test
    fun thePoolIsKeptAndReadBackWhole() {
        val pool = AskPool(20_000L, listOf(mountain, valley, fox), setOf(fox.id), listOf(ice), listOf(shore),
            listOf(KnownTitle("Hielo fino", 2019, Kind.MOVIE, listOf("Suspense"), seen = true),
                KnownTitle("Puerto gris", null, Kind.SERIES, emptyList(), seen = false)),
            mapOf("Terror" to 1.0, "Comedia" to -.25))
        val back = AskPool.read(AskPool.write(pool))!!
        assertEquals(pool.day, back.day)
        assertEquals(pool.titles.map { listOf(it.id, it.kind, it.name, it.year, it.rating, it.genres, it.minutes) },
            back.titles.map { listOf(it.id, it.kind, it.name, it.year, it.rating, it.genres, it.minutes) })
        assertEquals(setOf(fox.id), back.kids)
        assertEquals(listOf(ice.name to ice.genres), back.history.map { it.name to it.genres })
        assertEquals(listOf(shore.key), back.watching.map { it.key })
        assertEquals(pool.known, back.known)
        assertEquals(pool.profile, back.profile)
        assertNull(AskPool.read("{}"))
        assertNull(AskPool.read("not json"))
        assertNull(AskPool.read(AskPool.write(pool).replace(mountain.id.toString(), "not-an-id")))
    }

    @Test
    fun thePoolHoldsWhatWasNeverBegunNorRatedAndTheSeriesUnderWay() {
        val hielo = LibraryTitle(UUID(0xA5C5L, 1), Kind.MOVIE, "Hielo fino", 2019, 7.4f, listOf("Suspense"), played = true, lastPlayed = 300)
        val bruma = LibraryTitle(UUID(0xA5C5L, 2), Kind.MOVIE, "Bruma", 2018, 6.9f, listOf("Suspense"), played = true, likes = false)
        val puerto = LibraryTitle(UUID(0xA5C5L, 3), Kind.SERIES, "Puerto viejo", 2016, 7.0f, listOf("Drama"), played = true)
        val orilla = LibraryTitle(UUID(0xA5C5L, 4), Kind.SERIES, "Orilla Norte", 2022, 7.1f, listOf("Comedia"), percent = 30.0)
        val isla = LibraryTitle(UUID(0xA5C5L, 5), Kind.SERIES, "Isla sur", 2023, 7.3f, listOf("Drama"), percent = 10.0)
        val seco = LibraryTitle(UUID(0xA5C5L, 6), Kind.SERIES, "Valle seco", 2020, 6.4f, listOf("Western"), percent = 20.0, likes = false)
        val saved = LibraryTitle(UUID(0xA5C5L, 7), Kind.MOVIE, "Lista futura", 2024, 7.2f, listOf("Comedia"), favourite = true)
        val titles = listOf(hielo, bruma, puerto, orilla, isla, seco, saved).associateBy { it.key }
        val history = History(titles, linkedMapOf(hielo.key to 300L, bruma.key to 200L, puerto.key to 400L),
            setOf(hielo.key, bruma.key, puerto.key, orilla.key, isla.key, seco.key),
            linkedMapOf(bruma.key to Said.DOWN, seco.key to Said.DOWN, hielo.key to Said.UP, saved.key to Said.SAVED), emptyList())
        val fresh = LibraryTitle(UUID(0xA5C5L, 10), Kind.MOVIE, "Casa del eco", 2019, 7.0f, listOf("Terror"), minutes = 88)
        val library = listOf(fresh,
            fresh.copy(id = UUID(0xA5C5L, 11)),  // another copy of it: one entry
            hielo,  // played
            LibraryTitle(UUID(0xA5C5L, 12), Kind.MOVIE, "Rechazada", 2021, 7.0f, listOf("Drama"), likes = false),
            LibraryTitle(UUID(0xA5C5L, 13), Kind.EPISODE, "Un episodio", 2021, 7.0f, listOf("Drama")),
            LibraryTitle(UUID(0xA5C5L, 14), Kind.MOVIE, "Sin géneros", 2021, 7.0f),
            orilla.copy(id = UUID(0xA5C5L, 15), percent = 0.0),  // begun in another copy
            saved)  // in Mi lista, never begun: it may be suggested
        val plays = listOf(
            LibraryTitle(UUID(0xA5C5L, 20), Kind.EPISODE, "Episodio 3", 2022, null, seriesId = orilla.id, lastPlayed = 500),
            LibraryTitle(UUID(0xA5C5L, 21), Kind.EPISODE, "Episodio 1", 2023, null, seriesId = isla.id, lastPlayed = 900))
        val pool = AskPool.of(20_000L, history, library, setOf(saved.id), plays)
        assertEquals(listOf(fresh.id, saved.id), pool.titles.map { it.id })
        assertEquals(setOf(saved.id), pool.kids)
        // The history: no rating, nothing disliked, the latest first
        assertEquals(listOf("Puerto viejo", "Hielo fino"), pool.history.map { it.name })
        assertTrue(pool.history.all { it.said == null })
        // Under way: begun, not finished, not disliked, the one played last first
        assertEquals(listOf("Isla sur", "Orilla Norte"), pool.watching.map { it.name })
        assertEquals(setOf(hielo.key, bruma.key, puerto.key, orilla.key, isla.key, seco.key), pool.seen)
        assertFalse(pool.known.single { it.name == "Lista futura" }.seen)
    }

    @Test
    fun theServicesTitlesSentAreNewToTheHouseholdAndFitTheRequest() {
        val pool = pool()
        val wish = pool.wish("una de miedo", year)
        val wanted = pool.wanted(wish)
        val kinds = pool.kinds(wish)
        val inLibrary = woods.copy(ref = TmdbRef(Kind.MOVIE, 9402), name = "Ya en casa")
        val seen = woods.copy(ref = TmdbRef(Kind.MOVIE, 9403), name = "Hielo fino", year = 2019)
        val comedy = woods.copy(ref = TmdbRef(Kind.MOVIE, 9404), name = "Risas", genres = listOf("Comedy"))
        val shown = woods.copy(ref = TmdbRef(Kind.MOVIE, 9405), name = "En pantalla")
        val mystery = woods.copy(ref = TmdbRef(Kind.SERIES, 9406), name = "Pueblo callado", genres = listOf("Mystery"), rating = 8.2f)
        val better = woods.copy(ref = TmdbRef(Kind.MOVIE, 9407), name = "Sótano", rating = 7.9f)
        val cards = listOf(woods, inLibrary, seen, comedy, shown, mystery, better, woods)
        val sent = AskPool.theirs(cards, wish, wanted, kinds, pool.seen + keyOf("Hielo fino", 2019),
            { it == inLibrary.ref }, setOf(shown.ref), year)
        // Terror itself first, the better rated first; a series by its stand-in after them
        assertEquals(listOf("Sótano", "Bosque hueco", "Pueblo callado"), sent.map { it.name })
        // A length: only the library's runtimes are known
        assertTrue(AskPool.theirs(cards, pool.wish("algo de miedo cortito", year), wanted, kinds, pool.seen, { false },
            emptySet(), year).isEmpty())
    }
}
