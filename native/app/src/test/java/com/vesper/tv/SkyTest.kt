package com.vesper.tv

import com.vesper.tv.dream.Astro
import com.vesper.tv.dream.Oklab
import com.vesper.tv.dream.SkyFrame
import com.vesper.tv.dream.SkyModel
import com.vesper.tv.dream.SkyPalette
import com.vesper.tv.dream.SkySpot
import com.vesper.tv.ui.look.Look
import androidx.compose.ui.graphics.toArgb
import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * Cielo Vesper's sky (dream/Sky.kt): the sun and the Moon worked out on the device, checked against published times
 * for public places (Madrid's centre, not the household's), and the colours of the hours.
 */
class SkyTest {
    private val madrid = Spot(40.42, -3.7)

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int, offsetHours: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).toEpochSecond(ZoneOffset.ofHours(offsetHours))

    /** "08:34" in the zone [offsetHours] for an epoch second. */
    private fun clock(epoch: Long, offsetHours: Int): String =
        LocalDateTime.ofEpochSecond(epoch, 0, ZoneOffset.ofHours(offsetHours)).let { "%02d:%02d".format(it.hour, it.minute) }

    @Test
    fun theSunRisesAndSetsWhenAlmanacsSay() {
        // Madrid, winter solstice 2026: sunrise 08:34, sunset 17:51 (CET), the sun 26 degrees high at noon
        val winter = Astro.sunDay(epoch(2026, 12, 21, 12, 0, 1), madrid.latitude, madrid.longitude, 3600)
        assertEquals("08:34", clock(winter.rise!!, 1))
        assertEquals("17:51", clock(winter.set!!, 1))
        assertEquals(26.1, winter.highest, 0.3)
        // Summer solstice: 06:44 and 21:48 (CEST), 73 degrees
        val summer = Astro.sunDay(epoch(2026, 6, 21, 12, 0, 2), madrid.latitude, madrid.longitude, 7200)
        assertEquals("06:44", clock(summer.rise!!, 2))
        assertEquals("21:48", clock(summer.set!!, 2))
        assertEquals(73.0, summer.highest, 0.3)
    }

    @Test
    fun theSunIsInTheSouthAtNoonAndEastAtDawn() {
        val noon = Astro.sun(epoch(2026, 12, 21, 13, 13, 1), madrid.latitude, madrid.longitude)
        assertEquals(180.0, noon.azimuth, 1.5)
        val dawn = Astro.sun(epoch(2026, 12, 21, 8, 34, 1), madrid.latitude, madrid.longitude)
        assertEquals(120.7, dawn.azimuth, 1.0)
        assertEquals(-0.8, dawn.elevation, 0.3)
        val night = Astro.sun(epoch(2026, 12, 21, 23, 0, 1), madrid.latitude, madrid.longitude)
        assertTrue(night.elevation < -40)
    }

    @Test
    fun theMoonHasItsRealPhase() {
        // A new moon on 9 December 2026, full on the 24th (01:28 UTC)
        val newMoon = Astro.moon(epoch(2026, 12, 9, 12, 0, 0), madrid.latitude, madrid.longitude)
        assertTrue("new moon lit ${newMoon.lit}", newMoon.lit < 0.03)
        val firstQuarter = Astro.moon(epoch(2026, 12, 17, 0, 0, 0), madrid.latitude, madrid.longitude)
        assertEquals(0.5, firstQuarter.lit, 0.1)
        assertTrue(firstQuarter.waxing)
        val full = Astro.moon(epoch(2026, 12, 24, 1, 28, 0), madrid.latitude, madrid.longitude)
        assertTrue("full moon lit ${full.lit}", full.lit > 0.98)
        val waning = Astro.moon(epoch(2026, 12, 31, 0, 0, 0), madrid.latitude, madrid.longitude)
        assertFalse(waning.waxing)
    }

    @Test
    fun theFrameLooksSouthWithTheHorizonLow() {
        assertEquals(SkyFrame.WIDTH / 2, SkyFrame.x(180.0), 0.5f)
        assertTrue(SkyFrame.x(58.0) > 0)
        assertTrue(SkyFrame.x(302.0) < SkyFrame.WIDTH)
        assertEquals(SkyFrame.HORIZON_Y, SkyFrame.y(0.0), 0.01f)
        // The summer's noon sun stays on screen
        assertTrue(SkyFrame.y(73.0) > 20)
    }

    @Test
    fun duskIsTheBrandsOwnGradient() {
        val dusk = SkyPalette.colors(-3.0, morning = false)
        assertEquals(listOf(SkyPalette.NOCHE, SkyPalette.INDIGO, SkyPalette.MALVA, SkyPalette.HORIZONTE), dusk.toList())
        // Night is dark, midday light, and the hours between are blends of their neighbours
        val night = SkyPalette.colors(-40.0, morning = false)
        val noon = SkyPalette.colors(50.0, morning = false)
        assertTrue(Oklab.lightness(night[0]) < 0.2)
        assertTrue(Oklab.lightness(noon[3]) > 0.85)
        val between = SkyPalette.colors(-1.25, morning = false)
        val l = Oklab.lightness(between[3])
        assertTrue(l > Oklab.lightness(SkyPalette.colors(-3.0, false)[3]) - 0.001 && l < Oklab.lightness(SkyPalette.colors(0.5, false)[3]) + 0.001)
    }

    @Test
    fun theSkysBrandColoursAreTheLooks() {
        assertEquals(Look.Brand.night.toArgb(), SkyPalette.NOCHE)
        assertEquals(Look.Brand.indigo.toArgb(), SkyPalette.INDIGO)
        assertEquals(Look.Brand.mauve.toArgb(), SkyPalette.MALVA)
        assertEquals(Look.Brand.horizon.toArgb(), SkyPalette.HORIZONTE)
    }

    @Test
    fun theHoursTurnWithoutJumps() {
        // A tenth of a degree of the sun moves no colour of the gradient far
        var elevation = -30.0
        var before = SkyPalette.colors(elevation, morning = false)
        while (elevation < 40.0) {
            elevation += 0.1
            val now = SkyPalette.colors(elevation, morning = false)
            for (stop in now.indices) {
                val jump = abs(Oklab.lightness(now[stop]) - Oklab.lightness(before[stop]))
                assertTrue("a jump of $jump at $elevation", jump < 0.02)
            }
            before = now
        }
    }

    @Test
    fun starsComeOutAsTheSkyDarkens() {
        assertEquals(0.0, SkyPalette.stars(5.0), 0.0)
        assertEquals(0.0, SkyPalette.stars(-4.0), 0.0)
        assertEquals(1.0, SkyPalette.stars(-20.0), 0.0)
        // A bright Moon up takes a third away
        assertEquals(0.67, SkyPalette.stars(-20.0, moonLit = 1.0, moonUp = true), 0.01)
    }

    @Test
    fun theEveningStarShinesAfterSunsetInTheWest() {
        val evening = SkyPalette.star(SkySpot(-8.0, 245.0), morning = false)
        assertNotNull(evening)
        assertTrue(evening!!.first.elevation > 15)
        assertTrue(evening.first.azimuth < 245.0)
        // Not by day, and gone once it would have set
        assertNull(SkyPalette.star(SkySpot(10.0, 200.0), morning = false))
        assertNull(SkyPalette.star(SkySpot(-35.0, 300.0), morning = false))
        val morning = SkyPalette.star(SkySpot(-8.0, 115.0), morning = true)
        assertTrue(morning!!.first.azimuth > 115.0)
    }

    @Test
    fun theModelFollowsTheDayAndTheWeather() {
        val dusk = SkyModel.at(epoch(2026, 12, 8, 18, 0, 1), madrid, 3600, SkyKind.CLEAR)
        assertFalse(dusk.morning)
        assertTrue(dusk.sun.elevation < 0)
        assertEquals(2, dusk.clouds)
        val dawn = SkyModel.at(epoch(2026, 12, 8, 8, 25, 1), madrid, 3600, SkyKind.CLOUDY)
        assertTrue(dawn.morning)
        assertTrue(dawn.birds)
        assertEquals(6, dawn.clouds)
        val midnight = SkyModel.at(epoch(2026, 12, 9, 0, 30, 1), madrid, 3600, null)
        assertTrue(midnight.meteors)
        assertEquals(3, midnight.clouds)
        // With no place at all, Spain's middle
        assertEquals(madrid, SkyModel.place(null))
    }
}
