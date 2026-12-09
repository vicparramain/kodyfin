package com.vesper.tv.weather

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.TimeZone

/**
 * Asks for the weather while Vesper is in use and keeps it for the clock. MainActivity runs [run] while
 * it is started, so nothing is asked while the TV sleeps or another app is in front; one request at a
 * time, a pause before each, none in Inicio's first seconds nor while a key was just pressed or a video
 * plays ([Quiet]). The place and the last sky stay in the
 * app's own preferences, so a recent sky shows as Vesper starts. Neither reaches a log: the log names the
 * service asked and how it went, never the place or the temperature.
 *
 * The place (CLAUDE.md: the network's, or the city typed in Ajustes, never one from anywhere else): the city typed in
 * Ajustes › Inicio ([city], [choose]) while there is one, and the network is not asked meanwhile; else the network's
 * (GeoJS); else the time zone's capital. Ajustes' search ([search]) is the household's own request, asked at once, one
 * at a time: only the name typed goes, to Open-Meteo's geocoding.
 */
object WeatherKeeper {
    private const val FILE = "weather"
    private const val START_AFTER_MS = 8_000L
    private const val PAUSE_MS = 1_500L
    private const val SHORTEST_S = 60L
    /** A pass cut short because Ajustes changed the place: the next comes at once ([moved]). */
    private const val MOVED_S = 1L

    private const val LAT = "lat"
    private const val LON = "lon"
    private const val PLACED_AT = "placed_at"
    private const val LOCATE_TRIED = "locate_tried"
    private const val FORECAST_TRIED = "forecast_tried"
    private const val SKY = "sky"
    private const val CITY = "city"

    /** The last sky heard, for [spot]; the clock shows it while it is recent ([Weather.shown]). */
    var sky by mutableStateOf<Sky?>(null)
        private set
    /** The place the forecast is for: the city typed in Ajustes, else the network's, else the time zone's capital. */
    var spot by mutableStateOf<Spot?>(null)
        private set
    /** The city typed in Ajustes › Inicio, or null for the network's place (Automático). */
    var city by mutableStateOf<City?>(null)
        private set
    private var loaded = false
    /** Wakes [run] as Ajustes changes the place, so the new place's forecast does not wait for the next pass. */
    private val moved = Channel<Unit>(Channel.CONFLATED)
    /** Ajustes' searches, one at a time. */
    private val searching = Mutex()

    /** The shots' sky, at a public place: no request. */
    internal fun standIn(sky: Sky) {
        spot = sky.spot
        this.sky = sky
    }

    /** What was kept, at once (before Inicio's first frame): the clock can show a recent sky straight away. */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = prefs(context)
        val typed = Weather.readCity(prefs.getString(CITY, null))
        city = typed
        spot = typed?.spot ?: network(prefs, now()) ?: capital()
        sky = readSky(prefs)
    }

    suspend fun run(context: Context) {
        load(context)
        delay(START_AFTER_MS)
        while (true) {
            val wait = step(context) * 1000
            withTimeoutOrNull(wait) { moved.receive() }
        }
    }

    /**
     * Ajustes' choice: [chosen] for the weather from now on, kept on the device, or null for the network's place again
     * (Automático). The clock stops showing the old place's sky at once, and [run] asks for the new place's forecast by
     * the background's rules ([Quiet], a pause), without the wait an earlier try set.
     */
    fun choose(context: Context, chosen: City?) {
        load(context)
        if (chosen == city) return
        val prefs = prefs(context)
        val edit = prefs.edit().remove(FORECAST_TRIED)
        if (chosen == null) edit.remove(CITY) else edit.putString(CITY, Weather.writeCity(chosen))
        edit.apply()
        city = chosen
        spot = chosen?.spot ?: network(prefs, now()) ?: capital()
        Out.i(if (chosen != null) "weather: a city chosen in Ajustes" else "weather: the network's place again")
        moved.trySend(Unit)
    }

    /**
     * The places a name typed in Ajustes may be, the likeliest first (Open-Meteo's geocoding, in Spanish): none for a name
     * too short to look up, null when the search failed. The log tells how many, never the name nor the places.
     */
    suspend fun search(context: Context, name: String): List<City>? {
        val url = Weather.searchUrl(name) ?: return emptyList()
        val body = searching.withLock { get(VesperApp.of(context).http, url, "Open-Meteo's geocoding") } ?: return null
        return Weather.citiesFromSearch(body).also { Out.i("weather: Open-Meteo's geocoding offered ${it.size} places") }
    }

    /** One pass: the place when due, then the forecast when due. The seconds until the next pass. */
    private suspend fun step(context: Context): Long {
        val prefs = prefs(context)
        val http = VesperApp.of(context).http
        // Read once: a choice in Ajustes meanwhile cuts the pass short, and the next one takes it
        val typed = city
        var now = now()
        var network = network(prefs, now)
        val placedAt = prefs.getLong(PLACED_AT, 0)
        val locateWait = Weather.LOCATE_RETRY_S - (now - prefs.getLong(LOCATE_TRIED, 0))
        if (typed == null && locateWait <= 0 && (network == null || now - placedAt >= Weather.LOCATE_EVERY_S)) {
            Quiet.await()
            delay(PAUSE_MS)
            if (city != typed) return MOVED_S
            now = now()
            prefs.edit().putLong(LOCATE_TRIED, now).apply()
            val found = get(http, Weather.GEOJS, "GeoJS")?.let(Weather::spotFromGeoJs)
            if (found != null) {
                network = found
                prefs.edit().putString(LAT, found.latitude.toString()).putString(LON, found.longitude.toString())
                    .putLong(PLACED_AT, now).apply()
            }
            Out.i(if (found != null) "weather: placed by the network" else "weather: the network gave no place")
            if (city != typed) return MOVED_S
        }
        val place = typed?.spot ?: network ?: capital()
        spot = place
        if (place == null) return Weather.LOCATE_RETRY_S
        val nextLocate = if (typed != null) Weather.LOCATE_EVERY_S else maxOf(
            Weather.LOCATE_RETRY_S - (now - prefs.getLong(LOCATE_TRIED, 0)),
            if (network == null) 0L else Weather.LOCATE_EVERY_S - (now - prefs.getLong(PLACED_AT, 0)))

        val heard = sky?.takeIf { it.spot == place }
        var forecastWait = if (heard == null) 0L else Weather.REFRESH_S - (now - heard.at)
        if (forecastWait <= 0) {
            forecastWait = Weather.RETRY_S - (now - prefs.getLong(FORECAST_TRIED, 0))
            if (forecastWait <= 0) {
                Quiet.await()
                delay(PAUSE_MS)
                if (city != typed) return MOVED_S
                now = now()
                prefs.edit().putLong(FORECAST_TRIED, now).apply()
                val url = Weather.forecastUrl(place, TimeZone.getDefault().id)
                val found = get(http, url, "Open-Meteo")?.let { Weather.readForecast(it, place, now) }
                if (found != null) {
                    sky = found
                    writeSky(prefs, found)
                    Out.i("weather: forecast heard")
                } else {
                    Out.i("weather: no forecast")
                }
                forecastWait = if (found != null) Weather.REFRESH_S else Weather.RETRY_S
            }
        }
        return minOf(forecastWait, nextLocate).coerceAtLeast(SHORTEST_S)
    }

    /** The body of a GET, or null; a failure is logged by the service's name and the error's kind alone. */
    private suspend fun get(http: OkHttpClient, url: String, service: String): String? = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url).header("User-Agent", Weather.AGENT).build()).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else {
                    Out.i("weather: $service answered ${response.code}")
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.i("weather: $service failed (${failed.javaClass.simpleName})")
            null
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun now() = System.currentTimeMillis() / 1000

    private fun capital() = Weather.capitalOf(TimeZone.getDefault().id)

    /** The network's place while it is kept ([Weather.KEEP_PLACE_S]), or null. */
    private fun network(prefs: SharedPreferences, now: Long): Spot? {
        if (now - prefs.getLong(PLACED_AT, 0) >= Weather.KEEP_PLACE_S) return null
        val latitude = Weather.coordinate(prefs.getString(LAT, null), 90.0) ?: return null
        val longitude = Weather.coordinate(prefs.getString(LON, null), 180.0) ?: return null
        return Spot(latitude, longitude)
    }

    private fun writeSky(prefs: SharedPreferences, sky: Sky) {
        prefs.edit().putString(SKY, listOf(sky.temperature, sky.code, sky.sunrise, sky.sunset, sky.at,
            sky.spot.latitude, sky.spot.longitude).joinToString(",")).apply()
    }

    private fun readSky(prefs: SharedPreferences): Sky? {
        val parts = prefs.getString(SKY, null)?.split(",") ?: return null
        if (parts.size != 7) return null
        return runCatching {
            Sky(parts[0].toDouble(), parts[1].toInt(), parts[2].toLong(), parts[3].toLong(), parts[4].toLong(),
                Spot(parts[5].toDouble(), parts[6].toDouble()))
        }.getOrNull()
    }
}
