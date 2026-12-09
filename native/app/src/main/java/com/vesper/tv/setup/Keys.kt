package com.vesper.tv.setup

import com.vesper.tv.dev.Config

/**
 * The household's keys for what Jellyfin does not do, each optional (what needs one hides without it, as before): TMDb's
 * (Top 10 de la semana, the sagas, the services' titles), Gemini's (Ponme al día, ¿Qué me he perdido?, the rows Gemini
 * names, Buscar's requests) and the Client ID of the household's Trakt app (Ajustes › Trakt). Checked by their form only:
 * a key pasted whole passes, a cut or mixed-up one does not. Nothing here sends them anywhere.
 */
enum class KeyKind(val field: String) {
    TMDB("tmdb"),
    GEMINI("gemini"),
    TRAKT("trakt");

    /** Whether [value] has this key's form: a v3 key (32 hex digits) or a v4 token for TMDb, Google's for Gemini, Trakt's 64. */
    fun fits(value: String): Boolean = when (this) {
        TMDB -> TMDB_V3.matches(value) || (value.length <= 1024 && TMDB_V4.matches(value))
        GEMINI -> GEMINI_KEY.matches(value)
        TRAKT -> TRAKT_ID.matches(value)
    }

    /** This key in [config], null when it has none. */
    fun of(config: Config?): String? = when (this) {
        TMDB -> config?.tmdbKey
        GEMINI -> config?.geminiKey
        TRAKT -> config?.traktClientId
    }

    companion object {
        private val TMDB_V3 = Regex("[0-9a-fA-F]{32}")
        private val TMDB_V4 = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
        private val GEMINI_KEY = Regex("[A-Za-z0-9_-]{30,128}")
        private val TRAKT_ID = Regex("[0-9a-fA-F]{64}")

        /** What was pasted, as a key: spaces and quotes round it gone. */
        fun clean(value: String): String = value.trim().trim('"', '\'', '`').trim()

        /** [config] with each key given; a key not given stays as it was. */
        fun into(config: Config, keys: Map<KeyKind, String>): Config = config.copy(
            tmdbKey = keys[TMDB] ?: config.tmdbKey,
            geminiKey = keys[GEMINI] ?: config.geminiKey,
            traktClientId = keys[TRAKT] ?: config.traktClientId,
        )
    }
}
