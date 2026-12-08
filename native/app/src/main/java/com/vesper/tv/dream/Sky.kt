package com.vesper.tv.dream

import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Spot
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tan

/** Where something is in the sky: degrees above the horizon, and degrees round from the north through the east. */
data class SkySpot(val elevation: Double, val azimuth: Double)

/** The Moon as the sky scene draws it: where it is, how much of it is lit, and whether it waxes. */
data class MoonSpot(val spot: SkySpot, val lit: Double, val waxing: Boolean)

/** Today's sun at a place: its rise and set (null in a polar day or night), its noon and how high it climbs then. */
data class SunDay(val rise: Long?, val set: Long?, val noon: Long, val highest: Double)

/**
 * The sun and the Moon over a place, worked out on the device from the time and the place alone (low-precision
 * formulas of the Astronomical Almanac's kind, to about half a degree): nothing is asked of anyone, and the place
 * (the weather's: the network's or the time zone's capital) never leaves this object. Pure; times in epoch seconds.
 */
object Astro {
    private const val RAD = PI / 180
    private const val J1970 = 2440588.0
    private const val J2000 = 2451545.0
    private const val OBLIQUITY = 23.4397 * RAD
    /** The sun's centre at rise and set, refraction and its half width counted. */
    const val HORIZON = -0.833

    private fun days(epoch: Long): Double = epoch / 86400.0 - 0.5 + J1970 - J2000

    private fun rightAscension(lon: Double, lat: Double) = atan2(sin(lon) * cos(OBLIQUITY) - tan(lat) * sin(OBLIQUITY), cos(lon))
    private fun declination(lon: Double, lat: Double) = asin(sin(lat) * cos(OBLIQUITY) + cos(lat) * sin(OBLIQUITY) * sin(lon))
    private fun sidereal(d: Double, west: Double) = RAD * (280.16 + 360.9856235 * d) - west

    private fun spot(hourAngle: Double, phi: Double, dec: Double): SkySpot {
        val elevation = asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(hourAngle))
        // From the south, westward, then turned to start from the north
        val fromSouth = atan2(sin(hourAngle), cos(hourAngle) * sin(phi) - tan(dec) * cos(phi))
        return SkySpot(elevation / RAD, ((fromSouth / RAD + 180.0) % 360.0 + 360.0) % 360.0)
    }

    private class Equatorial(val ra: Double, val dec: Double, val distance: Double = 0.0)

    private fun sunCoords(d: Double): Equatorial {
        val m = RAD * (357.5291 + 0.98560028 * d)
        val center = RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m))
        val lon = m + center + RAD * 102.9372 + PI
        return Equatorial(rightAscension(lon, 0.0), declination(lon, 0.0), 149_598_000.0)
    }

    private fun moonCoords(d: Double): Equatorial {
        val l = RAD * (218.316 + 13.176396 * d)
        val m = RAD * (134.963 + 13.064993 * d)
        val f = RAD * (93.272 + 13.229350 * d)
        val lon = l + RAD * 6.289 * sin(m)
        val lat = RAD * 5.128 * sin(f)
        return Equatorial(rightAscension(lon, lat), declination(lon, lat), 385_001.0 - 20_905.0 * cos(m))
    }

    fun sun(epoch: Long, latitude: Double, longitude: Double): SkySpot {
        val d = days(epoch)
        val c = sunCoords(d)
        return spot(sidereal(d, -longitude * RAD) - c.ra, latitude * RAD, c.dec)
    }

    fun moon(epoch: Long, latitude: Double, longitude: Double): MoonSpot {
        val d = days(epoch)
        val c = moonCoords(d)
        val phi = latitude * RAD
        val hourAngle = sidereal(d, -longitude * RAD) - c.ra
        val position = spot(hourAngle, phi, c.dec)
        // A little higher for the air's refraction near the horizon, as the eye sees it
        val h = max(position.elevation * RAD, 0.0)
        val refraction = 0.0002967 / tan(h + 0.00312536 / (h + 0.08901179))
        val s = sunCoords(d)
        val elongation = acos((sin(s.dec) * sin(c.dec) + cos(s.dec) * cos(c.dec) * cos(s.ra - c.ra)).coerceIn(-1.0, 1.0))
        val incidence = atan2(s.distance * sin(elongation), c.distance - s.distance * cos(elongation))
        val angle = atan2(cos(s.dec) * sin(s.ra - c.ra), sin(s.dec) * cos(c.dec) - cos(s.dec) * sin(c.dec) * cos(s.ra - c.ra))
        val lit = (1 + cos(incidence)) / 2
        // The phase from new (0) through full (0.5): waxing while under a half
        val phase = 0.5 + 0.5 * incidence * sign(angle) / PI
        return MoonSpot(position.copy(elevation = position.elevation + refraction / RAD), lit, phase < 0.5)
    }

    /**
     * Today's sun at the place, for the day that holds [epoch] in the place's own clock ([offsetS], the zone's offset
     * from UTC): its noon, how high it is then, and when it crosses [HORIZON] before and after (null when it does not).
     */
    fun sunDay(epoch: Long, latitude: Double, longitude: Double, offsetS: Int): SunDay {
        val midnight = Math.floorDiv(epoch + offsetS, 86400L) * 86400L - offsetS
        // Noon: the highest of the day, found to the minute around the zone's 12:00
        var noon = midnight + 12 * 3600
        var best = sun(noon, latitude, longitude).elevation
        var step = 3 * 3600L
        while (step >= 60) {
            for (candidate in listOf(noon - step, noon + step)) {
                val elevation = sun(candidate, latitude, longitude).elevation
                if (elevation > best) {
                    best = elevation
                    noon = candidate
                }
            }
            step /= 2
        }
        fun cross(from: Long, to: Long): Long? {
            var low = from
            var high = to
            val lowUp = sun(low, latitude, longitude).elevation > HORIZON
            val highUp = sun(high, latitude, longitude).elevation > HORIZON
            if (lowUp == highUp) return null
            while (high - low > 30) {
                val mid = (low + high) / 2
                if ((sun(mid, latitude, longitude).elevation > HORIZON) == lowUp) low = mid else high = mid
            }
            return (low + high) / 2
        }
        return SunDay(cross(noon - 12 * 3600, noon), cross(noon, noon + 12 * 3600), noon, best)
    }
}

/**
 * Where the sky scene draws a body: the view looks south across [AZ_FROM] to [AZ_TO] degrees of azimuth (east on
 * the left, west on the right, wide enough for a summer sunrise in Spain), and climbs [PX_PER_DEGREE] board pixels a
 * degree above the horizon line. Pure.
 */
object SkyFrame {
    const val WIDTH = 1920f
    const val HEIGHT = 1080f
    const val AZ_FROM = 45.0
    const val AZ_TO = 315.0
    /** The horizon line, behind the far hills. */
    const val HORIZON_Y = 720f
    /** 70 degrees up reach the top of the screen, less a margin. */
    const val PX_PER_DEGREE = 9.1f

    fun x(azimuth: Double): Float = ((azimuth - AZ_FROM) / (AZ_TO - AZ_FROM) * WIDTH).toFloat()

    fun y(elevation: Double): Float = HORIZON_Y - elevation.toFloat() * PX_PER_DEGREE
}

/**
 * The sky's colours through the day, in Vesper's own palette (docs/redesign: Marca): night in Noche, dusk going
 * from Noche through Índigo and Malva down to Horizonte, the brand's colours at their fullest as the sun is just
 * under the horizon, then the day's blues. Each moment is a gradient from the top of the screen to the horizon,
 * worked out from the sun's height, the morning's own tints before noon and the evening's after it, every stop
 * blended in OKLab so the turns are smooth. Pure: colours as ARGB.
 */
object SkyPalette {
    /** A key moment: the sun's height and the colours at [STOPS] from the top to the horizon. */
    private class Key(val elevation: Double, val colors: IntArray)

    val STOPS = floatArrayOf(0f, .42f, .78f, 1f)

    // Vesper's colours (docs/redesign: Marca): Noche, Índigo, Malva, Horizonte
    const val NOCHE = 0xFF0C1028.toInt()
    const val INDIGO = 0xFF26214F.toInt()
    const val MALVA = 0xFF6A3F78.toInt()
    const val HORIZONTE = 0xFFE08C58.toInt()

    private fun key(elevation: Double, vararg colors: Long) = Key(elevation, IntArray(colors.size) { colors[it].toInt() })

    private val EVENING = listOf(
        key(-90.0, 0xFF05081A, 0xFF080C22, 0xFF0D1230, 0xFF121838),
        key(-18.0, 0xFF06091D, 0xFF0A0E27, 0xFF111636, 0xFF181D45),
        key(-12.0, 0xFF080B22, 0xFF0F1233, 0xFF1F1C4B, 0xFF33285C),
        key(-7.0, 0xFF0B0F27, 0xFF1A1A45, 0xFF3D2B63, 0xFF673F74),
        // The brand's own gradient (Marca: the icon), at its fullest with the sun just under the horizon
        key(-3.0, 0xFF0C1028, 0xFF26214F, 0xFF6A3F78, 0xFFE08C58),
        key(0.5, 0xFF1B2552, 0xFF483E79, 0xFFB0627A, 0xFFF29A5A),
        key(5.0, 0xFF2C4C8B, 0xFF6C84B6, 0xFFD6A68C, 0xFFF4BE7C),
        key(14.0, 0xFF2C60AA, 0xFF5C8FCE, 0xFFA2C3E4, 0xFFCDDFEE),
        key(35.0, 0xFF1F59AE, 0xFF4B89D3, 0xFF9AC3EC, 0xFFC6DFF4),
        key(90.0, 0xFF1C56AC, 0xFF4887D2, 0xFF98C2EC, 0xFFC4DEF4),
    )

    private val MORNING = listOf(
        key(-90.0, 0xFF05081A, 0xFF080C22, 0xFF0D1230, 0xFF121838),
        key(-18.0, 0xFF06091D, 0xFF0A0E27, 0xFF111737, 0xFF171F47),
        key(-12.0, 0xFF080C24, 0xFF0F1436, 0xFF1C2050, 0xFF2D2E63),
        key(-7.0, 0xFF0C1230, 0xFF1D2352, 0xFF3D3A72, 0xFF6A5282),
        key(-3.0, 0xFF121A3E, 0xFF33346B, 0xFF8C5C88, 0xFFF0A274),
        key(0.5, 0xFF243466, 0xFF5C5F98, 0xFFD3929A, 0xFFF7C08C),
        key(5.0, 0xFF3760A2, 0xFF7E9FCC, 0xFFE0C1AA, 0xFFF6D6A8),
        key(14.0, 0xFF2D62AD, 0xFF5E92D2, 0xFFA6C8EA, 0xFFCFE2F2),
        key(35.0, 0xFF1F59AE, 0xFF4B89D3, 0xFF9AC3EC, 0xFFC6DFF4),
        key(90.0, 0xFF1C56AC, 0xFF4887D2, 0xFF98C2EC, 0xFFC4DEF4),
    )

    /** The gradient's colours at [STOPS] for the sun at [elevation] degrees; [morning] before the sun's noon. */
    fun colors(elevation: Double, morning: Boolean): IntArray {
        val keys = if (morning) MORNING else EVENING
        val e = elevation.coerceIn(-90.0, 90.0)
        val upper = keys.indexOfFirst { it.elevation >= e }.coerceAtLeast(1)
        val a = keys[upper - 1]
        val b = keys[upper]
        val t = ((e - a.elevation) / (b.elevation - a.elevation)).coerceIn(0.0, 1.0)
        return IntArray(STOPS.size) { Oklab.mix(a.colors[it], b.colors[it], t) }
    }

    /**
     * How much the stars show, 0 to 1: none while the sun is higher than 4 degrees under the horizon, all once it is
     * 14 under, and a third less in a city's sky under a bright Moon.
     */
    fun stars(sunElevation: Double, moonLit: Double = 0.0, moonUp: Boolean = false): Double {
        val dark = ((-4.0 - sunElevation) / 10.0).coerceIn(0.0, 1.0)
        val moon = if (moonUp) 1.0 - 0.33 * moonLit else 1.0
        return dark * moon
    }

    /**
     * The glow over the horizon where the sun is, 0 to 1: strongest as the sun touches the horizon, gone once it is
     * 16 degrees up or 12 down.
     */
    fun glow(sunElevation: Double): Double = when {
        sunElevation >= 0 -> (1.0 - sunElevation / 16.0).coerceIn(0.0, 1.0).pow(1.5)
        else -> (1.0 + sunElevation / 12.0).coerceIn(0.0, 1.0)
    }

    /** The glow's colour: Horizonte at dusk, the brand's warm light low on the horizon as the sun is up, peach at dawn. */
    fun glowColor(sunElevation: Double, morning: Boolean): Int {
        val low = if (morning) 0xFFF4A878.toInt() else HORIZONTE
        val high = if (morning) 0xFFFFD9A0.toInt() else 0xFFFFC478.toInt()
        return Oklab.mix(low, high, ((sunElevation + 2) / 10.0).coerceIn(0.0, 1.0))
    }

    /** The sun's disc: deep orange on the horizon to a warm white once high. */
    fun sunColor(sunElevation: Double): Int = Oklab.mix(0xFFFF9A4A.toInt(), 0xFFFFF4DC.toInt(), (sunElevation / 12.0).coerceIn(0.0, 1.0))

    /** The clouds' tint: white by day, gold and rose about sunset, mauve in the twilight, a dim slate at night. */
    fun cloudColor(sunElevation: Double, morning: Boolean): Int {
        val night = 0xFF262B48.toInt()
        val twilight = if (morning) 0xFF6E5C8E.toInt() else 0xFF6A4878.toInt()
        val sunset = if (morning) 0xFFF6B9A0.toInt() else 0xFFF0A07E.toInt()
        val golden = 0xFFFFE6C8.toInt()
        val day = 0xFFF6F8FC.toInt()
        return when {
            sunElevation <= -12 -> night
            sunElevation <= -4 -> Oklab.mix(night, twilight, (sunElevation + 12) / 8.0)
            sunElevation <= 1 -> Oklab.mix(twilight, sunset, (sunElevation + 4) / 5.0)
            sunElevation <= 6 -> Oklab.mix(sunset, golden, (sunElevation - 1) / 5.0)
            sunElevation <= 14 -> Oklab.mix(golden, day, (sunElevation - 6) / 8.0)
            else -> day
        }
    }

    /** The hills: the far ones and the near ones, dark enough for the clock's white at every hour. */
    fun hills(sunElevation: Double, morning: Boolean): Pair<Int, Int> {
        val t = ((sunElevation + 10) / 25.0).coerceIn(0.0, 1.0)
        val dusk = if (morning) 0xFF1E2142.toInt() else 0xFF1C1838.toInt()
        val far = Oklab.mix(Oklab.mix(0xFF0B0E22.toInt(), dusk, ((sunElevation + 18) / 16.0).coerceIn(0.0, 1.0)), 0xFF2F4A5E.toInt(), t)
        val near = Oklab.mix(Oklab.mix(0xFF05070F.toInt(), 0xFF0E0F22.toInt(), ((sunElevation + 18) / 16.0).coerceIn(0.0, 1.0)),
            0xFF17283A.toInt(), t)
        return far to near
    }

    /**
     * The evening star (Vesper, Venus) after sunset and the morning star before dawn, where the sky scene puts it: a
     * little to the south of the sun's path and well above it, sinking with it; null while the sky is too light or it
     * has set. Its strength is the second value, 0 to 1.
     */
    fun star(sun: SkySpot, morning: Boolean): Pair<SkySpot, Double>? {
        if (sun.elevation > -2.5 || sun.elevation < -30) return null
        val spot = SkySpot(sun.elevation + 30.0, sun.azimuth + if (morning) 14.0 else -14.0)
        if (spot.elevation < 1.5) return null
        val strength = min(((-2.5 - sun.elevation) / 4.0).coerceIn(0.0, 1.0), ((spot.elevation - 1.5) / 4.0).coerceIn(0.0, 1.0))
        return spot to strength
    }
}

/** Colours blended in OKLab (Björn Ottosson's), so a blend between two keys never dips through grey. Pure. */
object Oklab {
    private fun toLinear(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun toSrgb(v: Double): Int {
        val c = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055
        return (c * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    private fun lab(argb: Int): DoubleArray {
        val r = toLinear((argb shr 16) and 0xFF)
        val g = toLinear((argb shr 8) and 0xFF)
        val b = toLinear(argb and 0xFF)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    private fun argb(lab: DoubleArray, alpha: Int): Int {
        val l = (lab[0] + 0.3963377774 * lab[1] + 0.2158037573 * lab[2]).pow(3)
        val m = (lab[0] - 0.1055613458 * lab[1] - 0.0638541728 * lab[2]).pow(3)
        val s = (lab[0] - 0.0894841775 * lab[1] - 1.2914855480 * lab[2]).pow(3)
        val r = toSrgb(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s)
        val g = toSrgb(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s)
        val b = toSrgb(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
        return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** [a] and [b] blended by [t] (0: a, 1: b), alpha blended plainly. */
    fun mix(a: Int, b: Int, t: Double): Int {
        val k = t.coerceIn(0.0, 1.0)
        if (k <= 0.0) return a
        if (k >= 1.0) return b
        val la = lab(a)
        val lb = lab(b)
        val alpha = ((a ushr 24) + ((b ushr 24) - (a ushr 24)) * k + 0.5).toInt()
        return argb(DoubleArray(3) { la[it] + (lb[it] - la[it]) * k }, alpha)
    }

    /** How light a colour is, 0 to 1 (OKLab's L). */
    fun lightness(argb: Int): Double = lab(argb)[0]
}

/** Cielo Vesper at one moment: what its frame draws that follows the hour, the place and the weather. Pure. */
data class SkyNow(
    val sun: SkySpot,
    /** Before the sun's noon: the morning's tints, the morning star, the birds. */
    val morning: Boolean,
    val moon: MoonSpot,
    /** The gradient's colours at [SkyPalette.STOPS], from the top of the screen to the horizon. */
    val colors: IntArray,
    val glow: Double,
    val glowColor: Int,
    val sunColor: Int,
    val cloudColor: Int,
    /** The far hills' colour and the near ones'. */
    val hills: Pair<Int, Int>,
    val stars: Double,
    /** The evening or morning star and its strength. */
    val star: Pair<SkySpot, Double>?,
    /** Birds may cross: about dawn. */
    val birds: Boolean,
    /** A shooting star may cross: a dark night. */
    val meteors: Boolean,
    /** How many clouds drift, by the weather heard (a few when none is). */
    val clouds: Int,
)

/** Cielo Vesper's sky at a moment and a place (pure: SkyTest). */
object SkyModel {
    /** Where the sky is when the device has no place at all: the middle of Spain's mainland, the household's country. */
    private val FALLBACK = Spot(40.42, -3.7)

    /**
     * The place the sky follows: the weather's ([spot]: the network's, else the time zone's capital), else Spain's
     * middle. Never logged, never sent: the sun and the Moon are worked out here.
     */
    fun place(spot: Spot?): Spot = spot ?: FALLBACK

    fun clouds(kind: SkyKind?): Int = when (kind) {
        null -> 3
        SkyKind.CLEAR -> 2
        SkyKind.PARTLY_CLOUDY -> 4
        SkyKind.FOG, SkyKind.CLOUDY -> 6
        else -> 7
    }

    fun at(epoch: Long, place: Spot, offsetS: Int, weather: SkyKind?): SkyNow {
        val sun = Astro.sun(epoch, place.latitude, place.longitude)
        val day = Astro.sunDay(epoch, place.latitude, place.longitude, offsetS)
        val morning = epoch < day.noon
        val moon = Astro.moon(epoch, place.latitude, place.longitude)
        val stars = SkyPalette.stars(sun.elevation, moon.lit, moon.spot.elevation > 0)
        return SkyNow(
            sun = sun,
            morning = morning,
            moon = moon,
            colors = SkyPalette.colors(sun.elevation, morning),
            glow = SkyPalette.glow(sun.elevation),
            glowColor = SkyPalette.glowColor(sun.elevation, morning),
            sunColor = SkyPalette.sunColor(sun.elevation),
            cloudColor = SkyPalette.cloudColor(sun.elevation, morning),
            hills = SkyPalette.hills(sun.elevation, morning),
            stars = stars,
            star = SkyPalette.star(sun, morning),
            birds = morning && sun.elevation in -3.0..9.0,
            meteors = stars > 0.75,
            clouds = clouds(weather),
        )
    }
}
