package com.vesper.tv.apps

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.vesper.tv.Out

/**
 * Reads the code on the TV's own pairing screen (Ajustes de Android › Opciones para desarrolladores › Depuración
 * inalámbrica › Vincular dispositivo con código de vinculación), so Vesper pairs itself while that screen is up
 * (docs/launcher.md: Cast). Vesper cannot ask for the code on its own screen: Android's TV settings start pairing as
 * that screen shows and stop it as it is left (TvSettings' PairingCodeFragment, onResume and onPause), and hide every
 * other app's window over them (SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS).
 *
 * An accessibility service of its own, apart from the key service (which reads no screen): on only while a pairing
 * started in Ajustes waits for its code, three minutes at most ([CastKeeper.startPairing]), then off again; it hears
 * Android's settings alone (pairing_reader.xml's packageNames), and reads only while a pairing waits. What it finds goes
 * to the keeper, never to a log.
 */
class PairingReader : AccessibilityService() {

    override fun onServiceConnected() {
        Out.i("adb: pairing reader on")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!CastKeeper.wantsCode) return
        val root = rootInActiveWindow ?: return
        val texts = ArrayList<String>()
        collect(root, texts, depth = 0)
        val seen = PairingScreen.read(texts) ?: return
        val service = this
        CastKeeper.codeSeen(service, seen.code, seen.port) { CastKeeper.bringBack(service) }
    }

    /** The texts on screen, depth first, a few hundred nodes at most (the pairing screen holds a dozen). */
    private fun collect(node: AccessibilityNodeInfo, into: MutableList<String>, depth: Int) {
        if (depth > MAX_DEPTH || into.size > MAX_TEXTS) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { into += it }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { into += it }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, into, depth + 1)
        }
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val MAX_DEPTH = 30
        private const val MAX_TEXTS = 300

        fun component(context: Context) = ComponentName(context.packageName, PairingReader::class.java.name)
    }
}

/**
 * What the TV's pairing screen says, pure (PairingScreenTest): its 6-digit code and the address and port beside it
 * ("192.168.1.23:41234"). Both must be there: the code alone could be any number on another of Android's screens,
 * and the port beside it is the pairing's own (the wireless debugging page's address is the connect port's, with no
 * code beside it).
 */
object PairingScreen {
    class Seen(val code: String, val port: Int)

    private val CODE = Regex("""^\d{6}$""")
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val IPV6 = Regex("""^[0-9A-Fa-f:.%a-z]*:[0-9A-Fa-f:.%a-z]*$""")

    fun read(texts: List<String>): Seen? {
        val code = texts.map { it.replace(" ", "").replace(" ", "").trim() }.firstOrNull { CODE.matches(it) } ?: return null
        val port = texts.firstNotNullOfOrNull { port(it) } ?: return null
        return Seen(code, port)
    }

    /** The port of an "address:port" text, the address IPv4, IPv6 (bracketed or not) or Android's "null"; else null. */
    fun port(text: String): Int? {
        val t = text.trim()
        val colon = t.lastIndexOf(':')
        if (colon <= 0 || colon == t.length - 1) return null
        val digits = t.substring(colon + 1)
        if (digits.length > 5 || !digits.all { it in '0'..'9' }) return null
        val port = digits.toInt().takeIf { it in 1..65535 } ?: return null
        val host = t.substring(0, colon).removePrefix("[").removeSuffix("]")
        return port.takeIf { IPV4.matches(host) || host == "null" || (':' in host && IPV6.matches(host)) }
    }
}
