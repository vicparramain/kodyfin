package com.vesper.tv

import com.vesper.tv.trakt.DeviceCode
import com.vesper.tv.trakt.TraktClient
import com.vesper.tv.trakt.TraktError
import com.vesper.tv.trakt.TraktLoginError
import com.vesper.tv.trakt.TraktReply
import com.vesper.tv.trakt.TraktTransport
import com.vesper.tv.trakt.traktLogin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * Trakt's client against made-up answers (Kodyfin's test_trakt): what each request carries, where it goes, how writes are
 * paced and how Trakt's answers and errors are read; the device sign-in's polling. Nothing reaches Trakt: the Client ID,
 * the tokens and the codes are invented.
 */
class TraktApiTest {
    private class Sent(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

    /** A transport that keeps what was sent and answers with [answer]'s reply for it. */
    private class Fake(val answer: (Sent) -> TraktReply = { TraktReply(200, emptyMap(), "{}") }) : TraktTransport {
        val sent = mutableListOf<Sent>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): TraktReply {
            val request = Sent(method, url, headers, body)
            sent += request
            return answer(request)
        }
    }

    private var now = 1_000_000L
    private val slept = mutableListOf<Long>()

    private fun client(fake: Fake, token: String = "acc3ss") =
        TraktClient("c1i3nt", token, "1.2.3", fake, clock = { now }, sleep = { slept += it; now += it })

    @Test
    fun headersHostsAndBodies() {
        val fake = Fake { sent ->
            if (sent.url.endsWith("/oauth/device/code")) TraktReply(200, emptyMap(),
                """{"device_code":"d3v","user_code":"ABCD1234","verification_url":"https://trakt.tv/activate","expires_in":600,"interval":5}""")
            else TraktReply(200, emptyMap(), "{}")
        }
        val api = client(fake)
        api.lastActivities()
        val code = api.deviceCode()
        val read = fake.sent[0]
        assertEquals("GET", read.method)
        assertEquals("https://api.trakt.tv/sync/last_activities", read.url)
        assertEquals("c1i3nt", read.headers["trakt-api-key"])
        assertEquals("2", read.headers["trakt-api-version"])
        assertEquals("application/json", read.headers["Content-Type"])
        assertEquals("vesper/1.2.3", read.headers["User-Agent"])
        assertEquals("Bearer acc3ss", read.headers["Authorization"])
        // The OAuth routes: on auth.trakt.tv, the Client ID in the body, no token
        val sign = fake.sent[1]
        assertEquals("https://auth.trakt.tv/oauth/device/code", sign.url)
        assertNull(sign.headers["Authorization"])
        assertEquals("c1i3nt", JSONObject(sign.body!!).getString("client_id"))
        assertFalse(JSONObject(sign.body).has("client_secret"))
        assertEquals("ABCD1234", code.userCode)
        assertEquals(5, code.interval)
        // What the log could print of a code holds neither code
        assertFalse(code.toString().contains("ABCD1234") || code.toString().contains("d3v"))
    }

    @Test
    fun writesGoASecondApartAndReadsAreNotHeldBack() {
        val fake = Fake { TraktReply(201, emptyMap(), """{"action":"start"}""") }
        val api = client(fake)
        api.lastActivities()
        api.scrobble("start", JSONObject())
        now += 300
        api.scrobble("pause", JSONObject())
        api.lastActivities()
        api.addHistory(JSONObject())
        assertEquals(listOf(700L, 1000L), slept)
    }

    @Test
    fun errorsSayWhetherToTryAgainAndHoldNoSecret() {
        fun failing(status: Int, headers: Map<String, String> = emptyMap()): TraktError {
            val api = client(Fake { TraktReply(status, headers, "") })
            try {
                api.lastActivities()
            } catch (error: TraktError) {
                assertFalse(error.message!!.contains("acc3ss") || error.message!!.contains("c1i3nt"))
                return error
            }
            throw AssertionError("no error for $status")
        }
        failing(429, mapOf("Retry-After" to "12", "X-Ratelimit" to "{\"name\":\"UNAUTHED_API_GET_LIMIT\"}")).let {
            assertTrue(it.temporary)
            assertEquals(12, it.retryAfter)
            assertTrue(it.limit!!.contains("LIMIT"))
        }
        assertTrue(failing(503).temporary)
        assertTrue(failing(401).signedOut)
        assertFalse(failing(401).temporary)
        assertFalse(failing(404).temporary)
        val unreachable = try {
            client(Fake { throw IOException("refused") }).lastActivities()
            null
        } catch (error: TraktError) {
            error
        }
        assertNull(unreachable!!.status)
        assertTrue(unreachable.temporary)
    }

    @Test
    fun aScrobblesAnswerSaysWhatTraktDid() {
        assertEquals("scrobble", client(Fake { TraktReply(201, emptyMap(), """{"id":1,"action":"scrobble","progress":91}""") })
            .scrobble("stop", JSONObject()))
        // The same play just added, and a progress Trakt ignores
        assertEquals("duplicate", client(Fake { TraktReply(409, emptyMap(), """{"watched_at":"2026-12-09T20:00:00.000Z"}""") })
            .scrobble("stop", JSONObject()))
        assertNull(client(Fake { TraktReply(422, emptyMap(), "") }).scrobble("stop", JSONObject()))
        // The dry run's answer (the Guard's 204, no body) is no action
        assertEquals("", client(Fake { TraktReply(204, emptyMap(), "") }).scrobble("start", JSONObject()))
    }

    @Test
    fun pagesFollowTraktsPageCount() {
        val fake = Fake { sent ->
            val page = Regex("page=(\\d+)").find(sent.url)!!.groupValues[1].toInt()
            TraktReply(200, mapOf("X-Pagination-Page-Count" to "3"), JSONArray().put(JSONObject().put("page", page)).toString())
        }
        val all = client(fake).pages("/sync/watched/episodes")
        assertEquals(3, all.length())
        assertEquals(3, fake.sent.size)
        assertTrue(fake.sent.all { it.url.contains("limit=250") })
        // Without the header: until a page comes short
        val short = Fake { TraktReply(200, emptyMap(), "[{}]") }
        assertEquals(1, client(short).pages("/sync/ratings/movies").length())
        assertEquals(1, short.sent.size)
    }

    @Test
    fun aCodesPollSaysWhereTheSignInIs() {
        fun poll(status: Int, body: String = "") = client(Fake { TraktReply(status, emptyMap(), body) }, token = "").deviceToken("d3v")
        assertTrue(poll(200, """{"access_token":"n3w","refresh_token":"r3f","expires_in":604800,"created_at":1}""") is TraktClient.Poll.Token)
        assertTrue(poll(400) is TraktClient.Poll.Pending)
        assertTrue(poll(429) is TraktClient.Poll.Slow)
        for ((status, reason) in listOf(404 to "invalid", 409 to "used", 410 to "expired", 418 to "denied")) {
            try {
                poll(status)
                fail("$status")
            } catch (error: TraktLoginError) {
                assertEquals(reason, error.reason)
            }
        }
    }

    private val code = DeviceCode("d3v", "ABCD1234", "https://trakt.tv/activate", 600, 5)

    @Test
    fun theSignInPollsAtTraktsPaceUntilApproved() {
        val waits = mutableListOf<Long>()
        var clock = 0L
        val answers = ArrayDeque(listOf<TraktClient.Poll>(TraktClient.Poll.Pending, TraktClient.Poll.Slow, TraktClient.Poll.Pending,
            TraktClient.Poll.Token(JSONObject().put("access_token", "n3w"))))
        var shown: DeviceCode? = null
        val answer = runBlocking {
            traktLogin(ask = { code }, poll = { answers.removeFirst() }, show = { shown = it },
                wait = { waits += it; clock += it }, clock = { clock })
        }
        assertEquals("n3w", answer.getString("access_token"))
        assertEquals(code, shown)
        // A second slower after Trakt asked for less
        assertEquals(listOf(5000L, 5000L, 6000L, 6000L), waits)
    }

    @Test
    fun theSignInStopsWithItsReason() {
        fun reason(ask: suspend () -> DeviceCode, poll: suspend (String) -> TraktClient.Poll): String = runBlocking {
            var clock = 0L
            try {
                traktLogin(ask, poll, show = {}, wait = { clock += it }, clock = { clock })
                "connected"
            } catch (error: TraktLoginError) {
                error.reason
            }
        }
        assertEquals("unreachable", reason({ throw TraktError("POST /oauth/device/code: IOException") }, { TraktClient.Poll.Pending }))
        assertEquals("refused", reason({ throw TraktError("POST /oauth/device/code: HTTP 403", 403) }, { TraktClient.Poll.Pending }))
        assertEquals("denied", reason({ code }, { throw TraktLoginError("denied", 418) }))
        // Ten minutes of Pending: the code's end
        assertEquals("expired", reason({ code }, { TraktClient.Poll.Pending }))
        // A moment without Trakt while polling is waited out
        var calls = 0
        assertEquals("connected", reason({ code }, {
            calls++
            if (calls == 1) throw TraktError("POST /oauth/device/token: IOException")
            TraktClient.Poll.Token(JSONObject().put("access_token", "n3w"))
        }))
    }
}
