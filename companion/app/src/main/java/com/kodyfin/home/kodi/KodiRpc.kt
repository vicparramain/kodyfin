package com.kodyfin.home.kodi

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLEncoder

/**
 * Kodi's JSON-RPC over its local TCP socket (127.0.0.1:9090). Kodi opens it with "Allow remote
 * control from applications on this system" (services.esenabled, on by default), bound to
 * localhost unless "other systems" is on too (CNetworkServices::StartJSONRPCServer), and asks for
 * no password: the launcher keeps no secret. Kodi only answers while it runs unfrozen, so bring it
 * to the front first.
 */
object KodiRpc {
    const val HOST = "127.0.0.1"
    const val PORT = 9090

    fun request(id: Int, method: String, params: JSONObject? = null): JSONObject =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).also { if (params != null) it.put("params", params) }

    fun ping(id: Int) = request(id, "JSONRPC.Ping")

    fun booleans(id: Int, conditions: List<String>) =
        request(id, "XBMC.GetInfoBooleans", JSONObject().put("booleans", JSONArray(conditions)))

    fun labels(id: Int, labels: List<String>) =
        request(id, "XBMC.GetInfoLabels", JSONObject().put("labels", JSONArray(labels)))

    fun activateWindow(id: Int, window: String, parameters: List<String> = emptyList()) =
        request(id, "GUI.ActivateWindow", JSONObject().put("window", window).also {
            if (parameters.isNotEmpty()) it.put("parameters", JSONArray(parameters))
        })

    /** Reaches every add-on's xbmc.Monitor.onNotification(sender, "Other.<message>", data). */
    fun notifyAll(id: Int, sender: String, message: String, data: JSONObject? = null) =
        request(id, "JSONRPC.NotifyAll", JSONObject().put("sender", sender).put("message", message).also {
            if (data != null) it.put("data", data)
        })

    fun getSetting(id: Int, setting: String) =
        request(id, "Settings.GetSettingValue", JSONObject().put("setting", setting))

    fun setSetting(id: Int, setting: String, value: Any) =
        request(id, "Settings.SetSettingValue", JSONObject().put("setting", setting).put("value", value))
}

/** Kodyfin's own routes (plugin.video.kodyfin's router), so a card opens where Kodyfin's would. */
object Kodyfin {
    const val PLUGIN = "plugin.video.kodyfin"
    const val SENDER = "kodyfin.home"

    /** Set by service.kodyfin when it handles this companion's messages (a handshake, no version coupling). */
    const val CAPABILITY = "Window(Home).Property(kodyfin.homeapp)"

    /**
     * Set by service.kodyfin when Inicio plays its own entry after the cover: told home with cover, it puts
     * its own ground over Inicio at once and lets Inicio rise out of it at entry.
     */
    const val ENTRY = "Window(Home).Property(kodyfin.homeapp.entry)"
    private val ITEM_ID = Regex("^[0-9a-fA-F]{32}$")

    fun isItemId(value: String) = ITEM_ID.matches(value)

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    /** router.open_page: the time makes the path new, or Kodi's "return" keeps the window where it was left. */
    fun pageUrl(itemId: String, series: Boolean, nonce: String): String {
        require(isItemId(itemId)) { "not a Jellyfin id" }
        val params = listOf("page" to "item", "id" to itemId) +
            (if (series) listOf("kind" to "series") else emptyList()) + listOf("t" to nonce)
        return "plugin://$PLUGIN/?" + params.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
    }

    /** router.play: Seguir viendo's OK, from where it was left (no question). */
    fun playUrl(itemId: String, ticks: Long): String {
        require(isItemId(itemId)) { "not a Jellyfin id" }
        return "plugin://$PLUGIN/?action=play&id=$itemId&ticks=${maxOf(0L, ticks)}"
    }
}

/** Splits Kodi's TCP stream, which sends JSON objects back to back with no separator. */
class JsonObjectSplitter {
    private val buffer = StringBuilder()
    private var depth = 0
    private var inString = false
    private var escaped = false

    /** Feeds text; returns the objects completed by it. */
    fun feed(text: String): List<String> {
        val done = ArrayList<String>()
        for (c in text) {
            if (depth == 0 && c != '{') continue // whitespace between objects
            buffer.append(c)
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        done.add(buffer.toString())
                        buffer.setLength(0)
                    }
                }
            }
        }
        return done
    }
}

/** One TCP connection to Kodi's JSON-RPC. Kodi also pushes its own notifications on it: skipped. */
class KodiConnection(
    host: String = KodiRpc.HOST,
    port: Int = KodiRpc.PORT,
    connectTimeoutMs: Int = 1_000,
) : Closeable {
    private val socket = Socket().apply { connect(InetSocketAddress(host, port), connectTimeoutMs) }
    // A reader keeps a character split across two reads whole
    private val input = InputStreamReader(socket.getInputStream(), Charsets.UTF_8)
    private val splitter = JsonObjectSplitter()
    private val pending = ArrayDeque<String>()

    /** Sends [request] and waits for the answer with its id; null on timeout. */
    fun call(request: JSONObject, timeoutMs: Int = 3_000): JSONObject? {
        val id = request.opt("id")
        socket.getOutputStream().apply {
            write(request.toString().toByteArray(Charsets.UTF_8))
            flush()
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        val chunk = CharArray(8192)
        while (true) {
            while (pending.isNotEmpty()) {
                val answer = runCatching { JSONObject(pending.removeFirst()) }.getOrNull() ?: continue
                if (id != null && answer.opt("id")?.toString() == id.toString()) return answer
            }
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val read = try {
                input.read(chunk)
            } catch (e: SocketTimeoutException) {
                return null
            }
            if (read < 0) throw IOException("Kodi closed the connection")
            pending.addAll(splitter.feed(String(chunk, 0, read)))
        }
    }

    /** Sends a request whose answer does not matter (a notification), without waiting. */
    fun send(request: JSONObject) {
        socket.getOutputStream().apply {
            write(request.toString().toByteArray(Charsets.UTF_8))
            flush()
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}
