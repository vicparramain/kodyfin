package com.vesper.tv

import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.Heard
import com.vesper.tv.sonos.Lan
import com.vesper.tv.sonos.SonosClient
import com.vesper.tv.sonos.SonosError
import com.vesper.tv.sonos.SonosLink
import com.vesper.tv.sonos.Sonos
import com.vesper.tv.sonos.SpeakerDns
import com.vesper.tv.sonos.SpeakerName
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.UnknownHostException

/**
 * The soundbar's protocol (sonos/Sonos.kt, SonosLink.kt): the search's message and replies, the speaker's names, its
 * description, the SOAP calls and their answers, and the client against an invented home network. Every address, id,
 * room and player here is invented, in the shapes Sonos's players answer (Kodyfin's tests/fixtures/sonos).
 */
class SonosTest {
    @Test
    fun theSearchAsksForSonosPlayersAlone() {
        val message = String(Sonos.searchMessage(), Charsets.US_ASCII)
        assertEquals("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\n" +
            "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n", message)
    }

    @Test
    fun aReplyCountsOnlyFromAZonePlayerAtASpeakersPlace() {
        assertEquals("http://10.0.0.23:1400/xml/device_description.xml", Sonos.locationOf(reply("10.0.0.23")))
        assertEquals("10.0.0.23", Sonos.addressOf(Sonos.locationOf(reply("10.0.0.23"))!!))
        // Header names in any case, lines ended by \n alone
        assertEquals("http://10.0.0.23:1400/xml/device_description.xml",
            Sonos.locationOf(reply("10.0.0.23").replace("LOCATION:", "Location:").replace("\r\n", "\n")))
        // Another device type, another answer, no LOCATION
        assertNull(Sonos.locationOf(reply("10.0.0.23").replace(Sonos.ZONE_PLAYER, "urn:schemas-upnp-org:device:MediaRenderer:1")))
        assertNull(Sonos.locationOf(reply("10.0.0.23").replace("HTTP/1.1 200 OK", "HTTP/1.1 404 Not Found")))
        assertNull(Sonos.locationOf("HTTP/1.1 200 OK\r\nST: ${Sonos.ZONE_PLAYER}\r\n\r\n"))
        assertNull(Sonos.locationOf("NOTIFY * HTTP/1.1\r\nNT: ${Sonos.ZONE_PLAYER}\r\n\r\n"))
        // Only plain HTTP to a private address, on port 1400, at the description's path
        for (location in listOf("https://10.0.0.23:1400/xml/device_description.xml", "http://10.0.0.23:1443/xml/device_description.xml",
                "http://10.0.0.23/xml/device_description.xml", "http://10.0.0.23:1400/xml/other.xml",
                "http://10.0.0.23:1400/xml/device_description.xml?x=1", "http://203.0.113.9:1400/xml/device_description.xml",
                "http://speaker.example.test:1400/xml/device_description.xml", "http://010.0.0.23:1400/xml/device_description.xml",
                "http://10.0.0.23@203.0.113.9:1400/xml/device_description.xml")) {
            assertNull(location, Sonos.addressOf(location))
        }
        assertEquals("172.20.1.7", Sonos.addressOf("http://172.20.1.7:1400/xml/device_description.xml"))
        assertEquals("192.168.40.2", Sonos.addressOf(" http://192.168.40.2:1400/xml/device_description.xml "))
    }

    @Test
    fun onlyTheHomeNetworksAddressesArePrivate() {
        assertArrayEquals(byteArrayOf(10, 0, 0, 23), Lan.privateBytes("10.0.0.23"))
        for (address in listOf("10.255.255.255", "172.16.0.1", "172.31.255.254", "192.168.0.1", "192.168.255.255")) {
            assertNotNull(address, Lan.privateBytes(address))
        }
        for (address in listOf("172.15.0.1", "172.32.0.1", "192.169.0.1", "203.0.113.9", "127.0.0.1", "169.254.10.1",
                "100.64.0.1", "0.0.0.0", "255.255.255.255", "239.255.255.250", "10.0.0", "10.0.0.256", "10.0.0.23.4",
                "010.0.0.23", "10.00.0.23", "10.0.0.-1", "10.0.0.2a", "", "::1", "fd00::1")) {
            assertNull(address, Lan.privateBytes(address))
        }
    }

    @Test
    fun aSpeakersNameStandsForItsPrivateAddressAlone() {
        assertEquals("10-0-0-23.soundbar.invalid", SpeakerName.of("10.0.0.23"))
        assertEquals("192-168-40-2.soundbar.invalid", SpeakerName.of("192.168.40.2"))
        assertNull(SpeakerName.of("203.0.113.9"))
        assertEquals("10.0.0.23", SpeakerName.address("10-0-0-23.soundbar.invalid"))
        assertEquals("10.0.0.23", SpeakerName.address("10-0-0-23.SOUNDBAR.invalid"))
        for (host in listOf("203-0-113-9.soundbar.invalid", "x.10-0-0-23.soundbar.invalid", "10-0-0-23.soundbar.invalid.example.test",
                "10-0-0-23.soundbar.test", "10.0.0.23", "soundbar.invalid", "10--0-23.soundbar.invalid", "10-0-0.soundbar.invalid")) {
            assertNull(host, SpeakerName.address(host))
        }
        // Its address with no lookup; any other name refused
        val found = SpeakerDns.lookup("10-0-0-23.soundbar.invalid").single()
        assertArrayEquals(byteArrayOf(10, 0, 0, 23), found.address)
        for (host in listOf("media.example.test", "203-0-113-9.soundbar.invalid")) {
            try {
                SpeakerDns.lookup(host)
                fail(host)
            } catch (expected: UnknownHostException) {
            }
        }
    }

    @Test
    fun aDescriptionTellsAPlayerThatRenders() {
        val described = Sonos.describe(SonosFixtures.description(model = "Sonos Arc", udn = "uuid:RINCON_0000000INVENT01400"))!!
        assertEquals("uuid:RINCON_0000000INVENT01400", described.udn)
        assertEquals("Sonos Arc", described.model)
        // A Boost or a Bridge (no MediaRenderer), RenderingControl elsewhere, no UDN, not XML, a DOCTYPE: none
        assertNull(Sonos.describe(SonosFixtures.description(renderer = false)))
        assertNull(Sonos.describe(SonosFixtures.description(control = "/MediaRenderer/RenderingControl/Other")))
        assertNull(Sonos.describe(SonosFixtures.description(udn = "")))
        assertNull(Sonos.describe("<html><body>Sonos</body></html>"))
        assertNull(Sonos.describe("not xml"))
        assertNull(Sonos.describe("<?xml version=\"1.0\"?><!DOCTYPE root [<!ENTITY x \"y\">]>" +
            SonosFixtures.description().substringAfter("?>")))
        // A model with control characters or too long is cut to what Ajustes shows
        assertEquals("Sonos Arc", Sonos.describe(SonosFixtures.description(model = "Sonos\n Arc"))!!.model)
        assertEquals(48, Sonos.describe(SonosFixtures.description(model = "x".repeat(80)))!!.model.length)
    }

    @Test
    fun theCallsAreRenderingControlsGetEqAndSetEq() {
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:GetEQ " +
            "xmlns:u=\"urn:schemas-upnp-org:service:RenderingControl:1\"><InstanceID>0</InstanceID><EQType>NightMode</EQType>" +
            "</u:GetEQ></s:Body></s:Envelope>", Sonos.getEq(Eq.NIGHT))
        assertTrue(Sonos.setEq(Eq.SPEECH, true).contains("<u:SetEQ xmlns:u=\"urn:schemas-upnp-org:service:RenderingControl:1\">" +
            "<InstanceID>0</InstanceID><EQType>DialogLevel</EQType><DesiredValue>1</DesiredValue></u:SetEQ>"))
        assertEquals("\"urn:schemas-upnp-org:service:RenderingControl:1#SetEQ\"", Sonos.soapAction("SetEQ"))
        // What the Guard reads of them
        assertEquals(Sonos.EqCall("GetEQ", "0", "NightMode", null), Sonos.eqCall(Sonos.getEq(Eq.NIGHT)))
        assertEquals(Sonos.EqCall("SetEQ", "0", "DialogLevel", "0"), Sonos.eqCall(Sonos.setEq(Eq.SPEECH, false)))
        val other = Sonos.envelope("SetVolume", listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to "80"))
        assertNull(Sonos.eqCall(other))
        assertNull(Sonos.eqCall(Sonos.getEq(Eq.NIGHT).replace("<u:GetEQ", "<u:GetEQ><x/></u:GetEQ><u:GetEQ")))
        assertNull(Sonos.eqCall(Sonos.getEq(Eq.NIGHT).replace("RenderingControl:1", "AVTransport:1")))
        assertNull(Sonos.eqCall(Sonos.getEq(Eq.NIGHT).replace("<InstanceID>0</InstanceID>", "<InstanceID>0</InstanceID><InstanceID>1</InstanceID>")))
        assertNull(Sonos.eqCall("<a/>"))
    }

    @Test
    fun anAnswerGivesItsValuesAndAFaultItsCode() {
        assertEquals(mapOf("CurrentValue" to "1"), Sonos.answer(200, SonosFixtures.getEqAnswer(1), "GetEQ"))
        assertEquals(emptyMap<String, String>(), Sonos.answer(200, SonosFixtures.setEqAnswer(), "SetEQ"))
        try {
            Sonos.answer(500, SonosFixtures.fault(402), "GetEQ")
            fail()
        } catch (e: SonosError) {
            assertEquals("402", e.code)
            assertEquals("GetEQ: HTTP 500, UPnP error 402", e.message)
        }
        // A code that is no number stays out of the message, so out of the log
        try {
            Sonos.answer(500, SonosFixtures.fault(402).replace(">402<", ">10.0.0.9<"), "GetEQ")
            fail()
        } catch (e: SonosError) {
            assertNull(e.code)
            assertEquals("GetEQ: HTTP 500", e.message)
        }
        for ((code, body) in listOf(200 to "not xml", 200 to SonosFixtures.setEqAnswer(), 404 to "<html/>")) {
            try {
                Sonos.answer(code, body, "GetEQ")
                fail(body)
            } catch (expected: SonosError) {
            }
        }
    }

    @Test
    fun theSoundbarIsThePlayerThatReadsNightModeTheOneKeptFirst() {
        val network = FakeNetwork()
        network.add("10.0.0.21", FakeNetwork.Player(SonosFixtures.description(model = "Sonos One", udn = "uuid:RINCON_ONE"), soundbar = false))
        network.add("10.0.0.22", FakeNetwork.Player(SonosFixtures.description(model = "Sonos Arc", udn = "uuid:RINCON_ARC")))
        network.add("10.0.0.23", FakeNetwork.Player(SonosFixtures.description(model = "Sonos Ray", udn = "uuid:RINCON_RAY")))
        network.add("10.0.0.24", FakeNetwork.Player(SonosFixtures.description(renderer = false)))
        val client = SonosClient(network)
        val first = client.find(listOf("10.0.0.21", "10.0.0.24", "10.0.0.22", "10.0.0.23", "10.0.0.25"), kept = null)
        assertEquals("uuid:RINCON_ARC", first.speaker!!.udn)
        assertEquals("10.0.0.22", first.speaker!!.address)
        assertEquals(5, first.heard)
        assertEquals(3, first.described)
        // The one kept first, by its UDN, wherever it is now
        val kept = client.find(listOf("10.0.0.21", "10.0.0.22", "10.0.0.23"), kept = first.speaker!!.copy(udn = "uuid:RINCON_RAY"))
        assertEquals("10.0.0.23", kept.speaker!!.address)
        // None that reads NightMode: none; a stop ends it before a request
        assertNull(client.find(listOf("10.0.0.21", "10.0.0.24"), kept = null).speaker)
        network.heard.clear()
        assertNull(client.find(listOf("10.0.0.22"), kept = null, stop = { true }).speaker)
        assertEquals(listOf<String>(), network.heard)
        // A speaker never says where it is in a log line
        assertEquals("a speaker", first.speaker.toString())
    }

    @Test
    fun theClientReadsAndSetsAndTellsTheDryRunsAnswer() {
        val network = FakeNetwork()
        network.add("10.0.0.22", FakeNetwork.Player(SonosFixtures.description()))
        val client = SonosClient(network)
        val speaker = client.describe("10.0.0.22")!!
        assertFalse(client.read(speaker, Eq.NIGHT))
        assertTrue(client.write(speaker, Eq.NIGHT, true))
        assertTrue(client.read(speaker, Eq.NIGHT))
        assertFalse(client.read(speaker, Eq.SPEECH))
        assertEquals(listOf("describe", "GetEQ NightMode", "SetEQ NightMode 1", "GetEQ NightMode", "GetEQ DialogLevel"), network.heard)
        // The dry run's answer: kept, unsent
        network.dryRun = true
        assertFalse(client.write(speaker, Eq.SPEECH, true))
        assertFalse(client.read(speaker, Eq.SPEECH))
        // A fault, and no answer at all
        network.dryRun = false
        network.players.getValue("10.0.0.22").takesWrites = false
        try {
            client.write(speaker, Eq.SPEECH, true)
            fail()
        } catch (e: SonosError) {
            assertEquals("501", e.code)
        }
        network.players.getValue("10.0.0.22").answers = false
        try {
            client.read(speaker, Eq.NIGHT)
            fail()
        } catch (expected: SonosError) {
        }
    }
}

/** Invented answers in the shapes a Sonos player gives (Kodyfin's tests/fixtures/sonos): no real address, id or room. */
internal object SonosFixtures {
    fun description(model: String = "Sonos Arc", udn: String = "uuid:RINCON_0000000INVENT01400", renderer: Boolean = true,
                    control: String = Sonos.CONTROL): String {
        val rendering = if (!renderer) "" else """
            <device>
              <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
              <friendlyName>Salón inventado - $model Media Renderer</friendlyName>
              <serviceList>
                <service>
                  <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                  <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
                  <controlURL>$control</controlURL>
                  <eventSubURL>/MediaRenderer/RenderingControl/Event</eventSubURL>
                  <SCPDURL>/xml/RenderingControl1.xml</SCPDURL>
                </service>
                <service>
                  <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                  <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                  <controlURL>/MediaRenderer/AVTransport/Control</controlURL>
                  <eventSubURL>/MediaRenderer/AVTransport/Event</eventSubURL>
                  <SCPDURL>/xml/AVTransport1.xml</SCPDURL>
                </service>
              </serviceList>
            </device>"""
        return """<?xml version="1.0" encoding="utf-8" ?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <specVersion><major>1</major><minor>0</minor></specVersion>
              <device>
                <deviceType>urn:schemas-upnp-org:device:ZonePlayer:1</deviceType>
                <friendlyName>10.0.0.99 - $model - RINCON_0000000INVENT01400</friendlyName>
                <manufacturer>Sonos, Inc.</manufacturer>
                <modelName>$model</modelName>
                <roomName>Salón inventado</roomName>
                <UDN>$udn</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:DeviceProperties:1</serviceType>
                    <serviceId>urn:upnp-org:serviceId:DeviceProperties</serviceId>
                    <controlURL>/DeviceProperties/Control</controlURL>
                    <eventSubURL>/DeviceProperties/Event</eventSubURL>
                    <SCPDURL>/xml/DeviceProperties1.xml</SCPDURL>
                  </service>
                </serviceList>
                <deviceList>
                  <device>
                    <deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>
                    <friendlyName>10.0.0.99 - $model Media Server</friendlyName>
                    <serviceList>
                      <service>
                        <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
                        <serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId>
                        <controlURL>/MediaServer/ContentDirectory/Control</controlURL>
                        <eventSubURL>/MediaServer/ContentDirectory/Event</eventSubURL>
                        <SCPDURL>/xml/ContentDirectory1.xml</SCPDURL>
                      </service>
                    </serviceList>
                  </device>$rendering
                </deviceList>
              </device>
            </root>""".trimIndent()
    }

    private fun envelope(inner: String) = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
        "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>$inner</s:Body></s:Envelope>"

    fun getEqAnswer(value: Int) = envelope("<u:GetEQResponse xmlns:u=\"${Sonos.RENDERING}\"><CurrentValue>$value</CurrentValue>" +
        "</u:GetEQResponse>")

    fun setEqAnswer() = envelope("<u:SetEQResponse xmlns:u=\"${Sonos.RENDERING}\"></u:SetEQResponse>")

    fun fault(code: Int) = envelope("<s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail>" +
        "<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>$code</errorCode></UPnPError></detail></s:Fault>")
}

/**
 * An invented home network of Sonos players, by address: each answers its description, and a soundbar GetEQ and SetEQ
 * of its two switches (a player that is none answers fault 402, as Sonos's do). [heard] keeps what was asked, in order;
 * with [dryRun] a SetEQ is answered as the Guard's dry run answers it.
 */
internal class FakeNetwork : SonosLink {
    class Player(val description: String, val soundbar: Boolean = true, var night: Int = 0, var speech: Int = 0,
                 var answers: Boolean = true, var takesWrites: Boolean = true)

    val players = HashMap<String, Player>()
    val heard: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    var dryRun = false

    fun add(address: String, player: Player) {
        players[address] = player
    }

    override fun get(address: String, path: String): Heard {
        val player = players[address]?.takeIf { it.answers } ?: throw SonosError("no answer (ConnectException)")
        heard += "describe"
        return if (path == Sonos.DESCRIPTION) Heard(200, player.description) else Heard(404, "")
    }

    override fun post(address: String, action: String, body: String): Heard {
        val player = players[address]?.takeIf { it.answers } ?: throw SonosError("no answer (SocketTimeoutException)")
        val call = Sonos.eqCall(body) ?: return Heard(500, SonosFixtures.fault(401))
        check(call.action == action)
        heard += "${call.action} ${call.type}" + (call.desired?.let { " $it" } ?: "")
        if (!player.soundbar) return Heard(500, SonosFixtures.fault(402))
        val eq = Eq.ofType(call.type) ?: return Heard(500, SonosFixtures.fault(402))
        return when (call.action) {
            Sonos.GET_EQ -> Heard(200, SonosFixtures.getEqAnswer(if (eq == Eq.NIGHT) player.night else player.speech))
            Sonos.SET_EQ -> when {
                dryRun -> Heard(204, "", dryRun = true)
                !player.takesWrites -> Heard(500, SonosFixtures.fault(501))
                else -> {
                    val value = call.desired!!.toInt()
                    if (eq == Eq.NIGHT) player.night = value else player.speech = value
                    Heard(200, SonosFixtures.setEqAnswer())
                }
            }
            else -> Heard(500, SonosFixtures.fault(401))
        }
    }
}

private fun reply(address: String) = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age = 1800\r\nEXT:\r\n" +
    "LOCATION: http://$address:1400/xml/device_description.xml\r\nSERVER: Linux UPnP/1.0 Sonos/80.1-00000 (ZPS00)\r\n" +
    "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\nUSN: uuid:RINCON_0000000INVENT01400::urn:schemas-upnp-org:device:ZonePlayer:1\r\n" +
    "X-RINCON-HOUSEHOLD: Sonos_inventado\r\n\r\n"
