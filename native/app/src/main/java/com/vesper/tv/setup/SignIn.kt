package com.vesper.tv.setup

import com.vesper.tv.jellyfin.Guard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * The Jellyfin the first-run wizard is signing into, for the Guard (jellyfin/Guard.kt's SIGN_IN): set once the wizard has
 * found Jellyfin at an address, null again when it closes. Only there do the sign-in's POSTs go.
 */
object SignInTarget {
    @Volatile
    var address: String? = null
}

/** What Jellyfin says of itself to anyone (GET /System/Info/Public): its id, its name and its version. */
data class PublicInfo(val id: String, val name: String, val version: String)

/** A signed-in account: the token, and whose it is (the name shows on the TV; neither is ever logged). */
data class Account(val token: String, val userName: String, val userId: String) {
    override fun toString(): String = "Account(token ${token.length} chars)"
}

/** Quick Connect's request: the secret Vesper asks with, and the code the household types on the phone. */
data class QuickCode(val secret: String, val code: String) {
    override fun toString(): String = "QuickCode(${code.length} digits)"
}

/** Why Jellyfin could not be reached or would not sign in, as the screens tell it. */
enum class Trouble {
    /** What was given cannot be an address at all. */
    INVALID,
    /** The TV has no network: nothing answers, not even a name. */
    OFFLINE,
    /** The name is unknown, or nothing answers there. */
    NOT_FOUND,
    /** Something answers, but not as Jellyfin. */
    NOT_JELLYFIN,
    /** Plain http outside the home network (Guard.HomeNetworkOnly). */
    INSECURE,
    /** https whose certificate Android does not trust. */
    CERTIFICATE,
    /** Jellyfin answered with an error of its own. */
    SERVER,
}

/** A failure of the sign-in's requests, with what the screens say of it. */
class SignInException(val trouble: Trouble, cause: Throwable? = null) : IOException(trouble.name, cause)

/**
 * The sign-in's requests to one Jellyfin, each a documented route of its API (native/tools/check_routes.py checks them
 * against the server's own document): fakes stand in for it in the tests.
 */
interface JellyfinSignIn {
    /** GET /System/Info/Public at each of [candidates] in turn: the first that answers as Jellyfin, and its address. */
    suspend fun find(candidates: List<String>): Pair<String, PublicInfo>

    /** POST /QuickConnect/Initiate: a code to approve on the phone; null when Quick Connect is off on this server. */
    suspend fun initiate(base: String): QuickCode?

    /** GET /QuickConnect/Connect: whether the code was approved; null once the request is gone (expired). */
    suspend fun approved(base: String, secret: String): Boolean?

    /** POST /Users/AuthenticateWithQuickConnect, once the code was approved: the token. */
    suspend fun withQuickConnect(base: String, secret: String): Account

    /** POST /Users/AuthenticateByName: the token; null when the name or the password is wrong. */
    suspend fun withPassword(base: String, user: String, password: String): Account?
}

/**
 * [JellyfinSignIn] through the app's client, so the Guard sees each request: its reads go as reads do, and its three
 * POSTs only to the server [SignInTarget] names. The header says who signs in ([identity]): the token Jellyfin gives is
 * that device's. No redirect is followed by a POST (the address was settled by [find]'s read); nothing is logged here.
 */
class SignInClient(http: OkHttpClient, private val identity: Identity) : JellyfinSignIn {
    /** Short waits: a wrong address should not hold the wizard for long. */
    private val reads = http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS).build()
    private val posts = reads.newBuilder().followRedirects(false).followSslRedirects(false).build()

    override suspend fun find(candidates: List<String>): Pair<String, PublicInfo> {
        var worst: SignInException? = null
        for (candidate in candidates) {
            try {
                return info(candidate)
            } catch (failed: SignInException) {
                // What says most: a Jellyfin that refused beats an address where nothing answered
                if (worst == null || failed.trouble.ordinal > worst.trouble.ordinal) worst = failed
            }
        }
        throw worst ?: SignInException(Trouble.NOT_FOUND)
    }

    private suspend fun info(candidate: String): Pair<String, PublicInfo> {
        val request = Request.Builder().url(candidate + Addresses.INFO).header("Accept", "application/json").build()
        return send(reads.newCall(request)) { response ->
            if (!response.isSuccessful) throw SignInException(Trouble.NOT_JELLYFIN)
            val info = parseInfo(response.body?.string().orEmpty()) ?: throw SignInException(Trouble.NOT_JELLYFIN)
            val base = Addresses.baseOf(response.request.url.toString()) ?: throw SignInException(Trouble.NOT_JELLYFIN)
            base to info
        }
    }

    override suspend fun initiate(base: String): QuickCode? {
        val request = authorized(base + "/QuickConnect/Initiate").post(EMPTY).build()
        return send(posts.newCall(request)) { response ->
            when {
                // Quick Connect off: 401 (Jellyfin's QuickConnectManager); an older server's GET route: 404 or 405
                response.code == 401 || response.code == 403 || response.code == 404 || response.code == 405 -> null
                !response.isSuccessful -> throw SignInException(Trouble.SERVER)
                else -> parseCode(response.body?.string().orEmpty()) ?: throw SignInException(Trouble.SERVER)
            }
        }
    }

    override suspend fun approved(base: String, secret: String): Boolean? {
        val url = (base + "/QuickConnect/Connect").toHttpUrl().newBuilder().addQueryParameter("secret", secret).build()
        val request = authorized(url.toString()).get().build()
        return send(reads.newCall(request)) { response ->
            when {
                response.code == 404 -> null
                !response.isSuccessful -> throw SignInException(Trouble.SERVER)
                else -> parseApproved(response.body?.string().orEmpty()) ?: throw SignInException(Trouble.SERVER)
            }
        }
    }

    override suspend fun withQuickConnect(base: String, secret: String): Account {
        val body = JSONObject().put("Secret", secret).toString().toRequestBody(JSON)
        val request = authorized(base + "/Users/AuthenticateWithQuickConnect").post(body).build()
        return send(posts.newCall(request)) { response ->
            if (!response.isSuccessful) throw SignInException(Trouble.SERVER)
            parseAccount(response.body?.string().orEmpty()) ?: throw SignInException(Trouble.SERVER)
        }
    }

    override suspend fun withPassword(base: String, user: String, password: String): Account? {
        val body = JSONObject().put("Username", user).put("Pw", password).toString().toRequestBody(JSON)
        val request = authorized(base + "/Users/AuthenticateByName").post(body).build()
        return send(posts.newCall(request)) { response ->
            when {
                // Wrong name or password (and a user Jellyfin has locked): 401
                response.code == 401 || response.code == 403 -> null
                !response.isSuccessful -> throw SignInException(Trouble.SERVER)
                else -> parseAccount(response.body?.string().orEmpty()) ?: throw SignInException(Trouble.SERVER)
            }
        }
    }

    private fun authorized(url: String) = Request.Builder().url(url).header("Accept", "application/json")
        .header("Authorization", AuthorizationHeaderBuilder.buildHeader(identity.client, identity.version, identity.deviceId,
            identity.device, null))

    private suspend fun <T> send(call: Call, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        try {
            call.execute().use(read)
        } catch (failed: SignInException) {
            throw failed
        } catch (failed: IOException) {
            throw SignInException(troubleOf(failed), failed)
        } catch (failed: JSONException) {
            throw SignInException(Trouble.NOT_JELLYFIN, failed)
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val EMPTY = ByteArray(0).toRequestBody(null)

        /** What a failed request says to the household. */
        fun troubleOf(failed: Throwable): Trouble = when (failed) {
            is Guard.CleartextRefused -> Trouble.INSECURE
            // Android's own policy: plain http reaches the soundbar's names alone (res/xml/network_security_config.xml)
            is UnknownServiceException -> Trouble.INSECURE
            is SSLException -> Trouble.CERTIFICATE
            is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException ->
                Trouble.NOT_FOUND
            else -> if (failed.cause != null && failed.cause !== failed) troubleOf(failed.cause!!) else Trouble.NOT_FOUND
        }

        /** /System/Info/Public's answer: null unless it is Jellyfin's (an id and a version; Emby says it is Emby). */
        fun parseInfo(text: String): PublicInfo? = try {
            val json = JSONObject(text)
            val id = json.optString("Id").trim()
            val version = json.optString("Version").trim()
            val product = json.optString("ProductName")
            if (id.isEmpty() || version.isEmpty() || product.contains("Emby", ignoreCase = true)) null
            else PublicInfo(id, clean(json.optString("ServerName")), version)
        } catch (e: JSONException) {
            null
        }

        /** /QuickConnect/Initiate's answer: its secret and its code. */
        fun parseCode(text: String): QuickCode? = try {
            val json = JSONObject(text)
            val secret = json.optString("Secret").trim()
            val code = json.optString("Code").trim()
            if (secret.isEmpty() || code.isEmpty() || code.length > 12) null else QuickCode(secret, code)
        } catch (e: JSONException) {
            null
        }

        /** /QuickConnect/Connect's answer: whether the code was approved. */
        fun parseApproved(text: String): Boolean? = try {
            val json = JSONObject(text)
            if (!json.has("Authenticated")) null else json.optBoolean("Authenticated", false)
        } catch (e: JSONException) {
            null
        }

        /** An AuthenticationResult: the token and the user's name and id. */
        fun parseAccount(text: String): Account? = try {
            val json = JSONObject(text)
            val token = json.optString("AccessToken").trim()
            val user = json.optJSONObject("User")
            val name = clean(user?.optString("Name").orEmpty())
            val id = user?.optString("Id").orEmpty().trim()
            if (token.isEmpty() || token.any { it.isWhitespace() }) null else Account(token, name, id)
        } catch (e: JSONException) {
            null
        }

        /** A name another device sent: printable, 60 characters at most. */
        fun clean(text: String): String = text.filter { !it.isISOControl() }.trim().take(60).trim()
    }
}
