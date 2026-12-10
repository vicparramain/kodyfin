package com.vesper.tv.setup

import com.vesper.tv.dev.Config
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/**
 * The wizard's steps against a fake TV and a fake Jellyfin: found and signed in with Quick Connect, the password where it
 * is off (two wrong ones at most, the phone's counted), the phone's address and keys, a run from Ajustes that keeps the
 * keys, Back, and the end. Its work runs on a queue the test drains, as the TV's main thread runs it. Invented values.
 */
class SetupModelTest {
    /** The main thread's queue: what the model launches runs when the test drains it. */
    private class Queue : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun drain() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private class FakeSignIn : JellyfinSignIn {
        var quickOn = true
        var findFails: Trouble? = null
        val asked = mutableListOf<String>()
        var polls = 0

        override suspend fun find(candidates: List<String>): Pair<String, PublicInfo> {
            asked += "find"
            findFails?.let { throw SignInException(it) }
            return candidates.first() to PublicInfo(SERVER_ID, "Jellyfin de prueba", "10.11.5")
        }

        override suspend fun initiate(base: String): QuickCode? {
            asked += "initiate"
            return if (quickOn) QuickCode("secret", "482915") else null
        }

        override suspend fun approved(base: String, secret: String): Boolean {
            polls++
            return true
        }

        override suspend fun withQuickConnect(base: String, secret: String) = Account(TOKEN, "Alba", USER_ID)

        override suspend fun withPassword(base: String, user: String, password: String): Account? {
            asked += "password"
            return if (user == "alba" && password == "contraseña-inventada") Account(TOKEN_2, "alba", USER_ID) else null
        }
    }

    private class FakeHost(override val signIn: FakeSignIn, var stored: Config? = null) : SetupHost {
        override val identity = Identity("Vesper", "Salón", DEVICE_ID, "0.1.0")
        var found = listOf(FoundServer(SERVER_ID, "Jellyfin de prueba", "http://192.168.1.50:8096"))
        var online = true
        var saving = true
        /** Quick Connect's waits hold until cancelled: the code stays on show. */
        var holding = false
        var clock = 0L
        val saves = mutableListOf<Config>()
        val targets = mutableListOf<String?>()
        var asked: PhoneAsk? = null
        var receive: ((Map<String, String>) -> PhoneReply)? = null
        var onEnd: ((PhoneEnd) -> Unit)? = null

        override suspend fun find() = found
        override fun online() = online
        override fun load() = stored
        override fun save(config: Config): Boolean {
            if (!saving) return false
            saves += config
            stored = config
            return true
        }

        override fun now() = clock
        override suspend fun pause(ms: Long) {
            if (holding) awaitCancellation()
            clock += ms
        }

        override fun phone(ask: PhoneAsk, receive: (Map<String, String>) -> PhoneReply, onEnd: (PhoneEnd) -> Unit): PhonePage? {
            asked = ask
            this.receive = receive
            this.onEnd = onEnd
            return null
        }

        override fun target(address: String?) {
            targets += address
        }

        override fun text(note: Note, vararg values: Any) = note.name + values.joinToString("") { " $it" }
    }

    private val queue = Queue()
    private val scope = CoroutineScope(SupervisorJob() + queue)
    private val signIn = FakeSignIn()

    private fun model(host: FakeHost, again: Boolean = false) = SetupModel(host, scope, again)

    /** Runs [action], then what it launched, as the TV's main thread would. */
    private fun <T> act(action: () -> T): T = action().also { queue.drain() }

    @Test
    fun aFirstRunFindsJellyfinAndSignsInWithQuickConnect() {
        val host = FakeHost(signIn)
        val model = model(host)
        assertEquals(Step.WELCOME, model.step)
        act { model.begin() }
        assertEquals(Step.JELLYFIN, model.step)
        assertEquals(JellyfinState.Finding(host.found, searching = false), model.jellyfin)
        act { model.pick(host.found.single()) }
        val signed = model.jellyfin as JellyfinState.SignedIn
        assertEquals("Alba", signed.user)
        assertEquals(signed, model.signedIn)
        // The config the computer writes, with this TV's identity and the new token
        val saved = host.saves.single()
        assertEquals("http://192.168.1.50:8096", saved.server)
        assertEquals(TOKEN, saved.token)
        assertEquals(DEVICE_ID, saved.deviceId)
        assertEquals("Vesper", saved.client)
        assertEquals("Salón", saved.device)
        assertEquals(saved, model.config)
        // The Guard let the sign-in reach that Jellyfin alone
        assertEquals(listOf<String?>("http://192.168.1.50:8096"), host.targets)
        act { model.keys() }
        assertEquals(Step.KEYS, model.step)
        assertEquals(PhoneAsk.KEYS, host.asked)
        act { model.toTrakt() }
        assertEquals(Step.TRAKT, model.step)
        act { model.toPhone() }
        assertEquals(Step.PHONE, model.step)
        act { model.toDone() }
        assertEquals(Step.DONE, model.step)
        // Back walks them again: the phone, Trakt, the keys (their page open once more)
        act { model.back() }
        assertEquals(Step.PHONE, model.step)
        act { model.back() }
        assertEquals(Step.TRAKT, model.step)
        act { model.back() }
        assertEquals(Step.KEYS, model.step)
        assertEquals(PhoneAsk.KEYS, host.asked)
        model.close()
        assertNull(host.targets.last())
    }

    @Test
    fun theCodeWaitsOnShowAndClosingStopsIt() {
        val host = FakeHost(signIn).apply { holding = true }
        val model = model(host)
        act { model.connect("192.168.1.50:8096") }
        val code = model.jellyfin as JellyfinState.Code
        assertEquals("482915", code.code)
        assertEquals(QuickConnect.CODE_LIFE_MS, code.expiresAt)
        act { model.close() }
        host.holding = false
        queue.drain()
        assertEquals(0, signIn.polls)
        assertTrue(host.saves.isEmpty())
        assertNull(host.targets.last())
    }

    @Test
    fun quickConnectOffTakesThePasswordAndTwoWrongOnesStop() {
        signIn.quickOn = false
        val host = FakeHost(signIn)
        val model = model(host)
        act { model.connect("media.example.net") }
        assertEquals(JellyfinState.Password(model.reachedForTest(), quickOff = true, failures = 0), model.jellyfin)
        act { model.signIn("alba", "otra") }
        var state = model.jellyfin as JellyfinState.Password
        assertEquals(1, state.failures)
        assertTrue(state.refused)
        assertEquals("alba", state.user)
        act { model.signIn("alba", "otra más") }
        state = model.jellyfin as JellyfinState.Password
        assertTrue(state.locked)
        // No third try from Vesper, not even the right one: Jellyfin would lock the account
        act { model.signIn("alba", "contraseña-inventada") }
        assertEquals(2, signIn.asked.count { it == "password" })
        assertTrue(host.saves.isEmpty())
    }

    @Test
    fun theRightPasswordSignsIn() {
        signIn.quickOn = false
        val host = FakeHost(signIn)
        val model = model(host)
        act { model.connect("media.example.net") }
        act { model.signIn(" alba ", "contraseña-inventada") }
        assertEquals("alba", (model.jellyfin as JellyfinState.SignedIn).user)
        assertEquals(TOKEN_2, host.saves.single().token)
        assertEquals("https://media.example.net", host.saves.single().server)
    }

    @Test
    fun aRunFromAjustesOffersTheJellyfinThereAndKeepsTheKeys() {
        val before = Config("https://media.example.net", "an older token", "a dev computer's id", "kodyfin-dev", "kodyfin dev computer",
            "0.1.0", tmdbKey = TMDB, geminiKey = GEMINI)
        val host = FakeHost(signIn, before)
        val model = model(host, again = true)
        act { model.begin() }
        assertEquals(JellyfinState.Current("media.example.net"), model.jellyfin)
        act { model.again() }
        val saved = host.saves.single()
        assertEquals(before.server, saved.server)
        assertEquals(TOKEN, saved.token)
        assertEquals(DEVICE_ID, saved.deviceId)
        assertEquals("Vesper", saved.client)
        assertEquals(TMDB, saved.tmdbKey)
        assertEquals(GEMINI, saved.geminiKey)
        assertNull(saved.traktClientId)
    }

    @Test
    fun theKeysFromThePhoneAreSavedAsTheyCome() {
        val before = Config("https://media.example.net", TOKEN, DEVICE_ID, "Vesper", "Salón", "0.1.0")
        val host = FakeHost(signIn, before)
        val model = model(host, again = true)
        act { model.keys() }
        val receive = host.receive!!
        assertEquals(PhoneReply.Taken("TAKEN_KEYS"), receive(mapOf("tmdb" to " \"$TMDB\" ", "gemini" to "", "trakt" to "")))
        queue.drain()
        assertEquals(TMDB, host.stored?.tmdbKey)
        assertEquals(setOf(KeyKind.TMDB), model.freshKeys)
        assertEquals(TMDB, model.config?.tmdbKey)
        // A key of the wrong form: said so, nothing saved
        assertEquals(PhoneReply.Refused("BAD_GEMINI"), receive(mapOf("gemini" to "AIza short", "trakt" to TRAKT)))
        assertEquals(1, host.saves.size)
        // Two sendings close together: the second keeps the first's key, whatever the screen has caught up with
        receive(mapOf("gemini" to GEMINI))
        receive(mapOf("trakt" to TRAKT))
        queue.drain()
        assertEquals(Triple(TMDB, GEMINI, TRAKT), host.stored!!.let { Triple(it.tmdbKey, it.geminiKey, it.traktClientId) })
        assertEquals(setOf(KeyKind.TMDB, KeyKind.GEMINI, KeyKind.TRAKT), model.freshKeys)
        assertEquals(TOKEN, host.stored?.token)
    }

    @Test
    fun openSubtitlesComesWithItsAccount() {
        val before = Config("https://media.example.net", TOKEN, DEVICE_ID, "Vesper", "Salón", "0.1.0")
        val host = FakeHost(signIn, before)
        val model = model(host, again = true)
        act { model.keys() }
        val receive = host.receive!!
        // An account with no key, given or kept: said so, nothing saved
        assertEquals(PhoneReply.Refused("SUBS_NO_KEY"), receive(mapOf(SubsAccount.USER to "noa-vidal", SubsAccount.PASSWORD to "inventada")))
        // An email for the name, or a name without its password
        assertEquals(PhoneReply.Refused("SUBS_EMAIL"), receive(mapOf("opensubtitles" to SUBS, SubsAccount.USER to "noa@correo.example",
            SubsAccount.PASSWORD to "inventada")))
        assertEquals(PhoneReply.Refused("SUBS_HALF"), receive(mapOf("opensubtitles" to SUBS, SubsAccount.USER to "noa-vidal")))
        assertEquals(PhoneReply.Refused("BAD_OPENSUBTITLES"), receive(mapOf("opensubtitles" to SUBS.drop(2))))
        assertTrue(host.saves.isEmpty())
        // The key and the account together
        assertEquals(PhoneReply.Taken("TAKEN_KEYS"), receive(mapOf("opensubtitles" to SUBS, SubsAccount.USER to " noa-vidal ",
            SubsAccount.PASSWORD to "inventada")))
        queue.drain()
        assertEquals(Triple(SUBS, "noa-vidal", "inventada"),
            host.stored!!.let { Triple(it.openSubtitlesKey, it.openSubtitlesUser, it.openSubtitlesPassword) })
        assertEquals(setOf(KeyKind.OPENSUBTITLES), model.freshKeys)
        // Another account later, the key kept
        receive(mapOf(SubsAccount.USER to "alba-r", SubsAccount.PASSWORD to "otra inventada"))
        queue.drain()
        assertEquals(Triple(SUBS, "alba-r", "otra inventada"),
            host.stored!!.let { Triple(it.openSubtitlesKey, it.openSubtitlesUser, it.openSubtitlesPassword) })
    }

    @Test
    fun theAddressFromThePhone() {
        val host = FakeHost(signIn)
        val model = model(host)
        act { model.phone(PhoneAsk.ADDRESS) }
        assertEquals(JellyfinState.Phone(PhoneAsk.ADDRESS, null), model.jellyfin)
        val receive = host.receive!!
        assertEquals(PhoneReply.Refused("INVALID"), receive(mapOf("address" to "jelly fin")))
        signIn.findFails = Trouble.NOT_JELLYFIN
        assertEquals(PhoneReply.Refused("NOT_JELLYFIN"), receive(mapOf("address" to "media.example.net")))
        signIn.findFails = null
        assertEquals(PhoneReply.Taken("TAKEN_ADDRESS"), receive(mapOf("address" to "media.example.net")))
        queue.drain()
        assertTrue(model.jellyfin is JellyfinState.SignedIn)
        assertEquals("https://media.example.net", host.saves.single().server)
    }

    @Test
    fun theAccountFromThePhoneSharesTheTwoTries() {
        signIn.quickOn = false
        val host = FakeHost(signIn)
        val model = model(host)
        act { model.connect("media.example.net") }
        act { model.phone(PhoneAsk.ACCOUNT) }
        val receive = host.receive!!
        assertEquals(PhoneReply.Refused("LAST_TRY"), receive(mapOf("user" to "alba", "password" to "otra")))
        queue.drain()
        act { model.password() }
        act { model.signIn("alba", "otra más") }
        assertTrue((model.jellyfin as JellyfinState.Password).locked)
        assertEquals(PhoneReply.Refused("NO_MORE_TRIES"), receive(mapOf("user" to "alba", "password" to "contraseña-inventada")))
        assertEquals(2, signIn.asked.count { it == "password" })
    }

    @Test
    fun theAccountFromThePhoneSignsIn() {
        signIn.quickOn = false
        val host = FakeHost(signIn)
        val model = model(host)
        act { model.connect("media.example.net") }
        act { model.phone(PhoneAsk.ACCOUNT) }
        assertEquals(PhoneReply.Taken("TAKEN_ACCOUNT alba"), host.receive!!(mapOf("user" to "alba", "password" to "contraseña-inventada")))
        queue.drain()
        assertEquals("alba", (model.jellyfin as JellyfinState.SignedIn).user)
    }

    @Test
    fun whatGoesWrongSaysWhy() {
        val host = FakeHost(signIn)
        val model = model(host)
        act { model.connect("jelly fin") }
        assertEquals(JellyfinState.Problem("jelly fin", Trouble.INVALID), model.jellyfin)
        assertEquals(listOf<String>(), signIn.asked)
        signIn.findFails = Trouble.NOT_JELLYFIN
        act { model.connect("media.example.net") }
        assertEquals(JellyfinState.Problem("media.example.net", Trouble.NOT_JELLYFIN), model.jellyfin)
        host.online = false
        act { model.connect("media.example.net") }
        assertEquals(JellyfinState.Problem("media.example.net", Trouble.OFFLINE), model.jellyfin)
    }

    @Test
    fun aConfigThatCannotBeSavedIsAProblem() {
        val host = FakeHost(signIn).apply { saving = false }
        val model = model(host)
        act { model.connect("192.168.1.50:8096") }
        assertEquals(Trouble.SERVER, (model.jellyfin as JellyfinState.Problem).trouble)
        assertNull(model.signedIn)
    }

    @Test
    fun backGoesAStateBack() {
        val host = FakeHost(signIn).apply { holding = true }
        val model = model(host)
        assertEquals(SetupModel.Back.LEAVE, model.back())
        act { model.begin() }
        assertEquals(SetupModel.Back.HANDLED, act { model.back() })
        assertEquals(Step.WELCOME, model.step)
        act { model.begin() }
        act { model.connect("192.168.1.50:8096") }
        assertTrue(model.jellyfin is JellyfinState.Code)
        act { model.password() }
        assertEquals(JellyfinState.Password::class, model.jellyfin::class)
        act { model.back() }
        assertTrue(model.jellyfin is JellyfinState.Code)
        act { model.back() }
        assertTrue(model.jellyfin is JellyfinState.Finding)
        // From Ajustes, Back on Bienvenida closes the wizard
        val again = model(FakeHost(FakeSignIn(), Config("https://media.example.net", TOKEN, DEVICE_ID, "Vesper", "Salón", "0.1.0")),
            again = true)
        assertEquals(SetupModel.Back.CLOSE, again.back())
        model.close()
    }

    /** The Jellyfin a Password state names, as the model reached it (the fake's answer at the address given). */
    private fun SetupModel.reachedForTest() = (jellyfin as JellyfinState.Password).server

    private companion object {
        const val SERVER_ID = "0f3c1a2b4d5e6f708192a3b4c5d6e7f8"
        const val TOKEN = "a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5"
        const val TOKEN_2 = "b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6"
        const val USER_ID = "4f1c2d3e4a5b4c6d8e9f0a1b2c3d4e5f"
        const val DEVICE_ID = "fedcba9876543210fedcba9876543210"
        const val TMDB = "0123456789abcdef0123456789abcdef"
        const val GEMINI = "AIzaSyInvented_key-for-the-tests000000"
        val TRAKT = "0123456789abcdef".repeat(4)
        const val SUBS = "InventedKey0123456789abcdEFGHijk"
    }
}
