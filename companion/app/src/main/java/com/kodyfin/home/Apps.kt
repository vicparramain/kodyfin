package com.kodyfin.home

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.util.DisplayMetrics

/** Kodi, which Kodyfin runs in: the companion only ever brings it to the front. */
object KodiApp {
    const val PACKAGE = "org.xbmc.kodi"

    fun launchIntent(context: Context): Intent? {
        val pm = context.packageManager
        return (pm.getLeanbackLaunchIntentForPackage(PACKAGE) ?: pm.getLaunchIntentForPackage(PACKAGE))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Kodi's Splash, which hands over to Kodi's running Main at once (Splash.onCreate:
     * isActivityRunning, then startXBMC) or starts Kodi cold. No transition animation either way.
     */
    fun bringToFront(context: Context): Boolean {
        val intent = launchIntent(context) ?: return false
        return try {
            context.startActivity(intent, ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle())
            true
        } catch (e: RuntimeException) {
            false
        }
    }
}

/** Android's own screens, found on this device rather than assumed. */
object SystemTargets {
    private val TV_SETTINGS = ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings")
    const val PLAY_STORE = "com.android.vending"
    private val PLAY_STORE_TV = ComponentName(PLAY_STORE, "com.google.android.finsky.tvmainactivity.TvMainActivity")

    fun resolves(context: Context, intent: Intent) =
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null ||
            (intent.component != null && runCatching {
                context.packageManager.getActivityInfo(intent.component!!, 0).exported
            }.getOrDefault(false))

    /** Settings: the standard action (Google TV's settings answer it), else the TV settings' main screen. */
    fun settings(context: Context): Intent? = listOf(
        Intent(Settings.ACTION_SETTINGS),
        Intent().setComponent(TV_SETTINGS),
    ).firstOrNull { resolves(context, it) }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Android's settings pages a control centre opens (the standard actions TV settings answers). */
    val PAGES = mapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "apps" to Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS,
        "screensaver" to Settings.ACTION_DREAM_SETTINGS,
        "date" to Settings.ACTION_DATE_SETTINGS,
        "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
    )

    fun settingsPage(context: Context, page: String?): Intent? =
        PAGES[page]?.let { Intent(it) }?.takeIf { resolves(context, it) }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The Play Store: its TV entry, else its launcher entry, else its TV activity by name. */
    fun playStore(context: Context): Intent? {
        val pm = context.packageManager
        return (pm.getLeanbackLaunchIntentForPackage(PLAY_STORE)
            ?: pm.getLaunchIntentForPackage(PLAY_STORE)
            ?: Intent(Intent.ACTION_MAIN).setComponent(PLAY_STORE_TV).takeIf { resolves(context, it) }
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=")).setPackage(PLAY_STORE)
                .takeIf { resolves(context, it) })
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** What Kodyfin is told it can open, as package/class, for its Ajustes and Aplicaciones rows. */
    fun describe(context: Context): Map<String, String> = buildMap {
        settings(context)?.let { put("settings", flat(context, it)) }
        playStore(context)?.let { put("playstore", flat(context, it)) }
        PAGES.keys.forEach { page -> settingsPage(context, page)?.let { put("settings.$page", flat(context, it)) } }
    }

    private fun flat(context: Context, intent: Intent): String =
        intent.component?.flattenToShortString()
            ?: context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
                ?.let { ComponentName(it.packageName, it.name).flattenToShortString() }
            ?: intent.action.orEmpty()
}

/** The installed TV apps, with their banners drawn to PNG for Kodyfin's Aplicaciones row. */
object AppCatalog {
    data class App(
        val packageName: String,
        val label: String,
        val banner: Drawable?,
        val icon: Drawable?,
        /** When the app was installed or last updated: its banner is drawn again only then. */
        val updated: Long,
    )

    /** Apps with a TV entry, Kodi and this companion left out (Kodyfin is the home itself). */
    fun tvApps(context: Context): List<App> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName && it.activityInfo.packageName != KodiApp.PACKAGE }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val activity = info.activityInfo
                App(
                    packageName = activity.packageName,
                    label = info.loadLabel(pm).toString(),
                    banner = sharpest(pm, activity, activity.bannerResource)
                        ?: activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm),
                    icon = sharpest(pm, activity, activity.iconResource) ?: runCatching { activity.loadIcon(pm) }.getOrNull(),
                    updated = runCatching { pm.getPackageInfo(activity.packageName, 0).lastUpdateTime }.getOrDefault(0L),
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * One of the app's drawables at the highest density it ships (xxxhdpi, 640 dpi), not the TV's own
     * (xhdpi): a 160x90 dp banner comes as 640x360 when the app has it, a vector at any size, and an
     * xhdpi-only bitmap scaled by Android, never smaller than what Kodyfin draws. Null when the app names
     * none ([res] 0) or it cannot load.
     */
    private fun sharpest(pm: PackageManager, activity: ActivityInfo, res: Int): Drawable? =
        if (res == 0) null else runCatching {
            pm.getResourcesForApplication(activity.applicationInfo)
                .getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()

    /** A drawable at [width]x[height], letterboxed if its shape differs (banners are 16:9). */
    fun render(drawable: Drawable, width: Int, height: Int): Bitmap {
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
