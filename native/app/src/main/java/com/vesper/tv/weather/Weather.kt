package com.vesper.tv.weather

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Where the forecast is asked for: the network's place (GeoJS) or the capital of the device's time zone,
 * to 0.01 degrees (about a kilometre). Its coordinates never reach a log or an error message.
 */
data class Spot(val latitude: Double, val longitude: Double) {
    override fun toString() = "Spot(not shown)"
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
 * its checked names (tools/check_server.py checks them against Open-Meteo's document): the place from
 * the network, asked once a day at most; Open-Meteo's temperature and WMO code now, with today's sunrise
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
}
