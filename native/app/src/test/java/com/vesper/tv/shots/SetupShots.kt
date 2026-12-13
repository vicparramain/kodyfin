package com.vesper.tv.shots

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.R
import com.vesper.tv.VesperApp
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
import com.vesper.tv.trakt.TraktAccount
import com.vesper.tv.trakt.TraktFiles
import com.vesper.tv.trakt.TraktSignIn
import com.vesper.tv.phone.PhoneService
import com.vesper.tv.phone.PhoneState
import com.vesper.tv.ui.AjustesScreen
import kotlinx.coroutines.awaitCancellation
import java.io.File

/**
 * The first-run wizard in the shots (setup/): each state as a run would leave it, drawn by the app's own content
 * (SetupContent) with a TV that asks nothing of anyone: its searches and waits never end, its pages never open. Every
 * name, address, code and key is invented.
 */
internal object SetupShots {
    enum class Case {
        WELCOME, SEARCHING, FOUND, NONE, TYPING, PROBLEM, CODE, PASSWORD, PHONE, SIGNED_IN, KEYS, TRAKT, TRAKT_SYNC, PAIR, DONE,
        CURRENT, CHECKING, ASKING, EXPIRED, LOCKED, KEYS_AWAY, NO_APP,
    }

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
        traktClientId = if (KeyKind.TRAKT in keys) "0123456789abcdef".repeat(4) else null,
        openSubtitlesKey = if (KeyKind.OPENSUBTITLES in keys) "InventedKey0123456789abcdEFGHijk" else null,
        openSubtitlesUser = if (KeyKind.OPENSUBTITLES in keys) "noa-vidal" else null,
        openSubtitlesPassword = if (KeyKind.OPENSUBTITLES in keys) "una contraseña inventada" else null)

    @Composable
    fun Wizard(case: Case) {
        val scope = rememberCoroutineScope()
        val model = remember {
            val saved = when (case) {
                Case.KEYS -> config(KeyKind.TMDB, KeyKind.OPENSUBTITLES)
                Case.TRAKT, Case.TRAKT_SYNC, Case.PAIR -> config(KeyKind.TMDB, KeyKind.GEMINI, KeyKind.TRAKT)
                Case.DONE, Case.NO_APP -> config(KeyKind.TMDB, KeyKind.GEMINI)
                Case.KEYS_AWAY -> config()
                Case.CURRENT -> config(KeyKind.TMDB, KeyKind.GEMINI, KeyKind.TRAKT)
                else -> null
            }
            SetupModel(QuietTv(saved), scope, again = case == Case.CURRENT).apply { preset(case, this) }
        }
        if (case == Case.PHONE) {
            val context = LocalContext.current
            remember { phonePages(context) }
        }
        val context = LocalContext.current
        remember { standIns(context, case) }
        // Opened again from Ajustes: over the artwork Ajustes lay on, as Inicio's hero left it
        if (case == Case.CURRENT) UnderArt()
        DisposableEffect(Unit) { onDispose { if (case == Case.PAIR) PhoneService.standIn(null) } }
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

    /**
     * Trakt with an invented Client ID, and Conectar's code already come (no request): no account yet, or one connected with
     * the sync still off; Vesper en el móvil's page as if open at home, its code invented, no phone paired yet.
     */
    private fun standIns(context: Context, case: Case) {
        val trakt = VesperApp.of(context).trakt
        when (case) {
            Case.TRAKT -> {
                trakt.standIn("client-id-inventado")
                trakt.standInSignIn(TraktSignIn.Code("7F3K9QX2", "trakt.tv/activate", 0L, 600_000L))
            }
            Case.TRAKT_SYNC -> {
                val now = System.currentTimeMillis() / 1000
                trakt.session.write(TraktAccount("t0k3n-inventado", "r3fr3sh-inventado", now, now + 7 * 86_400L,
                    user = "Noa Vidal", username = "noa-vidal"))
                TraktFiles.setSync(trakt.folder, false)
                trakt.standIn("client-id-inventado")
            }
            Case.PAIR -> PhoneService.standIn(PhoneState("http://192.168.1.31:8093", "482915", paired = 0))
            Case.NO_APP -> trakt.standIn(null)
            else -> Unit
        }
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
            Case.TRAKT, Case.TRAKT_SYNC -> model.preset(Step.TRAKT, signedIn = signed)
            Case.PAIR -> model.preset(Step.PHONE, signedIn = signed)
            Case.DONE -> model.preset(Step.DONE, signedIn = signed)
            Case.CURRENT -> model.preset(Step.JELLYFIN, JellyfinState.Current("jellyfin.example.org"))
            Case.CHECKING -> model.preset(Step.JELLYFIN, JellyfinState.Checking("https://jellyfin.example.org"))
            Case.ASKING -> model.preset(Step.JELLYFIN, JellyfinState.Code(reached, null, 0L))
            Case.EXPIRED -> model.preset(Step.JELLYFIN, JellyfinState.Code(reached, "482915", NOW - 1, expired = true))
            Case.LOCKED -> model.preset(Step.JELLYFIN,
                JellyfinState.Password(reached, quickOff = false, failures = SetupModel.PASSWORD_TRIES, refused = true, user = "alba"))
            Case.KEYS_AWAY -> model.preset(Step.KEYS, signedIn = signed)
            Case.NO_APP -> model.preset(Step.TRAKT, signedIn = signed)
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
            // At its first section, not where the last screen left it
            com.vesper.tv.ui.AjustesOpening.forget(context)
            Device.standIn(context)
            ConfigStore.save(context, config(KeyKind.TMDB, KeyKind.GEMINI))
        }
        // Saved again once the last theme's screen has gone: its going deletes the file after this one's first frame
        DisposableEffect(Unit) {
            ConfigStore.save(context, config(KeyKind.TMDB, KeyKind.GEMINI))
            onDispose { ConfigStore.file(context).delete() }
        }
        UnderArt()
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
