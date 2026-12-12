package com.vesper.tv.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.vesper.tv.ui.look.CardShape
import kotlin.math.roundToInt

/**
 * An installed TV app as Inicio's apps row draws it: its banner drawn once at the tile's size, and
 * when Vesper last opened it (0 for never).
 */
data class AppTile(val packageName: String, val label: String, val banner: ImageBitmap?, val lastOpened: Long = 0)

/**
 * An app as Todas las apps draws it: its TV [banner] (16:9, at the card's size) when it ships one, else its [icon] over its
 * own [colour] (the icon's, darkened as Vesper Home's Apps.dominant makes it); the section it is in ([group]: the household's
 * choice, else [AppGroups.guess]) and whether they hid it ([hidden]).
 */
data class AllApp(val packageName: String, val label: String, val banner: ImageBitmap?, val icon: ImageBitmap?, val colour: Int,
                  val group: AppGroup, val hidden: Boolean = false)

/** An app on the TV as Mis servicios knows it: its name and when it was first installed (ms). */
data class InstalledApp(val label: String, val installedAt: Long)

/**
 * The installed TV apps with their banners, as Kodyfin's companion app read them (its Apps.kt): the
 * LEANBACK_LAUNCHER entries, each banner taken at the highest density the app ships so it stays
 * sharp at the tile's size. Inicio shows them in the household's own order ([AppRowStore]), which
 * nothing reshuffles: until 8 December 2026 the last opened came first, and the row moved under the
 * household's habits.
 */
object AppCatalog {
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

    /**
     * Inicio's apps: the row as the household arranged it, each with its banner. A look at the apps keeps the row. Each
     * banner is made at the size it is drawn on the focused card of [shape] (CardShape.focusedW: the card's 8 % and its
     * picture's own 5 % within it), so the tile looked at shows it pixel for pixel: until 10 December 2026 they were made at
     * 346x194, the card's 8 % alone, and the picture's zoom stretched them 5 % (the household's «los logos de apps se ven un
     * poco blurry»).
     */
    fun tvApps(context: Context, shape: CardShape = CardShape.TILE): List<AppTile> {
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
            AppTile(name, labels.getValue(name), drawable?.let { render(it, shape.focusedW, shape.focusedH).asImageBitmap() },
                opened.getLong(name, 0L))
        }
    }

    /**
     * Todas las apps: every app with a TV entry (but the launchers, the dream and Android's settings: [AppRow.EXCLUDED]), by
     * name, each with its banner at [bannerW]x[bannerH] and its icon at [iconSide]. Off the main thread.
     */
    fun all(context: Context, bannerW: Int, bannerH: Int, iconSide: Int): List<AllApp> {
        val pm = context.packageManager
        val hidden = AllAppsPrefs.hidden(context)
        return entries(context)
            .filter { it.activityInfo.packageName !in AppRow.EXCLUDED }
            .map { info ->
                val activity = info.activityInfo
                val name = activity.packageName
                val banner = (sharpest(pm, activity, activity.bannerResource) ?: activity.loadBanner(pm)
                    ?: activity.applicationInfo.loadBanner(pm))?.let { render(it, bannerW, bannerH).asImageBitmap() }
                val icon = squareIcon(context, name, iconSide)
                val app = activity.applicationInfo
                AllApp(name, info.loadLabel(pm).toString(), banner, icon?.asImageBitmap(), dominant(icon),
                    AllAppsPrefs.group(context, name)
                        ?: AppGroups.guess(name, app.category, app.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME != 0),
                    name in hidden)
            }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
    }

    /**
     * [packageName]'s launcher icon drawn [side] pixels square, as Vesper Home's dock shows it: an adaptive icon's layers
     * whole, their inner 72 of 108 filling the square with no mask (the tile's own corners shape it); null for none of its
     * own (Android's default icon) or no such app.
     */
    fun squareIcon(context: Context, packageName: String, side: Int): Bitmap? {
        val pm = context.packageManager
        val drawable = runCatching { pm.getApplicationIcon(packageName) }.getOrNull() ?: return null
        if (drawable.constantState != null && drawable.constantState == pm.defaultActivityIcon.constantState) return null
        return runCatching { drawn(drawable, side) }.getOrNull()
    }

    private fun drawn(drawable: Drawable, side: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (drawable is android.graphics.drawable.AdaptiveIconDrawable) {
            val bleed = side / 4
            drawable.background?.apply { setBounds(-bleed, -bleed, side + bleed, side + bleed); draw(canvas) }
            drawable.foreground?.apply { setBounds(-bleed, -bleed, side + bleed, side + bleed); draw(canvas) }
        } else {
            drawable.setBounds(0, 0, side, side)
            drawable.draw(canvas)
        }
        bitmap.prepareToDraw()
        return bitmap
    }

    /**
     * An icon's colour for its card (Vesper Home's Apps.dominant): its opaque pixels averaged, the colourful ones three times
     * over, no brighter than 55 % and a little more saturated; a dark slate for none.
     */
    fun dominant(icon: Bitmap?): Int {
        val slate = 0xFF2A2F3A.toInt()
        if (icon == null) return slate
        val small = Bitmap.createScaledBitmap(icon, 16, 16, true)
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        val hsv = FloatArray(3)
        for (y in 0 until 16) for (x in 0 until 16) {
            val px = small.getPixel(x, y)
            if (android.graphics.Color.alpha(px) < 200) continue
            android.graphics.Color.colorToHSV(px, hsv)
            val w = if (hsv[1] > .25f) 3 else 1
            r += android.graphics.Color.red(px) * w
            g += android.graphics.Color.green(px) * w
            b += android.graphics.Color.blue(px) * w
            n += w
        }
        if (small !== icon) small.recycle()
        if (n == 0L) return slate
        android.graphics.Color.colorToHSV(android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()), hsv)
        hsv[2] = minOf(hsv[2], .55f)
        hsv[1] = minOf(1f, hsv[1] * 1.1f)
        return android.graphics.Color.HSVToColor(hsv)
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

    /**
     * A drawable at [width]x[height] (banners are 16:9): filling it where its shape is within 2 % of the box's (a hair
     * cut off, never a clear line along an edge), else whole and letterboxed. A bitmap shipped larger (an xxxhdpi banner,
     * 1280 px wide) is halved while it is twice the size or more, each step averaging four pixels into one, then filtered
     * once to its size: until 10 December 2026 it went there in one bilinear step, which read one pixel in four or more and
     * left the logos' edges ragged. A drawable with no pixels of its own (a vector, an adaptive icon, a layer list) is drawn
     * at four times the size first, then halved the same way.
     */
    private fun render(drawable: Drawable, width: Int, height: Int): Bitmap {
        val own = (drawable as? BitmapDrawable)?.bitmap
        val w = own?.width ?: drawable.intrinsicWidth.takeIf { it > 0 } ?: width
        val h = own?.height ?: drawable.intrinsicHeight.takeIf { it > 0 } ?: height
        val fit = minOf(width.toFloat() / w, height.toFloat() / h)
        val fill = maxOf(width.toFloat() / w, height.toFloat() / h)
        val scale = if (fill / fit <= 1.02f) fill else fit
        val dw = (w * scale).roundToInt().coerceAtLeast(1)
        val dh = (h * scale).roundToInt().coerceAtLeast(1)
        var picture = own ?: Bitmap.createBitmap(dw * 4, dh * 4, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, it.width, it.height)
            drawable.draw(Canvas(it))
        }
        while (picture.width >= dw * 2 && picture.height >= dh * 2) {
            val half = Bitmap.createScaledBitmap(picture, picture.width / 2, picture.height / 2, true)
            if (picture !== own) picture.recycle()
            picture = half
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val left = (width - dw) / 2
        val top = (height - dh) / 2
        Canvas(bitmap).drawBitmap(picture, null, Rect(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        if (picture !== own) picture.recycle()
        return bitmap
    }
}
