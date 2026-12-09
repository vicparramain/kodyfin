package com.vesper.tv.sonos

import com.vesper.tv.jellyfin.Guard
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** What a speaker answered: its HTTP status and body; [dryRun] when the PC's dry run answered in its place, unsent. */
class Heard(val code: Int, val body: String, val dryRun: Boolean = false)

/**
 * How Vesper reaches a speaker: [OkHttpLink] on the device, a fake in the tests. Each throws [SonosError] when nothing
 * answers.
 */
interface SonosLink {
    /** A GET of [path] from the speaker at [address] (its description). */
    fun get(address: String, path: String): Heard

    /** A RenderingControl call ([action], its envelope [body]) to the speaker at [address]. */
    fun post(address: String, action: String, body: String): Heard
}

/**
 * The speaker, as Vesper keeps it: its private address on the home network, its UDN (to know it again after a search)
 * and its model, which Ajustes and the player show. None of them is ever logged: [toString] says "a speaker".
 */
data class Speaker(val address: String, val udn: String, val model: String) {
    override fun toString() = "a speaker"
}

/** A search's outcome: the soundbar, if one answered, and how many players answered and were described (for the log). */
class Search(val speaker: Speaker?, val heard: Int, val described: Int)

/** The speaker's calls (Kodyfin's describe, get_eq, set_eq and find) over a [SonosLink]. */
class SonosClient(private val link: SonosLink) {
    /** The player at [address], described; null for a device that is no Sonos player with a RenderingControl. */
    fun describe(address: String): Speaker? {
        val heard = link.get(address, Sonos.DESCRIPTION)
        if (heard.code != 200) return null
        val description = Sonos.describe(heard.body) ?: return null
        return Speaker(address, description.udn, description.model)
    }

    /** Whether [eq] is on in [speaker]. */
    fun read(speaker: Speaker, eq: Eq): Boolean {
        val heard = link.post(speaker.address, Sonos.GET_EQ, Sonos.getEq(eq))
        val value = Sonos.answer(heard.code, heard.body, Sonos.GET_EQ)["CurrentValue"]?.toIntOrNull()
            ?: throw SonosError("GetEQ ${eq.type}: no CurrentValue")
        return value > 0
    }

    /** [eq] set on or off in [speaker]: true once the speaker took it, false when the dry run kept it unsent. */
    fun write(speaker: Speaker, eq: Eq, on: Boolean): Boolean {
        val heard = link.post(speaker.address, Sonos.SET_EQ, Sonos.setEq(eq, on))
        if (heard.dryRun) return false
        Sonos.answer(heard.code, heard.body, Sonos.SET_EQ)
        return true
    }

    /**
     * The soundbar among the players a search heard at [addresses]: each described, and the first that reads its
     * NightMode (the one [kept] first, by its UDN, should there be several); [stop] ends the search before a request.
     */
    fun find(addresses: List<String>, kept: Speaker?, stop: () -> Boolean = { false }): Search {
        val speakers = ArrayList<Speaker>()
        for (address in addresses) {
            if (stop()) return Search(null, addresses.size, speakers.size)
            val speaker = try {
                describe(address)
            } catch (e: SonosError) {
                null
            }
            speaker?.let { speakers += it }
        }
        for (speaker in speakers.sortedBy { it.udn != kept?.udn }) {
            if (stop()) break
            try {
                read(speaker, Eq.NIGHT)
                return Search(speaker, addresses.size, speakers.size)
            } catch (e: SonosError) {
                continue
            }
        }
        return Search(null, addresses.size, speakers.size)
    }
}

/**
 * A speaker's requests through the app's OkHttp client, so the Guard sees each one (jellyfin/Guard.kt: the description
 * by GET, GetEQ and SetEQ of the two EQ types by POST, nothing else; the dry run answers SetEQ unsent). Each goes to the
 * speaker's name ([SpeakerName]), which [SpeakerDns] turns back into its private address with no lookup, with no proxy,
 * in Sonos's plain HTTP, its Host header the address as any UPnP client sends it, and short timeouts: a speaker on the
 * home network answers in milliseconds, and one that does not is looked for again.
 */
class OkHttpLink(private val client: OkHttpClient) : SonosLink {
    override fun get(address: String, path: String): Heard = send(address, Request.Builder().url(url(address, path)).get())

    override fun post(address: String, action: String, body: String): Heard = send(address, Request.Builder()
        .url(url(address, Sonos.CONTROL))
        .header("SOAPACTION", Sonos.soapAction(action))
        .post(body.toRequestBody(XML)))

    private fun url(address: String, path: String): HttpUrl {
        val name = SpeakerName.of(address) ?: throw SonosError("not a private address")
        return HttpUrl.Builder().scheme("http").host(name).port(Sonos.PORT).encodedPath(path).build()
    }

    private fun send(address: String, builder: Request.Builder): Heard {
        val request = builder.header("Host", "$address:${Sonos.PORT}").build()
        try {
            client.newCall(request).execute().use { response ->
                val dryRun = response.code == 204 && response.message == Guard.DRY_RUN
                return Heard(response.code, response.peekBody(Sonos.LARGEST).string(), dryRun)
            }
        } catch (e: IOException) {
            // The exception's type alone: OkHttp's messages name the host, which holds the address
            throw SonosError("no answer (${e.javaClass.simpleName})")
        }
    }

    companion object {
        /** A request's timeouts (Kodyfin's 1.5 s), and the whole call's. */
        private const val TIMEOUT_MS = 1_500L
        private const val CALL_MS = 4_000L
        private val XML = "text/xml; charset=\"utf-8\"".toMediaType()

        /** The speaker's client: the app's [base] (its Guard, its pool) with the speaker's names, no proxy and short timeouts. */
        fun client(base: OkHttpClient): OkHttpClient = base.newBuilder()
            .dns(SpeakerDns)
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(CALL_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

/** A speaker's name turned back into its private address, with no lookup; any other name is refused. */
object SpeakerDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val address = SpeakerName.address(hostname) ?: throw UnknownHostException("only a speaker's name")
        val bytes = Lan.privateBytes(address) ?: throw UnknownHostException("only a speaker's name")
        return listOf(InetAddress.getByAddress(hostname, bytes))
    }
}
