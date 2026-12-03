package com.kodyfin.home

import android.content.Context
import android.os.Build
import com.kodyfin.home.jellyfin.Identity
import com.kodyfin.home.jellyfin.JellyfinClient
import java.util.UUID

/** What the companion keeps, in its private storage only: never in the repo or the APK. */
class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("kodyfin_home", Context.MODE_PRIVATE)

    var server: String
        get() = prefs.getString("server", "") ?: ""
        set(value) = prefs.edit().putString("server", value.trim().trimEnd('/')).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(value) = prefs.edit().putString("token", value).apply()

    var userId: String
        get() = prefs.getString("user_id", "") ?: ""
        set(value) = prefs.edit().putString("user_id", value).apply()

    var userName: String
        get() = prefs.getString("user_name", "") ?: ""
        set(value) = prefs.edit().putString("user_name", value).apply()

    /** One id for this device, made once: Jellyfin keeps one session per device id. */
    val deviceId: String
        get() = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString("device_id", it).apply()
        }

    /** When HomeActivity last sent Kodi to the front (LaunchGuard). */
    var kodiStarts: List<Long>
        get() = (prefs.getString("kodi_starts", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
        set(value) = prefs.edit().putString("kodi_starts", value.joinToString(",")).apply()

    /** How long after Google TV's Home launch a running Kodi comes forward (LaunchActivity target=tune). */
    var raiseSettleMs: Long
        get() = prefs.getLong("raise_settle_ms", 300)
        set(value) = prefs.edit().putLong("raise_settle_ms", value.coerceIn(0, 2_000)).apply()

    /** How long Kodi must stay in front, Google TV's home not coming back, before the overlay fades. */
    var stableMs: Long
        get() = prefs.getLong("stable_ms", 800)
        set(value) = prefs.edit().putLong("stable_ms", value.coerceIn(0, 3_000)).apply()

    /**
     * The optional Home key filter (LaunchActivity target=tune keys=home|off): off unless a test turns
     * it on, as every key then passes through the redirect service (each one at once, untouched).
     */
    var homeKeys: Boolean
        get() = prefs.getBoolean("home_keys", false)
        set(value) = prefs.edit().putBoolean("home_keys", value).apply()

    /**
     * Home inside Kodyfin (0.8.0, on unless switched off: LaunchActivity target=tune inkodyfin=off): while
     * Kodi is in front, keys pass through the redirect service, which takes the remote's Home before Google
     * TV's launcher starts and sends Kodyfin to Inicio's first app; off, Home goes to Google TV and the
     * cover stands in, as from any app.
     */
    var homeInKodyfin: Boolean
        get() = prefs.getBoolean("home_in_kodyfin", true)
        set(value) = prefs.edit().putBoolean("home_in_kodyfin", value).apply()

    /** Kodyfin's colour theme as Kodi last said it (Skin.CurrentColourTheme): the overlay's colours. */
    var kodyfinTheme: String
        get() = prefs.getString("kodyfin_theme", "") ?: ""
        set(value) = prefs.edit().putString("kodyfin_theme", value).apply()

    /** The fallback launcher's last merged row, shown at once while a new one loads. */
    var cachedRow: String
        get() = prefs.getString("cached_row", "") ?: ""
        set(value) = prefs.edit().putString("cached_row", value).apply()

    val signedIn get() = server.isNotEmpty() && token.isNotEmpty() && userId.isNotEmpty()

    fun identity(token: String? = this.token.ifEmpty { null }) = Identity(
        client = "Kodyfin Home",
        device = Build.MODEL ?: "Android TV",
        deviceId = deviceId,
        version = BuildConfigVersion.NAME,
        token = token,
    )

    fun client(server: String = this.server, token: String? = this.token.ifEmpty { null }) =
        JellyfinClient(server, identity(token))

    fun signOut() = prefs.edit().remove("token").remove("user_id").remove("user_name").remove("cached_row").apply()
}

/** The version the Authorization header names (kept by hand with versionName). */
object BuildConfigVersion {
    const val NAME = "0.9.1"
}
