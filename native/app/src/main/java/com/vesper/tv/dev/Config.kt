package com.vesper.tv.dev

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Where Vesper reaches Jellyfin, as the computer wrote it (tools/tvspike.py config, through
 * DevProvider): the server's address, the dev token and the identity that token was made with, so
 * the server sees the same device as Kodyfin's dev tools (tools/devenv.py: client, device, version)
 * and renames nothing; the household's TMDb and Gemini keys; and the Client ID of the household's Trakt app. Kept in the
 * app's private files only; never logged.
 */
data class Config(
    val server: String,
    val token: String,
    val deviceId: String,
    val client: String,
    val device: String,
    val version: String,
    /** The household's TMDb key (.env's TMDB_API_KEY), for Top 10 de la semana; null without one. */
    val tmdbKey: String? = null,
    /** The household's Gemini key (.env's GEMINI_API_KEY), for Ponme al día and ¿Qué me he perdido?; null without one. */
    val geminiKey: String? = null,
    /**
     * The Client ID of the household's Trakt app (.env's TRAKT_CLIENT_ID), for Ajustes' Conectar Trakt; null without one.
     * The app has no secret: Trakt's device sign-in takes the Client ID alone (trakt/TraktApi.kt).
     */
    val traktClientId: String? = null,
) {
    /** The server's host, for logs that must not carry the address: "j…n.example" -> length only. */
    val masked: String get() = "server(${server.length} chars)"

    override fun toString(): String = "Config($masked, client=$client)"

    companion object {
        /** The JSON the computer writes; null when anything required is missing or not https/http. */
        fun parse(text: String): Config? = try {
            val json = JSONObject(text)
            val server = json.optString("server").trim().trimEnd('/')
            val token = json.optString("token").trim()
            val deviceId = json.optString("deviceId").trim()
            val ok = (server.startsWith("https://") || server.startsWith("http://")) &&
                token.isNotEmpty() && deviceId.isNotEmpty()
            if (!ok) null else Config(
                server = server,
                token = token,
                deviceId = deviceId,
                client = json.optString("client").ifBlank { "kodyfin-dev" },
                device = json.optString("device").ifBlank { "kodyfin dev computer" },
                version = json.optString("version").ifBlank { "0.1.0" },
                tmdbKey = json.optString("tmdb").trim().takeIf { it.isNotEmpty() },
                geminiKey = json.optString("gemini").trim().takeIf { it.isNotEmpty() },
                traktClientId = json.optString("trakt").trim().takeIf { it.isNotEmpty() },
            )
        } catch (e: JSONException) {
            null
        }
    }
}

object ConfigStore {
    fun file(context: Context): File = File(context.filesDir, "dev-config.json")

    fun load(context: Context): Config? =
        file(context).takeIf { it.isFile }?.let { runCatching { Config.parse(it.readText()) }.getOrNull() }

    fun clear(context: Context): Boolean = file(context).let { !it.exists() || it.delete() }
}
