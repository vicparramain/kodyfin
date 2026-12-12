package com.vesper.tv.phone

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executor

/**
 * Vesper en el móvil's server: its host and network checks, the pairing (one code a phone, five wrong tries close it,
 * ten minutes), the cookie and what a POST must carry, each route's answers, the games' names and uploads, and a real
 * round trip over the computer's loopback. Invented values only.
 */
class PhoneServerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val opened = mutableListOf<PhoneServer>()

    @After
    fun closeAll() {
        opened.forEach { it.close() }
    }

    /** The TV's side, invented: what each call was asked, and what it answers. */
    private class Host(val games: File) : PhoneHost {
        val keys = mutableListOf<PhoneKey>()
        val searches = mutableListOf<String>()
        val watched = mutableListOf<Pair<String, String>>()
        val controls = mutableListOf<String>()
        val photos = mutableListOf<Int>()
        val came = mutableListOf<String>()
        var done = PhoneDone.DONE
        var now: PhoneNow? = null
        var access = true
        var room = Long.MAX_VALUE
        var zipKnown = true
        /** Each archive opened: the file it came into, its length then, and the name it was sent as. */
        val opened = mutableListOf<Triple<String, Long, String>>()
        var unpacked: GameCame = GameCame.Kept("Un juego")
        /** Opening an archive throws, as a host's own failure would. */
        var unpackFails = false

        override val words = WORDS
        override val build = "build-7"
        override fun key(key: PhoneKey) = done.also { keys += key }
        override fun search(words: String) = done.also { searches += words }
        override fun read(shared: String): PhoneShared = PhoneLinks.videoIn(shared)?.let { PhoneShared.Video(it, "Un vídeo") }
            ?: PhoneLinks.words(shared).takeIf { it.isNotEmpty() }?.let { PhoneShared.Words(it) } ?: PhoneShared.Nothing
        override fun watch(videoId: String, title: String) = done.also { watched += videoId to title }
        override fun now() = now
        override fun control(action: String) = done.also { controls += action }
        override fun photo(bytes: ByteArray) = done.also { photos += bytes.size }
        /** Juegos invented: .sfc and .zip by their names; a disc or a .7z asks its console, which keeps discs in its folder. */
        override fun gameTarget(name: String, system: String?): GameTarget = when {
            !access -> GameTarget.NoAccess
            system == null && (name.endsWith(".sfc") || name.endsWith(".zip")) -> GameTarget.To(File(games, name))
            system == null && listOf(".cue", ".bin", ".7z").any(name::endsWith) -> GameTarget.Ask(CONSOLES)
            system == "ps1" && listOf(".cue", ".bin").any(name::endsWith) -> GameTarget.To(File(File(games, "PlayStation"), name))
            system == "ps1" && name.endsWith(".7z") -> GameTarget.To(File(File(games, "PlayStation"), name), unpack = true)
            else -> GameTarget.Unknown
        }
        override fun room(file: File) = room
        override fun gameCame(file: File, name: String, unpack: Boolean): GameCame {
            if (unpack) {
                if (unpackFails) throw IllegalStateException("invented")
                opened += Triple(file.name, file.length(), name)
                return unpacked
            }
            came += file.name
            return if (!file.name.endsWith(".zip") || zipKnown) GameCame.Kept(file.name) else GameCame.Refused("unknown")
        }
        override fun asset(name: String): ByteArray? = if (name == "app.js") "// the page's script".toByteArray() else null
    }

    private class Tokens : PhoneTokens {
        val hashes = mutableSetOf<String>()
        override fun has(hash: String) = hash in hashes
        override fun add(hash: String) {
            hashes += hash
        }
        override fun count() = hashes.size
        override fun forget() = hashes.clear()
    }

    private var time = 1_000_000L
    private var changes = 0

    private fun server(host: Host = Host(folder.newFolder()), tokens: Tokens = Tokens(),
                       unpacker: Executor = Executor { it.run() }): PhoneServer =
        PhoneServer(host, tokens, SecureRandom(), clock = { time }, onChange = { changes++ }, unpacker = unpacker).also {
            it.standIn(NAME)
            opened += it
        }

    private fun head(method: String, target: String, vararg headers: Pair<String, String>, host: String? = NAME) =
        PhoneServer.Head(method, target, (listOfNotNull(host?.let { "host" to it }) + headers).toMap())

    private fun PhoneServer.get(target: String, cookie: String? = null, host: String? = NAME) =
        answer(head("GET", target, *listOfNotNull(cookie?.let { "cookie" to "vesper=$it" }).toTypedArray(), host = host),
            ByteArrayInputStream(ByteArray(0)))

    /** A POST as the page's script sends it: its header, its origin and Sec-Fetch-Site, unless [headers] say otherwise. */
    private fun PhoneServer.post(target: String, body: ByteArray, cookie: String?, type: String = "application/json",
                                 headers: Map<String, String> = PAGE): PhoneServer.Answer {
        val all = headers + mapOfNotNull("cookie" to cookie?.let { "vesper=$it" }) +
            mapOf("content-type" to type, "content-length" to body.size.toString())
        return answer(head("POST", target, *all.toList().toTypedArray()), ByteArrayInputStream(body))
    }

    private fun PhoneServer.postJson(target: String, json: JSONObject, cookie: String?, headers: Map<String, String> = PAGE) =
        post(target, json.toString().toByteArray(), cookie, headers = headers)

    /** What the page hears of an archive it sent, by the id the TV's answer gave. */
    private fun PhoneServer.opening(token: String, id: String) =
        postJson("/api/game/opening", JSONObject().put("id", id), token).json()

    /** A game as the page sends it: its name, and the console the household chose when it was asked. */
    private fun PhoneServer.sendGame(token: String, name: String, bytes: ByteArray, system: String? = null) =
        post("/api/game?name=${java.net.URLEncoder.encode(name, "UTF-8")}" + (system?.let { "&system=$it" } ?: ""), bytes, token,
            type = "application/octet-stream")

    /** Pairs with the code open now: the cookie's token. */
    private fun PhoneServer.paired(): String {
        val code = pair()
        val answer = get("/pair?code=$code")
        assertEquals(303, answer.status)
        val cookie = answer.headers.first { it.first == "Set-Cookie" }.second
        return cookie.substringAfter("vesper=").substringBefore(';')
    }

    private fun PhoneServer.Answer.json() = JSONObject(text)

    @Test
    fun onlyRequestsMadeToTheTvsOwnAddressAreAnswered() {
        val server = server()
        assertEquals(200, server.get("/").status)
        // A name of another site pointed at the TV (a page's DNS trick), or none at all
        assertEquals(421, server.get("/", host = "evil.example:8093").status)
        assertEquals(421, server.get("/", host = null).status)
        assertEquals(421, server.get("/app.js", host = "127.0.0.1:8093").status)
    }

    @Test
    fun onlyPeersOnTheTvsOwnNetworkAreServed() {
        val server = server()
        assertTrue(server.open(InetAddress.getByName("127.0.0.1") as Inet4Address, 24, listOf(0)))
        assertTrue(server.onNetwork(InetAddress.getByName("127.0.0.42")))
        assertFalse(server.onNetwork(InetAddress.getByName("127.0.1.42")))
        assertFalse(server.onNetwork(InetAddress.getByName("192.168.1.20")))
        assertFalse(server.onNetwork(InetAddress.getByName("::1")))
        assertFalse(server.onNetwork(null))
    }

    @Test
    fun aPhoneNotPairedSeesTheFormAndNothingElse() {
        val server = server()
        val page = server.get("/")
        assertEquals(200, page.status)
        assertTrue(page.text.contains("""action="/pair""""))
        assertFalse(page.text.contains("<script"))
        assertEquals(401, server.get("/api/now").status)
        assertEquals(401, server.postJson("/api/key", JSONObject().put("key", "ok"), null).status)
        // A cookie no phone was given opens nothing either
        assertEquals(401, server.get("/api/now", cookie = "A".repeat(43)).status)
    }

    @Test
    fun thePagesOwnFilesNeedNoCookieAndOthersAreNotThere() {
        val server = server()
        val script = server.get("/app.js")
        assertEquals(200, script.status)
        assertEquals("text/javascript; charset=utf-8", script.type)
        assertEquals(404, server.get("/app.css").status)
        assertEquals(404, server.get("/../secrets").status)
        assertEquals(404, server.get("/api").status)
    }

    @Test
    fun theQrCodesAddressPairsAPhoneOnceAndTheNextCodeComesAtOnce() {
        val tokens = Tokens()
        val server = server(tokens = tokens)
        val code = server.pair()
        assertTrue(code.length == 6 && code.all(Char::isDigit))
        assertEquals("http://$NAME/pair?code=$code", server.pairingUrl)
        val answer = server.get("/pair?code=$code")
        assertEquals(303, answer.status)
        assertEquals("/", answer.headers.first { it.first == "Location" }.second)
        val cookie = answer.headers.first { it.first == "Set-Cookie" }.second
        // HttpOnly, and Lax: the camera's QR code opens the page from another app, where a Strict cookie never goes
        assertTrue(cookie, cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax") && cookie.contains("Path=/"))
        val token = cookie.substringAfter("vesper=").substringBefore(';')
        assertTrue(token.length >= 40)
        // The TV keeps its hash alone
        assertEquals(setOf(PhoneServer.hash(token)), tokens.hashes)
        assertFalse(tokens.hashes.contains(token))
        assertEquals(1, changes)
        // The same code a second time pairs nothing: a new one is open (the same six digits again one time in a million)
        val next = server.state.code
        assertNotNull(next)
        if (next != code) assertEquals(403, server.get("/pair?code=$code").status)
        assertEquals(200, server.get("/", cookie = token).status)
        assertTrue(server.get("/", cookie = token).text.contains("""<script src="/app.js">"""))
    }

    @Test
    fun theFormsCodeTypedPairsToo() {
        val server = server()
        val code = server.pair()
        val body = "code=${code.substring(0, 3)}+${code.substring(3)}".toByteArray()
        val answer = server.answer(head("POST", "/pair", "content-type" to "application/x-www-form-urlencoded",
            "content-length" to body.size.toString()), ByteArrayInputStream(body))
        assertEquals(303, answer.status)
    }

    @Test
    fun fiveWrongCodesCloseThePairingUntilAjustesOpensItAgain() {
        val server = server()
        val code = server.pair()
        val wrong = if (code == "000000") "111111" else "000000"
        repeat(PhoneServer.TRIES - 1) {
            val answer = server.get("/pair?code=$wrong")
            assertEquals(403, answer.status)
            assertTrue(answer.text.contains(WORDS.wrongCode))
        }
        val last = server.get("/pair?code=$wrong")
        assertTrue(last.text.contains(WORDS.closed))
        assertTrue(server.state.locked)
        assertNull(server.state.code)
        // Even the right one now
        assertEquals(403, server.get("/pair?code=$code").status)
        server.pair()
        assertFalse(server.state.locked)
    }

    @Test
    fun aCodeLastsTenMinutesAndNoneWhileAjustesIsClosed() {
        val server = server()
        assertEquals(403, server.get("/pair?code=905172").status)
        val code = server.pair()
        time += PhoneServer.PAIRING_MS
        assertNull(server.state.code)
        assertEquals(403, server.get("/pair?code=$code").status)
        val again = server.pair()
        server.stopPairing()
        assertNull(server.pairingUrl)
        assertEquals(403, server.get("/pair?code=$again").status)
    }

    @Test
    fun aPostActsOnlyWithThePagesHeaderFromThePagesOwnOrigin() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        val key = JSONObject().put("key", "up")
        // Another site's form or script: no header, another origin, a cross-site fetch
        assertEquals(403, server.postJson("/api/key", key, token, headers = emptyMap()).status)
        assertEquals(403, server.postJson("/api/key", key, token, headers = PAGE + ("origin" to "http://evil.example")).status)
        assertEquals(403, server.postJson("/api/key", key, token, headers = PAGE + ("sec-fetch-site" to "cross-site")).status)
        assertTrue(host.keys.isEmpty())
        // The page's own; a browser that names neither origin nor fetch site
        assertEquals("done", server.postJson("/api/key", key, token).json().getString("done"))
        assertEquals(200, server.postJson("/api/key", key, token, headers = mapOf("x-vesper" to "1")).status)
        assertEquals(listOf(PhoneKey.UP, PhoneKey.UP), host.keys)
    }

    @Test
    fun theKeysAndWhatTheTvMadeOfThem() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        for (wire in listOf("up", "down", "left", "right", "ok", "back", "home", "playpause", "rewind", "forward")) {
            assertEquals(200, server.postJson("/api/key", JSONObject().put("key", wire), token).status)
        }
        assertEquals(PhoneKey.entries.toList(), host.keys)
        assertEquals(400, server.postJson("/api/key", JSONObject().put("key", "power"), token).status)
        host.done = PhoneDone.ASLEEP
        assertEquals("asleep", server.postJson("/api/key", JSONObject().put("key", "ok"), token).json().getString("done"))
        assertEquals(400, server.post("/api/key", "{not json".toByteArray(), token).status)
    }

    @Test
    fun wordsToLookForAreOneCleanLine() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        server.postJson("/api/search", JSONObject().put("text", "  la casa\u0000 de   papel\n "), token)
        assertEquals(listOf("la casa de papel"), host.searches)
        assertEquals(400, server.postJson("/api/search", JSONObject().put("text", " \n "), token).status)
        server.postJson("/api/search", JSONObject().put("text", "x".repeat(500)), token)
        assertEquals(PhoneServer.LONGEST_WORDS, host.searches.last().length)
        // More than the words' limit as a body
        val long = JSONObject().put("text", "y".repeat(PhoneServer.LONGEST_JSON)).toString().toByteArray()
        assertEquals(413, server.post("/api/search", long, token).status)
    }

    @Test
    fun aSharedTextIsReadAsAVideoOrAsWords() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        val video = server.postJson("/api/share", JSONObject().put("text", "Mira https://youtu.be/AbCdEfGhIj0?si=x"), token).json()
        assertEquals("video", video.getString("kind"))
        assertEquals("AbCdEfGhIj0", video.getString("id"))
        val words = server.postJson("/api/share", JSONObject().put("text", "Qué peli 😍 #DuneParteDos @alguien"), token).json()
        assertEquals("words", words.getString("kind"))
        assertEquals("Qué peli Dune Parte Dos", words.getString("words"))
        assertEquals("none", server.postJson("/api/share", JSONObject().put("text", "https://example.com 🎬"), token).json()
            .getString("kind"))
        // Reading acts on nothing
        assertTrue(host.searches.isEmpty() && host.watched.isEmpty())
    }

    @Test
    fun aVideoIsWatchedByItsIdAlone() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        assertEquals(400, server.postJson("/api/watch", JSONObject().put("id", "../../etc").put("title", "x"), token).status)
        assertEquals(200, server.postJson("/api/watch", JSONObject().put("id", "AbCdEfGhIj0").put("title", "Un\u0007 vídeo"), token).status)
        assertEquals(listOf("AbCdEfGhIj0" to "Un vídeo"), host.watched)
    }

    @Test
    fun whatPlaysAndItsControls() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        assertEquals("none", server.get("/api/now", cookie = token).json().getString("kind"))
        host.now = PhoneNow("podcast", "Un episodio", "Un pódcast", 61_000, 3_600_000, playing = true)
        val now = server.get("/api/now", cookie = token).json()
        assertEquals("podcast", now.getString("kind"))
        assertEquals("Un episodio", now.getString("title"))
        assertEquals("Un pódcast", now.getString("line"))
        assertEquals(61_000, now.getLong("position"))
        assertEquals(3_600_000, now.getLong("duration"))
        assertTrue(now.getBoolean("playing"))
        for (action in listOf("toggle", "back", "ahead", "previous", "next")) {
            assertEquals(200, server.postJson("/api/now", JSONObject().put("do", action), token).status)
        }
        assertEquals(listOf("toggle", "back", "ahead", "previous", "next"), host.controls)
        assertEquals(400, server.postJson("/api/now", JSONObject().put("do", "stop"), token).status)
    }

    @Test
    fun aPhotoIsAnImageOfAKnownLengthUnderItsLimit() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        val bytes = ByteArray(2048) { it.toByte() }
        assertEquals(200, server.post("/api/photo", bytes, token, type = "image/jpeg").status)
        assertEquals(listOf(2048), host.photos)
        assertEquals(415, server.post("/api/photo", bytes, token, type = "text/html").status)
        assertEquals(413, server.post("/api/photo", ByteArray(0), token, type = "image/png").status)
        // Longer than allowed: refused on its length, nothing read
        val huge = server.answer(head("POST", "/api/photo", *(PAGE + mapOf("cookie" to "vesper=$token", "content-type" to "image/jpeg",
            "content-length" to (PhoneServer.LONGEST_PHOTO + 1).toString())).toList().toTypedArray()), Unreadable)
        assertEquals(413, huge.status)
        // Cut short
        val cut = server.answer(head("POST", "/api/photo", *(PAGE + mapOf("cookie" to "vesper=$token", "content-type" to "image/jpeg",
            "content-length" to "4096")).toList().toTypedArray()), ByteArrayInputStream(ByteArray(100)))
        assertEquals(400, cut.status)
        assertEquals(1, host.photos.size)
    }

    @Test
    fun aGameGoesIntoJuegosUnderAFreeNameAndNothingHalfSentStays() {
        val games = folder.newFolder()
        val host = Host(games)
        val server = server(host)
        val token = server.paired()
        val rom = ByteArray(300_000) { (it % 251).toByte() }
        fun send(name: String, bytes: ByteArray = rom) = server.sendGame(token, name, bytes)
        val first = send("Mi juego.sfc")
        assertEquals(200, first.status)
        assertEquals("Mi juego.sfc", first.json().getString("name"))
        assertTrue(File(games, "Mi juego.sfc").readBytes().contentEquals(rom))
        // The same name again: kept apart
        assertEquals("Mi juego (2).sfc", send("Mi juego.sfc").json().getString("name"))
        // A path is only its last part
        assertEquals("Otro.sfc", send("../../Otro.sfc").json().getString("name"))
        assertEquals(listOf("Mi juego.sfc", "Mi juego (2).sfc", "Otro.sfc"), host.came)
        // Not a game Juegos knows by its name; one whose console only the household knows; no access; no room
        assertEquals("unknown", send("notas.txt").json().getString("error"))
        assertEquals("ask", send("disco.bin").json().getString("error"))
        host.access = false
        assertEquals("access", send("Más.sfc").json().getString("error"))
        host.access = true
        host.room = 1_000
        assertEquals("room", send("Más.sfc").json().getString("error"))
        host.room = Long.MAX_VALUE
        // A zip with no game Juegos knows: not kept
        host.zipKnown = false
        assertEquals(415, send("Varios.zip").status)
        assertFalse(File(games, "Varios.zip").exists())
        // Cut short: nothing stays, not even its part
        val cut = server.answer(head("POST", "/api/game?name=Corto.sfc", *(PAGE + mapOf("cookie" to "vesper=$token",
            "content-length" to "500000")).toList().toTypedArray()), ByteArrayInputStream(rom))
        assertEquals(400, cut.status)
        assertEquals(setOf("Mi juego.sfc", "Mi juego (2).sfc", "Otro.sfc"), games.list()!!.toSet())
    }

    @Test
    fun theTvSaysWhetherItTakesAGameBeforeItIsSent() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        fun check(name: String, size: Long = 1_000, system: String? = null) = server.postJson("/api/game/check",
            JSONObject().put("name", name).put("size", size).apply { if (system != null) put("system", system) }, token).json()
        val ok = check("Mi juego.sfc")
        assertTrue(ok.getBoolean("ok"))
        assertFalse(ok.getBoolean("unpack"))
        // A disc that does not say its console: the consoles to choose from, in their order
        val ask = check("Disco.cue").getJSONArray("ask")
        assertEquals(CONSOLES, (0 until ask.length()).map { ask.getJSONObject(it).let { c -> c.getString("key") to c.getString("name") } })
        assertTrue(check("Disco.cue", system = "ps1").getBoolean("ok"))
        // An archive is opened on the TV
        assertTrue(check("Juego.7z", system = "ps1").getBoolean("unpack"))
        // A console that does not read it, a file Juegos does not know, a name that is none, nothing or too much
        assertEquals("system", check("Juego.sfc", system = "ps1").getString("error"))
        assertEquals("unknown", check("notas.txt").getString("error"))
        assertEquals("name", check("sin extensión").getString("error"))
        assertEquals("too long", check("Mi juego.sfc", size = 0).getString("error"))
        assertEquals("too long", check("Mi juego.sfc", size = PhoneServer.LONGEST_GAME + 1).getString("error"))
        // Room: an archive needs what it holds too
        host.room = 2_500
        assertTrue(check("Disco.cue", system = "ps1").getBoolean("ok"))
        assertEquals("room", check("Juego.7z", system = "ps1").getString("error"))
        host.access = false
        assertEquals("access", check("Mi juego.sfc").getString("error"))
        // Asking keeps nothing, and asks as every POST does
        assertTrue(host.came.isEmpty() && host.opened.isEmpty())
        val asked = JSONObject().put("name", "Mi juego.sfc").put("size", 1_000)
        assertEquals(401, server.postJson("/api/game/check", asked, null).status)
        assertEquals(403, server.postJson("/api/game/check", asked, token, headers = emptyMap()).status)
    }

    @Test
    fun aGameTurnedDownIsReadToItsEndSoThePhoneHearsWhy() {
        val host = Host(folder.newFolder())
        val server = server(host)
        val token = server.paired()
        // Read and let go before the answer: the phone's browser gets the answer, not a connection closed mid-send
        for ((name, why) in listOf("notas.txt" to "unknown", "disco.bin" to "ask", "sin extensión" to "name")) {
            val body = ByteArrayInputStream(ByteArray(300_000))
            val answer = server.answer(head("POST", "/api/game?name=${java.net.URLEncoder.encode(name, "UTF-8")}", *(PAGE + mapOf(
                "cookie" to "vesper=$token", "content-length" to "300000")).toList().toTypedArray()), body)
            assertEquals(why, answer.json().getString("error"))
            assertEquals(0, body.available())
        }
        // Longer than what is read to its end: the answer alone, nothing read
        val big = server.answer(head("POST", "/api/game?name=notas.txt", *(PAGE + mapOf("cookie" to "vesper=$token",
            "content-length" to (PhoneServer.DRAIN + 1).toString())).toList().toTypedArray()), Unreadable)
        assertEquals("unknown", big.json().getString("error"))
        assertTrue(host.came.isEmpty())
    }

    @Test
    fun aDiscGoesIntoItsConsolesFolderAndAnArchiveIsOpenedThere() {
        val games = folder.newFolder()
        val host = Host(games)
        val server = server(host)
        val token = server.paired()
        val bytes = ByteArray(300_000) { (it % 241).toByte() }
        val playStation = File(games, "PlayStation")
        assertEquals("Disco.cue", server.sendGame(token, "Disco.cue", bytes, "ps1").json().getString("name"))
        assertEquals("Disco (Track 1).bin", server.sendGame(token, "Disco (Track 1).bin", bytes, "ps1").json().getString("name"))
        assertTrue(File(playStation, "Disco (Track 1).bin").readBytes().contentEquals(bytes))
        // An archive: answered once whole (202, an id), opened from its part, which goes afterwards; asked about, the
        // TV names what it held
        val unpacking = server.sendGame(token, "Juego.7z", bytes, "ps1")
        assertEquals(202, unpacking.status)
        assertEquals("Un juego", server.opening(token, unpacking.json().getString("opening")).getString("name"))
        assertEquals(listOf(Triple("Juego.7z.part", 300_000L, "Juego.7z")), host.opened)
        // One that cannot be opened, or has no room for what it holds once open: the page's word, and nothing stays
        fun opened(name: String) = server.opening(token, server.sendGame(token, name, bytes, "ps1").json().getString("opening"))
        host.unpacked = GameCame.Refused("broken")
        assertEquals("broken", opened("Roto.7z").getString("error"))
        host.unpacked = GameCame.Refused("room")
        assertEquals("room", opened("Grande.7z").getString("error"))
        assertEquals(setOf("Disco.cue", "Disco (Track 1).bin"), playStation.list()!!.toSet())
        // Not without a console, nor with one that does not read it
        assertEquals("ask", server.sendGame(token, "Otro.7z", bytes).json().getString("error"))
        assertEquals("system", server.sendGame(token, "Otro.sfc", bytes, "ps1").json().getString("error"))
        assertEquals(listOf("Disco.cue", "Disco (Track 1).bin"), host.came)
    }

    @Test
    fun anArchiveIsOpenedAfterItsAnswerAndThePageAsksHowItGoes() {
        val host = Host(folder.newFolder())
        val later = mutableListOf<Runnable>()
        val server = server(host, unpacker = Executor { later += it })
        val token = server.paired()
        val id = server.sendGame(token, "Juego.7z", ByteArray(300_000), "ps1").json().getString("opening")
        // Answered before it is opened: still under way, its part still there
        assertTrue(server.opening(token, id).getBoolean("opening"))
        val part = File(File(host.games, "PlayStation"), "Juego.7z.part")
        assertTrue(part.exists() && host.opened.isEmpty())
        later.single().run()
        assertEquals("Un juego", server.opening(token, id).getString("name"))
        assertFalse(part.exists())
        // The host failing on its own while it opens one: broken, and still nothing stays
        host.unpackFails = true
        val second = server.sendGame(token, "Otro.7z", ByteArray(300_000), "ps1").json().getString("opening")
        later.last().run()
        assertEquals("broken", server.opening(token, second).getString("error"))
        assertFalse(File(File(host.games, "PlayStation"), "Otro.7z.part").exists())
        // An id the TV never gave, or one from before Vesper started again; and asked as every POST is
        assertEquals("gone", server.opening(token, "0123abcd").getString("error"))
        assertEquals(401, server.postJson("/api/game/opening", JSONObject().put("id", id), null).status)
        assertEquals(403, server.postJson("/api/game/opening", JSONObject().put("id", id), token, headers = emptyMap()).status)
    }

    @Test
    fun gamesNamesAreMadeSafe() {
        assertEquals("Juego.gba", PhoneServer.gameName("Juego.gba"))
        assertEquals("Juego.gba", PhoneServer.gameName("C:\\Descargas\\Juego.gba"))
        assertEquals("Juego.gba", PhoneServer.gameName("/sdcard/../Juego.gba"))
        assertEquals("Juegogba.nes", PhoneServer.gameName("Jue<go>gba.nes"))
        assertNull(PhoneServer.gameName(".oculto.gba"))
        assertNull(PhoneServer.gameName("sin extensión"))
        assertNull(PhoneServer.gameName("medio.sfc.part"))
        assertNull(PhoneServer.gameName(""))
        assertNull(PhoneServer.gameName(null))
        val long = PhoneServer.gameName("a".repeat(300) + ".sfc")!!
        assertEquals(PhoneServer.LONGEST_NAME, long.length)
        assertTrue(long.endsWith("a.sfc"))
    }

    @Test
    fun aFreeNameIsFoundBesideTheTakenOnes() {
        val games = folder.newFolder()
        File(games, "Juego.sfc").writeText("")
        File(games, "Juego (2).sfc").writeText("")
        assertEquals("Juego (3).sfc", PhoneServer.free(File(games, "Juego.sfc")).name)
        assertEquals("Nuevo.sfc", PhoneServer.free(File(games, "Nuevo.sfc")).name)
    }

    @Test
    fun theCookiesTokenHasItsShapeOrIsNone() {
        val token = "Ab-_".repeat(11)
        assertEquals(token, PhoneServer.cookie("otra=1; vesper=$token; mas=2"))
        assertNull(PhoneServer.cookie("vesper=corto"))
        assertNull(PhoneServer.cookie("vesper=" + "a\"b".repeat(15)))
        assertNull(PhoneServer.cookie(null))
    }

    @Test
    fun forgettingThePhonesClosesTheirCookies() {
        val tokens = Tokens()
        val server = server(tokens = tokens)
        val token = server.paired()
        assertEquals(200, server.get("/api/now", cookie = token).status)
        server.forget()
        assertEquals(0, server.state.paired)
        assertEquals(401, server.get("/api/now", cookie = token).status)
    }

    @Test
    fun theWordsGoToTheScriptAsDataThatCannotEndItsBlock() {
        val words = WORDS.copy(script = mapOf("asleep" to "</script><script>alert(1)</script>"))
        val page = PhonePages.app(words)
        assertFalse(page.contains("</script><script>alert"))
        assertTrue(page.contains("\\u003cscript>alert(1)"))
        val pair = PhonePages.pair(WORDS.copy(pairTitle = "<b>\"Vincula\"</b>"), "<i>nota</i>")
        assertTrue(pair.contains("&lt;b&gt;&quot;Vincula&quot;&lt;/b&gt;"))
        assertTrue(pair.contains("&lt;i&gt;nota&lt;/i&gt;"))
    }

    @Test
    fun aRealRoundTripOverTheLoopback() {
        val host = Host(folder.newFolder())
        val tokens = Tokens()
        val server = PhoneServer(host, tokens, SecureRandom()).also { opened += it }
        assertTrue(server.open(InetAddress.getByName("127.0.0.1") as Inet4Address, 8, listOf(0)))
        val name = server.address!!.removePrefix("http://")
        val port = name.substringAfter(':').toInt()
        val code = server.pair()
        val pairing = exchange(port, "GET /pair?code=$code HTTP/1.1\r\nHost: $name\r\n\r\n")
        assertTrue(pairing, pairing.startsWith("HTTP/1.1 303 "))
        assertTrue(pairing.contains("Content-Security-Policy: default-src 'none'; script-src 'self'"))
        assertTrue(pairing.contains("X-Frame-Options: DENY"))
        val token = Regex("Set-Cookie: vesper=([A-Za-z0-9_-]+);").find(pairing)!!.groupValues[1]
        val body = """{"key":"ok"}"""
        val pressed = exchange(port, "POST /api/key HTTP/1.1\r\nHost: $name\r\nCookie: vesper=$token\r\nX-Vesper: 1\r\n" +
            "Origin: http://$name\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body")
        assertTrue(pressed, pressed.startsWith("HTTP/1.1 200 ") && pressed.endsWith("""{"done":"done"}"""))
        // Every answer names the TV's build, which the page compares with its own (a page from before an update reloads)
        assertTrue(pressed, pressed.contains("\r\nX-Vesper-Build: build-7\r\n"))
        val page = exchange(port, "GET / HTTP/1.1\r\nHost: $name\r\nCookie: vesper=$token\r\n\r\n")
        assertTrue(page.contains(""""build":"build-7""""))
        assertEquals(listOf(PhoneKey.OK), host.keys)
        // Another name for the same address
        assertTrue(exchange(port, "GET / HTTP/1.1\r\nHost: localhost:$port\r\n\r\n").startsWith("HTTP/1.1 421 "))
    }

    private fun exchange(port: Int, request: String): String = Socket().use { socket ->
        socket.connect(InetSocketAddress("127.0.0.1", port), 2000)
        socket.soTimeout = 5000
        socket.getOutputStream().apply { write(request.toByteArray(Charsets.UTF_8)); flush() }
        socket.getInputStream().readBytes().toString(Charsets.UTF_8)
    }

    /** A body that must never be read. */
    private object Unreadable : InputStream() {
        override fun read(): Int = throw AssertionError("read")
    }

    private fun <K, V> mapOfNotNull(vararg pairs: Pair<K, V?>): Map<K, V> =
        pairs.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()

    companion object {
        const val NAME = "192.168.1.20:8093"
        val CONSOLES = listOf("ps1" to "PlayStation", "saturn" to "Saturn")
        val PAGE = mapOf("x-vesper" to "1", "origin" to "http://$NAME", "sec-fetch-site" to "same-origin")

        val WORDS = PhoneWords(lang = "es", title = "Vesper", pairTitle = "Vincula este móvil", pairText = "Escribe el código",
            code = "Código", pairButton = "Vincular", wrongCode = "Ese no es el código", closed = "Ese código ya no vale",
            remote = "Mando", write = "Escribir", now = "En la tele", send = "Enviar", back = "Atrás", home = "Inicio",
            playPause = "Reproducir o pausar", rewind = "10 s atrás", forward = "10 s adelante", up = "Arriba", down = "Abajo",
            left = "Izquierda", right = "Derecha", ok = "OK", writeHint = "Escribe", writeButton = "Enviar a la tele",
            nowNothing = "No suena nada", photos = "Fotos", photosNote = "No se guardan", game = "Un juego", gameNote = "Va a Juegos",
            script = mapOf("asleep" to "La tele está apagada"))
    }
}
