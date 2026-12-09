package com.vesper.tv.apps

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import com.vesper.tv.Out

/**
 * What Vesper reads and writes of Android's settings for its adb ([AdbRoute]) and its key service: wireless debugging's
 * switch (Settings.Global adb_wifi_enabled) and the enabled accessibility services (Settings.Secure). Writing either
 * takes WRITE_SECURE_SETTINGS, a development permission the computer grants once (tvspike.py home pairing) and Android
 * keeps across updates; without it Vesper only reads. The pure parts ([withService], [withoutService], [normal]) are tested.
 */
object SecureSettings {
    /** Settings.Global's wireless debugging switch (hidden from the SDK, readable by any app). */
    const val ADB_WIFI = "adb_wifi_enabled"

    /** Whether the computer granted Vesper WRITE_SECURE_SETTINGS. */
    fun mayWrite(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun wirelessOn(context: Context): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, ADB_WIFI, 0) == 1 }.getOrDefault(false)

    /** Wireless debugging on; false when Android refused the write (no permission). */
    fun turnWirelessOn(context: Context): Boolean =
        runCatching { Settings.Global.putInt(context.contentResolver, ADB_WIFI, 1) }.getOrDefault(false)

    /** Whether the device is on a network wireless debugging can listen on: Wi-Fi or Ethernet, the internet or not. */
    fun network(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val caps = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    // ----- accessibility services ------------------------------------------------------------------------------

    /** The enabled services' list ("pkg/cls:pkg/cls") with [component] added, the others kept as they were; null when it is there. */
    fun withService(list: String?, component: String): String? {
        val services = entries(list)
        if (services.any { normal(it) == normal(component) }) return null
        return (services + component).joinToString(":")
    }

    /** The list without [component], the others kept as they were; null when it was not there. */
    fun withoutService(list: String?, component: String): String? {
        val services = entries(list)
        if (services.none { normal(it) == normal(component) }) return null
        return services.filter { normal(it) != normal(component) }.joinToString(":")
    }

    /** Settings.Secure's list as its entries ("null" when Android has none). */
    fun entries(list: String?): List<String> = list.orEmpty().split(':').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }

    /** A component's long name: "pkg/.cls" and "pkg/pkg.cls" are one service. */
    fun normal(name: String): String {
        val slash = name.indexOf('/')
        if (slash <= 0) return name
        val pkg = name.substring(0, slash)
        val cls = name.substring(slash + 1)
        return "$pkg/" + if (cls.startsWith(".")) pkg + cls else cls
    }

    /** Whether [component] is among the enabled accessibility services. */
    fun hasService(context: Context, component: ComponentName): Boolean = runCatching {
        val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        entries(list).any { normal(it) == normal(component.flattenToShortString()) }
    }.getOrDefault(false)

    /**
     * [component] among the enabled accessibility services, the others kept, and accessibility on. True when it had to
     * be added, false when it was there or Vesper may not write.
     */
    fun addService(context: Context, component: ComponentName): Boolean {
        val resolver = context.contentResolver
        val list = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val next = withService(list, component.flattenToShortString()) ?: return false
        if (!mayWrite(context)) return false
        return runCatching {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        }.getOrDefault(false)
    }

    /**
     * The key service back among the enabled accessibility services if it is not there: an update of Vesper drops it
     * from the list (the TV, 9 December 2026). The log says the count alone.
     */
    fun ensureService(context: Context, component: ComponentName): Boolean {
        val added = addService(context, component)
        if (added) {
            val count = entries(Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)).size
            Out.i("keys: the key service was off after an update, back on ($count accessibility service(s) enabled)")
        }
        return added
    }

    /** [component] out of the enabled services, the others kept; with none left, accessibility off as it was before. */
    fun removeService(context: Context, component: ComponentName): Boolean {
        val resolver = context.contentResolver
        val next = withoutService(Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            component.flattenToShortString()) ?: return false
        if (!mayWrite(context)) return false
        return runCatching {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next.ifEmpty { null })
            if (next.isEmpty()) Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            true
        }.getOrDefault(false)
    }

    /** Vesper's key service (the remote's YouTube, Netflix and star buttons), as the home step enables it. */
    fun keyService(context: Context) = ComponentName(context.packageName, "com.vesper.tv.keys.KeyService")
}
