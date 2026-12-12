package com.vesper.tv.phone

import com.vesper.tv.Out
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A key of the phone's Mando. */
enum class PhoneKey(val wire: String) {
    UP("up"), DOWN("down"), LEFT("left"), RIGHT("right"), OK("ok"), BACK("back"), HOME("home"),
    PLAY_PAUSE("playpause"), REWIND("rewind"), FORWARD("forward");

    companion object {
        fun of(wire: String?): PhoneKey? = entries.firstOrNull { it.wire == wire }
    }
}

/** What the TV made of a request: done, its screen off (the TV asleep), a video on show it will not cover, or nothing to do it. */
enum class PhoneDone(val wire: String) { DONE("done"), ASLEEP("asleep"), BUSY("busy"), MISSING("missing") }

/**
 * What plays in Vesper, for the page's En la tele: its [kind] ("video", "music", "podcast" or "radio"), its name and its
 * line, where it is (no length: live, as the radio and a TV channel) and whether it plays.
 */
data class PhoneNow(val kind: String, val title: String, val line: String?, val positionMs: Long, val durationMs: Long,
                    val playing: Boolean)

/** What a shared text was read as: a YouTube video (its name, from YouTube), words to look for, or nothing to go on. */
sealed interface PhoneShared {
    data class Video(val id: String, val title: String?) : PhoneShared
    data class Words(val words: String) : PhoneShared
    data object Nothing : PhoneShared
}

/** Where a game sent from the phone goes in Juegos, or why it cannot. */
sealed interface GameTarget {
    /** Into [file] (a free name found beside it); [unpack]: an archive opened there (games/Unpack.kt), not kept. */
    data class To(val file: File, val unpack: Boolean = false) : GameTarget
    /** No All files access for Juegos. */
    data object NoAccess : GameTarget
    /** Not a file Juegos takes; with a console chosen, not one that console takes. */
    data object Unknown : GameTarget
    /**
     * Juegos needs its console: a file whose name does not say it (a .cue, a .chd, a .bin) or an archive. [systems]:
     * those that could take it (key, name), which the page offers.
     */
    data class Ask(val systems: List<Pair<String, String>>) : GameTarget
}

/** What became of a game that came whole. */
sealed interface GameCame {
    /** Juegos lists it as [name]: the file, or the folder an archive left. */
    data class Kept(val name: String) : GameCame
    /** Not kept, [error] the page's word: "unknown", "nothing" (an archive with no game of its console), or Unpack's. */
    data class Refused(val error: String) : GameCame
}

/** The TV's side of the phone's page (PhoneHostAndroid; the tests' own): each call on one of the server's threads. */
interface PhoneHost {
    val words: PhoneWords
    /**
     * This install of Vesper (when it was installed): every answer names it (X-Vesper-Build) and the page carries it, so
     * a page opened before an update loads itself again rather than speak the old page's ways to the new TV.
     */
    val build: String
    fun key(key: PhoneKey): PhoneDone
    fun search(words: String): PhoneDone
    fun read(shared: String): PhoneShared
    fun watch(videoId: String, title: String): PhoneDone
    fun now(): PhoneNow?
    fun control(action: String): PhoneDone
    fun photo(bytes: ByteArray): PhoneDone
    /** Where [name] goes: by its name alone, or into the folder of [system] (games/Systems.kt's key), the household's choice. */
    fun gameTarget(name: String, system: String?): GameTarget
    /** The bytes the folder of [file] may still take, keeping the device's own room. */
    fun room(file: File): Long
    /**
     * A game came whole into [file], sent as [name]: kept (Juegos reading its folder again) or not. [unpack]: an archive
     * the host opens beside it, the server letting the archive go after.
     */
    fun gameCame(file: File, name: String, unpack: Boolean): GameCame
    /** One of the page's own files (assets/phone/): its bytes, or null. */
    fun asset(name: String): ByteArray?
}

/** The phones paired, each by its token's SHA-256 alone. */
interface PhoneTokens {
    fun has(hash: String): Boolean
    fun add(hash: String)
    fun count(): Int
    fun forget()
}

/** What Ajustes shows of the server: where the page is, the code that pairs a phone now, the phones paired, a code worn out. */
data class PhoneState(val address: String? = null, val code: String? = null, val paired: Int = 0, val locked: Boolean = false)

/**
 * Vesper en el móvil: a small web server on the home network for the household's phones (Kodyfin's companion page, its
 * Mando, Compartir and Enviar juegos): the phone's browser opens it from the QR code Ajustes › Vesper en el móvil shows,
 * with nothing to install. Built as the wizard's page (setup/PhonePage.kt) is:
 * - bound to the TV's own address at home, answering only a peer on that network and only requests made to that
 *   address (the Host header: a page elsewhere cannot reach it through a name of its own);
 * - a phone pairs once with the six-digit code Ajustes shows while its section is open ([pair], [PAIRING_MS] at most,
 *   one phone a code, [TRIES] wrong ones end it until the section opens again); it then holds a token of 32 random bytes in an
 *   HttpOnly cookie, which the TV keeps as its hash alone ([PhoneTokens], [MOST_PHONES]); Olvidar forgets them all. The
 *   cookie is SameSite=Lax, not Strict: the page opens from the camera's QR code, another app, and a browser sends no
 *   Strict cookie along a navigation that came from outside it, the pairing's redirect included;
 * - everything but the page's own files and the pairing asks for that cookie, and what acts (POST) for the page's own
 *   header too, from the page's own origin: another site's form or script cannot send one ([acts]);
 * - [THREADS] requests at a time, [READ_MS] to send a request's head, [LONGEST_HEAD] bytes of it, [LONGEST_JSON] of a
 *   request's words, [LONGEST_PHOTO] of a photo, [LONGEST_GAME] of a game (and what the folder has room for);
 * - an archive sent is answered as soon as it came whole and opened after, one at a time ([unpacker]), the page asking
 *   how it goes (/api/game/opening): a PS1 game's 7z takes the TV minutes, and on 12 December 2026 the phone's browser
 *   dropped a connection held open that long, saying «no se encuentra la tele» while the game came;
 * - its pages load nothing from elsewhere and run only the page's own script (the Content-Security-Policy).
 * Plain HTTP on the home network, as Kodi's own web server and Kodyfin's page. Nothing sent is logged: the log says
 * routes, kinds and sizes.
 */
class PhoneServer(
    private val host: PhoneHost,
    private val tokens: PhoneTokens,
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = System::currentTimeMillis,
    /** The state changed (a code used or worn out, a phone paired): Ajustes reads [state] again. */
    private val onChange: () -> Unit = {},
    /** Where archives sent are opened: one at a time, on a thread of their own (the tests' own: at once). */
    private val unpacker: Executor = UNPACKER,
) : Closeable {
    /** An archive being opened, or opened: what became of it once it is done. */
    private class Opening(val since: Long) {
        @Volatile
        var came: GameCame? = null
    }

    private class Pairing(val code: String, val until: Long) {
        var tries = 0
    }

    private val lock = Any()
    private val build by lazy { host.build.filter { it.isLetterOrDigit() || it in "._-" }.take(40) }
    private var pairing: Pairing? = null
    private var locked = false
    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var closed = false
    private var hostName = ""
    private var network: ByteArray? = null
    private var prefix = 32
    private var pool: ThreadPoolExecutor? = null

    /** The page's address ("http://192.168.1.20:8093") once open. */
    @Volatile
    var address: String? = null
        private set

    val state: PhoneState
        get() = synchronized(lock) {
            PhoneState(address, pairing?.takeIf { clock() < it.until }?.code, tokens.count(), locked)
        }

    /** The address with the code that pairs, for the QR code; null when no code is open. */
    val pairingUrl: String?
        get() = state.let { now -> now.code?.let { code -> now.address?.let { "$it/pair?code=$code" } } }

    /** A new code for a phone to pair with, open [PAIRING_MS] at most: Ajustes' section asks one as it shows. */
    fun pair(): String = synchronized(lock) {
        locked = false
        Pairing((0 until 6).map { random.nextInt(10) }.joinToString(""), clock() + PAIRING_MS).also { pairing = it }.code
    }

    /** No phone pairs any more: Ajustes' section closed. */
    fun stopPairing() {
        synchronized(lock) {
            pairing = null
            locked = false
        }
    }

    /** Every phone forgotten: their cookies open nothing any more. */
    fun forget() {
        tokens.forget()
        Out.i("phone: the phones forgotten")
        onChange()
    }

    /** Opens the page at [address] on the home network ([prefix]: its network's length); false when no port would do. */
    fun open(address: Inet4Address, prefix: Int, ports: List<Int> = PORTS): Boolean {
        for (port in ports) {
            val socket = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(address, port), BACKLOG)
                }
            } catch (busy: IOException) {
                continue
            }
            server = socket
            this.prefix = prefix.coerceIn(0, 32)
            network = address.address
            hostName = "${address.hostAddress}:${socket.localPort}"
            this.address = "http://$hostName"
            pool = ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(QUEUE)).apply {
                allowCoreThreadTimeOut(true)
            }
            Thread({ serve(socket) }, "vesper-phone").apply { isDaemon = true }.start()
            return true
        }
        return false
    }

    override fun close() {
        closed = true
        runCatching { server?.close() }
        pool?.shutdownNow()
    }

    private fun serve(socket: ServerSocket) {
        while (!closed) {
            val client = try {
                socket.accept()
            } catch (gone: IOException) {
                break
            }
            try {
                pool?.execute { client.use { runCatching { handle(it) } } } ?: client.close()
            } catch (full: RejectedExecutionException) {
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        if (!onNetwork(client.inetAddress)) return
        client.soTimeout = READ_MS
        val head = readHead(client.getInputStream()) ?: return
        val answer = answer(head, client.getInputStream())
        write(client.getOutputStream(), answer)
    }

    /** Whether [peer] is on the page's own network: a phone in the house. */
    internal fun onNetwork(peer: InetAddress?): Boolean {
        val mine = network ?: return false
        val theirs = (peer as? Inet4Address)?.address ?: return false
        var bits = prefix
        for (i in 0 until 4) {
            val mask = when {
                bits >= 8 -> 0xFF
                bits <= 0 -> 0
                else -> (0xFF shl (8 - bits)) and 0xFF
            }
            if ((mine[i].toInt() and mask) != (theirs[i].toInt() and mask)) return false
            bits -= 8
        }
        return true
    }

    /** For the tests: the page as if open at [name] ("192.168.1.20:8093"). */
    internal fun standIn(name: String) {
        hostName = name
        address = "http://$name"
    }

    /** A request's head: its method, its target and its headers (names in lower case). */
    internal class Head(val method: String, val target: String, val headers: Map<String, String>) {
        val path: String get() = target.substringBefore('?')
        val query: Map<String, String> get() = form(target.substringAfter('?', ""))
        val length: Long? get() = headers["content-length"]?.trim()?.toLongOrNull()
    }

    /** An answer: its status, its kind, its body and the headers it adds. */
    internal class Answer(val status: Int, val type: String?, val body: ByteArray, val headers: List<Pair<String, String>> = emptyList()) {
        val text: String get() = String(body, Charsets.UTF_8)
    }

    /** What a request gets ([body]: the rest of the connection, its Content-Length long). Pure but for the host's actions. */
    internal fun answer(head: Head, body: InputStream): Answer {
        // Only requests made to the TV's own address: another name pointed at it (a page's DNS trick) gets nothing
        if (head.headers["host"] != hostName) return Answer(421, null, ByteArray(0))
        if (head.headers.containsKey("transfer-encoding")) return Answer(411, null, ByteArray(0))
        val path = head.path
        if (head.method == "GET" && path in ASSETS) {
            val bytes = host.asset(path.removePrefix("/")) ?: return Answer(404, null, ByteArray(0))
            return Answer(200, ASSETS.getValue(path), bytes)
        }
        val paired = paired(head)
        return when {
            path == "/" && head.method == "GET" ->
                if (paired) html(PhonePages.app(host.words, build)) else html(PhonePages.pair(host.words, null))
            path == "/pair" && (head.method == "GET" || head.method == "POST") -> {
                val typed = if (head.method == "GET") head.query["code"] else form(readText(head, body) ?: "")["code"]
                pairWith(typed.orEmpty().filter(Char::isDigit))
            }
            path.startsWith("/api/") -> when {
                !paired -> json(401, JSONObject().put("error", "unpaired"))
                head.method == "POST" && !acts(head) -> json(403, JSONObject().put("error", "refused"))
                else -> api(head, body)
            }
            else -> Answer(404, null, ByteArray(0))
        }
    }

    /** Whether the request carries a paired phone's cookie. */
    private fun paired(head: Head): Boolean {
        val token = cookie(head.headers["cookie"]) ?: return false
        return tokens.has(hash(token))
    }

    /**
     * Whether a POST may act: the page's own header (a form of another site cannot send one, and a script of another
     * site asks first, which this server never grants) and, where the browser names them, the page's own origin.
     */
    private fun acts(head: Head): Boolean {
        if (head.headers["x-vesper"] != "1") return false
        head.headers["origin"]?.let { if (it != "http://$hostName") return false }
        head.headers["sec-fetch-site"]?.let { if (it != "same-origin") return false }
        return true
    }

    private fun pairWith(typed: String): Answer {
        val outcome = synchronized(lock) {
            val open = pairing?.takeIf { clock() < it.until }
            when {
                open == null -> PairOutcome.CLOSED
                MessageDigest.isEqual(typed.toByteArray(), open.code.toByteArray()) -> {
                    // One phone a code: the next one pairs with the next code, which Ajustes shows at once
                    pairing = Pairing((0 until 6).map { random.nextInt(10) }.joinToString(""), clock() + PAIRING_MS)
                    PairOutcome.PAIRED
                }
                else -> {
                    open.tries++
                    if (open.tries >= TRIES) {
                        pairing = null
                        locked = true
                        PairOutcome.LOCKED
                    } else PairOutcome.WRONG
                }
            }
        }
        return when (outcome) {
            PairOutcome.PAIRED -> {
                val token = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
                tokens.add(hash(token))
                Out.i("phone: a phone paired (${tokens.count()} in all)")
                onChange()
                Answer(303, null, ByteArray(0), listOf("Location" to "/",
                    "Set-Cookie" to "$COOKIE=$token; Max-Age=$COOKIE_AGE; Path=/; HttpOnly; SameSite=Lax"))
            }
            PairOutcome.WRONG -> html(PhonePages.pair(host.words, host.words.wrongCode), 403)
            PairOutcome.LOCKED -> {
                Out.i("phone: too many wrong codes, pairing closed")
                onChange()
                html(PhonePages.pair(host.words, host.words.closed), 403)
            }
            PairOutcome.CLOSED -> html(PhonePages.pair(host.words, host.words.closed), 403)
        }
    }

    private enum class PairOutcome { PAIRED, WRONG, LOCKED, CLOSED }

    private fun api(head: Head, body: InputStream): Answer {
        if (head.method == "GET") {
            return if (head.path == "/api/now") json(200, nowJson(host.now())) else Answer(404, null, ByteArray(0))
        }
        if (head.method != "POST") return Answer(405, null, ByteArray(0))
        return when (head.path) {
            "/api/photo" -> photo(head, body)
            "/api/game" -> game(head, body)
            else -> {
                val text = readText(head, body) ?: return json(413, JSONObject().put("error", "too long"))
                val asked = try {
                    JSONObject(text.ifEmpty { "{}" })
                } catch (broken: JSONException) {
                    return json(400, JSONObject().put("error", "broken"))
                }
                acted(head.path, asked) ?: Answer(404, null, ByteArray(0))
            }
        }
    }

    private fun acted(path: String, asked: JSONObject): Answer? = when (path) {
        "/api/key" -> {
            val key = PhoneKey.of(asked.optString("key")) ?: return json(400, JSONObject().put("error", "key"))
            done(host.key(key))
        }
        "/api/search" -> {
            val words = clean(asked.optString("text")).take(LONGEST_WORDS)
            if (words.isEmpty()) json(400, JSONObject().put("error", "empty")) else done(host.search(words))
        }
        "/api/share" -> json(200, when (val shared = host.read(asked.optString("text").take(LONGEST_SHARED))) {
            is PhoneShared.Video -> JSONObject().put("kind", "video").put("id", shared.id).put("title", shared.title ?: "")
            is PhoneShared.Words -> JSONObject().put("kind", "words").put("words", shared.words)
            PhoneShared.Nothing -> JSONObject().put("kind", "none")
        })
        "/api/watch" -> {
            val id = asked.optString("id").takeIf { PhoneLinks.isVideoId(it) } ?: return json(400, JSONObject().put("error", "id"))
            done(host.watch(id, clean(asked.optString("title")).take(LONGEST_WORDS)))
        }
        "/api/now" -> {
            val action = asked.optString("do").takeIf { it in CONTROLS } ?: return json(400, JSONObject().put("error", "do"))
            done(host.control(action))
        }
        "/api/game/check" -> json(200, gameCheck(asked))
        "/api/game/opening" -> json(200, opening(asked.optString("id")))
        else -> null
    }

    /**
     * Whether the TV takes a game, before it is sent (the page asks first: a file is never sent only to be turned
     * down): ok (and whether it will be opened), the consoles to choose from, or the word that says why not.
     */
    private fun gameCheck(asked: JSONObject): JSONObject {
        val name = gameName(asked.optString("name")) ?: return refusal("name")
        val size = asked.optLong("size", -1L)
        if (size <= 0 || size > LONGEST_GAME) return refusal("too long")
        val system = asked.optString("system").takeIf { it.isNotEmpty() }
        return when (val where = host.gameTarget(name, system)) {
            GameTarget.NoAccess -> refusal("access")
            GameTarget.Unknown -> refusal(if (system == null) "unknown" else "system")
            is GameTarget.Ask -> JSONObject().put("ask", JSONArray().apply {
                where.systems.forEach { (key, label) -> put(JSONObject().put("key", key).put("name", label)) }
            })
            is GameTarget.To -> if (needs(size, where.unpack) > host.room(where.file)) refusal("room") else
                JSONObject().put("ok", true).put("unpack", where.unpack)
        }
    }

    private fun refusal(why: String): JSONObject {
        Out.i("phone: a game not taken ($why)")
        return JSONObject().put("error", why)
    }

    private fun photo(head: Head, body: InputStream): Answer {
        val type = head.headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()
        if (!type.startsWith("image/")) return json(415, JSONObject().put("error", "type"))
        val length = head.length ?: return json(411, JSONObject().put("error", "length"))
        if (length <= 0 || length > LONGEST_PHOTO) return json(413, JSONObject().put("error", "too long"))
        val bytes = readExactly(body, length.toInt()) ?: return json(400, JSONObject().put("error", "cut"))
        Out.i("phone: a photo came (${length / 1024} KB)")
        return done(host.photo(bytes))
    }

    private fun game(head: Head, body: InputStream): Answer {
        val length = head.length ?: return json(411, JSONObject().put("error", "length"))
        fun refuse(status: Int, why: String) = refused(body, length, status, why)
        val name = gameName(head.query["name"]) ?: return refuse(400, "name")
        if (length <= 0 || length > LONGEST_GAME) return refuse(413, "too long")
        val system = head.query["system"]?.takeIf { it.isNotEmpty() }
        val where = when (val target = host.gameTarget(name, system)) {
            is GameTarget.To -> target
            GameTarget.NoAccess -> return refuse(409, "access")
            GameTarget.Unknown -> return refuse(415, if (system == null) "unknown" else "system")
            is GameTarget.Ask -> return refuse(409, "ask")
        }
        if (needs(length, where.unpack) > host.room(where.file)) return refuse(507, "room")
        val folder = where.file.parentFile ?: return refuse(500, "folder")
        if (!folder.isDirectory && !folder.mkdirs()) return refuse(500, "folder")
        val part = File(folder, where.file.name + ".part")
        val started = clock()
        val whole = try {
            part.outputStream().use { out -> copy(body, out, length) }
        } catch (failed: IOException) {
            false
        }
        if (!whole) {
            part.delete()
            Out.i("phone: a game cut short")
            return json(400, JSONObject().put("error", "cut"))
        }
        val sent = (clock() - started) / 1000
        if (where.unpack) return unpack(part, name, length, sent)
        val final = free(where.file)
        if (!part.renameTo(final)) {
            part.delete()
            return json(500, JSONObject().put("error", "rename"))
        }
        val came = host.gameCame(final, name, unpack = false).also { if (it is GameCame.Refused) final.delete() }
        told(came, length, sent, null)
        return when (came) {
            is GameCame.Kept -> json(200, JSONObject().put("done", "done").put("name", came.name))
            is GameCame.Refused -> json(if (came.error == "room") 507 else 415, JSONObject().put("error", came.error))
        }
    }

    /**
     * An archive come whole into [part]: answered at once with the id the page asks about (202), and opened after on
     * the [unpacker]; the part goes either way, what it held staying or nothing.
     */
    private fun unpack(part: File, name: String, length: Long, sent: Long): Answer {
        val id = ByteArray(12).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val opening = Opening(clock())
        OPENINGS.entries.removeIf { it.value.came != null && opening.since - it.value.since > OPENING_KEPT_MS }
        OPENINGS[id] = opening
        unpacker.execute {
            val started = clock()
            val came = try {
                host.gameCame(part, name, unpack = true)
            } catch (full: OutOfMemoryError) {
                GameCame.Refused("memory")
            } catch (failed: Throwable) {
                // Whatever went wrong, the page hears an end
                GameCame.Refused("broken")
            } finally {
                part.delete()
            }
            told(came, length, sent, (clock() - started) / 1000)
            opening.came = came
        }
        return json(202, JSONObject().put("opening", id))
    }

    /** How an archive sent goes: still opening, done (Juegos' name for what it held), or the word that says why not. */
    private fun opening(id: String): JSONObject {
        val opening = OPENINGS[id] ?: return JSONObject().put("error", "gone")
        return when (val came = opening.came) {
            null -> JSONObject().put("opening", true)
            is GameCame.Kept -> JSONObject().put("done", "done").put("name", came.name)
            is GameCame.Refused -> JSONObject().put("error", came.error)
        }
    }

    private fun told(came: GameCame, length: Long, sent: Long, openedIn: Long?) = when (came) {
        is GameCame.Kept -> Out.i("phone: a game came (${length / 1_048_576} MB in $sent s${openedIn?.let { ", opened in $it s" } ?: ""})")
        is GameCame.Refused -> Out.i("phone: a game came and was not kept (${came.error})")
    }

    /**
     * An upload turned down before its body was read: what it sends is read and dropped first, up to [DRAIN] bytes, so the
     * phone's browser gets the answer, not a connection closed mid-send (which it calls lost: "no se encuentra la tele").
     * Larger, the connection closes: the page asks first (/api/game/check) and sends nothing the TV turns down.
     */
    private fun refused(body: InputStream, length: Long, status: Int, why: String): Answer {
        Out.i("phone: a game turned down as it came ($why${if (length > DRAIN) ", the connection closed" else ""})")
        if (length in 1..DRAIN) runCatching { drop(body, length) }
        return json(status, JSONObject().put("error", why))
    }

    /** The room a game needs: its size, or for an archive opened here its size and what it holds (thrice its size). */
    private fun needs(size: Long, unpack: Boolean) = if (unpack) size * 3 else size

    private fun done(done: PhoneDone) = json(200, JSONObject().put("done", done.wire))

    private fun html(page: String, status: Int = 200) = Answer(status, "text/html; charset=utf-8", page.toByteArray(Charsets.UTF_8))

    private fun json(status: Int, value: JSONObject) =
        Answer(status, "application/json; charset=utf-8", value.toString().toByteArray(Charsets.UTF_8))

    private fun nowJson(now: PhoneNow?): JSONObject = if (now == null) JSONObject().put("kind", "none") else JSONObject()
        .put("kind", now.kind)
        .put("title", now.title)
        .put("line", now.line ?: "")
        .put("position", now.positionMs)
        .put("duration", now.durationMs)
        .put("playing", now.playing)

    /** A request's body as text, [LONGEST_JSON] bytes at most; null when it is longer or cut. */
    private fun readText(head: Head, body: InputStream): String? {
        val length = head.length ?: 0L
        if (length > LONGEST_JSON) return null
        return readExactly(body, length.toInt())?.toString(Charsets.UTF_8)
    }

    private fun write(output: OutputStream, answer: Answer) {
        val head = buildString {
            append("HTTP/1.1 ").append(answer.status).append(' ').append(REASONS[answer.status] ?: "Error").append("\r\n")
            answer.type?.let { append("Content-Type: ").append(it).append("\r\n") }
            append("Content-Length: ").append(answer.body.size).append("\r\n")
            answer.headers.forEach { (name, value) -> append(name).append(": ").append(value).append("\r\n") }
            append("Cache-Control: no-store\r\n")
            if (build.isNotEmpty()) append("X-Vesper-Build: ").append(build).append("\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Content-Security-Policy: ").append(POLICY).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.US_ASCII))
        output.write(answer.body)
        output.flush()
    }

    companion object {
        /** 8095, 8097 and 8099 are the wizard's page's, 8096 Jellyfin's: left alone. 0, any free one, as the last. */
        val PORTS = listOf(8093, 8091, 8089, 0)
        const val PAIRING_MS = 10 * 60_000L
        const val TRIES = 5
        const val MOST_PHONES = 8
        const val READ_MS = 30_000
        const val THREADS = 4
        private const val QUEUE = 12
        private const val BACKLOG = 16
        const val LONGEST_HEAD = 8_192
        const val LONGEST_JSON = 16_384
        const val LONGEST_WORDS = 120
        const val LONGEST_NAME = 120
        private const val LONGEST_SHARED = 4_000
        const val LONGEST_PHOTO = 40L * 1_048_576
        const val LONGEST_GAME = 4L * 1_073_741_824
        /** Archives sent, opened one at a time on a thread of their own, below the screen's work (a game may be playing). */
        private val UNPACKER: Executor by lazy {
            Executors.newSingleThreadExecutor { work ->
                Thread(work, "vesper-unpack").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
            }
        }
        /** The archives being opened, and those opened in the last [OPENING_KEPT_MS], by the id the page asks with. */
        private val OPENINGS = ConcurrentHashMap<String, Opening>()
        const val OPENING_KEPT_MS = 60 * 60_000L
        /** What a refused upload may send that is read and dropped before the answer ([refused]). */
        const val DRAIN = 16L * 1_048_576
        const val COOKIE = "vesper"
        private const val COOKIE_AGE = 400 * 86_400
        val CONTROLS = setOf("toggle", "back", "ahead", "previous", "next")
        /** The page's own files: its style and its script. */
        private val ASSETS = mapOf("/app.css" to "text/css; charset=utf-8", "/app.js" to "text/javascript; charset=utf-8",
            "/icon.png" to "image/png")
        private const val POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
            "connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"
        private val REASONS = mapOf(200 to "OK", 202 to "Accepted", 303 to "See Other", 400 to "Bad Request", 401 to "Unauthorized",
            403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 409 to "Conflict", 411 to "Length Required",
            413 to "Content Too Large", 415 to "Unsupported Media Type", 421 to "Misdirected Request", 500 to "Internal Server Error",
            507 to "Insufficient Storage")

        /** The head of a request off the wire: null when it is none (too long, no request line). */
        internal fun readHead(input: InputStream): Head? {
            val head = ByteArrayOutputStream()
            var matched = 0
            val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
            while (matched < 4) {
                val byte = input.read()
                if (byte < 0 || head.size() >= LONGEST_HEAD) return null
                head.write(byte)
                matched = if (byte.toByte() == end[matched]) matched + 1 else if (byte.toByte() == end[0]) 1 else 0
            }
            val lines = head.toString(Charsets.ISO_8859_1.name()).split("\r\n")
            val first = lines.first().split(' ')
            if (first.size != 3 || !first[2].startsWith("HTTP/1.")) return null
            val headers = lines.drop(1).filter { it.contains(':') }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            return Head(first[0], first[1], headers)
        }

        /** Exactly [length] bytes of [input], or null when it ends first. */
        internal fun readExactly(input: InputStream, length: Int): ByteArray? {
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val got = input.read(bytes, read, length - read)
                if (got < 0) return null
                read += got
            }
            return bytes
        }

        /** [length] bytes of [input] read and let go (fewer when it ends first). */
        private fun drop(input: InputStream, length: Long) {
            val buffer = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                val got = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (got < 0) return
                left -= got
            }
        }

        /** [length] bytes of [input] into [out]: false when the phone stopped first. */
        private fun copy(input: InputStream, out: OutputStream, length: Long): Boolean {
            val buffer = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                val got = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (got < 0) return false
                out.write(buffer, 0, got)
                left -= got
            }
            return true
        }

        /** A name not taken in its folder: "Juego.sfc", else "Juego (2).sfc", "Juego (3).sfc"... */
        internal fun free(target: File): File {
            if (!target.exists()) return target
            val dot = target.name.lastIndexOf('.').takeIf { it > 0 } ?: target.name.length
            val stem = target.name.substring(0, dot)
            val ext = target.name.substring(dot)
            return (2..999).asSequence().map { File(target.parentFile, "$stem ($it)$ext") }.firstOrNull { !it.exists() }
                ?: File(target.parentFile, "$stem (${System.nanoTime()})$ext")
        }

        /**
         * A game's file name as the phone sent it, made safe: its last part, no path, no hidden file, [LONGEST_NAME] characters
         * at most with its extension kept (Juegos knows a game by it); null for none.
         */
        internal fun gameName(sent: String?): String? {
            val last = sent.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            val name = last.filter { !it.isISOControl() && it !in "<>:\"|?*" }.trim().trimEnd('.')
            if (name.isEmpty() || name.startsWith(".") || !name.contains('.') || name.lowercase().endsWith(".part")) return null
            if (name.length <= LONGEST_NAME) return name
            val ext = name.substring(name.lastIndexOf('.'))
            if (ext.length > 12) return null
            return name.substring(0, LONGEST_NAME - ext.length).trimEnd() + ext
        }

        /** The cookie's token, if the request has one of the right shape. */
        internal fun cookie(header: String?): String? = header.orEmpty().split(';').map { it.trim() }
            .firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=')?.takeIf { it.length in 40..64 && it.all(::tokenChar) }

        private fun tokenChar(c: Char) = c.isLetterOrDigit() || c == '-' || c == '_'

        internal fun hash(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Text as one line: no control characters, spaces folded. */
        internal fun clean(text: String): String = text.filter { !it.isISOControl() || it == '\n' || it == '\t' }
            .replace(Regex("\\s+"), " ").trim()

        /** A form's or a query's fields: each name's first value, decoded as UTF-8. */
        internal fun form(text: String): Map<String, String> {
            val fields = LinkedHashMap<String, String>()
            for (pair in text.split('&')) {
                if (pair.isEmpty()) continue
                val name = decode(pair.substringBefore('=')) ?: continue
                val value = decode(pair.substringAfter('=', "")) ?: continue
                fields.putIfAbsent(name, value)
            }
            return fields
        }

        private fun decode(text: String): String? = try {
            URLDecoder.decode(text, Charsets.UTF_8.name())
        } catch (broken: IllegalArgumentException) {
            null
        }
    }
}
