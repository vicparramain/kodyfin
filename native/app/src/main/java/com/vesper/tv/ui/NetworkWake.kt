package com.vesper.tv.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel

/**
 * The network's comings while Inicio waits for Jellyfin (InicioWait): a new default network, or the one there passing
 * Android's own check, wakes [wakes] at once, and [online] says whether there is a network at all (a Compose state: the
 * cover's line and the apps-alone top read it). Watched only while Inicio waits ([start], [stop]); a network that
 * passes no check still counts as one (a home whose DNS blocks Android's check would read as offline for ever).
 */
internal class NetworkWake(private val context: Context) {
    val wakes = Channel<Unit>(Channel.CONFLATED)

    var online by mutableStateOf(true)
        private set

    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (callback != null) return
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        // Android tells the network already there at once: only a later one wakes the wait
        var there: Network? = manager.activeNetwork
        online = there != null
        val watch = object : ConnectivityManager.NetworkCallback() {
            private var checked = manager.getNetworkCapabilities(there)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

            override fun onAvailable(network: Network) {
                online = true
                if (network != there) {
                    checked = false
                    wakes.trySend(Unit)
                }
                there = null
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val now = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (now && !checked) wakes.trySend(Unit)
                checked = now
            }

            override fun onLost(network: Network) {
                online = manager.activeNetwork.let { it != null && it != network }
                checked = false
            }
        }
        runCatching { manager.registerDefaultNetworkCallback(watch, Handler(Looper.getMainLooper())) }
            .onSuccess { callback = watch }
    }

    fun stop() {
        val watch = callback ?: return
        callback = null
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(watch) }
    }
}
