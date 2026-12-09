package com.vesper.tv

import com.vesper.tv.weather.City
import com.vesper.tv.weather.Spot
import com.vesper.tv.weather.Weather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The weather's city typed in Ajustes: Open-Meteo's geocoding asked and read as its document says
 * (open-meteo/geocoding-api, openapi/geocoding.yml). Invented places and answers only.
 */
class WeatherCityTest {
    @Test
    fun aNameIsLookedUpInSpanishWithTheDocumentedNames() {
        val url = Weather.searchUrl("  Villa Inventada ")!!
        assertTrue(url.startsWith(Weather.GEOCODING + "?name=Villa%20Inventada&"))
        assertTrue("count=${Weather.SEARCH_COUNT}" in url)
        assertTrue("language=es" in url)
        assertTrue("format=json" in url)
        // Letters beyond ASCII and signs travel encoded
        assertTrue(Weather.searchUrl("Ñandú & Río")!!.contains("name=%C3%91and%C3%BA%20%26%20R%C3%ADo&"))
    }

    @Test
    fun oneLetterFindsNothingAndIsNeverAsked() {
        assertNull(Weather.searchUrl(""))
        assertNull(Weather.searchUrl(" x "))
    }

    @Test
    fun thePlacesComeWithTheirRegionAndCountry() {
        val body = """{"results":[
            {"id":1,"name":"Villa Inventada","latitude":41.38912,"longitude":-4.2,"country_code":"ES","admin1":"Castilla Inventada",
             "country":"España","timezone":"Europe/Madrid"},
            {"id":2,"name":"Villa Inventada","latitude":-12.5,"longitude":-70.123,"admin1":"Región Supuesta","country":"Perú"},
            {"id":3,"name":"Villa Inventada","latitude":10.0,"longitude":20.0,"country":"Tierra Lejana"}
        ],"generationtime_ms":0.6}"""
        val places = Weather.citiesFromSearch(body)
        assertEquals(3, places.size)
        assertEquals(City("Villa Inventada", "Castilla Inventada", "España", Spot(41.39, -4.2)), places[0])
        assertEquals(Spot(-12.5, -70.12), places[1].spot)
        assertEquals("", places[2].region)
        assertEquals("Villa Inventada, Castilla Inventada, España", Weather.cityLabel(places[0]))
        assertEquals("Castilla Inventada, España", Weather.cityLabel(places[0], withCity = false))
        assertEquals("Tierra Lejana", Weather.cityLabel(places[2], withCity = false))
    }

    @Test
    fun noMatchLeavesTheResultsOut() {
        // The document: "The results field is omitted when there are no matches"
        assertTrue(Weather.citiesFromSearch("""{"generationtime_ms":0.3}""").isEmpty())
        assertTrue(Weather.citiesFromSearch("""{"error":true,"reason":"Parameter count must be between 1 and 100."}""").isEmpty())
        assertTrue(Weather.citiesFromSearch("not json").isEmpty())
    }

    @Test
    fun aPlaceWithoutANameOrCoordinatesIsLeftOut() {
        val body = """{"results":[
            {"name":"","latitude":1.0,"longitude":1.0},
            {"name":"Sin Sitio","latitude":95.0,"longitude":1.0},
            {"name":"Ninguna Parte","latitude":0,"longitude":0},
            {"name":"Pueblo Nulo","latitude":40.0,"longitude":-3.0,"admin1":null,"country":null},
            {"name":"Pueblo Nulo","latitude":40.0,"longitude":-3.0}
        ]}"""
        val places = Weather.citiesFromSearch(body)
        // A JSON null is no region; the same place twice is one
        assertEquals(listOf(City("Pueblo Nulo", "", "", Spot(40.0, -3.0))), places)
    }

    @Test
    fun aRegionNamedAsItsCityIsSaidOnce() {
        val city = City("Ciudad Supuesta", "Ciudad Supuesta", "Tierra Lejana", Spot(1.0, 2.0))
        assertEquals("Ciudad Supuesta, Tierra Lejana", Weather.cityLabel(city))
        assertEquals("Tierra Lejana", Weather.cityLabel(city, withCity = false))
    }

    @Test
    fun aPlaceNeverShowsInText() {
        val city = City("Villa Inventada", "Castilla Inventada", "España", Spot(41.39, -4.2))
        assertEquals("City(not shown)", city.toString())
        assertFalse("Villa" in "$city")
    }

    @Test
    fun aPlaceIsKeptAndReadBack() {
        val city = City("Villa, Inventada", "Castilla Inventada", "España", Spot(41.39, -4.2))
        assertEquals(city, Weather.readCity(Weather.writeCity(city)))
        assertNull(Weather.readCity(null))
        assertNull(Weather.readCity("{}"))
        assertNull(Weather.readCity("broken"))
    }
}
