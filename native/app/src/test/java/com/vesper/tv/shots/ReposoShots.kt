package com.vesper.tv.shots

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.dream.DreamStore
import com.vesper.tv.dream.VesperDream
import com.vesper.tv.weather.Sky
import com.vesper.tv.weather.Spot
import com.vesper.tv.weather.WeatherKeeper
import org.robolectric.Shadows.shadowOf

/**
 * The TV's rest as Ajustes › Reposo reads it (dream/Rest.kt), invented as the TV has it on 13 December 2026: the screen
 * dims after 10 minutes into Inicio en reposo, Vesper's screensaver; the TV turns off after 30; Android asks after 4 hours.
 * [granted]: WRITE_SECURE_SETTINGS, as the computer granted the TV; without it, as on the PC's emulator, OK changes
 * nothing. OK on a chip writes Robolectric's settings alone. Ver ahora shows Inicio's invented picks and the shots' sky.
 */
@Composable
internal fun RestStandIn(granted: Boolean = true) {
    val context = LocalContext.current
    remember {
        val app = context.applicationContext as Application
        if (granted) shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        else shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        val resolver = context.contentResolver
        Settings.System.putString(resolver, Settings.System.SCREEN_OFF_TIMEOUT, "600000")
        Settings.Secure.putString(resolver, "sleep_timeout", "1800000")
        Settings.Secure.putString(resolver, "attentive_timeout", "14400000")
        Settings.Secure.putString(resolver, "screensaver_enabled", "1")
        Settings.Secure.putString(resolver, "screensaver_activate_on_sleep", "1")
        Settings.Secure.putString(resolver, "screensaver_components",
            ComponentName(context, VesperDream::class.java).flattenToShortString())
        DreamStore.keepInicio(context, Fakes.inicio(context))
        restSky(context)
    }
}

/**
 * Inicio en reposo's weather in the shots: an invented sky (7 degrees, partly cloudy, by day) at an invented place, nothing
 * asked of the network. What was kept is read first, so the screensaver's own read keeps this one.
 */
internal fun restSky(context: Context) {
    WeatherKeeper.load(context)
    val now = System.currentTimeMillis() / 1000
    WeatherKeeper.standIn(Sky(7.0, 2, now - 6 * 3600, now + 4 * 3600, now, Spot(0.0, 0.0)))
}
