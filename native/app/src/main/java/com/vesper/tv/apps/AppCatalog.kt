package com.vesper.tv.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * An installed TV app as Inicio's apps row draws it: its banner drawn once at the tile's size, and
 * when Vesper last opened it (0 for never).
 */
data class AppTile(val packageName: String, val label: String, val banner: ImageBitmap?, val lastOpened: Long = 0)

/** An app on the TV as Mis servicios knows it: its name and when it was first installed (ms). */
data class InstalledApp(val label: String, val installedAt: Long)

/**
 * The installed TV apps with their banners, as the companion reads them (companion/, Apps.kt): the
 * LEANBACK_LAUNCHER entries, each banner taken at the highest density the app ships so it stays
 * sharp at the tile's size. Inicio shows them in the household's own order ([AppRowStore]), which
 * nothing reshuffles: until 8 December 2026 the last opened came first, and the row moved under the
 * household's habits.
 */
object AppCatalog {
    // The tile's size with the focus's 8 % (docs/redesign: .tile, 320x180)
    const val BANNER_W = 346
    const val BANNER_H = 194
    private const val OPENED = "apps-opened"
    private const val YOUTUBE = "com.google.android.youtube.tv"

    /** The TV entries of the installed apps, Vesper aside. */
    private fun entries(context: Context): List<android.content.pm.ResolveInfo> {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return context.packageManager.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
    }

    /** The apps with a TV entry by package, with their names: what the row is arranged from. */
    fun labels(context: Context): Map<String, String> {
        val pm = context.packageManager
        return entries(context).associate { it.activityInfo.packageName to it.loadLabel(pm).toString() }
    }

    /** Inicio's apps: the row as the household arranged it, each with its banner. A look at the apps keeps the row. */
    fun tvApps(context: Context): List<AppTile> {
        val pm = context.packageManager
        val opened = context.getSharedPreferences(OPENED, Context.MODE_PRIVATE)
        val found = entries(context)
        val labels = found.associate { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        val byPackage = found.associateBy { it.activityInfo.packageName }
        val row = AppRowStore.look(context, labels)
        return row.order.mapNotNull { name ->
            val info = byPackage[name] ?: return@mapNotNull null
            val activity = info.activityInfo
            val drawable = sharpest(pm, activity, activity.bannerResource)
                ?: activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm)
                ?: sharpest(pm, activity, activity.iconResource) ?: runCatching { activity.loadIcon(pm) }.getOrNull()
            AppTile(name, labels.getValue(name), drawable?.let { render(it, BANNER_W, BANNER_H).asImageBitmap() },
                opened.getLong(name, 0L))
        }
    }

    /** The TV's apps by package, with no banners drawn: what Mis servicios finds the services' apps among. */
    fun installed(context: Context): Map<String, InstalledApp> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .associate { info ->
                val name = info.activityInfo.packageName
                val installedAt = runCatching { pm.getPackageInfo(name, 0).firstInstallTime }.getOrDefault(0L)
                name to InstalledApp(info.loadLabel(pm).toString(), installedAt)
            }
    }

    fun launch(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val intent = (pm.getLeanbackLaunchIntentForPackage(packageName) ?: pm.getLaunchIntentForPackage(packageName))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (started) {
            context.getSharedPreferences(OPENED, Context.MODE_PRIVATE).edit()
                .putLong(packageName, System.currentTimeMillis()).apply()
            // No longer new; the row stays as it is (Inicio does not list it again for this)
            AppRowStore.change(context, notify = false) { AppRow.opened(it, packageName) }
        }
        return started
    }

    /**
     * An app opened on [uri] (a title's search), aimed at its package; at its home when it takes no such
     * intent or there is no [uri].
     */
    fun open(context: Context, packageName: String, uri: String?): Boolean {
        if (uri != null) {
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                context.getSharedPreferences(OPENED, Context.MODE_PRIVATE).edit()
                    .putLong(packageName, System.currentTimeMillis()).apply()
                return true
            }
        }
        return launch(context, packageName)
    }

    /**
     * A title of a service's in its app on the TV (Kodyfin's elsewhere): on its search where the app has
     * one, else at its home; false without its app. The apps are listed off the main thread.
     */
    suspend fun openService(context: Context, service: com.vesper.tv.services.Service, title: String): Boolean {
        val app = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.vesper.tv.services.Services.packageOnTv(service, installed(context).mapValues { it.value.label })
        } ?: return false
        return open(context, app, com.vesper.tv.services.Services.searchUri(service, title))
    }

    /**
     * An app's icon drawn [size] pixels square, its whole shape kept (En directo's channels in their broadcasters' apps
     * carry their app's mark); null when the app is not on the TV. Off the main thread.
     */
    fun icon(context: Context, packageName: String, size: Int): ImageBitmap? = runCatching {
        render(context.packageManager.getApplicationIcon(packageName), size, size).asImageBitmap()
    }.getOrNull()

    /** A video on YouTube's TV app (a trailer), else on whatever opens YouTube's links. */
    fun openYouTube(context: Context, video: String): Boolean {
        val uri = android.net.Uri.parse("https://www.youtube.com/watch?v=" + android.net.Uri.encode(video))
        val view = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(Intent(view).setPackage(YOUTUBE)) }.isSuccess ||
            runCatching { context.startActivity(view) }.isSuccess
    }

    private fun sharpest(pm: PackageManager, activity: ActivityInfo, res: Int): Drawable? =
        if (res == 0) null else runCatching {
            pm.getResourcesForApplication(activity.applicationInfo)
                .getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()

    /** A drawable at [width]x[height], letterboxed if its shape differs (banners are 16:9). */
    private fun render(drawable: Drawable, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: width
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: height
        val scale = minOf(width.toFloat() / w, height.toFloat() / h)
        val dw = (w * scale).toInt()
        val dh = (h * scale).toInt()
        val left = (width - dw) / 2
        val top = (height - dh) / 2
        drawable.setBounds(left, top, left + dw, top + dh)
        drawable.draw(canvas)
        return bitmap
    }
}
