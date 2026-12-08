package com.vesper.tv.dream

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

/** A file as the intake sees it: its path, name, size and when it was last written (ms). */
data class Seen(val path: String, val name: String, val size: Long, val modified: Long)

/** A photo to move from Download into Fotos, under [target]'s name. */
data class PhotoMove(val source: String, val target: String)

/** A photo of Fotos as the screensaver keeps it: its file's name, size and time, and what its EXIF says. */
data class Photo(
    val name: String,
    val size: Long,
    val modified: Long,
    /** When it was taken (EXIF's DateTimeOriginal), as a day; null when it does not say. */
    val taken: LocalDate?,
    val latitude: Double?,
    val longitude: Double?,
    /** EXIF's orientation (1: as stored; 6: turned a quarter clockwise...). */
    val orientation: Int,
    val width: Int,
    val height: Int,
) {
    /** Wider than tall as shown (an orientation of 5 to 8 swaps its sides). */
    val landscape: Boolean get() = if (orientation in 5..8) height > width else width > height
}

/**
 * Tus fotos (pure: PhotosTest): what comes into Fotos, in what order the photos show, and what each says under it.
 * The household drops photos with Send Files to TV, which writes them in Download, or straight into the folder; the
 * intake moves Download's photos into Fotos once each has held still a while (a photo still arriving is never
 * moved), and touches nothing else of Download. Nothing leaves the TV.
 */
object Photos {
    /** The pictures the screensaver shows and the intake moves (any other file stays where it is). */
    val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    /** A file's size and time must hold this long before it moves (Kodyfin's games intake). */
    const val STABLE_MS = 10_000L
    /** The mosaic of photos needs this many. */
    const val MOSAIC_FEWEST = 12

    fun isPhoto(name: String): Boolean =
        !name.startsWith(".") && !name.endsWith(".part", ignoreCase = true) && name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /**
     * The photos of Download to move now ([found]), into Fotos ([kept]: names, lower case, and sizes): those whose size and
     * time have held since the last look ([before]: path to size, time and when first seen) for [STABLE_MS], last written
     * that long ago. A name Fotos already has with the same size is the same photo, left where it is; with another size,
     * the photo comes under its name and " (2)", " (3)"... [before] is brought up to date.
     */
    fun intake(found: List<Seen>, kept: Map<String, Long>, before: MutableMap<String, Triple<Long, Long, Long>>, now: Long): List<PhotoMove> {
        val moves = ArrayList<PhotoMove>()
        val taken = kept.keys.toMutableSet()
        val present = HashSet<String>()
        for (file in found.sortedBy { it.name }) {
            if (!isPhoto(file.name)) continue
            present += file.path
            val seen = before[file.path]
            if (seen == null || seen.first != file.size || seen.second != file.modified) {
                before[file.path] = Triple(file.size, file.modified, now)
                continue
            }
            if (now - seen.third < STABLE_MS || now - file.modified < STABLE_MS || file.size <= 0) continue
            val lower = file.name.lowercase()
            if (kept[lower] == file.size) continue
            val target = freeName(file.name, taken)
            taken += target.lowercase()
            moves += PhotoMove(file.path, target)
        }
        before.keys.retainAll(present)
        return moves
    }

    /** [name], or "name (2).jpg", "name (3).jpg"... the first that [taken] (lower case) does not hold. */
    fun freeName(name: String, taken: Set<String>): String {
        if (name.lowercase() !in taken) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = "$stem ($n)$extension"
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }

    /** How many years ago [taken] was, on its day (the same day and month, an earlier year); null on any other day. */
    fun yearsAgo(taken: LocalDate?, today: LocalDate): Int? {
        taken ?: return null
        if (taken.monthValue != today.monthValue || taken.dayOfMonth != today.dayOfMonth) return null
        return (today.year - taken.year).takeIf { it > 0 }
    }

    /** "Valencia · agosto de 2024", the place or the date alone, or null with neither. */
    fun line(place: String?, taken: LocalDate?, monthYear: DateTimeFormatter): String? {
        val date = taken?.let { monthYear.format(it) }
        return listOfNotNull(place, date).joinToString(" · ").ifEmpty { null }
    }

    fun monthYear(pattern: String, locale: Locale): DateTimeFormatter = DateTimeFormatter.ofPattern(pattern, locale)

    /**
     * The order a turn of Tus fotos shows them: those taken on this day in an earlier year first (the most recent first),
     * then the rest shuffled by the day, the same all day long and another tomorrow.
     */
    fun order(photos: List<Photo>, today: LocalDate): List<Photo> {
        val (anniversary, rest) = photos.partition { yearsAgo(it.taken, today) != null }
        return anniversary.sortedByDescending { it.taken } + rest.sortedBy { it.name }.shuffled(Random(today.toEpochDay()))
    }
}
