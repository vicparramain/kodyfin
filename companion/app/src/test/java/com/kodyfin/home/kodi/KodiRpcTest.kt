package com.kodyfin.home.kodi

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class KodiRpcTest {
    private val id = "9f3c2a7e5b1d48c6a0e7f2b9d4c81a65"

    @Test
    fun kodyfinsRoutesAsItsRouterWritesThem() {
        assertEquals("plugin://plugin.video.kodyfin/?page=item&id=$id&kind=series&t=42", Kodyfin.pageUrl(id, true, "42"))
        assertEquals("plugin://plugin.video.kodyfin/?page=item&id=$id&t=42", Kodyfin.pageUrl(id, false, "42"))
        assertEquals("plugin://plugin.video.kodyfin/?action=play&id=$id&ticks=123", Kodyfin.playUrl(id, 123))
        assertTrue(Kodyfin.isItemId(id))
        assertFalse(Kodyfin.isItemId("x),RunScript(evil"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun noBuiltinInjection() {
        Kodyfin.pageUrl("abc,Quit()", false, "1")
    }

    @Test
    fun payloads() {
        val ping = KodiRpc.ping(1)
        assertEquals("2.0", ping.getString("jsonrpc"))
        assertEquals(1, ping.getInt("id"))
        assertEquals("JSONRPC.Ping", ping.getString("method"))
        assertFalse(ping.has("params"))
        val window = KodiRpc.activateWindow(2, "videos", listOf("plugin://x/", "return"))
        assertEquals("videos", window.getJSONObject("params").getString("window"))
        assertEquals("return", window.getJSONObject("params").getJSONArray("parameters").getString(1))
        val notify = KodiRpc.notifyAll(3, Kodyfin.SENDER, "play", JSONObject().put("id", id))
        assertEquals("kodyfin.home", notify.getJSONObject("params").getString("sender"))
        assertEquals(id, notify.getJSONObject("params").getJSONObject("data").getString("id"))
    }

    @Test
    fun splitsKodisStream() {
        val splitter = JsonObjectSplitter()
        assertEquals(emptyList<String>(), splitter.feed("""{"a":"{not a brace}","b":"quote \" inside"""))
        val done = splitter.feed(""""}{"id":2}  {"id":""")
        assertEquals(2, done.size)
        assertEquals("quote \" inside", JSONObject(done[0]).getString("b"))
        assertEquals(listOf("""{"id":3}"""), splitter.feed("3}"))
    }

    /** A Kodi that answers each request with its id, after one of its own notifications. */
    private class FakeKodi(
        private val capability: String = "",
        private val notOpenFor: Int = 0,
        private val onInicio: Boolean = false,
        private val theme: String = "Lavender",
        private val webserver: Boolean = true,
        /** Takes the connection and the requests and never answers: Kodi frozen behind another app. */
        private val frozen: Boolean = false,
        /** Kodyfin's service plays Inicio's own entry after the cover (0.8.0's handshake). */
        private val entry: String = "",
    ) : AutoCloseable {
        val server = ServerSocket(0)
        val received = CopyOnWriteArrayList<JSONObject>()
        var attempts = 0

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = try { server.accept() } catch (e: IOException) { break }
                    thread(isDaemon = true) {
                        socket.use { s ->
                            val splitter = JsonObjectSplitter()
                            val input = s.getInputStream().bufferedReader()
                            val out = s.getOutputStream()
                            val buf = CharArray(4096)
                            while (true) {
                                val n = try { input.read(buf) } catch (e: IOException) { -1 }
                                if (n < 0) break
                                for (text in splitter.feed(String(buf, 0, n))) {
                                    val request = JSONObject(text)
                                    received.add(request)
                                    if (frozen) continue
                                    val result: Any = when (request.getString("method")) {
                                        "JSONRPC.Ping" -> "pong"
                                        "XBMC.GetInfoBooleans" -> JSONObject().put("Window.IsActive(startup)", false)
                                            .put(KodiBridge.HOME_ACTIVE, onInicio)
                                        "XBMC.GetInfoLabels" -> JSONObject().put(Kodyfin.CAPABILITY, capability)
                                            .put(KodyfinLook.THEME_LABEL, theme).put(Kodyfin.ENTRY, entry)
                                        "Settings.GetSettingValue" -> JSONObject().put("value",
                                            when (request.getJSONObject("params").getString("setting")) {
                                                "services.webserver" -> webserver
                                                "services.webserverport" -> 8080
                                                else -> JSONObject.NULL
                                            })
                                        "Settings.SetSettingValue" -> true
                                        else -> "OK"
                                    }
                                    val notification = """{"jsonrpc":"2.0","method":"GUI.OnScreensaverDeactivated","params":{}}"""
                                    val answer = JSONObject().put("jsonrpc", "2.0").put("id", request.get("id")).put("result", result)
                                    out.write((notification + answer.toString()).toByteArray())
                                    out.flush()
                                }
                            }
                        }
                    }
                }
            }
        }

        fun connect(): KodiConnection {
            attempts++
            if (attempts <= notOpenFor) throw IOException("not listening yet")
            return KodiConnection("127.0.0.1", server.localPort)
        }

        fun methods() = received.map { it.getString("method") }
        override fun close() = server.close()
    }

    @Test
    fun aCallSkipsKodisNotificationsAndFindsItsAnswer() {
        FakeKodi().use { kodi ->
            kodi.connect().use { connection ->
                val answer = connection.call(KodiRpc.ping(7))
                assertNotNull(answer)
                assertEquals("pong", answer!!.getString("result"))
            }
        }
    }

    @Test
    fun homeWaitsForAColdKodiThenOpensInicio() {
        FakeKodi(notOpenFor = 3).use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect, sleep = {}, nonce = { "1" })
            val connection = bridge.waitReady(timeoutMs = 5_000)!!
            connection.use { bridge.run(it, KodiCommand.Home) }
            assertEquals(4, kodi.attempts)
            assertEquals(listOf("JSONRPC.Ping", "XBMC.GetInfoBooleans", "XBMC.GetInfoLabels", "XBMC.GetInfoBooleans",
                "GUI.ActivateWindow"), kodi.methods())
            assertEquals("home", kodi.received.last().getJSONObject("params").getString("window"))
            assertEquals("sent", bridge.homeOutcome)
            assertEquals("Lavender", bridge.theme) // the overlay's colours come from Kodyfin's theme
        }
    }

    @Test
    fun homeSendsNothingWhenKodyfinIsAlreadyOnInicio() {
        // Sending it again would reset Inicio's focus: the flashing the household saw
        FakeKodi(onInicio = true).use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect, sleep = {}, nonce = { "1" })
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Home)) }
            assertFalse("GUI.ActivateWindow" in kodi.methods())
            assertEquals("already on Inicio", bridge.homeOutcome)
        }
    }

    @Test
    fun withKodyfinsHandshakeItsServiceDecides() {
        FakeKodi(capability = "1").use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect, sleep = {}, nonce = { "1" })
            bridge.waitReady()!!.use { bridge.run(it, KodiCommand.Resume(id, 99, id, false)) }
            val last = kodi.received.last()
            assertEquals("JSONRPC.NotifyAll", last.getString("method"))
            assertEquals("play", last.getJSONObject("params").getString("message"))
            assertEquals(99L, last.getJSONObject("params").getJSONObject("data").getLong("ticks"))
        }
    }

    @Test
    fun withoutItAResumeOpensTheTitlesPage() {
        FakeKodi().use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect, sleep = {}, nonce = { "7" })
            bridge.waitReady()!!.use { bridge.run(it, KodiCommand.Resume(id, 99, id, true)) }
            val params = kodi.received.last().getJSONObject("params")
            assertEquals("videos", params.getString("window"))
            assertEquals(Kodyfin.pageUrl(id, true, "7"), params.getJSONArray("parameters").getString(0))
        }
    }

    @Test
    fun theBackgroundSyncTellsAKodyfinThatAnswers() {
        FakeKodi(capability = "1").use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect)
            assertEquals("told", bridge.updatedIfAnswering(timeoutMs = 2_000))
            assertEquals(listOf("XBMC.GetInfoLabels", "JSONRPC.NotifyAll"), kodi.methods())
            val params = kodi.received.last().getJSONObject("params")
            assertEquals(Kodyfin.SENDER, params.getString("sender"))
            assertEquals("updated", params.getString("message"))
            assertEquals("Lavender", bridge.theme)
        }
    }

    @Test
    fun aKodiWithoutKodyfinsServiceIsToldNothing() {
        FakeKodi().use { kodi ->
            val outcome = KodiBridge(connect = kodi::connect).updatedIfAnswering(timeoutMs = 2_000)
            assertEquals("not told: its service does not answer the companion", outcome)
            assertEquals(listOf("XBMC.GetInfoLabels"), kodi.methods())
        }
    }

    @Test
    fun aFrozenKodiIsNotWaitedFor() {
        // Android froze it behind another app: the socket takes the question, nobody answers
        FakeKodi(capability = "1", frozen = true).use { kodi ->
            val started = System.currentTimeMillis()
            val outcome = KodiBridge(connect = kodi::connect).updatedIfAnswering(timeoutMs = 300)
            val took = System.currentTimeMillis() - started
            assertEquals("not told: no answer within 300 ms (Kodi behind another app)", outcome)
            assertTrue("took $took ms", took < 2_000)
            Thread.sleep(100)
            // Only the handshake's question waits for it, never the news itself
            assertEquals(listOf("XBMC.GetInfoLabels"), kodi.methods())
        }
    }

    @Test
    fun noKodiNoWait() {
        val outcome = KodiBridge(connect = { throw IOException("connection refused") }).updatedIfAnswering()
        assertEquals("not told: Kodi is not running", outcome)
    }

    @Test
    fun homeUnderTheCoverTellsKodyfinWhichPlaysItsOwnEntry() {
        FakeKodi(capability = "1", entry = "1").use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect)
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Inicio(cover = true))) }
            assertTrue(bridge.entry)
            val params = kodi.received.last().getJSONObject("params")
            assertEquals("home", params.getString("message"))
            assertTrue(params.getJSONObject("data").getBoolean("cover"))
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Entry)) }
            assertEquals("entry", kodi.received.last().getJSONObject("params").getString("message"))
        }
    }

    @Test
    fun homeInsideKodyfinSaysItWasTheKey() {
        FakeKodi(capability = "1", entry = "1").use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect)
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Inicio(cover = false))) }
            val data = kodi.received.last().getJSONObject("params").getJSONObject("data")
            assertTrue(data.getBoolean("key"))
            assertFalse(data.has("cover"))
            assertEquals("to Kodyfin's handler", bridge.homeOutcome)
        }
    }

    @Test
    fun anOlderKodyfinGetsHomeAsBeforeAndNoEntry() {
        // 0.7.0's service: it handles the companion, reads no data and plays no entry of its own
        FakeKodi(capability = "1").use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect)
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Inicio(cover = true))) }
            assertFalse(bridge.entry) // so the cover fades as before
            assertEquals("home", kodi.received.last().getJSONObject("params").getString("message"))
            kodi.connect().use { assertFalse(bridge.run(it, KodiCommand.Entry)) }
            assertFalse("JSONRPC.NotifyAll" in kodi.methods().takeLast(1))
        }
    }

    @Test
    fun withoutKodyfinsServiceHomeIsKodisOwn() {
        FakeKodi().use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect)
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Inicio(cover = false))) }
            assertEquals("home", kodi.received.last().getJSONObject("params").getString("window"))
            assertFalse(bridge.entry)
        }
        FakeKodi(onInicio = true).use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect)
            kodi.connect().use { assertTrue(bridge.run(it, KodiCommand.Inicio(cover = false))) }
            assertEquals("already on Inicio", bridge.homeOutcome)
            assertFalse("GUI.ActivateWindow" in kodi.methods())
        }
    }

    @Test
    fun aFrozenKodiAnswersHomeInsideKodyfinInNoTime() {
        // Home inside Kodyfin falls back to Google TV's own Home when Kodi does not answer: not after 3 s
        FakeKodi(capability = "1", frozen = true).use { kodi ->
            val started = System.currentTimeMillis()
            val answered = kodi.connect().use { KodiBridge(connect = kodi::connect, answerMs = 300).run(it, KodiCommand.Inicio(cover = false)) }
            assertFalse(answered)
            assertTrue(System.currentTimeMillis() - started < 2_000)
        }
    }

    @Test
    fun aWebServerThatListensIsLeftAlone() {
        FakeKodi().use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect, sleep = {})
            val outcome = kodi.connect().use { bridge.ensureWebServer(it, listening = { port -> port == 8080 }) }
            assertTrue(outcome, outcome.startsWith("web server listening on 8080"))
            assertFalse("Settings.SetSettingValue" in kodi.methods())
        }
    }

    @Test
    fun aWebServerThatFailedAtBootIsRestarted() {
        FakeKodi().use { kodi ->
            var clock = 0L
            val bridge = KodiBridge(connect = kodi::connect, sleep = { clock += it }, now = { clock })
            val outcome = kodi.connect().use { c ->
                // Nothing listens until the setting went off and on again
                bridge.ensureWebServer(c, listening = { kodi.methods().count { m -> m == "Settings.SetSettingValue" } == 2 })
            }
            assertEquals("web server not listening on 8080: restarted, now listening", outcome)
            val sets = kodi.received.filter { it.getString("method") == "Settings.SetSettingValue" }
                .map { it.getJSONObject("params").getBoolean("value") }
            assertEquals(listOf(false, true), sets)
            assertTrue("it waited its 30 s first", clock >= 30_000)
        }
    }

    @Test
    fun aWebServerTurnedOffInKodiStaysOff() {
        FakeKodi(webserver = false).use { kodi ->
            val bridge = KodiBridge(connect = kodi::connect, sleep = {})
            val outcome = kodi.connect().use { bridge.ensureWebServer(it, listening = { false }) }
            assertEquals("web server off in Kodi's settings: left alone", outcome)
            assertFalse("Settings.SetSettingValue" in kodi.methods())
        }
    }
}
