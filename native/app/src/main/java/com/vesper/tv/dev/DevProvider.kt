package com.vesper.tv.dev

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.Settings
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The computer's way in over adb, for tools/tvspike.py. It answers the shell and root users only
 * (adb's own), so no app on the TV can use it.
 *
 * - `content write --uri content://com.vesper.tv.dev/config < config.json`: the Jellyfin config, read
 *   from adb's stdin, so the token is never in a command line or a log;
 * - `content call --uri content://com.vesper.tv.dev --method <m> [--arg <a>]`: status, home on|off
 *   (the HOME alias), run <plan> (a bench on the screen on show), mark start|stop, clear (the config).
 */
class DevProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun requireShell() {
        val uid = Binder.getCallingUid()
        if (uid != Process.SHELL_UID && uid != Process.ROOT_UID) {
            throw SecurityException("Vesper's dev provider answers adb only")
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        requireShell()
        val context = context ?: throw FileNotFoundException("no context")
        if (uri.lastPathSegment != "config" || !mode.contains('w')) throw FileNotFoundException("config only, written")
        val target = ConfigStore.file(context)
        val incoming = File(target.parentFile, target.name + ".new")
        val flags = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
            ParcelFileDescriptor.MODE_TRUNCATE
        // Taken only once whole and valid: a broken write leaves the old config in place
        return ParcelFileDescriptor.open(incoming, flags, Handler(Looper.getMainLooper())) { error ->
            val text = runCatching { incoming.readText() }.getOrDefault("")
            val config = Config.parse(text)
            if (error == null && config != null && incoming.renameTo(target)) {
                Out.i("config: received (${config.masked}, client ${config.client})")
            } else {
                incoming.delete()
                Out.w("config: refused (incomplete or not JSON)")
            }
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        requireShell()
        val context = context ?: return Bundle()
        val app = VesperApp.of(context)
        val out = Bundle()
        when (method) {
            "status" -> {
                val config = ConfigStore.load(context)
                out.putBoolean("configured", config != null)
                out.putString("client", config?.client ?: "")
                out.putBoolean("home", homeEnabled(context.packageManager, context.packageName))
                out.putBoolean("keys", keysEnabled(context))
                out.putBoolean("screen", app.bench.host != null)
            }
            "home" -> {
                val on = arg == "on"
                val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                context.packageManager.setComponentEnabledSetting(
                    ComponentName(context.packageName, HOME_ALIAS), state, PackageManager.DONT_KILL_APP,
                )
                out.putBoolean("home", homeEnabled(context.packageManager, context.packageName))
                Out.i("home alias: ${if (on) "on" else "off"}")
            }
            "run" -> out.putString("run", onMain { app.bench.host?.run(arg.orEmpty())?.let { if (it) "started" else "busy" } ?: "no screen" })
            "mark" -> out.putString("mark", onMain { app.bench.host?.mark(arg.orEmpty()) ?: "no screen" })
            "clear" -> out.putBoolean("cleared", ConfigStore.clear(context))
            else -> out.putString("error", "unknown method $method")
        }
        return out
    }

    /** Runs [block] on the main thread and waits for its answer (benches and screens live there). */
    private fun onMain(block: () -> String): String {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var answer = "timeout"
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            answer = runCatching(block).getOrElse { "error ${it.javaClass.simpleName}" }
            done.countDown()
        }
        done.await(5, TimeUnit.SECONDS)
        return answer
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
                       sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val HOME_ALIAS = "com.vesper.tv.HomeAlias"
        const val KEY_SERVICE = "com.vesper.tv/com.vesper.tv.keys.KeyService"

        fun homeEnabled(pm: PackageManager, pkg: String): Boolean =
            pm.getComponentEnabledSetting(ComponentName(pkg, HOME_ALIAS)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        fun keysEnabled(context: android.content.Context): Boolean =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { it.equals(KEY_SERVICE, ignoreCase = true) || it.endsWith("/.keys.KeyService") }
    }
}
