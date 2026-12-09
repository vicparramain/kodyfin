package com.vesper.tv.apps

import com.vesper.tv.apps.SelfAdb.Failure
import com.vesper.tv.apps.SelfAdb.NotConnected
import java.io.IOException

/**
 * Vesper's way to the TV's adbd (docs/launcher.md: Cast), pure: [Ports] reads and connects, AdbRouteTest gives it a
 * fake TV. Two ways in, with the one key Vesper has ([SelfAdb]):
 *
 * - **the legacy port**, 127.0.0.1:5555, while adbd listens there (the computer's `adb tcpip 5555`, or a restart of the
 *   system that kept its properties). Android forgets `service.adb.tcp.port` at every reboot, and this build refuses
 *   `persist.adb.tcp.port`, so after a reboot nothing listens there;
 * - **wireless debugging**: TLS on a port adbd picks at random and announces by mDNS (`_adb-tls-connect._tcp`). It
 *   needs a network; when Android left it off, Vesper turns it on (Settings.Global adb_wifi_enabled, which takes
 *   WRITE_SECURE_SETTINGS, granted once from the computer), and Android turns it off again at once on a network it was
 *   not told to trust always, or without one. adbd checks the key the TLS certificate carries against the keys it
 *   trusts: the one the household allowed with «Permitir siempre», or the one Vesper paired ([AdbTls.pair]).
 *
 * After a reboot the boot's run goes in by wireless debugging and, its work done, sends adb's `tcpip:5555` last
 * ([restoreLegacy]): adbd restarts listening on 5555 again, and the connection that asked goes with it.
 */
class AdbRoute(private val ports: Ports, private val clock: () -> Long, private val sleep: (Long) -> Unit) {

    /** What the route reads and does on the TV. */
    interface Ports {
        /** The legacy port with Vesper's key; [NotConnected] with the reason ([Failure.DEBUGGING_OFF]: nothing listens). */
        fun legacy(): AdbShell
        /** Whether the device has a network: wireless debugging has none to listen on before. */
        fun network(): Boolean
        /** Settings.Global adb_wifi_enabled. */
        fun wirelessOn(): Boolean
        /** Whether Vesper may switch it (WRITE_SECURE_SETTINGS, the computer's grant). */
        fun mayTurnOn(): Boolean
        /** adb_wifi_enabled set to 1; false when Android refused the write. */
        fun turnOn(): Boolean
        /** Wireless debugging's connect port on this device, within [waitMs]; null when none answers. */
        fun find(waitMs: Long): Int?
        /** TLS to [port] with Vesper's key; [NotConnected] with the reason ([Failure.NOT_PAIRED]: the key refused). */
        fun tls(port: Int): AdbShell
        /** Whether something listens on the legacy port (a socket's connect alone, never adb's handshake). */
        fun legacyListening(): Boolean
    }

    enum class Via { LEGACY, TLS }

    /** A way in: its shell, which way, and whether Vesper turned wireless debugging on for it. */
    class Opened(val shell: AdbShell, val via: Via, val turnedOn: Boolean)

    /** How long each step may wait: a network, Android's second thoughts on wireless debugging, adbd's port. */
    class Waits(val network: Long, val settle: Long, val find: Long)

    /** What became of the legacy port in a boot's run. */
    enum class Legacy {
        /** It answered first: nothing to bring back. */
        THERE,
        /** tcpip:5555 sent and the port listens again. */
        BACK,
        /** tcpip:5555 not answered as adbd does, or the port still silent afterwards. */
        NOT_BACK,
        /** Not tried: no way in, or the work lost the connection. */
        NOT_TRIED,
    }

    /** A boot's run: which way got in (null: none, and [failure] why), what the work gave, and the legacy port. */
    class Boot<W>(val via: Via?, val failure: Failure?, val turnedOn: Boolean, val work: W?, val legacy: Legacy)

    /**
     * A way in. The legacy port first unless [legacyOk] is false (a key the TV does not trust makes it ask on the
     * screen there; TLS never asks); nothing listening there, wireless debugging: a network within [Waits.network],
     * wireless debugging on (turned on when Vesper may, then given [Waits.settle] to be sure Android kept it so), its
     * port found within [Waits.find], TLS. Any other legacy answer (refused, unanswered) is the answer: the same key
     * would fare no better by TLS. [NotConnected] says why nothing got through.
     */
    fun open(legacyOk: Boolean, waits: Waits): Opened {
        if (legacyOk) {
            try {
                return Opened(ports.legacy(), Via.LEGACY, false)
            } catch (e: NotConnected) {
                if (e.failure != Failure.DEBUGGING_OFF) throw e
            }
        }
        val until = clock() + waits.network
        while (!ports.network()) {
            if (clock() >= until) throw NotConnected(Failure.NO_NETWORK)
            sleep(NETWORK_POLL_MS)
        }
        var turnedOn = false
        if (!ports.wirelessOn()) {
            if (!ports.mayTurnOn()) throw NotConnected(Failure.NO_PERMISSION)
            if (!ports.turnOn()) throw NotConnected(Failure.NO_PERMISSION)
            turnedOn = true
            // Android takes it back within a moment on a network not trusted always, or without Wi-Fi
            sleep(waits.settle)
            if (!ports.wirelessOn()) throw NotConnected(Failure.WIRELESS_OFF)
        }
        val port = ports.find(waits.find) ?: throw NotConnected(Failure.NOT_FOUND)
        return Opened(ports.tls(port), Via.TLS, turnedOn)
    }

    /**
     * The legacy port back over a TLS [shell]: adb's tcpip:5555, the last thing that shell does (adbd restarts, and the
     * connection goes with it), then up to [LEGACY_BACK_MS] for the port to listen. True once it does. adbd may go
     * before its answer is read ("restarting in TCP mode port: 5555"; the emulator, 9 December 2026): no answer says
     * nothing, and only an answer of refusal is not waited for.
     */
    fun restoreLegacy(shell: AdbShell): Boolean {
        val answer = try {
            shell.tcpip(LEGACY_PORT)
        } catch (e: IOException) {
            ""
        } finally {
            runCatching { shell.close() }
        }
        if (REFUSAL.containsMatchIn(answer)) return false
        val until = clock() + LEGACY_BACK_MS
        while (true) {
            sleep(LEGACY_POLL_MS)
            if (ports.legacyListening()) return true
            if (clock() >= until) return false
        }
    }

    /**
     * A run: a way in ([open]), [work] over it, then, when the way was TLS and [restore] says the legacy port is to come
     * back (a boot's run, or a later one that found it still gone), the legacy port back last. [work] reads and writes
     * what it needs and returns its own outcome; an IOException out of it means the connection went, and the legacy port
     * is left for a later run.
     */
    fun <W> boot(legacyOk: Boolean, waits: Waits, restore: Boolean = true, work: (AdbShell) -> W): Boot<W> {
        val opened = try {
            open(legacyOk, waits)
        } catch (e: NotConnected) {
            return Boot(null, e.failure, false, null, Legacy.NOT_TRIED)
        }
        if (opened.via == Via.LEGACY) {
            return try {
                Boot(Via.LEGACY, null, false, opened.shell.use { work(it) }, Legacy.THERE)
            } catch (e: IOException) {
                Boot(Via.LEGACY, Failure.CLOSED, false, null, Legacy.THERE)
            }
        }
        val result = try {
            work(opened.shell)
        } catch (e: IOException) {
            runCatching { opened.shell.close() }
            return Boot(Via.TLS, Failure.CLOSED, opened.turnedOn, null, Legacy.NOT_TRIED)
        }
        if (!restore) {
            runCatching { opened.shell.close() }
            return Boot(Via.TLS, null, opened.turnedOn, result, Legacy.NOT_TRIED)
        }
        val back = restoreLegacy(opened.shell)
        return Boot(Via.TLS, null, opened.turnedOn, result, if (back) Legacy.BACK else Legacy.NOT_BACK)
    }

    companion object {
        const val LEGACY_PORT = 5555
        /** adbd's answers that refuse tcpip: an invalid port, or an error. */
        private val REFUSAL = Regex("(?i)invalid|error|fail")
        const val NETWORK_POLL_MS = 2_000L
        /** adbd restarts in about a second after tcpip:5555. */
        const val LEGACY_BACK_MS = 15_000L
        const val LEGACY_POLL_MS = 1_000L

        /** At boot: the network may take its time; Android's second thoughts come within a second or two. */
        val BOOT = Waits(network = 180_000L, settle = 4_000L, find = 30_000L)
        /** The watch: no waiting for a network that is not there. */
        val WATCH = Waits(network = 0L, settle = 4_000L, find = 15_000L)
        /** The household's press, or the computer's. */
        val MANUAL = Waits(network = 10_000L, settle = 4_000L, find = 20_000L)
    }
}
