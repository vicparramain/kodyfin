package com.vesper.tv.dream

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A place of the offline list: its names, where it is, its size class (0: a thousand people, 3: a million) and country. */
class Place(val name: String, val spanish: String?, val latitude: Double, val longitude: Double, val size: Int,
            val country: String, val region: String?) {
    fun named(spanish: Boolean): String = if (spanish) this.spanish ?: name else name
}

/**
 * Where a photo was taken, found on the TV itself, so its coordinates never leave the device (the household's rule, 8
 * December 2026): GeoNames' places (assets/dream/places.tsv.gz, native/tools/dream_places.py; CC BY 4.0, credited in
 * Acerca de), every town of Spain and Portugal and the larger ones elsewhere. A photo takes the place that best answers
 * for it, each place answering for a distance that grows with its size (a village for its streets, a city for its
 * outskirts); with none near enough, its region in Spain or its country abroad within [REGION_KM]; else nothing, and
 * the caption says the date alone. Pure.
 */
class Places private constructor(private val places: List<Place>) {
    val size get() = places.size

    /** The place's name as Tus fotos writes it ([spanish] for the Spanish names), or null. */
    fun near(latitude: Double, longitude: Double, spanish: Boolean): String? {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || (latitude == 0.0 && longitude == 0.0)) return null
        val from = lowerBound(latitude - BAND)
        var best: Place? = null
        var bestScore = Double.MAX_VALUE
        var nearest: Place? = null
        var nearestKm = Double.MAX_VALUE
        var index = from
        while (index < places.size && places[index].latitude <= latitude + BAND) {
            val place = places[index++]
            val km = distanceKm(latitude, longitude, place.latitude, place.longitude)
            val score = km / radiusKm(place.size)
            if (score < bestScore) {
                bestScore = score
                best = place
            }
            if (km < nearestKm) {
                nearestKm = km
                nearest = place
            }
        }
        if (best != null && bestScore <= 1.0) return best.named(spanish)
        val around = nearest?.takeIf { nearestKm <= REGION_KM } ?: return null
        return region(around, spanish)
    }

    private fun lowerBound(latitude: Double): Int {
        var low = 0
        var high = places.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (places[mid].latitude < latitude) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        /** How far, in degrees of latitude, places are looked at. */
        private const val BAND = 0.9
        /** Past every place's own reach, its region or country still names a photo this near. */
        const val REGION_KM = 60.0

        /** The reach of a place of size class [size], in km: a village 3, a town 7, a city 11, a great city 15 and more. */
        fun radiusKm(size: Int): Double = 3.0 + 4.0 * size

        fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = p2 - p1
            val dl = Math.toRadians(lon2 - lon1)
            val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * 6371.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }

        /** The list as dream_places.py writes it: a place a line, its latitude as the difference from the line before. */
        fun read(text: String): Places {
            val places = ArrayList<Place>(20_000)
            var latitude = 0
            for (line in text.lineSequence()) {
                if (line.isEmpty()) continue
                val parts = line.split('\t')
                if (parts.size < 6) continue
                latitude += parts[2].toIntOrNull() ?: continue
                val longitude = parts[3].toIntOrNull() ?: continue
                val code = parts[5]
                places += Place(parts[0], parts[1].ifEmpty { null }, latitude / 1000.0, longitude / 1000.0,
                    parts[4].toIntOrNull() ?: 0, code.take(2), code.drop(2).ifEmpty { null })
            }
            return Places(places)
        }

        /** Spain's regions (GeoNames' admin1 codes) as each language names them. */
        private val REGIONS = mapOf(
            "51" to ("Andalucía" to "Andalusia"), "52" to ("Aragón" to "Aragon"), "53" to ("Canarias" to "Canary Islands"),
            "39" to ("Cantabria" to "Cantabria"), "54" to ("Castilla-La Mancha" to "Castile-La Mancha"),
            "55" to ("Castilla y León" to "Castile and León"), "56" to ("Cataluña" to "Catalonia"), "CE" to ("Ceuta" to "Ceuta"),
            "29" to ("Comunidad de Madrid" to "Community of Madrid"), "60" to ("Comunidad Valenciana" to "Valencian Community"),
            "57" to ("Extremadura" to "Extremadura"), "58" to ("Galicia" to "Galicia"), "07" to ("Islas Baleares" to "Balearic Islands"),
            "27" to ("La Rioja" to "La Rioja"), "ML" to ("Melilla" to "Melilla"), "32" to ("Navarra" to "Navarre"),
            "59" to ("País Vasco" to "Basque Country"), "34" to ("Asturias" to "Asturias"), "31" to ("Región de Murcia" to "Murcia"),
        )

        /** A region of Spain, or a country as the device names it in the language on show. */
        fun region(place: Place, spanish: Boolean): String? {
            if (place.country == "ES") {
                place.region?.let { REGIONS[it] }?.let { return if (spanish) it.first else it.second }
            }
            val language = if (spanish) Locale("es") else Locale.ENGLISH
            return Locale("", place.country).getDisplayCountry(language).takeIf { it.isNotBlank() && it != place.country }
        }
    }
}
