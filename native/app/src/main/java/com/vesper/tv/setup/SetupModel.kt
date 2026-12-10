package com.vesper.tv.setup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.dev.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

/** The wizard's steps, down its left side. */
enum class Step { WELCOME, JELLYFIN, KEYS, TRAKT, PHONE, DONE }

/** The Jellyfin the wizard reached: its address, as its redirects left it, and what it says of itself. */
data class Reached(val base: String, val info: PublicInfo)

/** A phone page on show: its address with the code in it (the QR code), without it (to type), and the code. */
data class PhoneShown(val url: String, val address: String, val code: String)

/** The Jellyfin step, state by state. */
sealed interface JellyfinState {
    /** Looking on the home network: what answered; [searching] until the listening ends. */
    data class Finding(val found: List<FoundServer>, val searching: Boolean) : JellyfinState

    /** The address typed on the TV; [last] what was typed before, kept. */
    data class Typing(val last: String) : JellyfinState

    /** The phone's page for [ask]: null [page] when the TV is on no home network; [locked] after too many wrong codes. */
    data class Phone(val ask: PhoneAsk, val page: PhoneShown?, val locked: Boolean = false) : JellyfinState

    /** Reading Jellyfin's public info at the address given. */
    data class Checking(val address: String) : JellyfinState

    /** Nothing there that Vesper can use, and why. */
    data class Problem(val address: String, val trouble: Trouble) : JellyfinState

    /** Quick Connect: the code once Jellyfin gave one, until [expiresAt]; [trouble] while Jellyfin does not answer. */
    data class Code(val server: Reached, val code: String?, val expiresAt: Long, val trouble: Boolean = false,
                    val expired: Boolean = false) : JellyfinState

    /** The user name and password: [quickOff] when Quick Connect is off there; [failures] so far, [refused] the last. */
    data class Password(val server: Reached, val quickOff: Boolean, val failures: Int, val refused: Boolean = false,
                        val user: String = "") : JellyfinState {
        /** No more tries from Vesper: Jellyfin locks an account after a few wrong ones, the phone's included. */
        val locked: Boolean get() = failures >= SetupModel.PASSWORD_TRIES
    }

    /** Signing in with the code approved, or the password. */
    data class SigningIn(val server: Reached) : JellyfinState

    /** Signed in, the config saved. */
    data class SignedIn(val server: Reached, val user: String) : JellyfinState

    /** Ajustes' Volver a configurar: Vesper already signs in, to [host]. */
    data class Current(val host: String) : JellyfinState
}

/** What the phone's page says back, and what the TV's notes name; the strings come from setup_strings.xml. */
enum class Note {
    TAKEN_ADDRESS, TAKEN_ACCOUNT, TAKEN_KEYS, WRONG_PASSWORD, LAST_TRY, NO_MORE_TRIES, BAD_TMDB, BAD_GEMINI, BAD_TRAKT,
    BAD_OPENSUBTITLES, SUBS_EMAIL, SUBS_HALF, SUBS_NO_KEY,
    NOT_SAVED, INVALID, OFFLINE, NOT_FOUND, NOT_JELLYFIN, INSECURE, CERTIFICATE, SERVER;

    companion object {
        fun of(trouble: Trouble): Note = valueOf(trouble.name)
        fun bad(kind: KeyKind): Note = when (kind) {
            KeyKind.TMDB -> BAD_TMDB
            KeyKind.GEMINI -> BAD_GEMINI
            KeyKind.TRAKT -> BAD_TRAKT
            KeyKind.OPENSUBTITLES -> BAD_OPENSUBTITLES
        }
    }
}

/** What the wizard needs of the device: the network, the config, the clock and the phone's page. Fakes in the tests. */
interface SetupHost {
    val signIn: JellyfinSignIn
    val identity: Identity
    suspend fun find(): List<FoundServer>
    /** Whether the TV is on a network at all. */
    fun online(): Boolean
    fun load(): Config?
    fun save(config: Config): Boolean
    fun now(): Long
    suspend fun pause(ms: Long)
    /** The phone's page for [ask], open; null when the TV is on no home network. */
    fun phone(ask: PhoneAsk, receive: (Map<String, String>) -> PhoneReply, onEnd: (PhoneEnd) -> Unit): PhonePage?
    /** The Jellyfin the Guard lets the sign-in reach (SignInTarget), null when none. */
    fun target(address: String?)
    fun text(note: Note, vararg values: Any): String
}

/**
 * The first-run wizard (docs/redesign Asistente): its steps and their states, the work each starts and what it saves.
 * Bienvenida (the look), Jellyfin (found on the home network or given, then Quick Connect's code, or the user name and
 * password where it is off), the keys (from the phone, each optional) and Listo. The config is saved the moment the
 * sign-in succeeds, the keys already there kept; until then the one there stays. [again]: Ajustes' Volver a configurar.
 *
 * State changes come through [scope] (the screen's, on the main thread); the phone's page runs its replies on its own
 * thread and hands the state over the same way. Nothing it handles is logged: only states and counts.
 */
class SetupModel(private val host: SetupHost, private val scope: CoroutineScope, val again: Boolean) {
    var step by mutableStateOf(Step.WELCOME)
        private set
    var jellyfin by mutableStateOf<JellyfinState>(JellyfinState.Finding(emptyList(), searching = true))
        private set
    /** The keys' page on the phone while the keys' step shows; [keysLocked] after too many wrong codes. */
    var keysPage by mutableStateOf<PhoneShown?>(null)
        private set
    var keysLocked by mutableStateOf(false)
        private set
    /** The config as saved: the keys' step and Listo read it. */
    var config by mutableStateOf(host.load())
        private set
    /**
     * The config as saved, at once: what the next save builds on. [config] follows it through the scope, a moment later,
     * and the phone's next keys may come before that.
     */
    @Volatile
    private var saved: Config? = config
    /** The keys that came in this run, for their tick. */
    var freshKeys by mutableStateOf<Set<KeyKind>>(emptySet())
        private set
    /** Who signed in, this run, for Listo. */
    var signedIn by mutableStateOf<JellyfinState.SignedIn?>(null)
        private set

    private var work: Job? = null
    private var page: PhonePage? = null
    @Volatile
    private var reached: Reached? = null
    /** Quick Connect is off on the Jellyfin reached: the password is the way in. */
    @Volatile
    private var quickOff = false
    private val failures = AtomicInteger(0)
    @Volatile
    private var typed = ""

    fun now(): Long = host.now()

    /** Bienvenida's Empezar: the Jellyfin step, at what Vesper already has on a run from Ajustes. */
    fun begin() {
        stop()
        step = Step.JELLYFIN
        val current = config
        if (again && current != null) show(JellyfinState.Current(Addresses.hostOf(current.server))) else find()
    }

    /** Looks for Jellyfin on the home network. */
    fun find() {
        stop()
        show(JellyfinState.Finding(emptyList(), searching = true))
        work = scope.launch {
            val found = try {
                host.find()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                emptyList()
            }
            show(JellyfinState.Finding(found, searching = false))
        }
    }

    /** The address typed on the TV, with what was typed last. */
    fun type() {
        stop()
        show(JellyfinState.Typing(typed))
    }

    /** The phone's page for [ask] (the address, or the account's name and password). */
    fun phone(ask: PhoneAsk) {
        stop()
        val opened = open(ask)
        show(JellyfinState.Phone(ask, opened?.let(::shown)))
    }

    /** A Jellyfin found on the home network, at the address it gave. */
    fun pick(server: FoundServer) = connect(server.address)

    /** Reads Jellyfin's public info at [address] (typed, found or on a Problem's Probar otra vez), then Quick Connect. */
    fun connect(address: String) {
        stop()
        typed = address.trim()
        val candidates = Addresses.candidates(address)
        if (candidates.isEmpty()) {
            show(JellyfinState.Problem(address.trim(), Trouble.INVALID))
            return
        }
        show(JellyfinState.Checking(address.trim()))
        work = scope.launch {
            val outcome = runCatching { host.signIn.find(candidates) }
            outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val result = outcome.getOrNull()
            if (result == null) {
                show(JellyfinState.Problem(address.trim(), troubleOf(outcome.exceptionOrNull())))
            } else {
                reach(Reached(result.first, result.second))
            }
        }
    }

    /** Ajustes' run: signs in again to the Jellyfin Vesper already has. */
    fun again() {
        config?.let { connect(it.server) }
    }

    /** Quick Connect again: a new code (after an hour without one approved, or from the password). */
    fun quickConnect() {
        stop()
        val server = reached ?: return find()
        show(JellyfinState.Code(server, code = null, expiresAt = 0L))
        work = scope.launch {
            val end = QuickConnect(host.signIn, server.base, host::now, host::pause).run { state ->
                when (state) {
                    QuickConnect.State.Asking -> show(JellyfinState.Code(server, null, 0L))
                    is QuickConnect.State.Waiting -> show(JellyfinState.Code(server, state.code, state.expiresAt, state.trouble))
                }
            }
            when (end) {
                is QuickConnect.End.SignedIn -> signedIn(server, end.account)
                QuickConnect.End.Off -> {
                    quickOff = true
                    show(JellyfinState.Password(server, quickOff = true, failures = failures.get()))
                }
                is QuickConnect.End.Failed -> show(JellyfinState.Problem(server.base, end.trouble))
                QuickConnect.End.TooLong -> show(JellyfinState.Code(server, null, 0L, expired = true))
            }
        }
    }

    /** The user name and password, on the TV. */
    fun password() {
        stop()
        val server = reached ?: return find()
        show(JellyfinState.Password(server, quickOff, failures.get()))
    }

    /** Signs in with [user] and [password], typed on the TV; [PASSWORD_TRIES] wrong ones at most. */
    fun signIn(user: String, password: String) {
        val server = reached ?: return
        if (failures.get() >= PASSWORD_TRIES || user.isBlank()) return
        stop()
        show(JellyfinState.SigningIn(server))
        work = scope.launch {
            val outcome = runCatching { host.signIn.withPassword(server.base, user.trim(), password) }
            outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            if (outcome.isFailure) {
                show(JellyfinState.Problem(server.base, troubleOf(outcome.exceptionOrNull())))
                return@launch
            }
            val account = outcome.getOrNull()
            if (account == null) {
                show(JellyfinState.Password(server, quickOff, failures.incrementAndGet(), refused = true, user = user.trim()))
            } else {
                signedIn(server, account)
            }
        }
    }

    /** Signed in: Seguir, to the keys. */
    fun keys() {
        stop()
        step = Step.KEYS
        closePage()
        keysLocked = false
        keysPage = open(PhoneAsk.KEYS)?.let(::shown)
    }

    /** The keys' page again, after too many wrong codes. */
    fun keysAgain() = keys()

    /** The keys' Seguir (or Ahora no): Trakt's account. */
    fun toTrakt() {
        closePage()
        keysPage = null
        step = Step.TRAKT
    }

    /** Trakt's Seguir (or Ahora no): the phone. */
    fun toPhone() {
        step = Step.PHONE
    }

    /** The phone's Seguir (or Ahora no): Listo. */
    fun toDone() {
        step = Step.DONE
    }

    /** What Back does: the state or step before, or the wizard's end ([Back.CLOSE]) or Android's ([Back.LEAVE]). */
    fun back(): Back {
        when (step) {
            Step.WELCOME -> return if (again) Back.CLOSE else Back.LEAVE
            Step.DONE -> step = Step.PHONE
            Step.PHONE -> step = Step.TRAKT
            Step.TRAKT -> keys()
            Step.KEYS -> {
                closePage()
                keysPage = null
                step = Step.JELLYFIN
                val done = signedIn
                if (done != null) show(done) else begin()
            }
            Step.JELLYFIN -> when (val state = jellyfin) {
                is JellyfinState.Finding -> {
                    val current = config
                    if (again && current != null) {
                        stop()
                        show(JellyfinState.Current(Addresses.hostOf(current.server)))
                    } else {
                        stop()
                        step = Step.WELCOME
                    }
                }
                is JellyfinState.Current -> step = Step.WELCOME
                is JellyfinState.Typing, is JellyfinState.Problem, is JellyfinState.Checking, is JellyfinState.Code ->
                    if (again && config != null && state !is JellyfinState.Typing) begin() else find()
                is JellyfinState.Phone -> if (state.ask == PhoneAsk.ACCOUNT) password() else find()
                is JellyfinState.Password -> if (state.quickOff) find() else quickConnect()
                is JellyfinState.SigningIn -> password()
                is JellyfinState.SignedIn -> Unit
            }
        }
        return Back.HANDLED
    }

    enum class Back { HANDLED, CLOSE, LEAVE }

    /**
     * The shots' invented states (src/test's shots/SetupShots.kt): a step, the Jellyfin step's state, the keys' page and
     * who signed in, as a run would have left them. The app never calls it.
     */
    internal fun preset(step: Step, jellyfin: JellyfinState? = null, keysPage: PhoneShown? = null, keysLocked: Boolean = false,
                        freshKeys: Set<KeyKind> = emptySet(), signedIn: JellyfinState.SignedIn? = null) {
        stop()
        this.step = step
        jellyfin?.let { this.jellyfin = it }
        this.keysPage = keysPage
        this.keysLocked = keysLocked
        this.freshKeys = freshKeys
        this.signedIn = signedIn
    }

    /** The wizard closes: its work stops, its page closes, and the Guard lets no sign-in through any more. */
    fun close() {
        stop()
        closePage()
        host.target(null)
    }

    /** The work under way stops: a new state takes over. */
    private fun stop() {
        work?.cancel()
        work = null
    }

    private fun reach(server: Reached) {
        reached = server
        host.target(server.base)
        quickConnect()
    }

    /** Saves the config with the token: the keys already there kept, the device as [SetupHost.identity] says. */
    private fun signedIn(server: Reached, account: Account): Boolean {
        val identity = host.identity
        val kept = saved
        val made = Config(server = server.base, token = account.token, deviceId = identity.deviceId, client = identity.client,
            device = identity.device, version = identity.version, tmdbKey = kept?.tmdbKey, geminiKey = kept?.geminiKey,
            traktClientId = kept?.traktClientId)
        if (!host.save(made)) {
            scope.launch { show(JellyfinState.Problem(server.base, Trouble.SERVER)) }
            return false
        }
        saved = made
        failures.set(0)
        val done = JellyfinState.SignedIn(server, account.userName)
        scope.launch {
            config = made
            signedIn = done
            show(done)
        }
        return true
    }

    private fun open(ask: PhoneAsk): PhonePage? {
        closePage()
        val opened = host.phone(ask, receive = { values -> received(ask, values) }, onEnd = { why ->
            if (why == PhoneEnd.LOCKED || why == PhoneEnd.SPENT) scope.launch { locked(ask) }
        })
        page = opened
        return opened
    }

    private fun locked(ask: PhoneAsk) {
        if (ask == PhoneAsk.KEYS) {
            if (step == Step.KEYS) {
                keysPage = null
                keysLocked = true
            }
            return
        }
        val state = jellyfin
        if (state is JellyfinState.Phone && state.ask == ask) show(JellyfinState.Phone(ask, null, locked = true))
    }

    /** What the phone sent with the right code, on the page's thread: checked here, the phone told the outcome. */
    private fun received(ask: PhoneAsk, values: Map<String, String>): PhoneReply = when (ask) {
        PhoneAsk.ADDRESS -> {
            val address = values["address"].orEmpty()
            val candidates = Addresses.candidates(address)
            if (candidates.isEmpty()) {
                PhoneReply.Refused(host.text(Note.INVALID))
            } else {
                val outcome = runBlocking { runCatching { host.signIn.find(candidates) } }
                val found = outcome.getOrNull()
                if (found == null) {
                    PhoneReply.Refused(host.text(Note.of(troubleOf(outcome.exceptionOrNull()))))
                } else {
                    typed = address.trim()
                    scope.launch { reach(Reached(found.first, found.second)) }
                    PhoneReply.Taken(host.text(Note.TAKEN_ADDRESS))
                }
            }
        }
        PhoneAsk.ACCOUNT -> {
            val server = reached
            val user = values["user"].orEmpty().trim()
            when {
                server == null -> PhoneReply.Refused(host.text(Note.SERVER))
                failures.get() >= PASSWORD_TRIES -> PhoneReply.Refused(host.text(Note.NO_MORE_TRIES))
                user.isEmpty() -> PhoneReply.Refused(host.text(Note.WRONG_PASSWORD))
                else -> {
                    val outcome = runBlocking { runCatching { host.signIn.withPassword(server.base, user, values["password"].orEmpty()) } }
                    val account = outcome.getOrNull()
                    when {
                        outcome.isFailure -> PhoneReply.Refused(host.text(Note.of(troubleOf(outcome.exceptionOrNull()))))
                        account == null -> {
                            val count = failures.incrementAndGet()
                            when {
                                count >= PASSWORD_TRIES -> {
                                    scope.launch { show(JellyfinState.Password(server, quickOff, count, refused = true, user = user)) }
                                    PhoneReply.Refused(host.text(Note.NO_MORE_TRIES))
                                }
                                count == PASSWORD_TRIES - 1 -> PhoneReply.Refused(host.text(Note.LAST_TRY))
                                else -> PhoneReply.Refused(host.text(Note.WRONG_PASSWORD))
                            }
                        }
                        signedIn(server, account) -> PhoneReply.Taken(host.text(Note.TAKEN_ACCOUNT, account.userName))
                        else -> PhoneReply.Refused(host.text(Note.NOT_SAVED))
                    }
                }
            }
        }
        PhoneAsk.KEYS -> {
            val given = KeyKind.entries.associateWith { KeyKind.clean(values[it.field].orEmpty()) }.filterValues { it.isNotEmpty() }
            val wrong = given.entries.firstOrNull { (kind, value) -> !kind.fits(value) }?.key
            // OpenSubtitles' account, both or neither, and only with its key (given now, or kept)
            val user = values[SubsAccount.USER].orEmpty().trim()
            val password = values[SubsAccount.PASSWORD].orEmpty()
            val account = SubsAccount.problem(user, password)
            val base = saved
            when {
                wrong != null -> PhoneReply.Refused(host.text(Note.bad(wrong)))
                account != null -> PhoneReply.Refused(host.text(account))
                user.isNotEmpty() && KeyKind.OPENSUBTITLES !in given && base?.openSubtitlesKey == null ->
                    PhoneReply.Refused(host.text(Note.SUBS_NO_KEY))
                base == null -> PhoneReply.Refused(host.text(Note.NOT_SAVED))
                else -> {
                    val keyed = KeyKind.into(base, given)
                    val made = if (user.isEmpty()) keyed else keyed.copy(openSubtitlesUser = user, openSubtitlesPassword = password)
                    if (host.save(made)) {
                        saved = made
                        scope.launch {
                            config = made
                            freshKeys = freshKeys + given.keys + (if (user.isEmpty()) emptySet() else setOf(KeyKind.OPENSUBTITLES))
                        }
                        PhoneReply.Taken(host.text(Note.TAKEN_KEYS))
                    } else {
                        PhoneReply.Refused(host.text(Note.NOT_SAVED))
                    }
                }
            }
        }
    }

    /** Shows [state]; a phone page open for another state closes. */
    private fun show(state: JellyfinState) {
        if (state !is JellyfinState.Phone) closePage()
        jellyfin = state
    }

    private fun closePage() {
        page?.close()
        page = null
    }

    private fun shown(page: PhonePage): PhoneShown? {
        val url = page.url ?: return null
        val address = page.address ?: return null
        return PhoneShown(url, address, page.code)
    }

    private fun troubleOf(failed: Throwable?): Trouble = when {
        !host.online() -> Trouble.OFFLINE
        failed is SignInException -> failed.trouble
        failed != null -> SignInClient.troubleOf(failed)
        else -> Trouble.NOT_FOUND
    }

    companion object {
        /**
         * Wrong passwords Vesper tries before it stops: Jellyfin locks a user after three wrong ones in a row by default
         * (five for an administrator), counting the phone's and any other device's, and only an administrator can unlock it.
         */
        const val PASSWORD_TRIES = 2
    }
}
