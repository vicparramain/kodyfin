package com.vesper.tv.setup

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.vesper.tv.BuildConfig
import java.security.MessageDigest
import java.util.UUID

/**
 * Who Vesper says it is as it signs in on the TV (Jellyfin's Authorization header: the client, the device, its id and
 * the version), kept in the config with the token, as Jellyfin ties a token to them.
 *
 * The device's id comes from Android's id for Vesper on this TV (Settings.Secure.ANDROID_ID: one per signing key, device
 * and user, the same after a reinstall), so signing in again, after a reinstall too, is the same device to Jellyfin,
 * which then ends that device's old token instead of listing a second Vesper. It is never the computer's id
 * (native/tools/devenv.py's JELLYFIN_DEVICE_ID): signing in with that one would end the dev tools' token.
 */
data class Identity(val client: String, val device: String, val deviceId: String, val version: String) {
    companion object {
        /** The client's name Jellyfin lists under the device (Panel › Dispositivos). */
        const val CLIENT = "Vesper"

        /** The device's name in Jellyfin: the TV's own name (Ajustes › Sistema › Acerca de), else its model. */
        @SuppressLint("HardwareIds")
        fun of(context: Context): Identity {
            val resolver = context.contentResolver
            val androidId = runCatching { Settings.Secure.getString(resolver, Settings.Secure.ANDROID_ID) }.getOrNull()
            val named = runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            return Identity(CLIENT, deviceName(named, Build.MODEL), deviceId(androidId) ?: kept(context), BuildConfig.VERSION_NAME)
        }

        /** 32 hex digits from Android's id; null without one (an emulator's, a broken build's). */
        internal fun deviceId(androidId: String?): String? {
            val id = androidId?.trim()?.takeIf { it.isNotEmpty() && it != UNKNOWN_ID } ?: return null
            val digest = MessageDigest.getInstance("SHA-256").digest("vesper:$id".toByteArray())
            return digest.take(16).joinToString("") { "%02x".format(it) }
        }

        /** The device's name as Jellyfin will list it: printable, at most [NAME_MAX] characters, never empty. */
        internal fun deviceName(named: String?, model: String?): String {
            fun clean(text: String?) = text.orEmpty().filter { !it.isISOControl() }.trim().take(NAME_MAX).trim()
            return clean(named).ifEmpty { clean(model) }.ifEmpty { "Google TV" }
        }

        /** Without Android's id: a random one, kept with the app's settings (a reinstall makes another). */
        private fun kept(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString(KEY, null)?.let { return it }
            val made = UUID.randomUUID().toString().replace("-", "")
            prefs.edit().putString(KEY, made).apply()
            return made
        }

        private const val NAME_MAX = 64
        /** The id a few emulators share: no device's own. */
        private const val UNKNOWN_ID = "9774d56d682e549c"
        private const val PREFS = "setup"
        private const val KEY = "device_id"
    }
}
