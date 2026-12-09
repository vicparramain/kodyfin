package com.vesper.tv

import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.OkHttpLink
import com.vesper.tv.sonos.Sonos
import com.vesper.tv.sonos.SonosClient
import com.vesper.tv.sonos.SonosError
import com.vesper.tv.sonos.Speaker
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Collections

/**
 * What the Guard lets reach the household's soundbar (jellyfin/Guard.kt's speakerVerdict): by its name alone, on port
 * 1400, its description by GET and RenderingControl's GetEQ and SetEQ of the two switches by POST, the SOAPACTION and the
 * envelope agreeing; and the PC's dry run answering SetEQ unsent while GetEQ goes. Nothing leaves the computer: the last
 * interceptor stands in for the network, and every address is invented.
 */
class SoundbarGuardTest {
    private val name = "10-0-0-22.soundbar.invalid"
    private val getNight = Sonos.getEq(Eq.NIGHT)
    private val setSpeech = Sonos.setEq(Eq.SPEECH, true)

    @After
    fun dryRunOff() {
        DryRun.standIn(false)
    }

    private fun verdict(method: String, path: String, host: String = name, port: Int = 1400, query: String? = null,
                        action: String? = null, envelope: String? = null) =
        Guard.verdict(method, path, host, port, query, null, action?.let { Sonos.soapAction(it) }, envelope)

    @Test
    fun aSpeakerHearsItsDescriptionAndTheTwoSwitchesAlone() {
        assertNull(verdict("GET", Sonos.DESCRIPTION))
        assertNull(verdict("POST", Sonos.CONTROL, action = "GetEQ", envelope = getNight))
        assertNull(verdict("POST", Sonos.CONTROL, action = "GetEQ", envelope = Sonos.getEq(Eq.SPEECH)))
        assertNull(verdict("POST", Sonos.CONTROL, action = "SetEQ", envelope = setSpeech))
        assertNull(verdict("POST", Sonos.CONTROL, action = "SetEQ", envelope = Sonos.setEq(Eq.NIGHT, false)))
        // The SOAPACTION as Sonos's own app sends it too: with or without quotes
        assertNull(Guard.verdict("POST", Sonos.CONTROL, name, 1400, null, null, "${Sonos.RENDERING}#GetEQ", getNight))
        // Any other path, method, port or query
        for (path in listOf("/status", "/xml/RenderingControl1.xml", "/MediaRenderer/AVTransport/Control", "/DeviceProperties/Control",
                "/xml/device_description.xml/", "/MediaRenderer/RenderingControl/Event")) {
            assertNotNull(path, verdict("GET", path))
            assertNotNull(path, verdict("POST", path, action = "GetEQ", envelope = getNight))
        }
        assertNotNull(verdict("HEAD", Sonos.CONTROL))
        assertNotNull(verdict("GET", Sonos.CONTROL))
        for (method in listOf("PUT", "DELETE", "PATCH", "SUBSCRIBE")) {
            assertNotNull(method, verdict(method, Sonos.CONTROL, action = "SetEQ", envelope = setSpeech))
            assertNotNull(method, verdict(method, Sonos.DESCRIPTION))
        }
        assertNotNull(verdict("GET", Sonos.DESCRIPTION, port = 1443))
        assertNotNull(verdict("GET", Sonos.DESCRIPTION, port = 80))
        assertNotNull(verdict("GET", Sonos.DESCRIPTION, query = "x=1"))
        assertNotNull(verdict("POST", Sonos.CONTROL, query = "x=1", action = "GetEQ", envelope = getNight))
    }

    @Test
    fun theSoapActionAndTheEnvelopeMustSayTheSame() {
        // No header, no envelope, one of another action, a header that says another thing
        assertNotNull(verdict("POST", Sonos.CONTROL, envelope = getNight))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "GetEQ"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "GetEQ", envelope = ""))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "SetEQ", envelope = getNight))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "GetEQ", envelope = setSpeech))
        assertNotNull(Guard.verdict("POST", Sonos.CONTROL, name, 1400, null, null,
            "\"urn:schemas-upnp-org:service:AVTransport:1#GetEQ\"", getNight))
        // Other actions, other EQ types, other values, another instance
        val volume = Sonos.envelope("SetVolume", listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to "90"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "SetVolume", envelope = volume))
        val loudness = Sonos.envelope("SetEQ", listOf("InstanceID" to "0", "EQType" to "SubGain", "DesiredValue" to "10"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "SetEQ", envelope = loudness))
        val two = Sonos.envelope("SetEQ", listOf("InstanceID" to "0", "EQType" to "NightMode", "DesiredValue" to "2"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "SetEQ", envelope = two))
        val instance = Sonos.envelope("GetEQ", listOf("InstanceID" to "1", "EQType" to "NightMode"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "GetEQ", envelope = instance))
        val asking = Sonos.envelope("GetEQ", listOf("InstanceID" to "0", "EQType" to "NightMode", "DesiredValue" to "1"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "GetEQ", envelope = asking))
        val unset = Sonos.envelope("SetEQ", listOf("InstanceID" to "0", "EQType" to "DialogLevel"))
        assertNotNull(verdict("POST", Sonos.CONTROL, action = "SetEQ", envelope = unset))
    }

    @Test
    fun aSpeakerIsReachedByItsPrivateNameAlone() {
        // A public address's name, a malformed one, another domain: refused, whatever they ask
        for (host in listOf("203-0-113-9.soundbar.invalid", "x.10-0-0-22.soundbar.invalid", "10-0-0.soundbar.invalid",
                "SOUNDBAR.invalid.soundbar.invalid")) {
            assertNotNull(host, verdict("GET", Sonos.DESCRIPTION, host = host))
        }
        // A private address's port 1400 by its address: refused, the GET too
        assertNotNull(Guard.verdict("GET", Sonos.DESCRIPTION, "10.0.0.22", 1400))
        assertNotNull(Guard.verdict("POST", Sonos.CONTROL, "192.168.40.2", 1400, null, null, Sonos.soapAction("GetEQ"), getNight))
        // Other hosts keep their rules: a GET elsewhere goes
        assertNull(Guard.verdict("GET", "/Items", "media.example.test", 8096))
        assertTrue(Guard.speakerWrite(Sonos.soapAction("SetEQ")))
        assertTrue(Guard.speakerWrite("${Sonos.RENDERING}#SetEQ"))
        assertFalse(Guard.speakerWrite(Sonos.soapAction("GetEQ")))
        assertFalse(Guard.speakerWrite(null))
    }

    /**
     * The speaker's client over the app's client and its Guard (OkHttpLink): the network stand-in answers as a soundbar
     * would and keeps what reached it, with the Host header each carried.
     */
    private class Net {
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val base: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(Guard { "http://media.example.test:8096" })
            .addInterceptor { chain ->
                val request = chain.request()
                val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }
                val call = body?.let(Sonos::eqCall)
                heard += "${request.method} ${request.url.host}:${request.url.port}${request.url.encodedPath} " +
                    "Host=${request.header("Host")}" + (call?.let { " ${it.action} ${it.type}" + (it.desired?.let { d -> " $d" } ?: "") } ?: "")
                val answer = when {
                    request.method == "GET" -> SonosFixtures.description()
                    call?.action == "GetEQ" -> SonosFixtures.getEqAnswer(0)
                    else -> SonosFixtures.setEqAnswer()
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(answer.toResponseBody("text/xml".toMediaType())).build()
            }
            .build()
        val client = SonosClient(OkHttpLink(OkHttpLink.client(base)))
    }

    @Test
    fun theSpeakersClientGoesThroughTheGuardAndTheDryRunKeepsSetEq() {
        val net = Net()
        val speaker = net.client.describe("10.0.0.22")!!
        assertEquals(Speaker("10.0.0.22", "uuid:RINCON_0000000INVENT01400", "Sonos Arc"), speaker)
        assertFalse(net.client.read(speaker, Eq.NIGHT))
        assertTrue(net.client.write(speaker, Eq.SPEECH, true))
        assertEquals(listOf(
            "GET 10-0-0-22.soundbar.invalid:1400/xml/device_description.xml Host=10.0.0.22:1400",
            "POST 10-0-0-22.soundbar.invalid:1400/MediaRenderer/RenderingControl/Control Host=10.0.0.22:1400 GetEQ NightMode",
            "POST 10-0-0-22.soundbar.invalid:1400/MediaRenderer/RenderingControl/Control Host=10.0.0.22:1400 SetEQ DialogLevel 1",
        ), net.heard)
        // The dry run: SetEQ answered unsent, GetEQ and the description go
        DryRun.standIn(true)
        net.heard.clear()
        assertFalse(net.client.write(speaker, Eq.NIGHT, true))
        assertEquals(listOf<String>(), net.heard)
        assertFalse(net.client.read(speaker, Eq.NIGHT))
        assertNotNull(net.client.describe("10.0.0.22"))
        assertEquals(2, net.heard.size)
        DryRun.standIn(false)
        // A public address is never asked: no name for it
        try {
            net.client.describe("203.0.113.9")
            fail()
        } catch (expected: SonosError) {
        }
    }

    @Test
    fun whatTheGuardRefusesNeverReachesTheSpeaker() {
        val net = Net()
        val client = OkHttpLink.client(net.base)
        fun send(request: Request) = try {
            client.newCall(request).execute().use { it.code }
        } catch (e: IOException) {
            -1
        }
        val xml = "text/xml; charset=\"utf-8\"".toMediaType()
        val volume = Sonos.envelope("SetVolume", listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to "90"))
        assertEquals(-1, send(Request.Builder().url("http://$name:1400${Sonos.CONTROL}")
            .header("SOAPACTION", Sonos.soapAction("SetVolume")).post(volume.toRequestBody(xml)).build()))
        assertEquals(-1, send(Request.Builder().url("http://$name:1400${Sonos.CONTROL}")
            .header("SOAPACTION", Sonos.soapAction("SetEQ")).post(getNight.toRequestBody(xml)).build()))
        assertEquals(-1, send(Request.Builder().url("http://$name:1400/status/info").build()))
        assertEquals(-1, send(Request.Builder().url("http://$name:1400${Sonos.CONTROL}")
            .header("SOAPACTION", Sonos.soapAction("SetEQ")).post(("x".repeat(5000) + setSpeech).toRequestBody(xml)).build()))
        assertEquals(listOf<String>(), net.heard)
        assertEquals(200, send(Request.Builder().url("http://$name:1400${Sonos.CONTROL}")
            .header("SOAPACTION", Sonos.soapAction("SetEQ")).post(setSpeech.toRequestBody(xml)).build()))
        assertEquals(1, net.heard.size)
    }
}
