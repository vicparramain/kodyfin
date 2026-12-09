package com.vesper.tv.sonos

import android.content.Context
import android.net.ConnectivityManager
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketAddress
import java.net.SocketTimeoutException

/** A search for Sonos players: the private addresses of those that answered, in the order they did. */
fun interface SsdpSearch {
    fun search(): List<String>
}

/**
 * The SSDP search (Kodyfin's sonos.search): an M-SEARCH for Sonos's ZonePlayer, sent [SENDS] times to the SSDP group
 * (239.255.255.250:1900, UDP; a datagram may be lost) from the network Android uses, and the replies heard for
 * [LISTEN_MS]. What leaves Vesper here does not go through OkHttp, so not through the Guard: the M-SEARCH's few lines,
 * which name no one and ask only who is a ZonePlayer. Each player answers to this socket alone (unicast), so Android's
 * Wi-Fi multicast filter needs no MulticastLock, and the app no CHANGE_WIFI_MULTICAST_STATE. A reply counts only when
 * its LOCATION is a speaker's (plain HTTP to a private address on port 1400, [Sonos.addressOf]) and it came from that
 * same address.
 */
class Ssdp(private val network: () -> NetworkInterface?) : SsdpSearch {
    override fun search(): List<String> {
        val found = LinkedHashSet<String>()
        MulticastSocket(null as SocketAddress?).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(0))
            // The home network alone: no router passes it on
            socket.timeToLive = 2
            network()?.let { runCatching { socket.networkInterface = it } }
            val message = Sonos.searchMessage()
            val group = InetSocketAddress(InetAddress.getByAddress(GROUP), Sonos.SSDP_PORT)
            repeat(SENDS) {
                try {
                    socket.send(DatagramPacket(message, message.size, group))
                } catch (e: IOException) {
                    // No route for multicast on this network: the replies to the other send, or none
                }
            }
            val end = System.nanoTime() + LISTEN_MS * 1_000_000
            val buffer = ByteArray(8192)
            while (true) {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) break
                socket.soTimeout = left.toInt().coerceAtLeast(1)
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    break
                }
                val reply = String(packet.data, packet.offset, packet.length, Charsets.ISO_8859_1)
                val address = Sonos.locationOf(reply)?.let(Sonos::addressOf) ?: continue
                if (packet.address?.hostAddress == address) found += address
            }
        }
        return found.toList()
    }

    companion object {
        /** An M-SEARCH goes this many times: UDP may lose one. */
        const val SENDS = 2

        /** How long the replies are heard (Kodyfin's 2 s; MX asks each player to answer within one). */
        const val LISTEN_MS = 2_000L

        private val GROUP = byteArrayOf(239.toByte(), 255.toByte(), 255.toByte(), 250.toByte())

        /** The interface of the network Android uses now (Ethernet or Wi-Fi), for the M-SEARCH to leave by; null when unknown. */
        fun active(context: Context): NetworkInterface? = runCatching {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val name = connectivity.getLinkProperties(connectivity.activeNetwork)?.interfaceName
            name?.let { NetworkInterface.getByName(it) }
        }.getOrNull()
    }
}
