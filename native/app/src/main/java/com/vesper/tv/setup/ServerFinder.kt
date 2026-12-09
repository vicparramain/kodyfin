package com.vesper.tv.setup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** A Jellyfin on the home network: its id, its name and its address, as it answered. */
data class FoundServer(val id: String, val name: String, val address: String)

/**
 * Jellyfin's discovery on the home network: "Who is JellyfinServer?" sent by UDP broadcast to port [PORT], on every
 * network the TV is on, and each server's answer, a line of JSON with its address, id and name (Jellyfin's
 * AutoDiscoveryHost). The answers come to Vesper's own port, so no multicast lock is needed. Whoever answers is only
 * listed: the household picks, and the address is then read as any other ([JellyfinSignIn.find]).
 */
object ServerFinder {
    const val PORT = 7359
    const val ASK = "Who is JellyfinServer?"
    /** How long answers are listened for, the question sent again half way (UDP may lose it). */
    const val LISTEN_MS = 2_500L
    private const val LONGEST_ANSWER = 2_048
    private const val MOST = 8

    /** Each Jellyfin that answered within [listenMs], by id, in the order they answered; none without a network. */
    suspend fun find(listenMs: Long = LISTEN_MS): List<FoundServer> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, FoundServer>()
        val targets = broadcasts()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 250
                val question = ASK.toByteArray(Charsets.US_ASCII)
                fun send() = targets.forEach { target ->
                    runCatching { socket.send(DatagramPacket(question, question.size, target, PORT)) }
                }
                send()
                val started = System.nanoTime()
                var again = false
                val buffer = ByteArray(LONGEST_ANSWER)
                while (found.size < MOST) {
                    ensureActive()
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    if (elapsed >= listenMs) break
                    if (!again && elapsed >= listenMs / 2) {
                        again = true
                        send()
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (quiet: SocketTimeoutException) {
                        continue
                    }
                    parse(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))?.let { server ->
                        found.putIfAbsent(server.id, server)
                    }
                }
            }
        }
        found.values.toList()
    }

    /** An answer: null unless it holds an id and an http or https address ([Addresses.normal]). */
    fun parse(answer: String): FoundServer? {
        if (answer.length > LONGEST_ANSWER) return null
        return try {
            val json = JSONObject(answer)
            val id = json.optString("Id").trim().take(64)
            val address = Addresses.normal(json.optString("Address")) ?: return null
            if (id.isEmpty() || id.any { it.isWhitespace() || it.isISOControl() }) return null
            FoundServer(id, SignInClient.clean(json.optString("Name")), address)
        } catch (e: JSONException) {
            null
        }
    }

    /** Everyone on the TV's networks: the limited broadcast and each IPv4 network's own. */
    private fun broadcasts(): List<InetAddress> {
        val each = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { it.interfaceAddresses.orEmpty() }
                .filter { it.address is Inet4Address }
                .mapNotNull { it.broadcast }
        }.getOrDefault(emptyList())
        return (listOf(InetAddress.getByName("255.255.255.255")) + each).distinct()
    }
}
