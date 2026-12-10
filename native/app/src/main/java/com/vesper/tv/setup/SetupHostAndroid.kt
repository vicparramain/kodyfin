package com.vesper.tv.setup

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.dev.Config
import com.vesper.tv.dev.ConfigStore
import kotlinx.coroutines.delay
import java.net.Inet4Address

/**
 * The wizard on the TV: the app's client (through the Guard), Jellyfin's discovery, the config in the app's files, the
 * elapsed clock and the phone's page on the TV's address at home. The log says states and counts, never an address, a
 * code, a name or a key.
 */
class SetupHostAndroid(context: Context) : SetupHost {
    private val context = context.applicationContext
    override val identity: Identity = Identity.of(this.context)
    override val signIn: JellyfinSignIn = SignInClient(VesperApp.of(this.context).http, identity)

    override suspend fun find(): List<FoundServer> = ServerFinder.find().also { Out.i("setup: ${it.size} Jellyfin found at home") }

    override fun online(): Boolean = runCatching {
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    }.getOrDefault(true)

    override fun load(): Config? = ConfigStore.load(context)

    override fun save(config: Config): Boolean = ConfigStore.save(context, config).also { saved ->
        Out.i("setup: config ${if (saved) "saved" else "not saved"} (keys ${KeyKind.entries.count { it.of(config) != null }} of " +
            "${KeyKind.entries.size})")
        // Signed in: Ahora no's Inicio with the apps alone ends, the rail's places come back
        if (saved) AppsOnly.end(context)
    }

    override fun now(): Long = SystemClock.elapsedRealtime()

    override suspend fun pause(ms: Long) = delay(ms)

    override fun phone(ask: PhoneAsk, receive: (Map<String, String>) -> PhoneReply, onEnd: (PhoneEnd) -> Unit): PhonePage? {
        val (address, prefix) = homeAddress() ?: run {
            Out.i("setup: no home network for the phone's page")
            return null
        }
        val page = PhonePage(ask, PhoneWords.of(context), receive, onEnd = { why ->
            Out.i("setup: phone page (${ask.name.lowercase()}) closed: ${why.name.lowercase()}")
            onEnd(why)
        })
        if (!page.open(address, prefix)) {
            Out.i("setup: no port for the phone's page")
            return null
        }
        Out.i("setup: phone page (${ask.name.lowercase()}) open")
        return page
    }

    override fun target(address: String?) {
        SignInTarget.address = address
    }

    override fun text(note: Note, vararg values: Any): String = context.getString(when (note) {
        Note.TAKEN_ADDRESS -> R.string.setup_note_taken_address
        Note.TAKEN_ACCOUNT -> R.string.setup_note_taken_account
        Note.TAKEN_KEYS -> R.string.setup_note_taken_keys
        Note.WRONG_PASSWORD -> R.string.setup_note_wrong_password
        Note.LAST_TRY -> R.string.setup_note_last_try
        Note.NO_MORE_TRIES -> R.string.setup_note_no_more_tries
        Note.BAD_TMDB -> R.string.setup_note_bad_tmdb
        Note.BAD_GEMINI -> R.string.setup_note_bad_gemini
        Note.BAD_TRAKT -> R.string.setup_note_bad_trakt
        Note.BAD_OPENSUBTITLES -> R.string.setup_note_bad_opensubtitles
        Note.SUBS_EMAIL -> R.string.setup_note_subs_email
        Note.SUBS_HALF -> R.string.setup_note_subs_half
        Note.SUBS_NO_KEY -> R.string.setup_note_subs_no_key
        Note.NOT_SAVED -> R.string.setup_note_not_saved
        Note.INVALID -> R.string.setup_problem_invalid
        Note.OFFLINE -> R.string.setup_problem_offline
        Note.NOT_FOUND -> R.string.setup_problem_not_found
        Note.NOT_JELLYFIN -> R.string.setup_problem_not_jellyfin
        Note.INSECURE -> R.string.setup_problem_insecure
        Note.CERTIFICATE -> R.string.setup_problem_certificate
        Note.SERVER -> R.string.setup_problem_server
    }, *values)

    /** The TV's own address on its network at home, and the network's length: a private IPv4 address alone. */
    private fun homeAddress(): Pair<Inet4Address, Int>? = runCatching {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = connectivity.activeNetwork ?: return null
        val link = connectivity.getLinkProperties(network) ?: return null
        link.linkAddresses.firstNotNullOfOrNull { linked ->
            (linked.address as? Inet4Address)?.takeIf { it.isSiteLocalAddress }?.let { it to linked.prefixLength }
        }
    }.getOrNull()
}
