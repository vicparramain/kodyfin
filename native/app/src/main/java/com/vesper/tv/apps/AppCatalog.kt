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

/** An installed TV app as Inicio's apps row draws it: its banner drawn once at the tile's size. */
data class AppTile(val packageName: String, val label: String, val banner: ImageBitmap?)

/**
 * The installed TV apps with their banners, as the companion reads them (companion/, Apps.kt): the
 * LEANBACK_LAUNCHER entries, each banner taken at the highest density the app ships so it stays
 * sharp at the tile's size.
 */
object AppCatalog {
    const val BANNER_W = 392
    const val BANNER_H = 220

    fun tvApps(context: Context): List<AppTile> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val activity = info.activityInfo
                val drawable = sharpest(pm, activity, activity.bannerResource)
                    ?: activity.loadBanner(pm) ?: activity.applicationInfo.loadBanner(pm)
                    ?: sharpest(pm, activity, activity.iconResource) ?: runCatching { activity.loadIcon(pm) }.getOrNull()
                AppTile(activity.packageName, info.loadLabel(pm).toString(),
                    drawable?.let { render(it, BANNER_W, BANNER_H).asImageBitmap() })
            }
            .sortedBy { it.label.lowercase() }
    }

    fun launch(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val intent = (pm.getLeanbackLaunchIntentForPackage(packageName) ?: pm.getLaunchIntentForPackage(packageName))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false
        return runCatching { context.startActivity(intent) }.isSuccess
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
