package com.vesper.tv.sonos

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The soundbar's two switches, as RenderingControl's GetEQ and SetEQ name them (EQType): 1 on, 0 off. Only a soundbar
 * reads them; a speaker without HDMI answers a UPnP fault.
 */
enum class Eq(val type: String, val key: String) {
    /** Modo noche: bangs softer, whispers clearer. */
    NIGHT("NightMode", "night"),

    /** Mejora de diálogos (Sonos's Speech enhancement): voices clearer over the music. */
    SPEECH("DialogLevel", "speech");

    companion object {
        fun ofType(type: String?): Eq? = entries.firstOrNull { it.type == type }
    }
}

/**
 * A speaker that did not answer, or answered a fault ([code]: UPnP's errorCode). Its message never holds the speaker's
 * address, name or id: the log may print it.
 */
class SonosError(message: String, val code: String? = null) : IOException(message)

/** What Vesper keeps of a player's device description: its UDN (to know it again) and its model, for Ajustes alone. */
data class Description(val udn: String, val model: String)

/**
 * The home network's addresses (RFC 1918's three blocks), where the household's speaker lives: the only addresses a
 * speaker's requests may carry (the Guard), and the only LOCATION a search takes.
 */
object Lan {
    /** The four bytes of [address], a plain dotted IPv4 literal in 10/8, 172.16/12 or 192.168/16; null for anything else. */
    fun privateBytes(address: String): ByteArray? {
        val parts = address.split('.')
        if (parts.size != 4) return null
        val numbers = IntArray(4)
        for ((index, part) in parts.withIndex()) {
            // Digits alone, no leading zero (some parsers read 010 as octal), 255 at most
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            numbers[index] = part.toInt().takeIf { it <= 255 } ?: return null
        }
        val (a, b) = numbers
        val private = a == 10 || a == 172 && b in 16..31 || a == 192 && b == 168
        return if (private) ByteArray(4) { numbers[it].toByte() } else null
    }
}

/**
 * The name a speaker's requests carry instead of its address: "10-0-0-5.soundbar.invalid" for 10.0.0.5. Android lets an
 * app speak plain HTTP only to the names its network security config lists (res/xml/network_security_config.xml), never
 * to a range of addresses, and Sonos answers on port 1400 in plain HTTP alone: the config lists this one domain, which
 * RFC 6761 keeps from ever resolving anywhere, and the speaker's client (SonosLink.kt) turns the name back into its
 * private address itself, with no lookup. The Guard knows a speaker by it too (jellyfin/Guard.kt).
 */
object SpeakerName {
    const val DOMAIN = "soundbar.invalid"

    /** The name for [address], a private IPv4 address; null for any other. */
    fun of(address: String): String? = Lan.privateBytes(address)?.let { address.replace('.', '-') + "." + DOMAIN }

    /** The private address a speaker's [host] name stands for; null for any other host. */
    fun address(host: String): String? {
        val lower = host.lowercase()
        if (!lower.endsWith(".$DOMAIN")) return null
        val label = lower.removeSuffix(".$DOMAIN")
        if ('.' in label) return null
        return label.replace('-', '.').takeIf { Lan.privateBytes(it) != null }
    }
}

/**
 * The Sonos speaker's own local control (Kodyfin's kodyfin.sonos; Kodyfin's spec: Player additions, the soundbar): no
 * account and no cloud. Sonos players answer UPnP on port 1400. An SSDP M-SEARCH for the ZonePlayer device brings each
 * one's LOCATION, its device description, where the MediaRenderer's RenderingControl service takes SOAP's GetEQ and
 * SetEQ with EQType NightMode and DialogLevel. Pure: the requests go through [SonosLink], the search through [Ssdp].
 */
object Sonos {
    const val PORT = 1400
    const val SSDP_GROUP = "239.255.255.250"
    const val SSDP_PORT = 1900
    const val ZONE_PLAYER = "urn:schemas-upnp-org:device:ZonePlayer:1"
    const val MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val RENDERING = "urn:schemas-upnp-org:service:RenderingControl:1"
    private const val ENVELOPE = "http://schemas.xmlsoap.org/soap/envelope/"
    private const val ENCODING = "http://schemas.xmlsoap.org/soap/encoding/"

    /** Where a speaker's LOCATION points, the one GET a speaker hears from Vesper. */
    const val DESCRIPTION = "/xml/device_description.xml"

    /** RenderingControl's control path on every Sonos player, the one POST a speaker hears from Vesper. */
    const val CONTROL = "/MediaRenderer/RenderingControl/Control"
    const val GET_EQ = "GetEQ"
    const val SET_EQ = "SetEQ"

    /** Bytes read of an answer at most (a player's description takes some tens of KB). */
    const val LARGEST = 256 * 1024L

    /** The M-SEARCH for Sonos players ([ZONE_PLAYER]); [mx]: the seconds a player may wait before it answers. */
    fun searchMessage(mx: Int = 1): ByteArray =
        ("M-SEARCH * HTTP/1.1\r\nHOST: $SSDP_GROUP:$SSDP_PORT\r\nMAN: \"ssdp:discover\"\r\nMX: $mx\r\nST: $ZONE_PLAYER\r\n\r\n")
            .toByteArray(Charsets.US_ASCII)

    /** The LOCATION of an SSDP reply from a Sonos ZonePlayer, as it stands; null for any other reply. */
    fun locationOf(reply: String): String? {
        val lines = reply.split('\n').map { it.trimEnd('\r') }
        if (!lines.first().uppercase().startsWith("HTTP/1.1 200")) return null
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        if (headers["st"] != ZONE_PLAYER) return null
        return headers["location"]?.takeIf { it.isNotEmpty() }
    }

    private val LOCATION = Regex("http://([0-9.]+):$PORT${Regex.escape(DESCRIPTION)}")

    /**
     * The speaker's address a LOCATION names: plain HTTP to a private IPv4 address, on port 1400, at the description's
     * path, as every Sonos player answers; null for anything else, which Vesper never asks.
     */
    fun addressOf(location: String): String? {
        val address = LOCATION.matchEntire(location.trim())?.groupValues?.get(1) ?: return null
        return address.takeIf { Lan.privateBytes(it) != null }
    }

    /**
     * What a device description tells: its UDN and model; null for anything but a player whose MediaRenderer has a
     * RenderingControl at [CONTROL] (a Boost or a Bridge has none), or a description with no UDN.
     */
    fun describe(xml: String): Description? {
        val root = parse(xml)?.documentElement ?: return null
        if (root.local() != "root") return null
        val device = root.children("device").firstOrNull() ?: return null
        val renders = root.descendants("device").any { inner ->
            inner.childText("deviceType") == MEDIA_RENDERER && inner.descendants("service").any { service ->
                service.childText("serviceType") == RENDERING && service.childText("controlURL") == CONTROL
            }
        }
        val udn = device.childText("UDN")
        if (!renders || udn.isEmpty() || udn.length > 128) return null
        // Printable and short: it shows in Ajustes alone, never in a log
        val model = device.childText("modelName").filter { !it.isISOControl() }.take(48)
        return Description(udn, model)
    }

    /** The SOAPACTION header of a RenderingControl call. */
    fun soapAction(action: String) = "\"$RENDERING#$action\""

    /** The envelope of a RenderingControl call: [action] with its in arguments, in order. */
    fun envelope(action: String, arguments: List<Pair<String, String>>): String {
        val inner = arguments.joinToString("") { (name, value) -> "<$name>${escape(value)}</$name>" }
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"$ENVELOPE\" s:encodingStyle=\"$ENCODING\">" +
            "<s:Body><u:$action xmlns:u=\"$RENDERING\">$inner</u:$action></s:Body></s:Envelope>"
    }

    fun getEq(eq: Eq) = envelope(GET_EQ, listOf("InstanceID" to "0", "EQType" to eq.type))

    fun setEq(eq: Eq, on: Boolean) =
        envelope(SET_EQ, listOf("InstanceID" to "0", "EQType" to eq.type, "DesiredValue" to if (on) "1" else "0"))

    /**
     * The out arguments of a SOAP answer to [action], by name; a [SonosError] for a fault (with UPnP's errorCode: 402 from
     * a speaker that is no soundbar) or for anything else.
     */
    fun answer(code: Int, body: String, action: String): Map<String, String> {
        val root = parse(body)?.documentElement ?: throw SonosError("$action: HTTP $code, not XML")
        if (code == 200) {
            root.descendants().firstOrNull { it.local() == action + "Response" }?.let { response ->
                return response.children().associate { it.local() to it.textContent.trim() }
            }
        }
        // UPnP's errorCode is a number: nothing else of the answer reaches the log
        val fault = root.descendants().firstOrNull { it.local() == "errorCode" }?.textContent?.trim()
            ?.takeIf { it.length in 1..4 && it.all { c -> c in '0'..'9' } }
        throw SonosError("$action: HTTP $code" + (fault?.let { ", UPnP error $it" } ?: ""), fault)
    }

    /** A RenderingControl call as its envelope asks it: the action, its InstanceID, its EQType and DesiredValue. */
    data class EqCall(val action: String, val instance: String, val type: String, val desired: String?)

    /**
     * What a request's envelope asks (the Guard reads it before a speaker hears it): one RenderingControl action in the
     * body with InstanceID, EQType and, for SetEQ, DesiredValue, nothing else; null for any other body.
     */
    fun eqCall(body: String): EqCall? {
        val root = parse(body)?.documentElement ?: return null
        if (root.local() != "Envelope" || root.namespaceURI != ENVELOPE) return null
        val bodies = root.children()
        if (bodies.size != 1 || bodies[0].local() != "Body" || bodies[0].namespaceURI != ENVELOPE) return null
        val calls = bodies[0].children()
        if (calls.size != 1 || calls[0].namespaceURI != RENDERING) return null
        val call = calls[0]
        val arguments = call.children()
        val names = arguments.map { it.local() }
        if (names.toSet().size != names.size || !names.all { it in setOf("InstanceID", "EQType", "DesiredValue") }) return null
        val values = arguments.associate { it.local() to it.textContent.trim() }
        return EqCall(call.local(), values["InstanceID"] ?: return null, values["EQType"] ?: return null, values["DesiredValue"])
    }

    private fun escape(text: String) =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** A DOM of [xml] with its namespaces; null for anything that is not plain XML (a DOCTYPE, an entity: refused). */
    private fun parse(xml: String): Document? {
        if (xml.isBlank() || "<!DOCTYPE" in xml || "<!ENTITY" in xml) return null
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            null
        }
    }

    private fun Node.local(): String = localName ?: nodeName.substringAfter(':')

    private fun Element.children(): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun Element.children(name: String) = children().filter { it.local() == name }

    private fun Element.descendants(name: String? = null): List<Element> {
        val found = ArrayList<Element>()
        fun walk(element: Element) {
            for (child in element.children()) {
                if (name == null || child.local() == name) found += child
                walk(child)
            }
        }
        walk(this)
        return found
    }

    private fun Element.childText(name: String): String = children(name).firstOrNull()?.textContent?.trim().orEmpty()
}
