package com.vesper.tv

import com.vesper.tv.ui.look.Atmosphere
import com.vesper.tv.ui.look.AtmosphereEffect
import com.vesper.tv.ui.look.AtmosphereField
import com.vesper.tv.ui.look.AtmosphereMode
import com.vesper.tv.ui.look.AtmospherePace
import com.vesper.tv.weather.Sky
import com.vesper.tv.weather.Spot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

/**
 * Inicio's atmosphere (Vesper Home's, ui/look/Atmosphere.kt and AtmosphereLayer.kt): what the weather and the calendar
 * draw, the household's choice, the pace it draws at and its particles. Invented skies, times and places only.
 */
class AtmosphereTest {
    private val nowhere = Spot(1.0, 2.0)
    private val noon = 1_900_000_000L
    private val summer = LocalDate.of(2027, 7, 15)

    private fun sky(code: Int) = Sky(14.0, code, sunrise = noon - 6 * 3600, sunset = noon + 6 * 3600, at = noon, spot = nowhere)

    @Test
    fun theWeatherDrawsVesperHomesEffects() {
        // A thunderstorm, with hail or without
        for (code in listOf(95, 96, 99)) assertEquals("$code", AtmosphereEffect.STORM, Atmosphere.weather(code, day = true))
        // Snow, its grains and its showers
        for (code in listOf(71, 73, 75, 77, 85, 86)) assertEquals("$code", AtmosphereEffect.SNOW, Atmosphere.weather(code, day = true))
        // Drizzle, freezing drizzle, rain, freezing rain and showers, by day and by night
        for (code in listOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82)) {
            assertEquals("$code", AtmosphereEffect.RAIN, Atmosphere.weather(code, day = true))
            assertEquals("$code", AtmosphereEffect.RAIN, Atmosphere.weather(code, day = false))
        }
        // Fog, and any clear or cloudy night: the cinema's specks
        assertEquals(AtmosphereEffect.CINEMA, Atmosphere.weather(45, day = true))
        assertEquals(AtmosphereEffect.CINEMA, Atmosphere.weather(48, day = true))
        for (code in 0..3) assertEquals("$code", AtmosphereEffect.CINEMA, Atmosphere.weather(code, day = false))
        // A clear or cloudy day: nothing at all
        for (code in 0..3) assertEquals("$code", AtmosphereEffect.NONE, Atmosphere.weather(code, day = true))
    }

    @Test
    fun liveWeatherFollowsTheSkyBesideTheClock() {
        assertEquals(AtmosphereEffect.RAIN, Atmosphere.effect(AtmosphereMode.WEATHER, sky(63), noon, summer))
        assertEquals(AtmosphereEffect.NONE, Atmosphere.effect(AtmosphereMode.WEATHER, sky(1), noon, summer))
        // The same sky after its sunset
        assertEquals(AtmosphereEffect.CINEMA, Atmosphere.effect(AtmosphereMode.WEATHER, sky(1), noon + 7 * 3600, summer))
        // No recent forecast: nothing, never a guess
        assertEquals(AtmosphereEffect.NONE, Atmosphere.effect(AtmosphereMode.WEATHER, null, noon, summer))
    }

    @Test
    fun specialDaysFollowTheCalendar() {
        fun on(year: Int, month: Int, day: Int) = Atmosphere.seasonal(LocalDate.of(year, month, day))
        // New Year's sparks, from its eve to 2 January
        assertEquals(AtmosphereEffect.NEW_YEAR, on(2026, 12, 31))
        assertEquals(AtmosphereEffect.NEW_YEAR, on(2027, 1, 1))
        assertEquals(AtmosphereEffect.NEW_YEAR, on(2027, 1, 2))
        // Snow the rest of December, and on to Reyes
        assertEquals(AtmosphereEffect.SNOW, on(2026, 12, 1))
        assertEquals(AtmosphereEffect.SNOW, on(2026, 12, 24))
        assertEquals(AtmosphereEffect.SNOW, on(2026, 12, 30))
        assertEquals(AtmosphereEffect.SNOW, on(2027, 1, 3))
        assertEquals(AtmosphereEffect.SNOW, on(2027, 1, 6))
        assertEquals(AtmosphereEffect.NONE, on(2027, 1, 7))
        // Leaves from October to mid-November
        assertEquals(AtmosphereEffect.NONE, on(2026, 9, 30))
        assertEquals(AtmosphereEffect.AUTUMN, on(2026, 10, 1))
        assertEquals(AtmosphereEffect.AUTUMN, on(2026, 11, 15))
        assertEquals(AtmosphereEffect.NONE, on(2026, 11, 16))
        // Cherry blossom from 20 March to 10 May
        assertEquals(AtmosphereEffect.NONE, on(2027, 3, 19))
        assertEquals(AtmosphereEffect.SAKURA, on(2027, 3, 20))
        assertEquals(AtmosphereEffect.SAKURA, on(2027, 4, 15))
        assertEquals(AtmosphereEffect.SAKURA, on(2027, 5, 10))
        assertEquals(AtmosphereEffect.NONE, on(2027, 5, 11))
        assertEquals(AtmosphereEffect.NONE, on(2027, 7, 15))
        // The mode itself, whatever the sky
        assertEquals(AtmosphereEffect.SNOW, Atmosphere.effect(AtmosphereMode.SPECIAL_DAYS, sky(95), noon, LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun theOtherModesDrawTheSameAllYear() {
        val stormy = sky(95)
        assertEquals(AtmosphereEffect.NONE, Atmosphere.effect(AtmosphereMode.OFF, stormy, noon, summer))
        assertEquals(AtmosphereEffect.SNOW, Atmosphere.effect(AtmosphereMode.CHRISTMAS, null, noon, summer))
        assertEquals(AtmosphereEffect.STORM, Atmosphere.effect(AtmosphereMode.STORM, sky(0), noon, summer))
        assertEquals(AtmosphereEffect.COSY, Atmosphere.effect(AtmosphereMode.COSY, stormy, noon, summer))
        assertEquals(AtmosphereEffect.CINEMA, Atmosphere.effect(AtmosphereMode.CINEMA, null, noon, summer))
        assertEquals(AtmosphereEffect.AUTUMN, Atmosphere.effect(AtmosphereMode.AUTUMN, null, noon, LocalDate.of(2027, 5, 1)))
    }

    @Test
    fun theWeatherIsTheDefault() {
        // A fresh install, and a choice this version does not know
        assertEquals(AtmosphereMode.WEATHER, Atmosphere.modeOf(null))
        assertEquals(AtmosphereMode.WEATHER, Atmosphere.modeOf(""))
        assertEquals(AtmosphereMode.WEATHER, Atmosphere.modeOf("RAINBOW"))
        for (mode in AtmosphereMode.entries) assertEquals(mode, Atmosphere.modeOf(mode.name))
        // Vesper Home's eight, in its grid's order
        assertEquals(listOf("OFF", "WEATHER", "SPECIAL_DAYS", "CHRISTMAS", "STORM", "COSY", "CINEMA", "AUTUMN"),
            AtmosphereMode.entries.map { it.name })
    }

    @Test
    fun theParticlesAreVesperHomes() {
        assertEquals(listOf(0, 56, 48, 78, 32, 28, 24, 36, 28), AtmosphereEffect.entries.map { it.count })
        assertTrue(AtmosphereEffect.entries.all { it.count <= AtmosphereField.MAX })
        val field = AtmosphereField()
        field.seed(AtmosphereEffect.STORM, 1920, 1080, 7L, 0L)
        // Its sizes are a 1280-wide screen's
        assertEquals(1.5f, field.k, 0f)
        assertEquals(78, field.count)
        assertEquals(78, field.visible)
    }

    @Test
    fun theSameSeedDrawsTheSameFrame() {
        val one = AtmosphereField().apply { seed(AtmosphereEffect.SNOW, 1920, 1080, 7L, 0L) }
        val two = AtmosphereField().apply { seed(AtmosphereEffect.SNOW, 1920, 1080, 7L, 5_000L) }
        val other = AtmosphereField().apply { seed(AtmosphereEffect.SNOW, 1920, 1080, 8L, 0L) }
        assertArrayEquals(one.px, two.px, 0f)
        assertArrayEquals(one.py, two.py, 0f)
        assertArrayEquals(one.rad, two.rad, 0f)
        assertFalse(one.px.contentEquals(other.px))
        // A new effect over the same field starts afresh
        one.seed(AtmosphereEffect.AUTUMN, 1920, 1080, 7L, 0L)
        assertEquals(24, one.count)
    }

    @Test
    fun theParticlesNeverLeaveTheScreen() {
        for (effect in AtmosphereEffect.entries.filter { it != AtmosphereEffect.NONE }) {
            val field = AtmosphereField()
            field.seed(effect, 1920, 1080, 11L, 0L)
            val k = field.k
            var now = 0L
            // About four minutes, in frames of one to three ticks, as late frames bring them
            repeat(3000) { frame ->
                val ticks = 1f + frame % 3
                now += (ticks * 1000 / 30).toLong()
                field.step(ticks, AtmospherePace.HALF, now)
                for (i in 0 until field.count) {
                    val x = field.px[i]
                    val y = field.py[i]
                    val phase = field.phase[i]
                    if (x < -20 * k || x > 1920 + 20 * k || y < -16 * k || y > 1080 + 16 * k) fail("$effect at $x, $y")
                    if (phase < 0f || phase >= AtmosphereField.PHASE_WRAP) fail("$effect's phase $phase")
                }
            }
        }
    }

    @Test
    fun theLightestPaceMovesHalfTheParticles() {
        val field = AtmosphereField()
        field.seed(AtmosphereEffect.RAIN, 1920, 1080, 7L, 0L)
        val before = field.py.copyOf()
        field.step(1f, AtmospherePace.LEAN, 33L)
        assertEquals(28, field.visible)
        // The first half fell; the rest, out of sight, stayed where they were
        for (i in 0 until 28) assertTrue(field.py[i] != before[i])
        for (i in 28 until 56) assertEquals(before[i], field.py[i], 0f)
        field.step(1f, AtmospherePace.HALF, 66L)
        assertEquals(56, field.visible)
    }

    private val period = 16_666_667L

    /** [pace] fed [seconds] of refreshes at 60 Hz, every [lateEvery]th of them late by a refresh (0: none late). */
    private fun feed(pace: AtmospherePace, seconds: Int, lateEvery: Int, resting: Boolean = false, from: Long = 1_000L): Long {
        var now = from
        var i = 0
        while (now - from < seconds * 1_000_000_000L) {
            now += if (lateEvery > 0 && i % lateEvery == 0) 2 * period else period
            pace.frame(now, resting)
            i++
        }
        return now
    }

    @Test
    fun aQuarterOfLateFramesDrawsLighter() {
        val pace = AtmospherePace()
        pace.reset(AtmospherePace.HALF)
        val then = feed(pace, 3, lateEvery = 3)
        assertEquals(AtmospherePace.LEAN, pace.level)
        // Never lighter than the lightest
        feed(pace, 5, lateEvery = 2, from = then)
        assertEquals(AtmospherePace.LEAN, pace.level)
        // Until it starts again
        pace.reset(AtmospherePace.HALF)
        assertEquals(AtmospherePace.HALF, pace.level)
    }

    @Test
    fun aFewLateFramesChangeNothing() {
        val pace = AtmospherePace()
        pace.reset(AtmospherePace.HALF)
        // One in five late: under a quarter
        feed(pace, 6, lateEvery = 5)
        assertEquals(AtmospherePace.HALF, pace.level)
    }

    @Test
    fun theScreensOwnWorkIsNotCounted() {
        val pace = AtmospherePace()
        pace.reset(AtmospherePace.HALF)
        // Every frame late while the screen moves (the shelves' glide)
        feed(pace, 4, lateEvery = 1, resting = true)
        assertEquals(AtmospherePace.HALF, pace.level)
        // Stalls of several refreshes (a row being built): not counted either
        var now = 5_000_000_000L
        repeat(60) {
            now += 6 * period
            pace.frame(now)
        }
        assertEquals(AtmospherePace.HALF, pace.level)
    }

    @Test
    fun eachPaceDrawsEveryFewRefreshes() {
        val ms = 1_000_000L
        // The first frame always draws
        assertTrue(AtmospherePace.due(1L, 0L, AtmospherePace.HALF, resting = false))
        // About 30 a second: every second refresh at 60 Hz, never every one
        assertFalse(AtmospherePace.due(1_000 * ms + period, 1_000 * ms, AtmospherePace.HALF, resting = false))
        assertTrue(AtmospherePace.due(1_000 * ms + 2 * period, 1_000 * ms, AtmospherePace.HALF, resting = false))
        // About 20 a second at the lightest: every third
        assertFalse(AtmospherePace.due(1_000 * ms + 2 * period, 1_000 * ms, AtmospherePace.LEAN, resting = false))
        assertTrue(AtmospherePace.due(1_000 * ms + 3 * period, 1_000 * ms, AtmospherePace.LEAN, resting = false))
        // About 15 a second while the screen moves: every fourth
        assertFalse(AtmospherePace.due(1_000 * ms + 3 * period, 1_000 * ms, AtmospherePace.HALF, resting = true))
        assertTrue(AtmospherePace.due(1_000 * ms + 4 * period, 1_000 * ms, AtmospherePace.HALF, resting = true))
        // Every refresh at the fullest
        assertTrue(AtmospherePace.due(1_000 * ms + period, 1_000 * ms, AtmospherePace.FULL, resting = false))
    }
}
