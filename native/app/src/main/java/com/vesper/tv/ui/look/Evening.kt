package com.vesper.tv.ui.look

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.vesper.tv.weather.Sky
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * Vesper Home's evening (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home
 * contributors, MIT licence, assets/licenses/VesperHome-MIT.txt): its V.eveningNow, HeroWall.setTone and trendMs, written
 * again here for Compose.
 */

/**
 * Inicio after dark, as Vesper Home's: from half an hour after sunset to sunrise its artwork goes some 15 % dimmer and
 * warmer ([tone]), the change fading in over four seconds, and its spotlight changes title no faster than every 20 s
 * ([spotMs]). The sun's hours are the forecast's (the weather beside the clock), else Vesper Home's 7:30 and 17:30. On
 * unless the household turns it off ([set]); Ajustes has no row for it yet.
 */
object Evening {
    private const val PREFS = "evening"
    private const val ON = "on"
    /** Vesper Home's hours without a forecast, in minutes of the day. */
    private const val RISE = 7 * 60 + 30
    private const val SET = 17 * 60 + 30
    /** The evening starts this long after sunset. */
    private const val AFTER_SUNSET = 30
    /** How long the artwork takes to turn to the evening's tone, and back. */
    const val FADE_MS = 4000
    /** The spotlight's slowest pace after dark (Vesper Home's trendMs: calmer after sunset). */
    const val SPOT_MS = 20_000L

    @Volatile
    private var on: Boolean? = null

    /** Whether the evening's tone and pace are on: on unless the household turned them off. */
    fun on(context: Context): Boolean =
        on ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, true).also { on = it }

    fun set(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ON, value).apply()
        on = value
    }

    /** Whether [now] is in the evening, by [sky]'s sunrise and sunset where a forecast is kept, else by Vesper Home's hours. */
    fun at(now: LocalDateTime, sky: Sky?): Boolean {
        val minute = now.hour * 60 + now.minute
        val rise = sky?.let { minuteOf(it.sunrise) } ?: RISE
        val set = sky?.let { minuteOf(it.sunset) } ?: SET
        return minute >= set + AFTER_SUNSET || minute < rise
    }

    /** A time of the forecast's (seconds since 1970) as minutes of the local day. */
    private fun minuteOf(seconds: Long): Int {
        val time = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
        return time.hour * 60 + time.minute
    }

    /** The paces the spotlight keeps: [ms] by day, [SPOT_MS] at least in the evening. */
    fun spotMs(ms: Long, evening: Boolean): Long = if (evening) maxOf(ms, SPOT_MS) else ms

    /**
     * The artwork's tone at [t] (0 by day, 1 in the evening): red, green and blue kept at 88, 84 and 74 % (HeroWall.setTone),
     * dimmer and warmer; none by day.
     */
    fun tone(t: Float): ColorFilter? {
        if (t <= .002f) return null
        val k = t.coerceAtMost(1f)
        return ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            1f - .12f * k, 0f, 0f, 0f, 0f,
            0f, 1f - .16f * k, 0f, 0f, 0f,
            0f, 0f, 1f - .26f * k, 0f, 0f,
            0f, 0f, 0f, 1f, 0f)))
    }
}

/** The evening's tone, 0 to 1, fading over [Evening.FADE_MS] as [evening] turns. */
@Composable
fun eveningTone(evening: Boolean): State<Float> =
    animateFloatAsState(if (evening) 1f else 0f, tween(Evening.FADE_MS, easing = LinearEasing), label = "evening")
