package com.vesper.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.ui.look.Atmosphere
import com.vesper.tv.ui.look.AtmosphereEffect
import com.vesper.tv.ui.look.AtmosphereMode
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.OptionChip
import com.vesper.tv.ui.look.PaneGrid
import com.vesper.tv.ui.look.PaneSection
import com.vesper.tv.ui.look.helps
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import java.time.LocalDate

/**
 * Pantalla y aspecto's Ambiente (Vesper Home's Look & theme: its atmosphere's 4x2 pill grid): the eight atmospheres four to a
 * line, the one in use in the accent; OK chooses one, Inicio follows it at once and the bar says so. The heading's value is
 * the one in use, or what keeps it off (Menos animaciones, Android's animations). While a chip has the focus the bar tells
 * what it draws; Según el tiempo and Días especiales also what they draw now.
 */
@Composable
internal fun AtmosphereChoice() {
    val context = LocalContext.current
    val bar = LocalSettingsBar.current
    val chosen = Atmosphere.mode(context)
    val hint = stringResource(R.string.settings_hint_theme)
    val less = Motion.less
    val system = remember { Atmosphere.systemAnimations(context) }
    val value = when {
        less -> stringResource(R.string.atmosphere_off_less_motion)
        !system -> stringResource(R.string.atmosphere_off_system)
        else -> stringResource(chosen.label)
    }
    // What the weather beside the clock and today's date draw now (the shots' stand-in where they hold one)
    val epoch = System.currentTimeMillis() / 1000
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, epoch)
    val today = LocalDate.now()
    val off = when {
        less -> stringResource(R.string.atmosphere_less_motion_note)
        !system -> stringResource(R.string.atmosphere_system_note)
        else -> null
    }
    PaneSection(stringResource(R.string.atmosphere_label), value, grid = true)
    PaneGrid(AtmosphereMode.entries, 4) { _, mode ->
        val name = stringResource(mode.label)
        val now: AtmosphereEffect? = when (mode) {
            AtmosphereMode.WEATHER -> Atmosphere.standIn?.takeIf { it != AtmosphereEffect.NONE }
                ?: Atmosphere.effect(mode, sky, epoch, today)
            AtmosphereMode.SPECIAL_DAYS -> Atmosphere.effect(mode, sky, epoch, today)
            else -> null
        }
        val note = if (now != null) stringResource(mode.note, stringResource(now.label)) else stringResource(mode.note)
        OptionChip(name, selected = mode == chosen,
            onClick = {
                Atmosphere.choose(context, mode)
                bar.say(context.getString(R.string.atmosphere_said, name))
            },
            modifier = Modifier.weight(1f).helps(if (off != null) "$note $off" else note, hint))
    }
}
