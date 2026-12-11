package com.vesper.tv.weather

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Where the forecast is asked for: the city typed in Ajustes, the network's place (GeoJS) or the capital of the device's
 * time zone, to 0.01 degrees (about a kilometre). Its coordinates never reach a log or an error message.
 */
data class Spot(val latitude: Double, val longitude: Double) {
    override fun toString() = "Spot(not shown)"
}

/**
 * A city typed in Ajustes › Inicio (Open-Meteo's geocoding): its name, its region (GeoNames' admin1) and country to tell
 * namesakes apart, and where it is. Shown on the screen alone, never in a log or an error message.
 */
data class City(val name: String, val region: String, val country: String, val spot: Spot) {
    override fun toString() = "City(not shown)"
}

/** What the clock shows: the temperature and the sky now, heard at [at]; day or night by [sunrise] and [sunset]. */
data class Sky(val temperature: Double, val code: Int, val sunrise: Long, val sunset: Long, val at: Long, val spot: Spot) {
    /** Day between the sunrise and the sunset; past them (or past midnight, before the next forecast), night. */
    fun day(now: Long) = now in sunrise until sunset
}

/** The kinds of sky the clock draws, from Open-Meteo's WMO codes (Kodyfin's kodyfin.weather.CODES). */
enum class SkyKind { CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, HEAVY_RAIN, SNOW, THUNDERSTORM }

/**
 * The weather beside the clock (docs/redesign: .clock .wx), as Kodyfin's kodyfin.weather does it and with
 * its checked names (Kodyfin's tools/check_server.py checked them against Open-Meteo's document): the place from
 * the network, asked once a day at most, or the city typed in Ajustes (Open-Meteo's geocoding offers the places of a
 * name); Open-Meteo's temperature and WMO code now, with today's sunrise
 * and sunset for a moon at night. Pure: no Android, the caller makes the requests (WeatherKeeper).
 * Open-Meteo's data is under CC BY 4.0, credited in Ajustes' Acerca de.
 */
object Weather {
    const val GEOJS = "https://get.geojs.io/v1/ip/geo.json"
    const val FORECAST = "https://api.open-meteo.com/v1/forecast"
    const val AGENT = "vesper (Android TV)"

    /** A forecast is asked again after half an hour while Vesper is in use, and shown for 90 minutes at most. */
    const val REFRESH_S = 30 * 60L
    const val SHOW_FOR_S = 90 * 60L
    /** After a request that failed, the next try waits this long. */
    const val RETRY_S = 10 * 60L
    /** The network's place: asked once a day at most, but within the hour while there is none. */
    const val LOCATE_EVERY_S = 24 * 3600L
    const val LOCATE_RETRY_S = 3600L
    /** A network's place is kept this long while GeoJS fails. */
    const val KEEP_PLACE_S = 30 * 86400L

    private const val MINUS = "−"
    private const val DEGREE = "°"

    /**
     * The capital of the device's time zone, for a device the network never placed. The household is in
     * Spain: public places, not theirs (Kodyfin's CAPITALS).
     */
    private val CAPITALS = mapOf(
        "Europe/Madrid" to Spot(40.42, -3.7),
        "Atlantic/Canary" to Spot(28.12, -15.44),
        "Africa/Ceuta" to Spot(35.89, -5.32),
    )

    private val KINDS: Map<Int, SkyKind> = buildMap {
        put(0, SkyKind.CLEAR)
        listOf(1, 2).forEach { put(it, SkyKind.PARTLY_CLOUDY) }
        put(3, SkyKind.CLOUDY)
        listOf(45, 48).forEach { put(it, SkyKind.FOG) }
        listOf(51, 53, 55, 56, 57).forEach { put(it, SkyKind.DRIZZLE) }
        listOf(61, 63, 80, 81).forEach { put(it, SkyKind.RAIN) }
        listOf(65, 66, 67, 82).forEach { put(it, SkyKind.HEAVY_RAIN) }
        listOf(71, 73, 75, 77, 85, 86).forEach { put(it, SkyKind.SNOW) }
        listOf(95, 96, 99).forEach { put(it, SkyKind.THUNDERSTORM) }
    }

    /** A code Open-Meteo does not document draws a plain cloud. */
    fun kindOf(code: Int): SkyKind = KINDS[code] ?: SkyKind.CLOUDY

    fun capitalOf(zone: String): Spot? = CAPITALS[zone]

    /** A latitude ([limit] 90) or longitude (180) to 0.01 degrees, from a number or a string (GeoJS sends strings). */
    fun coordinate(value: Any?, limit: Double): Double? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        } ?: return null
        if (!number.isFinite() || abs(number) > limit) return null
        return (number * 100).roundToLong() / 100.0 + 0.0
    }

    /** GeoJS's answer about the requester's IP: its coordinates, or null when it names no city (a country alone). */
    fun spotFromGeoJs(body: String): Spot? = try {
        val data = JSONObject(body)
        val city = data.optString("city").trim()
        val latitude = coordinate(data.opt("latitude"), 90.0)
        val longitude = coordinate(data.opt("longitude"), 180.0)
        if (city.isEmpty() || latitude == null || longitude == null || (latitude == 0.0 && longitude == 0.0)) null
        else Spot(latitude, longitude)
    } catch (_: JSONException) {
        null
    }

    /** The forecast's address: the temperature and code now, today's sunrise and sunset, as Unix times. */
    fun forecastUrl(spot: Spot, zone: String): String =
        FORECAST + "?latitude=" + "%.2f".format(Locale.ROOT, spot.latitude) +
            "&longitude=" + "%.2f".format(Locale.ROOT, spot.longitude) +
            "&current=temperature_2m,weather_code&daily=sunrise,sunset" +
            "&timezone=" + zone.replace("/", "%2F") + "&forecast_days=1&timeformat=unixtime"

    /** Open-Meteo's answer as the clock keeps it, or null when it lacks the temperature, the code or the day. */
    fun readForecast(body: String, spot: Spot, now: Long): Sky? = try {
        val data = JSONObject(body)
        val current = data.getJSONObject("current")
        val daily = data.getJSONObject("daily")
        val temperature = current.getDouble("temperature_2m")
        val code = current.getInt("weather_code")
        val sunrise = first(daily.getJSONArray("sunrise"))
        val sunset = first(daily.getJSONArray("sunset"))
        if (!temperature.isFinite() || sunrise == null || sunset == null) null
        else Sky(temperature, code, sunrise, sunset, now, spot)
    } catch (_: JSONException) {
        null
    }

    private fun first(values: JSONArray): Long? = if (values.length() == 0) null else values.optLong(0, -1).takeIf { it > 0 }

    /** 18.4 as "18°", -2.6 as "−3°" (the minus sign), -0.4 as "0°": rounded half up. */
    fun degrees(value: Double): String {
        val number = floor(value + 0.5).toLong()
        return (if (number < 0) MINUS else "") + abs(number) + DEGREE
    }

    /** The sky to show at [now]: one heard at most [SHOW_FOR_S] ago, for the place in use. */
    fun shown(sky: Sky?, spot: Spot?, now: Long): Sky? =
        sky?.takeIf { it.spot == spot && now - it.at in 0 until SHOW_FOR_S }

    // ----- A city typed in Ajustes (Open-Meteo's geocoding: open-meteo/geocoding-api's openapi/geocoding.yml) -----

    const val GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
    /** The places a typed name may be, the likeliest first: Ajustes offers them to pick from. */
    const val SEARCH_COUNT = 6
    /** A place's name, region and country as GeoNames says them in Spanish. */
    const val LANGUAGE = "es"

    /**
     * The geocoding's address for a typed [name] (name, count, language and format, as its document names them), or null
     * for one too short to look up: the document says one character yields no matches.
     */
    fun searchUrl(name: String): String? {
        val typed = name.trim()
        if (typed.length < 2) return null
        return GEOCODING + "?name=" + URLEncoder.encode(typed, "UTF-8").replace("+", "%20") +
            "&count=$SEARCH_COUNT&language=$LANGUAGE&format=json"
    }

    /**
     * The geocoding's answer: each place with a name and coordinates (to 0.01 degrees), its region (admin1) and country,
     * the likeliest first, the same name, region and country once; none when "results" is left out (no match).
     */
    fun citiesFromSearch(body: String): List<City> = try {
        val results = JSONObject(body).optJSONArray("results")
        if (results == null) emptyList() else {
            val seen = HashSet<String>()
            (0 until results.length()).mapNotNull { index ->
                val entry = results.optJSONObject(index) ?: return@mapNotNull null
                val name = text(entry, "name")
                val latitude = coordinate(entry.opt("latitude"), 90.0)
                val longitude = coordinate(entry.opt("longitude"), 180.0)
                if (name.isEmpty() || latitude == null || longitude == null || (latitude == 0.0 && longitude == 0.0)) null
                else City(name, text(entry, "admin1"), text(entry, "country"), Spot(latitude, longitude))
            }.filter { seen.add(cityLabel(it)) }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    /** "Sevilla, Andalucía, España": a city among its namesakes ([withCity] false: "Andalucía, España"), each name once. */
    fun cityLabel(city: City, withCity: Boolean = true): String {
        val rest = listOf(city.region, city.country).filter { it.isNotEmpty() && it != city.name }.distinct()
        return (if (withCity) listOf(city.name) + rest else rest).joinToString(", ")
    }

    /** A city as the device keeps it (the app's own preferences). */
    fun writeCity(city: City): String = JSONObject().put("name", city.name).put("region", city.region)
        .put("country", city.country).put("lat", city.spot.latitude).put("lon", city.spot.longitude).toString()

    /** What [writeCity] wrote, or null. */
    fun readCity(kept: String?): City? = try {
        if (kept == null) null else {
            val json = JSONObject(kept)
            val name = text(json, "name")
            val latitude = coordinate(json.opt("lat"), 90.0)
            val longitude = coordinate(json.opt("lon"), 180.0)
            if (name.isEmpty() || latitude == null || longitude == null) null
            else City(name, text(json, "region"), text(json, "country"), Spot(latitude, longitude))
        }
    } catch (_: JSONException) {
        null
    }

    /** A field's text, "" for none or a JSON null (Android's optString gives "null" for one). */
    private fun text(json: JSONObject, key: String): String = (json.opt(key) as? String)?.trim().orEmpty()
}
