package com.vesper.tv

import com.vesper.tv.trakt.TraktAccount
import com.vesper.tv.trakt.TraktClient
import com.vesper.tv.trakt.TraktError
import com.vesper.tv.trakt.TraktFiles
import com.vesper.tv.trakt.TraktReply
import com.vesper.tv.trakt.TraktSession
import com.vesper.tv.trakt.TraktTransport
import com.vesper.tv.trakt.TraktUnavailable
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The connected account's requests (Kodyfin's traktservice.Session) against made-up answers: the token renewed before it ends
 * and written back, a token turned down renewed once, a renewal refused losing the account, and Trakt left alone a while
 * after a failure. Invented Client ID, tokens and account.
 */
class TraktSessionTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val day = 86_400L
    private var now = 1_796_000_000L
    private var monotonic = 1_000_000L
    private var clientId: String? = "c1i3nt"

    /** What reached Trakt: "METHOD path token"; [answer] answers each. */
    private val sent = mutableListOf<String>()
    private var answer: (method: String, path: String, token: String) -> TraktReply = { _, _, _ -> TraktReply(200, emptyMap(), "{}") }

    private val transport = TraktTransport { method, url, headers, _ ->
        val path = url.substringAfter(".trakt.tv").substringBefore('?')
        val token = headers["Authorization"]?.removePrefix("Bearer ").orEmpty()
        sent += "$method $path $token".trim()
        answer(method, path, token)
    }

    private fun session(folder: File) = TraktSession(folder, { clientId }, { id, token -> TraktClient(id, token, "1", transport, { now * 1000 }, {}) },
        now = { now }, monotonic = { monotonic }, jitter = { 1.0 })

    private fun connect(folder: File, expiresIn: Long = 7 * day): TraktAccount {
        val account = TraktAccount("acc3ss", "r3f", now, now + expiresIn, username = "noa-vidal")
        TraktFiles.write(folder, TraktFiles.ACCOUNT, account.json().toString())
        return account
    }

    private fun renewal(token: String) = TraktReply(200, emptyMap(), JSONObject().put("access_token", token).put("refresh_token", "r3f2")
        .put("expires_in", 7 * day).put("created_at", now).toString())

    private fun read(session: TraktSession): String? = runBlocking {
        try {
            session.call("activities") { it.lastActivities() }
            "ok"
        } catch (error: TraktUnavailable) {
            "unavailable"
        } catch (error: TraktError) {
            "error ${error.status}"
        }
    }

    @Test
    fun withoutAnAccountOrAClientIdNothingIsSent() {
        val folder = File(temp.root, TraktFiles.FOLDER)
        val session = session(folder)
        assertFalse(session.connected())
        assertEquals("unavailable", read(session))
        connect(folder)
        clientId = null
        assertFalse(session.connected())
        assertFalse(session.hasApp())
        assertEquals("unavailable", read(session))
        assertEquals(listOf<String>(), sent)
        clientId = "c1i3nt"
        assertTrue(session.connected())
        assertEquals("ok", read(session))
        assertEquals(listOf("GET /sync/last_activities acc3ss"), sent)
    }

    @Test
    fun aTokenNearItsEndIsRenewedFirstAndWrittenBack() {
        val folder = File(temp.root, TraktFiles.FOLDER)
        val account = connect(folder, expiresIn = day)
        answer = { _, path, _ -> if (path == "/oauth/token") renewal("n3w") else TraktReply(200, emptyMap(), "{}") }
        val session = session(folder)
        assertEquals("ok", read(session))
        assertEquals(listOf("POST /oauth/token", "GET /sync/last_activities n3w"), sent)
        val kept = session.account()!!
        assertEquals("n3w", kept.accessToken)
        assertEquals("r3f2", kept.refreshToken)
        assertEquals(account.session, kept.session)
        // Renewed once: the next request takes it as it is
        assertEquals("ok", read(session))
        assertEquals("GET /sync/last_activities n3w", sent.last())
        assertEquals(3, sent.size)
    }

    @Test
    fun aTokenTurnedDownIsRenewedOnceAndTheRequestAskedAgain() {
        val folder = File(temp.root, TraktFiles.FOLDER)
        connect(folder)
        answer = { _, path, token ->
            when {
                path == "/oauth/token" -> renewal("n3w")
                token == "acc3ss" -> TraktReply(401, emptyMap(), "")
                else -> TraktReply(200, emptyMap(), "{}")
            }
        }
        val session = session(folder)
        assertEquals("ok", read(session))
        assertEquals(listOf("GET /sync/last_activities acc3ss", "POST /oauth/token", "GET /sync/last_activities n3w"), sent)
    }

    @Test
    fun aRenewalTraktRefusesLosesTheAccount() {
        val folder = File(temp.root, TraktFiles.FOLDER)
        connect(folder)
        answer = { _, path, _ -> if (path == "/oauth/token") TraktReply(400, emptyMap(), """{"error":"invalid_grant"}""") else TraktReply(401, emptyMap(), "") }
        val session = session(folder)
        assertEquals("error 400", read(session))
        assertTrue(session.account()!!.lost)
        assertFalse(session.connected())
        // Nothing more goes to Trakt until the household connects again
        sent.clear()
        assertEquals("unavailable", read(session))
        assertEquals(listOf<String>(), sent)
    }

    @Test
    fun afterAFailureTraktIsLeftAloneAWhile() {
        val folder = File(temp.root, TraktFiles.FOLDER)
        connect(folder)
        var status = 503
        answer = { _, _, _ -> TraktReply(status, if (status == 429) mapOf("Retry-After" to "5") else emptyMap(), "{}") }
        val session = session(folder)
        assertEquals("error 503", read(session))
        // 30 s, then twice as long after a second failure
        monotonic += 29_000
        assertEquals("unavailable", read(session))
        monotonic += 1_001
        assertEquals("error 503", read(session))
        monotonic += 59_000
        assertEquals("unavailable", read(session))
        monotonic += 1_001
        status = 200
        assertEquals("ok", read(session))
        // Retry-After's seconds when Trakt says them
        status = 429
        assertEquals("error 429", read(session))
        monotonic += 4_000
        assertEquals("unavailable", read(session))
        monotonic += 1_001
        status = 200
        assertEquals("ok", read(session))
        // A refusal that is no trouble of Trakt's (404) leaves no wait
        status = 404
        assertEquals("error 404", read(session))
        status = 200
        assertEquals("ok", read(session))
        assertEquals(7, sent.size)
    }
}
