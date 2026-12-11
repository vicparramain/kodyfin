package com.vesper.tv.trakt

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.BuildConfig
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.player.PlayReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** What Ajustes shows of Trakt: whether an account is connected (and its name), and the sync's switch. */
data class TraktShown(val state: State, val name: String = "", val sync: Boolean = false) {
    enum class State {
        /** No Client ID in the computer's config: Conectar Trakt cannot start. */
        NO_APP,
        /** No account: Conectar Trakt. */
        NONE,
        CONNECTED,
        /** Trakt no longer took the token's renewal: connect again. */
        LOST,
    }
}

/** Conectar Trakt's dialog as it goes: asking for a code, the code shown, connected, or why it stopped. */
sealed class TraktSignIn {
    object Asking : TraktSignIn()

    /** The household types [code] at [address]; the code lasts [lastsMs] from [shownAt] (the device's uptime). */
    data class Code(val code: String, val address: String, val shownAt: Long, val lastsMs: Long) : TraktSignIn()

    data class Done(val name: String) : TraktSignIn()

    /** [reason]: TraktLoginError's ("unreachable", "refused", "expired", "denied", "used", "invalid"), or "noapp". */
    data class Failed(val reason: String) : TraktSignIn()
}

/**
 * Trakt in Vesper (Kodyfin's traktlogin and traktservice; Kodyfin's spec: Trakt), one for the process (VesperApp.trakt):
 *
 * - the account: Conectar Trakt by Trakt's device sign-in ([connect]: a code the household types at Trakt's address, polled
 *   at Trakt's interval for the code's ten minutes), Desconectar ([disconnect]: the token revoked, everything kept of the
 *   account deleted), and the sync's switch, both ways, off until the household turns it on ([setSync]);
 * - what plays from Jellyfin, scrobbled as the playback reports go ([heard], [TraktLive]); the three ratings of Valorar and
 *   the end panel ([rate]) and Ya la he visto on a card of the household's services ([seen]), through the outbox;
 * - the look ([TraktKeeper]): Trakt's lists for the rows to leave out what was watched, and with the switch on what Trakt
 *   watched comes to Jellyfin and what Jellyfin watched goes to Trakt.
 *
 * Nothing goes to Trakt without an account; one request at a time, every write through the Guard, which the dry run keeps.
 */
class Trakt(context: Context) {
    private val app = context.applicationContext
    val folder = File(app.filesDir, TraktFiles.FOLDER)
    private val transport by lazy { TraktTransport.okhttp(VesperApp.of(app).http) }
    /** The shots' Client ID, so Ajustes draws an account with no config (Screens.kt). */
    @Volatile
    private var clientIdStandIn: String? = null
    val session = TraktSession(folder, clientId = { clientIdStandIn ?: VesperApp.of(app).server()?.config?.traktClientId },
        newClient = { id, token -> TraktClient(id, token, BuildConfig.VERSION_NAME, transport) })
    val state = TraktState(folder)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val live = TraktLive(this, { VesperApp.of(app).server() })
    /** Wakes the look at once: an account connected, the switch turned. */
    val nudges = Channel<Unit>(Channel.CONFLATED)

    /** Changes as the account or the switch does: Ajustes reads [shown] again. */
    var version by mutableIntStateOf(0)
        private set
    /** Conectar Trakt's dialog while it is open; null otherwise. */
    var signIn by mutableStateOf<TraktSignIn?>(null)
        private set
    private var signing: Job? = null

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The scrobbles' and the outbox's turn, once (TraktKeeper's start, or the first report): nothing runs before. */
    fun start() {
        if (started.compareAndSet(false, true)) live.start(scope)
    }

    /** What Ajustes shows, from the files (a few hundred bytes). */
    fun shown(): TraktShown {
        val account = session.account()
        return when {
            account != null && account.lost -> TraktShown(TraktShown.State.LOST, account.name)
            account != null && session.hasApp() -> TraktShown(TraktShown.State.CONNECTED, account.name, TraktFiles.syncOn(folder))
            !session.hasApp() -> TraktShown(TraktShown.State.NO_APP)
            else -> TraktShown(TraktShown.State.NONE)
        }
    }

    /**
     * Conectar Trakt (Kodyfin's traktlogin.connect): a code from Trakt, shown in the dialog until the household approves it
     * at Trakt's address, then the account's name, and the account kept. Connected already: another account, or the same one
     * again. Cancelled by [cancelSignIn].
     */
    fun connect() {
        signing?.cancel()
        signIn = TraktSignIn.Asking
        signing = scope.launch {
            val outcome = try {
                val answer = traktLogin(
                    ask = { session.app { it.deviceCode() } },
                    poll = { code -> session.app { it.deviceToken(code) } },
                    show = { code ->
                        val shown = TraktSignIn.Code(code.userCode, address(code.verificationUrl),
                            android.os.SystemClock.uptimeMillis(), minOf(code.expiresIn, LOGIN_MOST_S) * 1000L)
                        scope.launch(Dispatchers.Main) { if (signIn != null) signIn = shown }
                    })
                val now = System.currentTimeMillis() / 1000
                val token = TraktAccount.token(answer, now)
                // The account's name for Ajustes, with its new token; none is no reason to fail
                val settings = try {
                    session.app(token.accessToken) { it.settings() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    Out.w("trakt: the account's name not read (${failed.javaClass.simpleName})")
                    null
                }
                val account = TraktAccount.connected(answer, settings, now)
                session.write(account)
                state.bind(account)
                Out.i("trakt: connected")
                nudges.trySend(Unit)
                TraktSignIn.Done(account.name)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: TraktLoginError) {
                Out.i("trakt: not connected (${failed.reason})")
                TraktSignIn.Failed(failed.reason)
            } catch (failed: TraktUnavailable) {
                TraktSignIn.Failed("noapp")
            } catch (failed: Exception) {
                Out.w("trakt: not connected (${failed.javaClass.simpleName})")
                TraktSignIn.Failed("unreachable")
            }
            withContext(Dispatchers.Main) {
                if (signIn != null) signIn = outcome
                version++
            }
        }
    }

    /** The dialog closed: no more polling, and nothing kept of a code. */
    fun cancelSignIn() {
        signing?.cancel()
        signing = null
        signIn = null
    }

    /**
     * Desconectar (Kodyfin's traktlogin.disconnect): the token revoked (Vesper leaves the account's connected apps; Trakt
     * not answering changes nothing here), then everything Vesper kept of the account deleted: the token, the record of what
     * it sent, Trakt's lists, the ratings and Ya la he visto still waiting. What is on Trakt stays. In the hub's own turn,
     * so the dialog that asked may go meanwhile.
     */
    fun disconnect(): Job = scope.launch {
        val account = session.account()
        if (account != null && !account.lost) {
            try {
                session.app { it.revoke(account.accessToken) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.w("trakt: the token was not revoked (${failed.javaClass.simpleName}); forgotten here all the same")
            }
        }
        session.forget()
        state.bind(null)
        Out.i("trakt: disconnected")
        withContext(Dispatchers.Main) { version++ }
    }

    /** Sincronizar lo visto con Trakt, both ways: kept with the account (Desconectar takes it), and the look at once. */
    fun setSync(on: Boolean): Job = scope.launch {
        if (session.account() != null) TraktFiles.setSync(folder, on)
        Out.i("trakt: sync ${if (on) "on" else "off"}")
        withContext(Dispatchers.Main) { version++ }
        if (on) nudges.trySend(Unit)
    }

    /**
     * Valorar's three (or the end panel's) on a Jellyfin film or series, once Jellyfin has it: 3, 7 or 10 out of 10, or
     * null to take it back (only a rating Vesper gave is taken back). Into the outbox while an account is connected.
     */
    fun rate(item: UUID, series: Boolean, rating: Int?) {
        scope.launch {
            if (!session.connected()) return@launch
            TraktOutbox.rate(folder, TraktOutbox.Rating(item, series, rating, System.currentTimeMillis() / 1000))
        }
    }

    /**
     * Ya la he visto on a title of the household's services: to the account's history (a film, or a whole series) while one
     * is connected. True when it went to the outbox.
     */
    fun seen(kind: Kind, tmdb: Int, title: String, year: Int?): Boolean {
        if (!session.connected()) return false
        TraktOutbox.seen(folder, TraktOutbox.Seen(kind, tmdb, title, year, System.currentTimeMillis() / 1000))
        return true
    }

    /** A playback report Jellyfin's queue took, on the player's thread: to the scrobbles' turn at once. */
    fun heard(report: PlayReport) {
        start()
        live.heard(report)
    }

    /** The shots draw Conectar Trakt's dialog with an invented code, asking Trakt for none. */
    internal fun standInSignIn(sign: TraktSignIn?) {
        signIn = sign
    }

    /**
     * What is kept, for the computer's checks (DevProvider's "trakt"): yes or no and counts alone, never a name, an id or a
     * token.
     */
    fun counts(): Map<String, String> {
        val account = session.account()
        val found = linkedMapOf(
            "app" to session.hasApp().toString(),
            "connected" to session.connected().toString(),
            "lost" to (account?.lost == true).toString(),
            "sync" to TraktFiles.syncOn(folder).toString(),
            "outbox" to (TraktOutbox.ratings(folder).size + TraktOutbox.seen(folder).size).toString(),
            "watched" to Watched.read(TraktFiles.readObject(folder, TraktFiles.WATCHED)).last.size.toString(),
            "titles" to TraktFiles.readTitles(TraktFiles.read(folder, TraktFiles.TITLES)).size.toString(),
            "ratings" to TraktSync.readRated(TraktFiles.read(folder, TraktFiles.RATINGS)).size.toString(),
        )
        if (account != null) state.bind(account)
        synchronized(state) {
            found["ledger"] = state.ledger.size.toString()
            found["waiting"] = state.waiting.size.toString()
            found["rated"] = state.rated.size.toString()
            found["caught_up"] = (state.since != null).toString()
            found["imported"] = (state.pulled != null).toString()
            found["waiting_for_server"] = TraktImport.waits(state.pulled).toString()
        }
        return found
    }

    /** The shots draw Ajustes with an invented account: [clientId] stands for the computer's config. */
    internal fun standIn(clientId: String?) {
        clientIdStandIn = clientId
        version++
    }

    companion object {
        /** Trakt's address as the dialog says it: trakt.tv/activate. */
        fun address(url: String): String = url.substringAfter("://").trimEnd('/').ifEmpty { "trakt.tv/activate" }
    }
}
