package com.vesper.tv.setup

import java.io.ByteArrayOutputStream
import java.io.Closeable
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

/** What the phone's page asks for: Jellyfin's address, the account's name and password, or the keys (and OpenSubtitles' account). */
enum class PhoneAsk(val fields: List<PhoneField>) {
    ADDRESS(listOf(PhoneField("address", secret = false, url = true))),
    ACCOUNT(listOf(PhoneField("user", secret = false), PhoneField("password", secret = true))),
    KEYS(listOf(PhoneField("tmdb", secret = true), PhoneField("gemini", secret = true), PhoneField("trakt", secret = true),
        PhoneField("opensubtitles", secret = true), PhoneField(SubsAccount.USER, secret = false),
        PhoneField(SubsAccount.PASSWORD, secret = true))),
}

/** A field of the page: its name in the form; [secret] ones never come back to the phone. */
data class PhoneField(val name: String, val secret: Boolean, val url: Boolean = false)

/** What the wizard says to what the phone sent: [Taken] ends the page, [Refused] shows the form again with its words. */
sealed interface PhoneReply {
    data class Taken(val note: String) : PhoneReply
    data class Refused(val note: String) : PhoneReply
}

/** Why the page closed. */
enum class PhoneEnd {
    /** The values were taken. */
    DONE,
    /** [PhonePage.TRIES] wrong codes: someone guessing. The TV offers another page with another code. */
    LOCKED,
    /** [PhonePage.MOST_REQUESTS] requests, or [PhonePage.MOST_SENT] sendings with the right code: enough for one page. */
    SPENT,
    /** The wizard left the step (or the page could not go on). */
    CLOSED,
}

/**
 * The page on the phone (docs/redesign Asistente's "Cuentas opcionales", Kodyfin's phone form): what is long to type
 * with a remote, Jellyfin's address, the account's password where Quick Connect is off, the household's keys, typed or
 * pasted on the phone. The TV shows a QR code of its address with the one-time [code] in it, and the code itself for a
 * phone that types the address.
 *
 * A small web server on the home network only, open only while its step waits ([open], [close]):
 * - bound to the TV's own address on the home network, answering only a phone on that network, and only to requests
 *   made to that address (the Host header: a page elsewhere cannot reach it through a name of its own);
 * - one page at "/" and its one form: anything else is not found, and a sending carries the fields of [ask] alone;
 * - a sending needs the six-digit [code] the TV shows (SecureRandom); [TRIES] wrong ones close the page for good;
 * - one connection at a time, [READ_MS] to send a request, [LONGEST_HEAD] and [LONGEST_BODY] bytes at most;
 * - closed once the values were taken ([PhoneEnd.DONE]), [MOST_REQUESTS] requests at most in all.
 * Plain HTTP, as Kodyfin's page and Kodi's own web server: the values cross the home network only. Nothing it receives
 * is kept or logged here: [receive] hands each value where it belongs, and the secret fields never come back to the
 * phone. The page holds no script and loads nothing else.
 */
class PhonePage(
    val ask: PhoneAsk,
    private val words: PhoneWords,
    /** The values sent with the right code, the fields of [ask] alone, trimmed; run on the page's thread. */
    private val receive: (Map<String, String>) -> PhoneReply,
    /** The page closed by itself, and why (on the page's thread). */
    private val onEnd: (PhoneEnd) -> Unit = {},
    random: SecureRandom = SecureRandom(),
) : Closeable {
    /** The one-time code the TV shows: six digits. */
    val code: String = (0 until 6).map { random.nextInt(10) }.joinToString("")

    /** Where the phone finds the page, the code in it ("http://192.168.1.20:8095/?code=482915"), once open. */
    var url: String? = null
        private set

    /** The page's address without the code, for a phone that types it. */
    var address: String? = null
        private set

    @Volatile
    private var server: ServerSocket? = null
    private var host: String = ""
    private var network: ByteArray? = null
    private var prefix = 32
    @Volatile
    private var ended: PhoneEnd? = null
    private var tries = 0
    private var requests = 0
    private var sent = 0

    /** Opens the page at [address] on the home network ([prefix]: its network's length); false when no port would do. */
    fun open(address: Inet4Address, prefix: Int, ports: List<Int> = PORTS): Boolean {
        for (port in ports) {
            val socket = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(address, port), 4)
                }
            } catch (busy: IOException) {
                continue
            }
            server = socket
            this.prefix = prefix.coerceIn(0, 32)
            network = address.address
            host = "${address.hostAddress}:${socket.localPort}"
            this.address = "http://$host"
            url = "http://$host/?code=$code"
            Thread({ serve(socket) }, "vesper-phone-page").apply { isDaemon = true }.start()
            return true
        }
        return false
    }

    /** Closes the page: the phone's next request finds nothing. */
    override fun close() {
        end(PhoneEnd.CLOSED, tell = false)
    }

    val isOpen: Boolean get() = server != null && ended == null

    private fun end(why: PhoneEnd, tell: Boolean = true) {
        synchronized(this) {
            if (ended != null) return
            ended = why
        }
        runCatching { server?.close() }
        if (tell) onEnd(why)
    }

    private fun serve(socket: ServerSocket) {
        while (ended == null) {
            val client = try {
                socket.accept()
            } catch (closed: IOException) {
                break
            }
            try {
                client.use { handle(it) }
            } catch (failed: Exception) {
                // A phone gone mid-request, a broken request: the next one is served
            }
            if (requests >= MOST_REQUESTS) end(PhoneEnd.SPENT)
        }
    }

    private fun handle(client: Socket) {
        if (!onNetwork(client.inetAddress)) return
        client.soTimeout = READ_MS
        val request = read(client.getInputStream()) ?: return
        requests++
        val answer = answer(request)
        write(client.getOutputStream(), answer)
        answer.then?.let { end(it) }
    }

    /** Whether [peer] is on the page's own network: the phone in the house. */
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

    /** A request as it came: its method, its target, its headers (names in lower case) and its body. */
    internal class Request(val method: String, val target: String, val headers: Map<String, String>, val body: ByteArray,
                           val tooLong: Boolean = false)

    /** An answer: its status, its page, and how the page ends after it is sent, if it does. */
    internal class Answer(val status: Int, val page: String, val then: PhoneEnd? = null)

    /** What a request gets: the form, the done page, or nothing at all. Pure but for the page's counts. */
    internal fun answer(request: Request): Answer {
        if (ended != null) return Answer(410, words.closedPage())
        // Only requests made to the TV's own address: another name pointed at it (a page's DNS trick) gets nothing
        if (request.headers["host"] != host) return Answer(421, "")
        val path = request.target.substringBefore('?')
        if (path != "/") return Answer(404, "")
        return when (request.method) {
            "GET" -> Answer(200, words.formPage(ask, prefilled = codeIn(request.target)))
            "POST" -> posted(request)
            else -> Answer(405, "")
        }
    }

    private fun posted(request: Request): Answer {
        if (request.tooLong) return Answer(413, words.formPage(ask, note = words.tooLong))
        val type = request.headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()
        if (type != "application/x-www-form-urlencoded") return Answer(415, words.formPage(ask, note = words.failed))
        val form = parseForm(String(request.body, Charsets.UTF_8))
        val typed = form["code"].orEmpty().filter { it.isDigit() }
        val values = ask.fields.associate { it.name to form[it.name].orEmpty().trim().take(LONGEST_VALUE) }
        // Only what is not secret comes back in the form
        val kept = values.filterKeys { name -> ask.fields.any { it.name == name && !it.secret } }
        if (!MessageDigest.isEqual(typed.toByteArray(), code.toByteArray())) {
            tries++
            if (tries >= TRIES) return Answer(403, words.closedPage(), then = PhoneEnd.LOCKED)
            return Answer(403, words.formPage(ask, note = words.wrongCode, kept = kept))
        }
        if (values.values.all { it.isEmpty() }) return Answer(200, words.formPage(ask, note = words.empty, kept = kept, prefilled = code))
        sent++
        val reply = try {
            receive(values)
        } catch (failed: Exception) {
            PhoneReply.Refused(words.failed)
        }
        return when (reply) {
            is PhoneReply.Taken -> Answer(200, words.donePage(reply.note), then = PhoneEnd.DONE)
            is PhoneReply.Refused -> if (sent >= MOST_SENT) Answer(200, words.closedPage(), then = PhoneEnd.SPENT)
                else Answer(200, words.formPage(ask, note = reply.note, kept = kept, prefilled = code))
        }
    }

    private fun codeIn(target: String): String? =
        parseForm(target.substringAfter('?', ""))["code"]?.takeIf { it.length == 6 && it.all(Char::isDigit) }

    private fun write(output: OutputStream, answer: Answer) {
        val body = answer.page.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(answer.status).append(' ').append(REASONS[answer.status] ?: "Error").append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; ")
            append("base-uri 'none'; frame-ancestors 'none'\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    companion object {
        /** 8096 is Jellyfin's own port: left alone. 0, any free one, as the last. Kodyfin's page's ports. */
        val PORTS = listOf(8095, 8097, 8099, 0)
        const val TRIES = 5
        const val MOST_REQUESTS = 200
        const val MOST_SENT = 12
        const val READ_MS = 10_000
        const val LONGEST_HEAD = 8_192
        /** A v4 TMDb token is some 250 characters: three keys fit many times over. */
        const val LONGEST_BODY = 8_192
        private const val LONGEST_VALUE = 2_048
        /** What a refused body may still be read, so the phone gets its answer rather than a reset connection. */
        private const val DRAIN = 16 * LONGEST_BODY
        private val REASONS = mapOf(200 to "OK", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed",
            410 to "Gone", 413 to "Content Too Large", 415 to "Unsupported Media Type", 421 to "Misdirected Request",
            400 to "Bad Request")

        /** A request off the wire: null when it is none (too long a head, no line, a broken length). */
        internal fun read(input: InputStream): Request? {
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
            if (headers.containsKey("transfer-encoding")) return Request(first[0], first[1], headers, ByteArray(0), tooLong = true)
            val length = headers["content-length"]?.let { it.toLongOrNull() ?: return null } ?: 0L
            if (length < 0) return null
            if (length > LONGEST_BODY) {
                // Read what can be read of it first: a socket closed with data unread resets, and the phone sees no answer
                var left = minOf(length, DRAIN.toLong())
                val sink = ByteArray(4096)
                while (left > 0) {
                    val got = input.read(sink, 0, minOf(sink.size.toLong(), left).toInt())
                    if (got < 0) break
                    left -= got
                }
                return Request(first[0], first[1], headers, ByteArray(0), tooLong = true)
            }
            val body = ByteArray(length.toInt())
            var read = 0
            while (read < body.size) {
                val got = input.read(body, read, body.size - read)
                if (got < 0) return null
                read += got
            }
            return Request(first[0], first[1], headers, body)
        }

        /** A form's or a query's fields: each name's first value, decoded as UTF-8. */
        internal fun parseForm(text: String): Map<String, String> {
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
