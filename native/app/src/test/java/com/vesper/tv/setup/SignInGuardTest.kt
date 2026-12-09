package com.vesper.tv.setup

import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Guard
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.Collections

/**
 * What the Guard lets the first-run wizard send: its three sign-in writes, by POST with no query, to the Jellyfin it is
 * signing into alone and under that one's path; never Quick Connect's approval; the dry run lets them through, as Trakt's
 * sign-in. And plain http within the home network alone. Nothing leaves the computer: the last interceptor stands in.
 */
class SignInGuardTest {
    private val signIn = Guard.Home("media.example.test", 443, "/jellyfin")
    private val routes = listOf("/QuickConnect/Initiate", "/Users/AuthenticateWithQuickConnect", "/Users/AuthenticateByName")

    @After
    fun dryRunOff() {
        DryRun.standIn(false)
    }

    @Test
    fun theSignInGoesToTheJellyfinBeingSignedIntoAlone() {
        for (route in routes) {
            val path = "/jellyfin$route"
            assertNull(route, Guard.verdict("POST", path, "media.example.test", 443, null, signIn = signIn))
            assertNull(route, Guard.verdict("POST", path, "MEDIA.example.test", 443, "", signIn = signIn))
            // No sign-in under way, another host or port, outside its path, a query, another method: refused
            assertNotNull(route, Guard.verdict("POST", path, "media.example.test", 443, null))
            assertNotNull(route, Guard.verdict("POST", path, "other.example.test", 443, null, signIn = signIn))
            assertNotNull(route, Guard.verdict("POST", path, "media.example.test", 8096, null, signIn = signIn))
            assertNotNull(route, Guard.verdict("POST", route, "media.example.test", 443, null, signIn = signIn))
            assertNotNull(route, Guard.verdict("POST", path, "media.example.test", 443, "secret=x", signIn = signIn))
            assertNotNull(route, Guard.verdict("PUT", path, "media.example.test", 443, null, signIn = signIn))
            assertNotNull(route, Guard.verdict("DELETE", path, "media.example.test", 443, null, signIn = signIn))
            // The configured Jellyfin's own writes do not include them
            assertNotNull(route, Guard.verdict("POST", path, "media.example.test", 443, null, home = signIn))
        }
    }

    @Test
    fun approvingACodeIsNeverVespers() {
        for (path in listOf("/jellyfin/QuickConnect/Authorize", "/jellyfin/QuickConnect/Initiate/x", "/jellyfin/Users/New",
                "/jellyfin/Users/AuthenticateByName/x", "/jellyfin/Sessions/Logout", "/jellyfin/Auth/Keys")) {
            assertNotNull(path, Guard.verdict("POST", path, "media.example.test", 443, null, signIn = signIn))
        }
        assertNotNull(Guard.verdict("POST", "/jellyfin/QuickConnect/Authorize", "media.example.test", 443, "code=482915",
            signIn = signIn))
    }

    @Test
    fun itsReadsGoAsReadsDo() {
        for (path in listOf("/jellyfin/System/Info/Public", "/jellyfin/QuickConnect/Enabled", "/jellyfin/QuickConnect/Connect")) {
            assertNull(path, Guard.verdict("GET", path, "media.example.test", 443, "secret=x"))
        }
    }

    /** An app client behind the Guard; the network stand-in answers 200 and keeps what reached it. */
    private class Net(configured: String?, signingInto: String?) {
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(Guard(jellyfin = { configured }, signIn = { signingInto }))
            .addInterceptor { chain ->
                val request = chain.request()
                heard += "${request.method} ${request.url.host}${request.url.encodedPath}"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType())).build()
            }
            .build()

        fun send(method: String, url: String): Int {
            val body = if (method == "GET") null else "{}".toRequestBody("application/json".toMediaType())
            return client.newCall(Request.Builder().url(url).method(method, body).build()).execute().use { it.code }
        }
    }

    @Test
    fun theDryRunLetsTheSignInThrough() {
        // Signing in again to the configured Jellyfin: its sign-in goes, its own writes are kept back as ever
        val net = Net("https://media.example.test/jellyfin", "https://media.example.test/jellyfin")
        DryRun.standIn(true)
        for (route in routes) assertEquals(route, 200, net.send("POST", "https://media.example.test/jellyfin$route"))
        assertEquals(204, net.send("POST", "https://media.example.test/jellyfin/UserPlayedItems/0f1e2d3c4b5a49788796a5b4c3d2e1f0"))
        assertEquals(routes.map { "POST media.example.test/jellyfin$it" }, net.heard.toList())
        assertTrue(runCatching { net.send("POST", "https://media.example.test/jellyfin/QuickConnect/Authorize") }
            .exceptionOrNull() is IOException)
    }

    @Test
    fun withNoSignInUnderWayItsWritesAreRefused() {
        val net = Net("https://media.example.test/jellyfin", null)
        for (route in routes) {
            assertTrue(route, runCatching { net.send("POST", "https://media.example.test/jellyfin$route") }.exceptionOrNull() is IOException)
        }
        assertEquals(listOf<String>(), net.heard.toList())
    }

    @Test
    fun plainHttpWithinTheHomeNetworkAlone() {
        for (address in listOf("192.168.1.50", "10.0.0.7", "172.16.4.2", "172.31.255.1", "169.254.10.20", "127.0.0.1",
                "fd12:3456:789a::5", "fc00::1", "fe80::1", "::1")) {
            assertTrue(address, Guard.HomeNetworkOnly.homeNetwork(InetAddress.getByName(address)))
        }
        // The internet, a carrier's shared space (100.64/10), documentation's ranges
        for (address in listOf("203.0.113.9", "8.8.8.8", "100.64.0.1", "172.32.0.1", "2001:db8::1", "2a00:1450:4003::1")) {
            assertFalse(address, Guard.HomeNetworkOnly.homeNetwork(InetAddress.getByName(address)))
        }
        assertFalse(Guard.HomeNetworkOnly.homeNetwork(null))
    }

    @Test
    fun plainHttpWithoutAKnownConnectionIsRefusedBeforeItLeaves() {
        // Ahead of the connection (an application interceptor here) nothing says where it goes: refused
        val heard = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Guard.HomeNetworkOnly)
            .addInterceptor { chain ->
                heard += chain.request().url.toString()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("".toResponseBody(null)).build()
            }
            .build()
        val refused = runCatching { client.newCall(Request.Builder().url("http://media.example.test/System/Info/Public").build()).execute() }
        assertTrue(refused.exceptionOrNull() is Guard.CleartextRefused)
        assertEquals(200, client.newCall(Request.Builder().url("https://media.example.test/System/Info/Public").build()).execute().code)
        assertEquals(listOf("https://media.example.test/System/Info/Public"), heard)
    }
}
