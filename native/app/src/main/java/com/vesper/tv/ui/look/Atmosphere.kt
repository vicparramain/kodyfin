package com.vesper.tv.ui.look

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.R
import com.vesper.tv.weather.Sky
import java.time.LocalDate
import java.time.Month

/*
 * Vesper Home's atmosphere (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home
 * contributors, MIT licence, assets/licenses/VesperHome-MIT.txt): AtmosphereView's modes and effects, its resolveEffect
 * and seasonalEffect, written again here. The particles, their pace and the layer are AtmosphereLayer.kt's.
 */

/**
 * The atmospheres Ajustes › Pantalla y aspecto offers, in Vesper Home's pill grid's order, four to a line (AtmosphereView's
 * MODE_*): each its name and the line the bar says while its chip has the focus.
 */
enum class AtmosphereMode(val label: Int, val note: Int) {
    OFF(R.string.atmosphere_off, R.string.atmosphere_off_note),
    /** The household's default (13 December 2026): what the weather beside the clock has. */
    WEATHER(R.string.atmosphere_weather, R.string.atmosphere_weather_note),
    SPECIAL_DAYS(R.string.atmosphere_special, R.string.atmosphere_special_note),
    CHRISTMAS(R.string.atmosphere_christmas, R.string.atmosphere_christmas_note),
    STORM(R.string.atmosphere_storm, R.string.atmosphere_storm_note),
    COSY(R.string.atmosphere_cosy, R.string.atmosphere_cosy_note),
    CINEMA(R.string.atmosphere_cinema, R.string.atmosphere_cinema_note),
    AUTUMN(R.string.atmosphere_autumn, R.string.atmosphere_autumn_note),
}

/** What the layer draws (AtmosphereView's EFF_*): Vesper Home's number of particles for each, and its name in a sentence. */
enum class AtmosphereEffect(val count: Int, val label: Int) {
    NONE(0, R.string.atmosphere_now_none),
    RAIN(56, R.string.atmosphere_now_rain),
    SNOW(48, R.string.atmosphere_now_snow),
    STORM(78, R.string.atmosphere_now_storm),
    /** Embers rising, as by a fire. */
    COSY(32, R.string.atmosphere_now_cosy),
    /** Faint warm specks of light drifting, a cinema's dust in its projector's beam. */
    CINEMA(28, R.string.atmosphere_now_cinema),
    AUTUMN(24, R.string.atmosphere_now_autumn),
    /** Golden sparks rising and twinkling. */
    NEW_YEAR(36, R.string.atmosphere_now_new_year),
    /** Cherry blossom's petals falling. */
    SAKURA(28, R.string.atmosphere_now_sakura),
}

/**
 * Vesper Home's atmosphere over Inicio's artwork (AtmosphereLayer): which one the household chose in Ajustes › Pantalla y
 * aspecto ([mode], kept on the device), and what it draws now ([effect]): Según el tiempo, the household's default, follows
 * the weather beside the clock by Open-Meteo's WMO code and the sun ([weather]); Días especiales, the calendar ([seasonal]);
 * the others, one effect all year. Menos animaciones (Ajustes › Inicio), or Android's animations turned off
 * ([systemAnimations]), keeps it off.
 */
object Atmosphere {
    private const val FILE = "atmosphere"
    private const val MODE = "mode"

    private var mode by mutableStateOf(AtmosphereMode.WEATHER)
    private var loaded = false

    /** The effect Inicio's layer draws now, NONE when it draws none: the dock's frosted rim while it snows (Vesper Home's). */
    var drawn by mutableStateOf(AtmosphereEffect.NONE)
        internal set

    /** The shots' effect in place of the household's, drawn still from [standInSeed] (AtmosphereLayer); null on the TV. */
    var standIn by mutableStateOf<AtmosphereEffect?>(null)
        private set
    var standInSeed = 7L
        private set

    /** The atmosphere chosen, read from the device the first time (Según el tiempo where none was ever chosen). */
    fun mode(context: Context): AtmosphereMode {
        if (!loaded) {
            loaded = true
            mode = modeOf(prefs(context).getString(MODE, null))
        }
        return mode
    }

    /** Ajustes' choice, kept on the device: Inicio follows it at once. */
    fun choose(context: Context, chosen: AtmosphereMode) {
        loaded = true
        mode = chosen
        prefs(context).edit().putString(MODE, chosen.name).apply()
    }

    /** A kept choice by its name; Según el tiempo for none, or for a name this version does not know. */
    fun modeOf(saved: String?): AtmosphereMode = AtmosphereMode.entries.firstOrNull { it.name == saved } ?: AtmosphereMode.WEATHER

    /**
     * What [mode] draws on [date], under [sky] (the sky the clock shows, null when there is no recent forecast) at [now]
     * (Unix seconds): HomeActivity.updateAtmosphere's choice.
     */
    fun effect(mode: AtmosphereMode, sky: Sky?, now: Long, date: LocalDate): AtmosphereEffect = when (mode) {
        AtmosphereMode.OFF -> AtmosphereEffect.NONE
        AtmosphereMode.WEATHER -> if (sky == null) AtmosphereEffect.NONE else weather(sky.code, sky.day(now))
        AtmosphereMode.SPECIAL_DAYS -> seasonal(date)
        AtmosphereMode.CHRISTMAS -> AtmosphereEffect.SNOW
        AtmosphereMode.STORM -> AtmosphereEffect.STORM
        AtmosphereMode.COSY -> AtmosphereEffect.COSY
        AtmosphereMode.CINEMA -> AtmosphereEffect.CINEMA
        AtmosphereMode.AUTUMN -> AtmosphereEffect.AUTUMN
    }

    /**
     * Según el tiempo (resolveEffect's MODE_LIVE_WEATHER): a thunderstorm's codes (95 and up) a storm, snow's (71 to 77, 85
     * and 86) snow, drizzle's and rain's (51 to 67, 80 to 82) rain; fog (45, 48) and the night the cinema's dust; a clear or
     * cloudy day nothing.
     */
    fun weather(code: Int, day: Boolean): AtmosphereEffect = when {
        code >= 95 -> AtmosphereEffect.STORM
        code in 71..77 || code == 85 || code == 86 -> AtmosphereEffect.SNOW
        code in 51..67 || code in 80..82 -> AtmosphereEffect.RAIN
        code == 45 || code == 48 || !day -> AtmosphereEffect.CINEMA
        else -> AtmosphereEffect.NONE
    }

    /**
     * Días especiales (seasonalEffect): golden sparks from New Year's Eve to 2 January; snow the rest of December, and in
     * Spain on to Reyes (6 January), the end of its Christmas; leaves from October to mid-November; cherry blossom from 20
     * March to 10 May; nothing the rest of the year.
     */
    fun seasonal(date: LocalDate): AtmosphereEffect {
        val month = date.month
        val day = date.dayOfMonth
        return when {
            month == Month.DECEMBER && day == 31 || month == Month.JANUARY && day <= 2 -> AtmosphereEffect.NEW_YEAR
            month == Month.DECEMBER || month == Month.JANUARY && day <= 6 -> AtmosphereEffect.SNOW
            month == Month.OCTOBER || month == Month.NOVEMBER && day <= 15 -> AtmosphereEffect.AUTUMN
            month == Month.MARCH && day >= 20 || month == Month.APRIL || month == Month.MAY && day <= 10 -> AtmosphereEffect.SAKURA
            else -> AtmosphereEffect.NONE
        }
    }

    /**
     * Whether Android lets things move: not with its animations turned off (Vesper Home's checkAnimScale: the animator
     * duration scale at 0, as accessibility's Quitar animaciones sets it). Menos animaciones is [Motion.less].
     */
    fun systemAnimations(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > .01f
    }.getOrDefault(true)

    /** The shots: [effect] drawn still, from [seed]'s particles, whatever the household chose and the weather. */
    internal fun standIn(effect: AtmosphereEffect?, seed: Long = 7L) {
        standInSeed = seed
        standIn = effect
    }

    /**
     * The shots, before each run: nothing chosen, as on a fresh install, and no particles at all unless a screen stands an
     * effect in, so no other screen's shots depend on the weather a screen before them left in WeatherKeeper.
     */
    internal fun forget() {
        loaded = false
        mode = AtmosphereMode.WEATHER
        standIn = AtmosphereEffect.NONE
        drawn = AtmosphereEffect.NONE
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
