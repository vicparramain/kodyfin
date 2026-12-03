package com.kodyfin.home.kodi

import org.json.JSONObject
import java.io.IOException

/** What the companion asks of Kodyfin once Kodi is in front. */
sealed interface KodiCommand {
    /** Home was pressed (or Google TV's home came up): Kodyfin goes to Inicio. */
    data object Home : KodiCommand

    /**
     * Home, as the redirect service saw it (0.8.0): [cover], under its cover, which goes once Kodi stayed in
     * front, and Kodyfin, which says it plays its own entry (Kodyfin.ENTRY), holds Inicio under its own
     * ground until [Entry]; else Home caught inside Kodyfin before Google TV's launcher started, nothing
     * covering Kodyfin, which moves to Inicio's first app the way it moves. An older Kodyfin takes either
     * as Home.
     */
    data class Inicio(val cover: Boolean) : KodiCommand

    /** The cover went (left at once over Kodyfin's own ground): Inicio rises out of it. */
    data object Entry : KodiCommand

    /** New Continue-watching data and app banners are on disk: Kodyfin reloads Seguir viendo. */
    data object Updated : KodiCommand

    data class OpenPage(val itemId: String, val series: Boolean) : KodiCommand
    data class Resume(val itemId: String, val ticks: Long, val pageId: String, val series: Boolean) : KodiCommand
}

/**
 * Waits for Kodi to answer and sends a command. Pure JVM over [connect], so tests drive it with a
 * fake Kodi. Kodyfin may handle the companion's messages itself (service.kodyfin sets
 * [Kodyfin.CAPABILITY]); without that, what Kodi does on its own stands in: Inicio is Kodi's home
 * window, a page opens with GUI.ActivateWindow, and a resume opens the title's page.
 */
class KodiBridge(
    private val connect: () -> KodiConnection,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = System::currentTimeMillis,
    private val nonce: () -> String = { System.currentTimeMillis().toString() },
    /** How long [run] waits for each answer: Home caught inside Kodyfin falls back to Google TV's after it. */
    private val answerMs: Int = 3_000,
) {
    private var nextId = 1

    companion object {
        const val HOME_ACTIVE = "Window.IsActive(home)"
    }

    /** Connects once Kodi answers and its startup window is gone; null after [timeoutMs]. */
    fun waitReady(timeoutMs: Long = 60_000): KodiConnection? {
        val deadline = now() + timeoutMs
        var cold = false
        while (now() < deadline) {
            val connection = try {
                connect()
            } catch (e: IOException) {
                cold = true // not listening yet: Kodi is starting
                sleep(500)
                continue
            }
            try {
                val pong = connection.call(KodiRpc.ping(nextId++))
                if (pong?.optString("result") == "pong") {
                    val state = connection.call(KodiRpc.booleans(nextId++, listOf("Window.IsActive(startup)")))
                    val starting = state?.optJSONObject("result")?.optBoolean("Window.IsActive(startup)") ?: true
                    if (!starting) {
                        // Kodyfin's service starts with Kodi: give it a moment on a cold start
                        if (cold) sleep(1_500)
                        return connection
                    }
                }
            } catch (e: IOException) {
                // dropped while starting: try again
            }
            connection.close()
            cold = true
            sleep(500)
        }
        return null
    }

    /** Kodyfin's colour theme as the last handshake read it (Skin.CurrentColourTheme), for the overlay's colours. */
    var theme: String? = null
        private set

    /** Whether the last handshake said Kodyfin plays its own entry after the cover (Kodyfin.ENTRY). */
    var entry: Boolean = false
        private set

    /** Whether service.kodyfin answers this companion's messages itself; reads Kodyfin's colour theme too. */
    fun kodyfinHandles(connection: KodiConnection): Boolean = handshake(connection, timeoutMs = answerMs) == true

    /** [kodyfinHandles], or null when Kodi gave no answer within [timeoutMs]. */
    private fun handshake(connection: KodiConnection, timeoutMs: Int): Boolean? {
        val answer = connection.call(KodiRpc.labels(nextId++,
            listOf(Kodyfin.CAPABILITY, KodyfinLook.THEME_LABEL, Kodyfin.ENTRY)), timeoutMs) ?: return null
        val result = answer.optJSONObject("result")
        result?.optString(KodyfinLook.THEME_LABEL)?.takeIf { it.isNotEmpty() }?.let { theme = it }
        val handles = result?.optString(Kodyfin.CAPABILITY) == "1"
        entry = handles && result?.optString(Kodyfin.ENTRY) == "1"
        return handles
    }

    /**
     * The background sync's news (BackgroundSync): "updated" to Kodyfin's service, only when Kodi answers
     * within [timeoutMs]. Android freezes Kodi behind another app: its socket still takes the connection,
     * but Kodi reads it only once back in front, when its service reads the files anyway. So nothing waits
     * for a frozen Kodi, and all it finds later is the handshake's question, which changes nothing. Says what
     * happened, for the log.
     */
    fun updatedIfAnswering(timeoutMs: Int = 1_500): String {
        val connection = try {
            connect()
        } catch (e: IOException) {
            return "not told: Kodi is not running"
        }
        return connection.use { c ->
            try {
                when (handshake(c, timeoutMs)) {
                    null -> "not told: no answer within $timeoutMs ms (Kodi behind another app)"
                    false -> "not told: its service does not answer the companion"
                    true -> if (c.call(KodiRpc.notifyAll(nextId++, Kodyfin.SENDER, "updated"), timeoutMs) != null) "told"
                        else "told, no answer"
                }
            } catch (e: IOException) {
                "not told: ${e.message}"
            }
        }
    }

    /** What the last Home did: "sent", "already on Inicio" or "to Kodyfin's handler". */
    var homeOutcome: String = ""
        private set

    /** Whether Inicio is already on show: then Home sends nothing, which would reset its focus. */
    private fun onInicio(connection: KodiConnection): Boolean {
        val answer = connection.call(KodiRpc.booleans(nextId++, listOf(HOME_ACTIVE)), answerMs)
        return answer?.optJSONObject("result")?.optBoolean(HOME_ACTIVE) ?: false
    }

    /**
     * Sends [command]; true when Kodi answered it. Home caught inside Kodyfin and the cover's end ask nothing
     * more of a Kodi that gave the handshake no answer: Google TV's own Home stands in for the first.
     */
    fun run(connection: KodiConnection, command: KodiCommand): Boolean {
        val shook = handshake(connection, timeoutMs = answerMs)
        if (shook == null && (command == KodiCommand.Entry || (command is KodiCommand.Inicio && !command.cover))) return false
        val handled = shook == true
        val answer = when (command) {
            KodiCommand.Home -> when {
                handled -> connection.call(KodiRpc.notifyAll(nextId++, Kodyfin.SENDER, "home")).also {
                    homeOutcome = "to Kodyfin's handler"
                }
                onInicio(connection) -> JSONObject().also { homeOutcome = "already on Inicio" }
                else -> connection.call(KodiRpc.activateWindow(nextId++, "home")).also { homeOutcome = "sent" }
            }
            is KodiCommand.Inicio -> when {
                // {"cover": true} or {"key": true}: an older Kodyfin's service reads no data, as before
                handled -> connection.call(KodiRpc.notifyAll(nextId++, Kodyfin.SENDER, "home",
                    JSONObject().put(if (command.cover) "cover" else "key", true)), answerMs).also {
                    homeOutcome = "to Kodyfin's handler"
                }
                onInicio(connection) -> JSONObject().also { homeOutcome = "already on Inicio" }
                else -> connection.call(KodiRpc.activateWindow(nextId++, "home"), answerMs).also { homeOutcome = "sent" }
            }
            KodiCommand.Entry ->
                if (handled && entry) connection.call(KodiRpc.notifyAll(nextId++, Kodyfin.SENDER, "entry"), answerMs)
                else null
            KodiCommand.Updated ->
                if (handled) connection.call(KodiRpc.notifyAll(nextId++, Kodyfin.SENDER, "updated")) else null
            is KodiCommand.OpenPage -> openPage(connection, command.itemId, command.series)
            is KodiCommand.Resume ->
                if (handled) {
                    val data = JSONObject().put("id", command.itemId).put("ticks", command.ticks)
                    connection.call(KodiRpc.notifyAll(nextId++, Kodyfin.SENDER, "play", data))
                } else {
                    openPage(connection, command.pageId, command.series)
                }
        }
        return answer != null
    }

    private fun setting(connection: KodiConnection, name: String): Any? =
        connection.call(KodiRpc.getSetting(nextId++, name))?.optJSONObject("result")?.opt("value")

    /**
     * After a cold start: Kodi's web server is on in its settings but nothing listens on its port
     * within [timeoutMs] (it failed to start before the network was up, and Kodi keeps failing it on
     * every resume): turn it off and on again over this socket, which needs no password. Says what
     * it did, for the log; it never reads or writes the web server's credentials.
     */
    fun ensureWebServer(
        connection: KodiConnection,
        listening: (Int) -> Boolean,
        timeoutMs: Long = 30_000,
        pollMs: Long = 1_000,
    ): String {
        val enabled = setting(connection, "services.webserver") as? Boolean
            ?: return "web server: its setting did not answer"
        if (!enabled) return "web server off in Kodi's settings: left alone"
        val port = (setting(connection, "services.webserverport") as? Number)?.toInt() ?: 8080
        val started = now()
        while (now() - started < timeoutMs) {
            if (listening(port)) return "web server listening on $port after ${now() - started} ms"
            sleep(pollMs)
        }
        connection.call(KodiRpc.setSetting(nextId++, "services.webserver", false), timeoutMs = 10_000)
        sleep(1_000)
        connection.call(KodiRpc.setSetting(nextId++, "services.webserver", true), timeoutMs = 10_000)
        sleep(2_000)
        return if (listening(port)) "web server not listening on $port: restarted, now listening"
        else "web server not listening on $port: restarted, still not listening"
    }

    private fun openPage(connection: KodiConnection, itemId: String, series: Boolean): JSONObject? {
        val url = Kodyfin.pageUrl(itemId, series, nonce())
        return connection.call(KodiRpc.activateWindow(nextId++, "videos", listOf(url, "return")), timeoutMs = 10_000)
    }
}
