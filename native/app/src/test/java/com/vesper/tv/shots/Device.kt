package com.vesper.tv.shots

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.graphics.drawable.BitmapDrawable
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.Services
import com.vesper.tv.ui.SystemPages
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * The TV's side of Ajustes on Robolectric's device, which has no apps and no settings pages: invented apps
 * with a TV entry and a painted banner (Aplicaciones; Mis servicios finds Filmin's among them, the service the
 * shots' household has), and Android's settings pages answering as the Streamer's do (Ajustes de Android lists
 * only the pages that answer).
 */
internal object Device {
    /** Each app's package and name: invented, but for Filmin's package, which Mis servicios knows. */
    private val APPS = listOf("com.shots.lumen" to "Lumen", "com.shots.ondas" to "Ondas", "com.filmin.androidtv" to "Filmin",
        "com.shots.kiosco" to "Kiosco", "com.shots.arcade" to "Arcade", "com.shots.radiofaro" to "Radio Faro")

    /** 1 June 2026: when the apps came, none of them new. */
    private const val INSTALLED = 1_780_272_000_000L

    /**
     * The banners' resource: an id no package of the shots has, so AppCatalog's own reading of the app's
     * resources finds nothing and takes the banner Android gives (PackageManager.getDrawable, stood in here).
     */
    private const val BANNER = 0x7e000001

    private const val SETTINGS = "com.android.tv.settings"

    fun standIn(context: Context) {
        // TMDb's logos as the device keeps them, painted (Mis servicios shows them with its rows); a service TMDb does not
        // list (Mediaset Infinity) has none: until 9 December 2026 its empty list threw here, and every Ajustes shot was blank
        val logos = Services.ALL.mapIndexedNotNull { index, service ->
            service.providers.firstOrNull()?.let { it to Pictures.path(Art.SERVICE, 80 + index, service.name) }
        }
        File(context.filesDir, "providers.json").writeText(ProviderLogos.encode(System.currentTimeMillis() / 1000, logos.toMap()))
        val pm = shadowOf(context.packageManager)
        // Once for the test: each mode composes the screen again
        if (runCatching { context.packageManager.getPackageInfo(APPS.first().first, 0) }.isSuccess) return
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        APPS.forEachIndexed { index, (pkg, label) ->
            val app = ApplicationInfo().apply {
                packageName = pkg
                enabled = true
            }
            pm.installPackage(PackageInfo().apply {
                packageName = pkg
                applicationInfo = app
                firstInstallTime = INSTALLED
            })
            pm.addResolveInfoForIntent(main, ResolveInfo().apply {
                nonLocalizedLabel = label
                isDefault = true
                activityInfo = ActivityInfo().apply {
                    packageName = pkg
                    name = "$pkg.Main"
                    applicationInfo = app
                    banner = BANNER
                    exported = true
                }
            })
            pm.addDrawableResolution(pkg, BANNER, BitmapDrawable(context.resources, Pictures.banner(context, label, 70 + index)))
        }
        val settings = ApplicationInfo().apply {
            packageName = SETTINGS
            enabled = true
        }
        for (page in SystemPages.PAGES) {
            pm.addResolveInfoForIntent(Intent(page.actions.first()), ResolveInfo().apply {
                isDefault = true
                activityInfo = ActivityInfo().apply {
                    packageName = SETTINGS
                    name = "$SETTINGS.Page"
                    applicationInfo = settings
                    exported = true
                }
            })
        }
    }
}
