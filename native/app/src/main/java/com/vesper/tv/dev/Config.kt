package com.vesper.tv.dev

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Where Vesper reaches Jellyfin, as the computer wrote it (tools/tvspike.py config, through
 * DevProvider): the server's address, the dev token and the identity that token was made with, so
 * the server sees the same device as Kodyfin's dev tools (tools/devenv.py: client, device, version)
 * and renames nothing; the household's TMDb and Gemini keys; the Client ID of the household's Trakt app; and OpenSubtitles'
 * app key and account. Kept in the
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
    /**
     * The household's OpenSubtitles.com app key (.env's OPENSUBTITLES_API_KEY), for the player's Buscar subtítulos
     * (subs/); null without one, and the row does not show.
     */
    val openSubtitlesKey: String? = null,
    /**
     * The household's OpenSubtitles.com account (.env's OPENSUBTITLES_USERNAME, the user name and never the email, and
     * OPENSUBTITLES_PASSWORD): a download counts against its daily quota. Without them a download goes on the key alone.
     */
    val openSubtitlesUser: String? = null,
    val openSubtitlesPassword: String? = null,
) {
    /** The server's host, for logs that must not carry the address: "j…n.example" -> length only. */
    val masked: String get() = "server(${server.length} chars)"

    override fun toString(): String = "Config($masked, client=$client)"

    /** The JSON [parse] reads back: what the computer writes, and what the first-run wizard saves (setup/). */
    fun toJson(): String = JSONObject()
        .put("server", server).put("token", token).put("deviceId", deviceId)
        .put("client", client).put("device", device).put("version", version)
        .apply {
            tmdbKey?.let { put("tmdb", it) }
            geminiKey?.let { put("gemini", it) }
            traktClientId?.let { put("trakt", it) }
            openSubtitlesKey?.let { put("opensubtitles", it) }
            openSubtitlesUser?.let { put("opensubtitlesUser", it) }
            openSubtitlesPassword?.let { put("opensubtitlesPassword", it) }
        }.toString()

    /** The OpenSubtitles parts alone (the first-run wizard has no step for them: [ConfigStore.save] keeps them through it). */
    val hasOpenSubtitles: Boolean get() = openSubtitlesKey != null || openSubtitlesUser != null || openSubtitlesPassword != null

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
                openSubtitlesKey = json.optString("opensubtitles").trim().takeIf { it.isNotEmpty() },
                openSubtitlesUser = json.optString("opensubtitlesUser").trim().takeIf { it.isNotEmpty() },
                // A password is taken as it was written: only an empty one is none
                openSubtitlesPassword = json.optString("opensubtitlesPassword").takeIf { it.isNotEmpty() },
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

    /**
     * Writes [config] whole or not at all, as DevProvider does: a new file, read back, then moved over the old one. The
     * first-run wizard's way in (setup/); the computer's stays DevProvider's. False when it could not.
     */
    fun save(context: Context, config: Config): Boolean = save(file(context), config)

    internal fun save(target: File, config: Config): Boolean {
        val fresh = File(target.parentFile, target.name + ".new")
        // The wizard has no step for OpenSubtitles (only the computer writes it): a config saved without it keeps what the
        // one on disk has, so signing in again never loses the key
        val whole = if (config.hasOpenSubtitles) config else {
            val kept = target.takeIf { it.isFile }?.let { runCatching { Config.parse(it.readText()) }.getOrNull() }
            if (kept?.hasOpenSubtitles == true) config.copy(openSubtitlesKey = kept.openSubtitlesKey,
                openSubtitlesUser = kept.openSubtitlesUser, openSubtitlesPassword = kept.openSubtitlesPassword) else config
        }
        val saved = runCatching {
            fresh.writeText(whole.toJson())
            if (Config.parse(fresh.readText()) != whole) return@runCatching false
            Files.move(fresh.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        }.getOrDefault(false)
        if (!saved) fresh.delete()
        return saved
    }
}
