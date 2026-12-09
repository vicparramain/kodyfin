package com.vesper.tv.trakt

import com.vesper.tv.Out
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/** No account works, or Trakt is left alone for a while after a failure. */
class TraktUnavailable(message: String) : Exception(message)

/**
 * The connected account and one request at a time, from anywhere in the app (Kodyfin's traktservice.Session): the token
 * renewed two days before it ends (its refresh token serves once, and the renewal is written back at once), a token Trakt
 * turned down renewed once and the request asked again, a renewal Trakt refuses losing the account (Ajustes asks to connect
 * again), and after a failure Trakt is left alone a while: Retry-After's seconds, else a doubling wait from 30 s to 30
 * minutes with jitter. The log keeps the status, X-Ratelimit and Retry-After of a failure, as Trakt asks; never a token.
 */
class TraktSession(
    val folder: File,
    private val clientId: () -> String?,
    private val newClient: (clientId: String, token: String) -> TraktClient,
    /** Epoch seconds. */
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
    /** A monotonic clock in milliseconds. */
    private val monotonic: () -> Long = { System.nanoTime() / 1_000_000 },
    private val jitter: () -> Double = { 1.0 + Random.nextDouble() * 0.25 },
) {
    private val lock = Mutex()
    /** The account file's text as last read, and the account it holds. */
    @Volatile
    private var seen: Pair<String?, TraktAccount?> = Pair(null, null)
    private var api: Pair<String, TraktClient>? = null
    private var retryAt = 0L
    private var failures = 0
    @Volatile
    private var checked: Pair<Long, Boolean>? = null

    /** The account file as it is now, parsed again whenever its text changed (a few hundred bytes). */
    fun account(): TraktAccount? {
        val text = TraktFiles.read(folder, TraktFiles.ACCOUNT)
        val known = seen
        if (text == known.first) return known.second
        val account = text?.let { runCatching { JSONObject(it) }.getOrNull() }?.let(TraktAccount::read)
        seen = text to account
        return account
    }

    /** Whether an account is connected, still works as far as Vesper knows, and the app's Client ID is there. */
    fun connected(): Boolean = account()?.lost == false && !clientId().isNullOrEmpty()

    /** [connected], read at most every [CONNECTED_EVERY_MS]: the scrobbler asks at every report. */
    fun connectedLately(): Boolean {
        val at = monotonic()
        checked?.let { (seenAt, value) -> if (at - seenAt < CONNECTED_EVERY_MS) return value }
        return connected().also { checked = at to it }
    }

    /** The account written after a sign-in, a renewal or a loss: what is read next is the file's. */
    fun write(account: TraktAccount) {
        TraktFiles.write(folder, TraktFiles.ACCOUNT, account.json().toString())
        checked = null
    }

    /** Desconectar's end: nothing of the account is kept, and the next look reads none. */
    fun forget() {
        TraktFiles.forgetAll(folder)
        seen = Pair(null, null)
        checked = null
        api = null
    }

    /**
     * One request ([name] for the log) with a fresh token, on an IO thread, one at a time. Throws [TraktError], or
     * [TraktUnavailable] when no account works or Trakt is left alone for now.
     */
    suspend fun <T> call(name: String, block: (TraktClient) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) { callNow(name, block) }
    }

    /**
     * A request outside the account's turn (the sign-in, the new account's name with its own [token], Desconectar's
     * revoke), one at a time with the rest; no renewal, no backoff.
     */
    suspend fun <T> app(token: String = "", block: (TraktClient) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) {
            val id = clientId()?.takeIf { it.isNotEmpty() } ?: throw TraktUnavailable("no Client ID")
            block(newClient(id, token))
        }
    }

    /** Whether the app's Client ID is there (the computer's config): without it, Conectar Trakt cannot start. */
    fun hasApp(): Boolean = !clientId().isNullOrEmpty()

    private fun <T> callNow(name: String, block: (TraktClient) -> T): T {
        var account = account()?.takeIf { !it.lost } ?: throw TraktUnavailable("no account")
        val id = clientId()?.takeIf { it.isNotEmpty() } ?: throw TraktUnavailable("no Client ID")
        if (monotonic() < retryAt) throw TraktUnavailable("waiting after a failure")
        if (account.refreshDue(now())) account = refresh(id, account)
        val result = try {
            block(client(id, account))
        } catch (error: TraktError) {
            if (!error.signedOut || account.refreshToken.isEmpty()) {
                failed(error, name)
                throw error
            }
            // The token went early: once more with a new one
            account = refresh(id, account)
            try {
                block(client(id, account))
            } catch (again: TraktError) {
                failed(again, name)
                throw again
            }
        }
        failures = 0
        return result
    }

    private fun client(id: String, account: TraktAccount): TraktClient {
        val kept = api
        if (kept != null && kept.first == id + account.accessToken) return kept.second
        return newClient(id, account.accessToken).also { api = id + account.accessToken to it }
    }

    private fun failed(error: TraktError, name: String) {
        Out.w("trakt: $name: ${error.message}" + (error.retryAfter?.let { " (Retry-After $it s)" } ?: "") +
            (error.limit?.let { " (X-Ratelimit $it)" } ?: ""))
        if (!error.temporary) return
        val waitMs = error.retryAfter?.let { it * 1000L }
            ?: (minOf(WAIT_MOST_MS.toDouble(), WAIT_FIRST_MS * Math.pow(2.0, failures.toDouble())) * jitter()).toLong()
        retryAt = monotonic() + waitMs
        failures++
    }

    /**
     * A new token for the refresh token, written back unless the account changed meanwhile. A renewal Trakt turns down
     * (400, invalid_grant) loses the account: nothing more goes to Trakt and Ajustes asks to connect again.
     */
    private fun refresh(id: String, account: TraktAccount): TraktAccount {
        val answer = try {
            newClient(id, "").refresh(account.refreshToken)
        } catch (error: TraktError) {
            if (error.temporary) {
                failed(error, "renewal")
                throw error
            }
            Out.w("trakt: the token was not renewed (${error.message}): connect again in Ajustes")
            val current = account()
            if (current != null && current.session == account.session) write(current.copy(lost = true))
            throw error
        }
        val current = account()
        if (current == null || current.session != account.session) throw TraktUnavailable("the account changed meanwhile")
        val renewed = current.refreshed(answer, now())
        if (renewed.accessToken.isEmpty()) throw TraktError("POST /oauth/token: no token")
        write(renewed)
        Out.i("trakt: token renewed")
        return renewed
    }

    companion object {
        /** How long the scrobbler trusts what it read of the account. */
        const val CONNECTED_EVERY_MS = 5_000L
        const val WAIT_FIRST_MS = 30_000L
        const val WAIT_MOST_MS = 30 * 60_000L
    }
}
