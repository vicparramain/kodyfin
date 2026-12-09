package com.vesper.tv.setup

import com.vesper.tv.jellyfin.Guard
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.util.Collections
import javax.net.ssl.SSLHandshakeException

/**
 * The sign-in's requests as the app's client sends them (behind the Guard and its home-network check), to a fake Jellyfin
 * on the computer's loopback that answers as Jellyfin 10.11 does; and the answers' parsing. No real Jellyfin is asked,
 * and every value is invented.
 */
class SignInClientTest {
    /** A Jellyfin of a few routes under [base], one request at a time; [heard] keeps each request's method and target. */
    private class FakeJellyfin(private val base: String = "") : AutoCloseable {
        private val socket = ServerSocket().apply { bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0)) }
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val authorizations: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var quickOn = true
        @Volatile var approved = false
        val address = "http://127.0.0.1:${socket.localPort}$base"

        init {
            Thread({
                while (!socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (closed: IOException) {
                        break
                    }
                    client.use { connection ->
                        val request = PhonePage.read(connection.getInputStream()) ?: return@use
                        val (code, body) = answer(request)
                        val bytes = body.toByteArray()
                        val head = "HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        connection.getOutputStream().apply {
                            write(head.toByteArray())
                            write(bytes)
                            flush()
                        }
                    }
                }
            }, "fake-jellyfin").apply { isDaemon = true }.start()
        }

        private fun answer(request: PhonePage.Request): Pair<Int, String> {
            heard += "${request.method} ${request.target}"
            val body = String(request.body, Charsets.UTF_8)
            bodies += body
            request.headers["authorization"]?.let { authorizations += it }
            val path = request.target.substringBefore('?')
            val query = request.target.substringAfter('?', "")
            if (!path.startsWith(base)) return 404 to ""
            return when (request.method to path.removePrefix(base)) {
                "GET" to "/System/Info/Public" -> 200 to """{"LocalAddress":"http://127.0.0.1","ServerName":"Jellyfin de prueba",""" +
                    """"Version":"10.11.5","ProductName":"Jellyfin Server","OperatingSystem":"","Id":"$SERVER_ID",""" +
                    """"StartupWizardCompleted":true}"""
                "POST" to "/QuickConnect/Initiate" -> if (!quickOn) 401 to "" else 200 to
                    """{"Authenticated":false,"Secret":"$SECRET","Code":"482915","DeviceId":"x","DeviceName":"y",""" +
                    """"AppName":"Vesper","AppVersion":"0.1.0","DateAdded":"2026-12-09T10:00:00.0000000Z"}"""
                "GET" to "/QuickConnect/Connect" -> if (query != "secret=$SECRET") 404 to "" else 200 to
                    """{"Authenticated":$approved,"Secret":"$SECRET","Code":"482915"}"""
                "POST" to "/Users/AuthenticateWithQuickConnect" ->
                    if (approved && JSONObject(body).optString("Secret") == SECRET) 200 to ACCOUNT else 400 to ""
                "POST" to "/Users/AuthenticateByName" -> {
                    val json = JSONObject(body)
                    if (json.optString("Username") == "alba" && json.optString("Pw") == "contraseña-inventada") 200 to ACCOUNT
                    else 401 to ""
                }
                else -> 404 to ""
            }
        }

        override fun close() {
            socket.close()
        }
    }

    private val servers = mutableListOf<FakeJellyfin>()
    private var target: String? = null

    @After
    fun closeAll() {
        servers.forEach { it.close() }
    }

    private fun jellyfin(base: String = ""): FakeJellyfin = FakeJellyfin(base).also { servers += it }

    /** The app's client as VesperApp builds it: the Guard first, and its home-network check on each connection. */
    private val client = SignInClient(
        OkHttpClient.Builder()
            .addInterceptor(Guard(signIn = { target }))
            .addNetworkInterceptor(Guard.HomeNetworkOnly)
            .build(),
        Identity("Vesper", "Salón", "fedcba9876543210fedcba9876543210", "0.1.0"))

    @Test
    fun findsJellyfinAndItsBaseUnderItsPath() = runBlocking {
        val jellyfin = jellyfin("/jellyfin")
        val (base, info) = client.find(listOf(jellyfin.address))
        assertEquals(jellyfin.address, base)
        assertEquals(PublicInfo(SERVER_ID, "Jellyfin de prueba", "10.11.5"), info)
        assertEquals(listOf("GET /jellyfin/System/Info/Public"), jellyfin.heard.toList())
    }

    @Test
    fun anAddressWhereJellyfinIsNotSaysSo() = runBlocking {
        val jellyfin = jellyfin("/jellyfin")
        val failed = runCatching { client.find(listOf(jellyfin.address.removeSuffix("/jellyfin") + "/other")) }.exceptionOrNull()
        assertEquals(Trouble.NOT_JELLYFIN, (failed as SignInException).trouble)
        // Nothing listening: not found
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val nobody = runCatching { client.find(listOf("http://127.0.0.1:$port")) }.exceptionOrNull()
        assertEquals(Trouble.NOT_FOUND, (nobody as SignInException).trouble)
    }

    @Test
    fun quickConnectsWholeWay() = runBlocking {
        val jellyfin = jellyfin()
        target = jellyfin.address
        val code = client.initiate(jellyfin.address)!!
        assertEquals("482915", code.code)
        assertEquals(false, client.approved(jellyfin.address, code.secret))
        jellyfin.approved = true
        assertEquals(true, client.approved(jellyfin.address, code.secret))
        val account = client.withQuickConnect(jellyfin.address, code.secret)
        assertEquals(TOKEN, account.token)
        assertEquals("Alba", account.userName)
        assertEquals(listOf("POST /QuickConnect/Initiate", "GET /QuickConnect/Connect?secret=$SECRET",
            "GET /QuickConnect/Connect?secret=$SECRET", "POST /Users/AuthenticateWithQuickConnect"), jellyfin.heard.toList())
        // Each request says who asks: Vesper on this TV, with no token yet
        for (said in jellyfin.authorizations) {
            assertTrue(said, said.startsWith("MediaBrowser "))
            assertTrue(said, said.contains("Client=\"Vesper\""))
            assertTrue(said, said.contains("DeviceId=\"fedcba9876543210fedcba9876543210\""))
            assertFalse(said, said.contains("Token="))
        }
        assertEquals(4, jellyfin.authorizations.size)
    }

    @Test
    fun aForgottenCodeAndQuickConnectOff() = runBlocking {
        val jellyfin = jellyfin()
        target = jellyfin.address
        assertNull(client.approved(jellyfin.address, "another-secret"))
        jellyfin.quickOn = false
        assertNull(client.initiate(jellyfin.address))
    }

    @Test
    fun thePasswordWayAndAWrongPassword() = runBlocking {
        val jellyfin = jellyfin()
        target = jellyfin.address
        assertNull(client.withPassword(jellyfin.address, "alba", "otra"))
        val account = client.withPassword(jellyfin.address, "alba", "contraseña-inventada")!!
        assertEquals(TOKEN, account.token)
        assertEquals(JSONObject().put("Username", "alba").put("Pw", "contraseña-inventada").toString(), jellyfin.bodies.last())
    }

    @Test
    fun theSignInGoesOnlyToTheJellyfinBeingSignedInto() = runBlocking {
        val jellyfin = jellyfin()
        // No sign-in under way: the Guard sends none of its writes
        target = null
        assertTrue(runCatching { client.initiate(jellyfin.address) }.isFailure)
        assertTrue(runCatching { client.withPassword(jellyfin.address, "alba", "contraseña-inventada") }.isFailure)
        // Another Jellyfin's sign-in under way: neither
        target = "http://127.0.0.1:1"
        assertTrue(runCatching { client.initiate(jellyfin.address) }.isFailure)
        assertEquals(listOf<String>(), jellyfin.heard.toList())
    }

    @Test
    fun answersAreReadAsJellyfinWritesThem() {
        assertEquals(PublicInfo(SERVER_ID, "Casa", "10.11.5"), SignInClient.parseInfo(
            """{"ServerName":"Casa","Version":"10.11.5","ProductName":"Jellyfin Server","Id":"$SERVER_ID"}"""))
        // Emby says it is Emby; an answer without an id or a version is no Jellyfin's
        assertNull(SignInClient.parseInfo("""{"ServerName":"Casa","Version":"4.8","ProductName":"Emby Server","Id":"$SERVER_ID"}"""))
        assertNull(SignInClient.parseInfo("""{"ServerName":"Casa","Id":"$SERVER_ID"}"""))
        assertNull(SignInClient.parseInfo("<html>"))
        assertEquals(QuickCode(SECRET, "482915"), SignInClient.parseCode("""{"Secret":"$SECRET","Code":"482915"}"""))
        assertNull(SignInClient.parseCode("""{"Secret":"","Code":"482915"}"""))
        assertEquals(true, SignInClient.parseApproved("""{"Authenticated":true}"""))
        assertEquals(false, SignInClient.parseApproved("""{"Authenticated":false}"""))
        assertNull(SignInClient.parseApproved("""{}"""))
        assertEquals(Account(TOKEN, "Alba", USER_ID), SignInClient.parseAccount(ACCOUNT))
        assertNull(SignInClient.parseAccount("""{"User":{"Name":"Alba"},"AccessToken":"with space"}"""))
    }

    @Test
    fun failuresSayWhatWentWrong() {
        assertEquals(Trouble.INSECURE, SignInClient.troubleOf(Guard.CleartextRefused()))
        assertEquals(Trouble.CERTIFICATE, SignInClient.troubleOf(SSLHandshakeException("self-signed")))
        assertEquals(Trouble.NOT_FOUND, SignInClient.troubleOf(UnknownHostException("media.example.net")))
        assertEquals(Trouble.NOT_FOUND, SignInClient.troubleOf(ConnectException("refused")))
        assertEquals(Trouble.CERTIFICATE, SignInClient.troubleOf(IOException("wrapped", SSLHandshakeException("expired"))))
    }

    @Test
    fun secretsNeverPrint() {
        val account = Account(TOKEN, "Alba", USER_ID)
        assertFalse(account.toString().contains(TOKEN))
        assertFalse(QuickCode(SECRET, "482915").toString().contains(SECRET))
        assertFalse(QuickCode(SECRET, "482915").toString().contains("482915"))
    }

    private companion object {
        const val SERVER_ID = "0f3c1a2b4d5e6f708192a3b4c5d6e7f8"
        const val SECRET = "5e9f0c1d2b3a4f5e6d7c8b9a0f1e2d3c4b5a69788796a5b4c3d2e1f00f1e2d3c"
        const val TOKEN = "a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5"
        const val USER_ID = "4f1c2d3e4a5b4c6d8e9f0a1b2c3d4e5f"
        val ACCOUNT = """{"User":{"Name":"Alba","ServerId":"$SERVER_ID","Id":"$USER_ID"},"SessionInfo":{},""" +
            """"AccessToken":"$TOKEN","ServerId":"$SERVER_ID"}"""
    }
}
