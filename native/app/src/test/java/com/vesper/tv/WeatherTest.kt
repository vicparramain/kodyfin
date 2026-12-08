package com.vesper.tv

import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Spot
import com.vesper.tv.weather.Weather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weather beside the clock, as Kodyfin's kodyfin.weather reads it. Public places and invented answers only. */
class WeatherTest {
    private val madrid = Spot(40.42, -3.7)

    @Test
    fun coordinatesAreKeptToAHundredthAndChecked() {
        assertEquals(40.42, Weather.coordinate("40.4163", 90.0)!!, 0.0)
        assertEquals(-3.69, Weather.coordinate(-3.6934, 180.0)!!, 0.0)
        assertEquals("0.0", Weather.coordinate("-0.001", 90.0).toString())
        assertNull(Weather.coordinate("91", 90.0))
        assertNull(Weather.coordinate("north", 90.0))
        assertNull(Weather.coordinate(null, 90.0))
    }

    @Test
    fun geoJsGivesAPlaceOnlyWithACity() {
        assertEquals(Spot(40.42, -3.69), Weather.spotFromGeoJs("""{"city":"Madrid","latitude":"40.4163","longitude":"-3.6934"}"""))
        // An address placed only by its country, or at nowhere
        assertNull(Weather.spotFromGeoJs("""{"country":"Spain","latitude":"40.0","longitude":"-4.0"}"""))
        assertNull(Weather.spotFromGeoJs("""{"city":"X","latitude":"0","longitude":"0"}"""))
        assertNull(Weather.spotFromGeoJs("not json"))
    }

    @Test
    fun aPlaceNeverShowsInText() {
        assertEquals("Spot(not shown)", madrid.toString())
    }

    @Test
    fun theForecastAsksForTheCheckedNames() {
        val url = Weather.forecastUrl(madrid, "Europe/Madrid")
        assertTrue(url.startsWith(Weather.FORECAST + "?latitude=40.42&longitude=-3.70&"))
        assertTrue("current=temperature_2m,weather_code" in url)
        assertTrue("daily=sunrise,sunset" in url)
        assertTrue("timezone=Europe%2FMadrid" in url)
        assertTrue("timeformat=unixtime" in url)
    }

    @Test
    fun aForecastIsReadWithItsDay() {
        val body = """{"latitude":40.42,"longitude":-3.7,"current":{"time":1765170000,"interval":900,
            "temperature_2m":13.6,"weather_code":3},"daily":{"time":[1765148400],"sunrise":[1765178100],
            "sunset":[1765212300]}}"""
        val sky = Weather.readForecast(body, madrid, 1765170100)
        assertNotNull(sky)
        sky!!
        assertEquals(13.6, sky.temperature, 0.0)
        assertEquals(3, sky.code)
        assertFalse(sky.day(1765170100))
        assertTrue(sky.day(1765190000))
        assertFalse(sky.day(1765212300))
        assertNull(Weather.readForecast("""{"current":{"temperature_2m":13.6}}""", madrid, 0))
    }

    @Test
    fun aSkyShowsWhileRecentAndForThePlaceInUse() {
        val sky = Weather.readForecast("""{"current":{"temperature_2m":9,"weather_code":0},
            "daily":{"sunrise":[100],"sunset":[200]}}""", madrid, 1_000)!!
        assertEquals(sky, Weather.shown(sky, madrid, 1_000 + Weather.SHOW_FOR_S - 1))
        assertNull(Weather.shown(sky, madrid, 1_000 + Weather.SHOW_FOR_S))
        assertNull(Weather.shown(sky, Spot(28.12, -15.44), 1_001))
        assertNull(Weather.shown(null, madrid, 1_001))
    }

    @Test
    fun degreesRoundHalfUpWithTheMinusSign() {
        assertEquals("18°", Weather.degrees(18.4))
        assertEquals("19°", Weather.degrees(18.5))
        assertEquals("−3°", Weather.degrees(-2.6))
        assertEquals("0°", Weather.degrees(-0.4))
    }

    @Test
    fun codesBecomeKindsOfSky() {
        assertEquals(SkyKind.CLEAR, Weather.kindOf(0))
        assertEquals(SkyKind.PARTLY_CLOUDY, Weather.kindOf(2))
        assertEquals(SkyKind.FOG, Weather.kindOf(48))
        assertEquals(SkyKind.HEAVY_RAIN, Weather.kindOf(82))
        assertEquals(SkyKind.SNOW, Weather.kindOf(85))
        assertEquals(SkyKind.THUNDERSTORM, Weather.kindOf(99))
        // A code Open-Meteo does not document: a plain cloud
        assertEquals(SkyKind.CLOUDY, Weather.kindOf(42))
    }

    @Test
    fun theTimeZoneGivesACapitalWhenTheNetworkGaveNoPlace() {
        assertEquals(madrid, Weather.capitalOf("Europe/Madrid"))
        assertNull(Weather.capitalOf("America/New_York"))
    }
}
