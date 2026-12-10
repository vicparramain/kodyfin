package com.vesper.tv.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.security.MessageDigest
import java.util.concurrent.Executors

/** The TV's own address on its network at home and the network's length: a private IPv4 address alone, or null. */
object HomeNetwork {
    fun address(context: Context): Pair<Inet4Address, Int>? = runCatching {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = connectivity.activeNetwork ?: return null
        val link = connectivity.getLinkProperties(network) ?: return null
        link.linkAddresses.firstNotNullOfOrNull { linked ->
            (linked.address as? Inet4Address)?.takeIf { it.isSiteLocalAddress }?.let { it to linked.prefixLength }
        }
    }.getOrNull()
}

/** The phones paired, as their tokens' hashes in Vesper's own preferences: [PhoneServer.MOST_PHONES], the newest kept. */
class PrefsTokens(context: Context) : PhoneTokens {
    private val prefs = context.applicationContext.getSharedPreferences(PhoneService.PREFS, Context.MODE_PRIVATE)
    private val lock = Any()

    /** Each phone's hash and when it paired ("<hash>|<ms>"). */
    private fun entries(): List<Pair<String, Long>> = prefs.getStringSet(TOKENS, emptySet()).orEmpty().mapNotNull { entry ->
        val hash = entry.substringBefore('|')
        val time = entry.substringAfter('|', "0").toLongOrNull() ?: 0L
        if (hash.length == 64) hash to time else null
    }

    override fun has(hash: String): Boolean = synchronized(lock) {
        entries().any { MessageDigest.isEqual(it.first.toByteArray(), hash.toByteArray()) }
    }

    override fun add(hash: String) {
        synchronized(lock) {
            val kept = (entries().filter { it.first != hash } + (hash to System.currentTimeMillis()))
                .sortedByDescending { it.second }.take(PhoneServer.MOST_PHONES)
            prefs.edit().putStringSet(TOKENS, kept.map { "${it.first}|${it.second}" }.toSet()).apply()
        }
    }

    override fun count(): Int = synchronized(lock) { entries().size }

    override fun forget() {
        synchronized(lock) { prefs.edit().remove(TOKENS).apply() }
    }

    private companion object {
        const val TOKENS = "tokens"
    }
}

/**
 * Vesper en el móvil's page while the TV is at home (phone/PhoneServer.kt): opened on the TV's home address as Vesper
 * starts and whenever its network changes, closed while it has none or the household turned it off (Ajustes › Vesper en
 * el móvil). A code to pair opens only while that section shows ([pair], [stopPairing]).
 */
object PhoneService {
    const val PREFS = "phone"
    private const val ON = "on"

    private val lock = Any()
    private var app: Context? = null
    private var server: PhoneServer? = null
    private var boundTo: Pair<Inet4Address, Int>? = null
    private var pairing = false
    private val host by lazy { PhoneHostAndroid(app!!) }
    /** The page opened and closed off the main thread, one change at a time. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "vesper-phone-net").apply { isDaemon = true } }

    private val _state = MutableStateFlow(PhoneState())
    /** Where the page is, the code that pairs now, the phones paired, a code worn out (Ajustes' section). */
    val state: StateFlow<PhoneState> = _state.asStateFlow()

    /** Whether the household lets phones in: on until Ajustes turns it off. */
    var on by mutableStateOf(true)
        private set

    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            if (this.app != null) return
            this.app = app
        }
        on = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, true)
        runCatching {
            app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object :
                ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = later()
                override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = later()
                override fun onLost(network: Network) = later()
            })
        }.onFailure { Out.w("phone: the network not followed (${it.javaClass.simpleName})") }
        later()
    }

    private fun later() {
        worker.execute { refresh() }
    }

    /** The page opened on the TV's home address, moved with it, or closed. */
    fun refresh() {
        val app = app ?: return
        synchronized(lock) {
            val wanted = if (on) HomeNetwork.address(app) else null
            if (wanted != null && wanted == boundTo && server != null) {
                publish()
                return
            }
            val wasOpen = server != null
            server?.close()
            server = null
            boundTo = null
            if (wanted != null) {
                val made = PhoneServer(host, PrefsTokens(app), onChange = ::publish)
                if (made.open(wanted.first, wanted.second)) {
                    server = made
                    boundTo = wanted
                    if (pairing) made.pair()
                    Out.i("phone: the page open on the home network")
                } else {
                    Out.w("phone: no port free for the page")
                }
            } else if (wasOpen) {
                Out.i(if (on) "phone: no home network, the page closed" else "phone: turned off, the page closed")
            }
            publish()
        }
    }

    /** Ajustes' switch: phones let in or not; off, the page closes at once. */
    fun setOn(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ON, value).apply()
        on = value
        later()
    }

    /** A code to pair with, while Ajustes' section shows; a new one where the last was used up or ran out. */
    fun pair() {
        synchronized(lock) {
            pairing = true
            server?.pair()
            publish()
        }
    }

    /** A new code where the one on show ran out (its ten minutes), unless too many wrong ones closed it. */
    fun keepPairing() {
        synchronized(lock) {
            val open = server ?: return
            val now = open.state
            if (pairing && now.code == null && !now.locked) open.pair()
            publish()
        }
    }

    fun stopPairing() {
        synchronized(lock) {
            pairing = false
            server?.stopPairing()
            publish()
        }
    }

    /** Every phone forgotten: each pairs again with a code. */
    fun forget() {
        val app = app ?: return
        synchronized(lock) {
            server?.forget() ?: PrefsTokens(app).forget()
            publish()
        }
    }

    private fun publish() {
        invented?.let {
            _state.value = it
            return
        }
        val app = app ?: return
        _state.value = server?.state ?: PhoneState(paired = PrefsTokens(app).count())
    }

    /** The shots' page (an invented address, code and phones), shown whatever the network; null, the real one again. */
    @Volatile
    private var invented: PhoneState? = null

    internal fun standIn(state: PhoneState?) {
        invented = state
        _state.value = state ?: PhoneState()
        publish()
    }

    /** The address with the code, for the QR code; null when no code is open. */
    fun pairingUrl(state: PhoneState): String? = state.code?.let { code -> state.address?.let { "$it/pair?code=$code" } }
}
