package com.vesper.tv.shots

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.R
import com.vesper.tv.dev.Config
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.setup.Account
import com.vesper.tv.setup.FoundServer
import com.vesper.tv.setup.Identity
import com.vesper.tv.setup.JellyfinSignIn
import com.vesper.tv.setup.JellyfinState
import com.vesper.tv.setup.KeyKind
import com.vesper.tv.setup.Note
import com.vesper.tv.setup.PhoneAsk
import com.vesper.tv.setup.PhoneEnd
import com.vesper.tv.setup.PhonePage
import com.vesper.tv.setup.PhoneReply
import com.vesper.tv.setup.PhoneShown
import com.vesper.tv.setup.PhoneWords
import com.vesper.tv.setup.PublicInfo
import com.vesper.tv.setup.QuickCode
import com.vesper.tv.setup.QuickConnect
import com.vesper.tv.setup.Reached
import com.vesper.tv.setup.SetupContent
import com.vesper.tv.setup.SetupHost
import com.vesper.tv.setup.SetupModel
import com.vesper.tv.setup.Step
import com.vesper.tv.setup.Trouble
import com.vesper.tv.ui.AjustesScreen
import kotlinx.coroutines.awaitCancellation
import java.io.File

/**
 * The first-run wizard in the shots (setup/): each state as a run would leave it, drawn by the app's own content
 * (SetupContent) with a TV that asks nothing of anyone: its searches and waits never end, its pages never open. Every
 * name, address, code and key is invented.
 */
internal object SetupShots {
    enum class Case { WELCOME, SEARCHING, FOUND, NONE, TYPING, PROBLEM, CODE, PASSWORD, PHONE, SIGNED_IN, KEYS, DONE, CURRENT }

    private const val SERVER_ID = "0f3c1a2b4d5e6f708192a3b4c5d6e7f8"
    private val reached = Reached("https://jellyfin.example.org", PublicInfo(SERVER_ID, "Jellyfin de casa", "10.11.5"))
    private val found = listOf(
        FoundServer(SERVER_ID, "Jellyfin de casa", "http://192.168.1.50:8096"),
        FoundServer("9a8b7c6d5e4f30211203f4e5d6c7b8a9", "", "http://192.168.1.62:8096"),
    )
    private val addressPage = PhoneShown("http://192.168.1.31:8095/?code=482915", "http://192.168.1.31:8095", "482915")
    private val keysPage = PhoneShown("http://192.168.1.31:8097/?code=730264", "http://192.168.1.31:8097", "730264")
    /** The shots' clock: a code shows 9 of its 10 minutes left. */
    private const val NOW = 1_000_000L

    /** A config as the wizard saves it, with the keys [keys] has. */
    fun config(vararg keys: KeyKind) = Config("https://jellyfin.example.org", "0123456789abcdef0123456789abcdef",
        "fedcba9876543210fedcba9876543210", Identity.CLIENT, "Salón", "0.1.0",
        tmdbKey = if (KeyKind.TMDB in keys) "0123456789abcdef0123456789abcdef" else null,
        geminiKey = if (KeyKind.GEMINI in keys) "AIzaSyInvented_key-for-the-shots00000" else null,
        traktClientId = if (KeyKind.TRAKT in keys) "0123456789abcdef".repeat(4) else null)

    @Composable
    fun Wizard(case: Case) {
        val scope = rememberCoroutineScope()
        val model = remember {
            val saved = when (case) {
                Case.KEYS -> config(KeyKind.TMDB)
                Case.DONE -> config(KeyKind.TMDB, KeyKind.GEMINI)
                Case.CURRENT -> config(KeyKind.TMDB, KeyKind.GEMINI, KeyKind.TRAKT)
                else -> null
            }
            SetupModel(QuietTv(saved), scope, again = case == Case.CURRENT).apply { preset(case, this) }
        }
        if (case == Case.PHONE) {
            val context = LocalContext.current
            remember { phonePages(context) }
        }
        SetupContent(model, onLook = {}, onDone = {}, onCancel = {})
    }

    /**
     * The phone's pages as the TV serves them, beside the shots (asistente-movil-*.html), to be seen at a phone's width:
     * the address's form as the QR code opens it, the account's after a refused password, the keys', the thanks and the
     * closed page.
     */
    private fun phonePages(context: Context) {
        val words = PhoneWords.of(context)
        val pages = mapOf(
            "direccion" to words.formPage(PhoneAsk.ADDRESS, prefilled = addressPage.code),
            "cuenta" to words.formPage(PhoneAsk.ACCOUNT, note = context.getString(R.string.setup_note_last_try),
                kept = mapOf("user" to "alba"), prefilled = addressPage.code),
            "claves" to words.formPage(PhoneAsk.KEYS, prefilled = keysPage.code),
            "gracias" to words.donePage(context.getString(R.string.setup_note_taken_account, "Alba")),
            "cerrada" to words.closedPage(),
        )
        for ((name, html) in pages) File(Options.dir, "asistente-movil-$name.html").writeText(html)
    }

    private fun preset(case: Case, model: SetupModel) {
        val signed = JellyfinState.SignedIn(reached, "Alba")
        when (case) {
            Case.WELCOME -> model.preset(Step.WELCOME)
            Case.SEARCHING -> model.preset(Step.JELLYFIN, JellyfinState.Finding(emptyList(), searching = true))
            Case.FOUND -> model.preset(Step.JELLYFIN, JellyfinState.Finding(found, searching = false))
            Case.NONE -> model.preset(Step.JELLYFIN, JellyfinState.Finding(emptyList(), searching = false))
            Case.TYPING -> model.preset(Step.JELLYFIN, JellyfinState.Typing("jellyfin.example.org"))
            Case.PROBLEM -> model.preset(Step.JELLYFIN, JellyfinState.Problem("jellyfin.example.org", Trouble.NOT_FOUND))
            Case.CODE -> model.preset(Step.JELLYFIN, JellyfinState.Code(reached, "482915", NOW + QuickConnect.CODE_LIFE_MS - 30_000L))
            Case.PASSWORD -> model.preset(Step.JELLYFIN,
                JellyfinState.Password(reached, quickOff = true, failures = 1, refused = true, user = "alba"))
            Case.PHONE -> model.preset(Step.JELLYFIN, JellyfinState.Phone(PhoneAsk.ADDRESS, addressPage))
            Case.SIGNED_IN -> model.preset(Step.JELLYFIN, signed, signedIn = signed)
            Case.KEYS -> model.preset(Step.KEYS, keysPage = keysPage, freshKeys = setOf(KeyKind.TMDB), signedIn = signed)
            Case.DONE -> model.preset(Step.DONE, signedIn = signed)
            Case.CURRENT -> model.preset(Step.JELLYFIN, JellyfinState.Current("jellyfin.example.org"))
        }
    }

    /**
     * Ajustes › Configuración with a config saved (TMDb's and Gemini's keys, no Trakt), and Volver a configurar's question.
     * The config file goes as the screen does.
     */
    @Composable
    fun Ajustes() {
        val context = LocalContext.current
        remember {
            Device.standIn(context)
            ConfigStore.save(context, config(KeyKind.TMDB, KeyKind.GEMINI))
        }
        DisposableEffect(Unit) { onDispose { ConfigStore.file(context).delete() } }
        AjustesScreen(onLook = {}, onPlace = { false }, onBack = {}, onSetup = {})
    }

    /** A TV that asks nothing: its searches and Jellyfin's answers never come, its phone page never opens. */
    private class QuietTv(private val saved: Config?) : SetupHost {
        override val signIn: JellyfinSignIn = object : JellyfinSignIn {
            override suspend fun find(candidates: List<String>): Pair<String, PublicInfo> = awaitCancellation()
            override suspend fun initiate(base: String): QuickCode? = awaitCancellation()
            override suspend fun approved(base: String, secret: String): Boolean? = awaitCancellation()
            override suspend fun withQuickConnect(base: String, secret: String): Account = awaitCancellation()
            override suspend fun withPassword(base: String, user: String, password: String): Account? = awaitCancellation()
        }
        override val identity = Identity(Identity.CLIENT, "Salón", "fedcba9876543210fedcba9876543210", "0.1.0")
        override suspend fun find(): List<FoundServer> = awaitCancellation()
        override fun online() = true
        override fun load() = saved
        override fun save(config: Config) = true
        override fun now() = NOW
        override suspend fun pause(ms: Long) = awaitCancellation()
        override fun phone(ask: PhoneAsk, receive: (Map<String, String>) -> PhoneReply, onEnd: (PhoneEnd) -> Unit): PhonePage? = null
        override fun target(address: String?) = Unit
        override fun text(note: Note, vararg values: Any) = note.name
    }
}
