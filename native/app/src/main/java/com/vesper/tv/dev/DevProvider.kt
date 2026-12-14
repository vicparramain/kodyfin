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
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.CastKeeper
import com.vesper.tv.services.KodyfinImport
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The computer's way in over adb, for tools/tvspike.py. It answers the shell and root users only
 * (adb's own), so no app on the TV can use it.
 *
 * - `content write --uri content://com.vesper.tv.dev/config < config.json`: the Jellyfin config, read
 *   from adb's stdin, so the token is never in a command line or a log;
 * - `content write --uri content://com.vesper.tv.dev/import/<name> < <name>`: one of Kodyfin's records
 *   (mylist.json, elsewhere.json, ratings.json, dismissed.json, approw.json) as Kodi stops being
 *   used, for Kodyfin's tools/vesper_import.py ([KodyfinImport]; run on 8 December 2026, gone with Kodi);
 * - `content call --uri content://com.vesper.tv.dev --method <m> [--arg <a>]`: status, home on|off
 *   (the HOME alias), run <plan> (a bench on the screen on show), mark start|stop, clear (the config),
 *   imports (what Vesper holds of Kodyfin's records, counts only), cast status|connect|fix|forget (Cast's
 *   keeper, [com.vesper.tv.apps.CastKeeper]: its state and counts; its first adb connection, which waits up to
 *   90 s for the household's answer on the TV; a look and the ritual now; its key forgotten), music probe|clean
 *   (YouTube Music's pages as the account sees them, read only, kept on the TV for adb pull: [MusicProbe]), tuning
 *   <parts|none> (the bench's switches, [com.vesper.tv.Tuning], taken by the next screen composed).
 */
class DevProvider : ContentProvider() {

    /** Kodyfin's records written and not yet taken: "imports" waits for them. */
    private val importing = AtomicInteger()

    /** Where those records are taken, off the main thread. */
    private val importer: Handler by lazy { Handler(HandlerThread("kodyfin-import").apply { start() }.looper) }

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
        val segments = uri.pathSegments
        if (segments.size == 2 && segments[0] == "import" && mode.contains('w')) return importFile(context, segments[1])
        if (uri.lastPathSegment != "config" || !mode.contains('w')) throw FileNotFoundException("config only, written")
        val target = ConfigStore.file(context)
        val incoming = File(target.parentFile, target.name + ".new")
        // Taken only once whole and valid: a broken write leaves the old config in place
        return ParcelFileDescriptor.open(incoming, WRITE, Handler(Looper.getMainLooper())) { error ->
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

    /**
     * One of Kodyfin's records, written whole before it is taken, as the config is: a write cut short, or a
     * file not in Kodyfin's format, changes nothing ([KodyfinImport.receive]). The log counts its entries.
     */
    private fun importFile(context: android.content.Context, name: String): ParcelFileDescriptor {
        if (name !in KodyfinImport.NAMES) throw FileNotFoundException("not one of Kodyfin's records")
        val incoming = KodyfinImport.incoming(context, name)
        importing.incrementAndGet()
        return try {
            ParcelFileDescriptor.open(incoming, WRITE, importer) { error ->
                try {
                    val outcome = if (error == null) KodyfinImport.receive(context, name, incoming)
                        else KodyfinImport.brokenOff(context, name, incoming)
                    Out.i("kodyfin import: $outcome")
                } finally {
                    importing.decrementAndGet()
                }
            }
        } catch (failed: Exception) {
            importing.decrementAndGet()
            throw failed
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
                // The wizard's Ahora no: Inicio with the apps alone (setup/AppsOnly)
                out.putBoolean("apps_only", com.vesper.tv.setup.AppsOnly.load(context))
                out.putString("client", config?.client ?: "")
                out.putBoolean("home", homeEnabled(context.packageManager, context.packageName))
                out.putBoolean("keys", keysEnabled(context))
                out.putBoolean("screen", app.bench.host != null)
                out.putBoolean("dryrun", DryRun.on)
                out.putBoolean("trakt", app.trakt.session.connected())
                // Buscar subtítulos shows with OpenSubtitles' key (subs/); yes or no, never the key
                out.putBoolean("opensubtitles", config?.openSubtitlesKey != null)
                // Ponme al día, Elegidas para ti and the themed rows show with Gemini's key; TMDb's brings the services'
                // titles: yes or no, never a key
                out.putBoolean("gemini", config?.geminiKey != null)
                out.putBoolean("tmdb", config?.tmdbKey != null)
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
            // As a first start: no config, and the wizard's Ahora no forgotten (setup/AppsOnly), so the wizard shows again
            "clear" -> out.putBoolean("cleared", ConfigStore.clear(context).also { com.vesper.tv.setup.AppsOnly.end(context) })
            // The PC's emulator: "on" keeps every write to Jellyfin here (DryRun), "off" lets them go again
            "dryrun" -> {
                if (arg == "on" || arg == "off") DryRun.set(context, arg == "on")
                out.putBoolean("dryrun", DryRun.on)
                Out.i("dry run: ${if (DryRun.on) "on" else "off"}")
            }
            // The bench's switches (com.vesper.tv.Tuning): as they are, or as [arg] sets them ("none": all on). A screen takes
            // them as it is next composed, so no restart of the one on show (a restart's recomposition once met a fault in
            // ART's collector on the TV, 14 December 2026)
            "tuning" -> {
                if (arg != null) com.vesper.tv.Tuning.take(if (arg == "none") "" else arg)
                out.putString("off", com.vesper.tv.Tuning.off.sorted().joinToString(","))
            }
            "cast" -> out.putAll(CastKeeper.call(context, arg.orEmpty()))
            // The soundbar, for the TV's checks (spike.md: Sonos): states and counts, never the speaker's address or name
            "sonos" -> out.putAll(app.soundbar.call(arg.orEmpty()))
            // YouTube Music's pages as the account sees them, for the PC to study: sizes alone here, the pages on the TV
            "music" -> out.putAll(MusicProbe.call(context, arg.orEmpty()))
            // Trakt, for the TV's checks (spike.md: Trakt): what is kept, as counts and yes or no alone, never a name or a
            // token; "look" asks for the look at once
            "trakt" -> {
                val trakt = app.trakt
                if (arg == "look") {
                    trakt.start()
                    trakt.nudges.trySend(Unit)
                }
                for ((key, value) in trakt.counts()) out.putString(key, value)
            }
            "imports" -> {
                // A record adb has just written is taken a moment after it closes: wait for it first
                val until = SystemClock.uptimeMillis() + IMPORT_WAIT_MS
                while (importing.get() > 0 && SystemClock.uptimeMillis() < until) Thread.sleep(50)
                out.putInt("pending", importing.get())
                for ((key, value) in KodyfinImport.counts(context)) {
                    when (value) {
                        is Int -> out.putInt(key, value)
                        is Long -> out.putLong(key, value)
                        else -> out.putString(key, value.toString())
                    }
                }
            }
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
        private val WRITE = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
            ParcelFileDescriptor.MODE_TRUNCATE
        private const val IMPORT_WAIT_MS = 5000L
        const val KEY_SERVICE = "com.vesper.tv/com.vesper.tv.keys.KeyService"

        fun homeEnabled(pm: PackageManager, pkg: String): Boolean =
            pm.getComponentEnabledSetting(ComponentName(pkg, HOME_ALIAS)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        fun keysEnabled(context: android.content.Context): Boolean =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { it.equals(KEY_SERVICE, ignoreCase = true) || it.endsWith("/.keys.KeyService") }
    }
}
