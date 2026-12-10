package com.vesper.tv.setup

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections

/**
 * The phone's page: its one route and form, its code and the tries it allows, the fields it hands over (and the secret
 * ones it never shows again), its limits, and a real round trip over the computer's loopback. Invented values only.
 */
class PhonePageTest {
    private val opened = mutableListOf<PhonePage>()

    @After
    fun closeAll() {
        opened.forEach { it.close() }
    }

    private fun page(ask: PhoneAsk = PhoneAsk.KEYS, ends: MutableList<PhoneEnd> = mutableListOf(),
                     receive: (Map<String, String>) -> PhoneReply = { PhoneReply.Taken("Saved on the TV") }): PhonePage {
        val made = PhonePage(ask, WORDS, receive, onEnd = { ends += it })
        assertTrue(made.open(InetAddress.getByName("127.0.0.1") as Inet4Address, 8, listOf(0)))
        opened += made
        return made
    }

    private fun PhonePage.host() = address!!.removePrefix("http://")

    private fun PhonePage.get(target: String = "/", to: String? = host()) =
        answer(PhonePage.Request("GET", target, listOfNotNull(to?.let { "host" to it }).toMap(), ByteArray(0)))

    private fun PhonePage.post(form: String, type: String = "application/x-www-form-urlencoded") =
        answer(PhonePage.Request("POST", "/", mapOf("host" to host(), "content-type" to type), form.toByteArray()))

    /** A code that is not this page's. */
    private fun PhonePage.wrongCode() = if (code == "000000") "111111" else "000000"

    @Test
    fun theCodeIsSixDigitsAndTheQrCodeCarriesIt() {
        val page = page()
        assertTrue(page.code.length == 6 && page.code.all(Char::isDigit))
        assertTrue(page.address!!.startsWith("http://127.0.0.1:"))
        assertEquals(page.address + "/?code=" + page.code, page.url)
    }

    @Test
    fun onePageAtTheRootAndNothingElse() {
        val page = page()
        val form = page.get()
        assertEquals(200, form.status)
        assertTrue(form.page.contains("<form method=\"post\" action=\"/\">"))
        assertFalse(form.page.contains("<script"))
        assertEquals(404, page.get("/favicon.ico").status)
        assertEquals(404, page.get("/index.html").status)
        assertEquals(405, page.answer(PhonePage.Request("HEAD", "/", mapOf("host" to page.host()), ByteArray(0))).status)
        assertEquals(405, page.answer(PhonePage.Request("PUT", "/", mapOf("host" to page.host()), ByteArray(0))).status)
    }

    @Test
    fun onlyRequestsMadeToTheTvsOwnAddress() {
        val page = page()
        assertEquals(421, page.get(to = "vesper.example.org").status)
        assertEquals(421, page.get(to = "127.0.0.1").status)
        assertEquals(421, page.get(to = null).status)
    }

    @Test
    fun theQrCodesAddressFillsTheCodeIn() {
        val page = page()
        assertTrue(page.get("/?code=${page.code}").page.contains("value=\"${page.code}\""))
        assertFalse(page.get("/?code=12").page.contains("value=\"12\""))
        assertFalse(page.get("/").page.contains("value=\"${page.code}\""))
    }

    @Test
    fun wrongCodesCountAndTheFifthClosesThePage() {
        val page = page()
        repeat(PhonePage.TRIES - 1) {
            val answer = page.post("code=${page.wrongCode()}&tmdb=0123456789abcdef0123456789abcdef")
            assertEquals(403, answer.status)
            assertTrue(answer.page.contains(PhoneWords.escape(WORDS.wrongCode)))
            assertNull(answer.then)
        }
        val last = page.post("code=${page.wrongCode()}")
        assertEquals(403, last.status)
        assertEquals(PhoneEnd.LOCKED, last.then)
        assertTrue(last.page.contains(WORDS.closedTitle))
    }

    @Test
    fun secretFieldsNeverComeBackToThePhone() {
        val keys = page(PhoneAsk.KEYS)
        val secret = "0123456789abcdef0123456789abcdef"
        assertFalse(keys.post("code=${keys.wrongCode()}&tmdb=$secret&gemini=AIzaSyInventedKeyForTheTests00000000").page.contains(secret))
        val account = page(PhoneAsk.ACCOUNT)
        val refused = account.post("code=${account.wrongCode()}&user=alba&password=contrase%C3%B1a-inventada").page
        assertTrue(refused.contains("value=\"alba\""))
        assertFalse(refused.contains("inventada"))
        val address = page(PhoneAsk.ADDRESS)
        assertTrue(address.post("code=${address.wrongCode()}&address=media.example.net").page.contains("value=\"media.example.net\""))
    }

    @Test
    fun theRightCodeHandsOverItsFieldsAlone() {
        val got = mutableListOf<Map<String, String>>()
        val page = page(PhoneAsk.KEYS) {
            got += it
            PhoneReply.Taken("Saved on the TV")
        }
        // The code as the phone may type it, spaced; a field the form does not have is left behind
        val spaced = page.code.take(3) + "+" + page.code.drop(3)
        val answer = page.post("code=$spaced&tmdb=+0123456789abcdef0123456789abcdef+&gemini=&admin=1")
        assertEquals(200, answer.status)
        assertEquals(PhoneEnd.DONE, answer.then)
        assertTrue(answer.page.contains("Saved on the TV"))
        assertEquals(listOf(mapOf("tmdb" to "0123456789abcdef0123456789abcdef", "gemini" to "", "trakt" to "") + NO_SUBS), got)
    }

    @Test
    fun anEmptyFormIsSaidSoAndHandsNothingOver() {
        var called = false
        val page = page(PhoneAsk.KEYS) {
            called = true
            PhoneReply.Taken("")
        }
        val answer = page.post("code=${page.code}&tmdb=&gemini=+&trakt=")
        assertEquals(200, answer.status)
        assertTrue(answer.page.contains(WORDS.empty))
        assertFalse(called)
        assertNull(answer.then)
    }

    @Test
    fun aRefusalShowsItsWordsAndKeepsTheCode() {
        val page = page(PhoneAsk.ADDRESS) { PhoneReply.Refused("Nothing answers there") }
        val answer = page.post("code=${page.code}&address=media.example.net")
        assertEquals(200, answer.status)
        assertTrue(answer.page.contains("Nothing answers there"))
        assertTrue(answer.page.contains("value=\"${page.code}\""))
        assertNull(answer.then)
    }

    @Test
    fun twelveRefusedSendingsSpendThePage() {
        val page = page(PhoneAsk.ADDRESS) { PhoneReply.Refused("No") }
        repeat(PhonePage.MOST_SENT - 1) { assertNull(page.post("code=${page.code}&address=media.example.net").then) }
        assertEquals(PhoneEnd.SPENT, page.post("code=${page.code}&address=media.example.net").then)
    }

    @Test
    fun aFailingReceiverIsAFailureOnThePhone() {
        val page = page(PhoneAsk.ADDRESS) { throw IllegalStateException("broken") }
        val answer = page.post("code=${page.code}&address=media.example.net")
        assertTrue(answer.page.contains(WORDS.failed))
    }

    @Test
    fun tooLongAndOtherKindsOfBodyAreRefused() {
        val page = page()
        val long = page.answer(PhonePage.Request("POST", "/", mapOf("host" to page.host(),
            "content-type" to "application/x-www-form-urlencoded"), ByteArray(0), tooLong = true))
        assertEquals(413, long.status)
        assertEquals(415, page.post("code=${page.code}", type = "multipart/form-data; boundary=x").status)
        assertEquals(415, page.post("{\"code\":\"${page.code}\"}", type = "application/json").status)
    }

    @Test
    fun aClosedPageIsGone() {
        val page = page()
        page.close()
        assertFalse(page.isOpen)
        assertEquals(410, page.get().status)
        assertEquals(410, page.post("code=${page.code}&tmdb=0123456789abcdef0123456789abcdef").status)
    }

    @Test
    fun onlyAPhoneOnTheTvsNetwork() {
        val page = PhonePage(PhoneAsk.KEYS, WORDS, { PhoneReply.Taken("") })
        opened += page
        assertTrue(page.open(InetAddress.getByName("127.0.0.1") as Inet4Address, 24, listOf(0)))
        assertTrue(page.onNetwork(InetAddress.getByName("127.0.0.9")))
        assertFalse(page.onNetwork(InetAddress.getByName("127.0.1.9")))
        assertFalse(page.onNetwork(InetAddress.getByName("10.0.0.9")))
        assertFalse(page.onNetwork(InetAddress.getByName("::1")))
        assertFalse(page.onNetwork(null))
    }

    @Test
    fun readsARequestOffTheWire() {
        val raw = "POST /?x=1 HTTP/1.1\r\nHost: 127.0.0.1:8095\r\nContent-Type: application/x-www-form-urlencoded\r\n" +
            "Content-Length: 11\r\n\r\ncode=482915"
        val request = PhonePage.read(ByteArrayInputStream(raw.toByteArray()))!!
        assertEquals("POST", request.method)
        assertEquals("/?x=1", request.target)
        assertEquals("127.0.0.1:8095", request.headers["host"])
        assertEquals("code=482915", String(request.body))
        assertFalse(request.tooLong)
    }

    @Test
    fun readsNoMoreThanItShould() {
        // A head with no end, a first line that is not HTTP's, a body that never came
        assertNull(PhonePage.read(ByteArrayInputStream(("GET / HTTP/1.1\r\nX: " + "a".repeat(9000)).toByteArray())))
        assertNull(PhonePage.read(ByteArrayInputStream("HELLO\r\n\r\n".toByteArray())))
        assertNull(PhonePage.read(ByteArrayInputStream("POST / HTTP/1.1\r\nContent-Length: 50\r\n\r\nshort".toByteArray())))
        assertNull(PhonePage.read(ByteArrayInputStream("POST / HTTP/1.1\r\nContent-Length: x\r\n\r\n".toByteArray())))
        // Too long a body: read away, and refused
        val big = "POST / HTTP/1.1\r\nContent-Length: 20000\r\n\r\n" + "a".repeat(20000)
        assertTrue(PhonePage.read(ByteArrayInputStream(big.toByteArray()))!!.tooLong)
        val chunked = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n"
        assertTrue(PhonePage.read(ByteArrayInputStream(chunked.toByteArray()))!!.tooLong)
    }

    @Test
    fun readsAFormsFields() {
        val form = PhonePage.parseForm("a=1&b=%C3%B1+x&a=2&%zz=1&&c")
        assertEquals(mapOf("a" to "1", "b" to "ñ x", "c" to ""), form)
    }

    @Test
    fun aRoundTripOverTheLoopback() {
        val ends = Collections.synchronizedList(mutableListOf<PhoneEnd>())
        val got = Collections.synchronizedList(mutableListOf<Map<String, String>>())
        val page = page(PhoneAsk.KEYS, ends) {
            got += it
            PhoneReply.Taken("Saved on the TV")
        }
        val port = page.host().substringAfter(':').toInt()
        val form = exchange(port, "GET /?code=${page.code} HTTP/1.1\r\nHost: ${page.host()}\r\n\r\n")
        assertTrue(form.startsWith("HTTP/1.1 200 OK\r\n"))
        for (header in listOf("Cache-Control: no-store", "Referrer-Policy: no-referrer", "X-Content-Type-Options: nosniff",
                "X-Frame-Options: DENY", "Content-Security-Policy: default-src 'none'", "Connection: close")) {
            assertTrue(header, form.contains(header))
        }
        val body = "code=${page.code}&trakt=" + "ab".repeat(32)
        val done = exchange(port, "POST / HTTP/1.1\r\nHost: ${page.host()}\r\nContent-Type: application/x-www-form-urlencoded\r\n" +
            "Content-Length: ${body.length}\r\n\r\n$body")
        assertTrue(done.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue(done.contains("Saved on the TV"))
        assertEquals(listOf(mapOf("tmdb" to "", "gemini" to "", "trakt" to "ab".repeat(32)) + NO_SUBS), got.toList())
        // The page ends once its values were taken, and the phone's next request finds nothing
        waitFor { !page.isOpen }
        assertEquals(listOf(PhoneEnd.DONE), ends.toList())
        assertTrue(runCatching { exchange(port, "GET / HTTP/1.1\r\nHost: ${page.host()}\r\n\r\n") }
            .let { it.isFailure || it.getOrNull().isNullOrEmpty() })
    }

    private fun exchange(port: Int, request: String): String = Socket().use { socket ->
        socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
        socket.soTimeout = 5_000
        socket.getOutputStream().write(request.toByteArray())
        socket.getOutputStream().flush()
        socket.getInputStream().readBytes().toString(Charsets.UTF_8)
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > until) throw IOException("waited 5 s")
            Thread.sleep(10)
        }
    }

    companion object {
        /** The keys' page's OpenSubtitles fields, sent empty. */
        val NO_SUBS = mapOf("opensubtitles" to "", SubsAccount.USER to "", SubsAccount.PASSWORD to "")

        /** The page's words, invented and plain. */
        val WORDS = PhoneWords(
            lang = "en",
            eyebrow = "Vesper on your TV",
            titles = mapOf(PhoneAsk.ADDRESS to "Your Jellyfin's address", PhoneAsk.ACCOUNT to "Your Jellyfin account",
                PhoneAsk.KEYS to "Your keys"),
            intros = mapOf(PhoneAsk.ADDRESS to "Type it here.", PhoneAsk.ACCOUNT to "Your name and password.",
                PhoneAsk.KEYS to "Each one is optional."),
            labels = mapOf("address" to "Address", "user" to "User", "password" to "Password", "tmdb" to "TMDb",
                "gemini" to "Gemini", "trakt" to "Trakt"),
            hints = mapOf("address" to "jellyfin.example.org"),
            codeLabel = "The TV's code",
            codeHint = "123 456",
            send = "Send to the TV",
            privacy = "It goes to your TV alone.",
            doneTitle = "Done",
            wrongCode = "That is not the TV's code.",
            empty = "You have not typed anything.",
            tooLong = "That is too long.",
            failed = "The TV could not read it.",
            closedTitle = "This page has closed",
            closedNote = "Look at the TV.",
        )
    }
}
