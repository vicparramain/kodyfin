package com.vesper.tv.dream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.os.Environment
import com.vesper.tv.Out
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import kotlin.math.max

/**
 * Tus fotos on the device: the folder Fotos on the TV's shared storage (Almacenamiento interno › Fotos, made by Vesper),
 * its photos with what their EXIF says (kept in the app's own files, read again only for a new or changed file), and
 * the intake of Send Files to TV's photos from Download. Vesper reads them with Android's All files access, which the TV
 * session grants once, as Juegos does. Nothing here sends anything anywhere: a photo's place is found on the device
 * ([Places]). The log counts photos, never names or places.
 */
object PhotoStore {
    private const val INDEX = "dream_photos.json"
    private const val FOLDER = "Fotos"
    private val stamp = DateTimeFormatter.ofPattern("yyyy:MM:dd")

    @Volatile
    private var held: Pair<Long, List<Photo>>? = null
    @Volatile
    private var places: Places? = null
    private val seen = HashMap<String, Triple<Long, Long, Long>>()

    fun folder(): File = File(Environment.getExternalStorageDirectory(), FOLDER)

    private fun download(): File = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS)

    /** Whether Vesper may read and move the household's files (All files access, granted once by the TV session). */
    fun access(): Boolean = runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)

    fun file(photo: Photo) = File(folder(), photo.name)

    /** The photos of Fotos, their EXIF read once each; empty without access. */
    fun photos(context: Context): List<Photo> {
        if (!access()) return emptyList()
        val folder = folder()
        val files = folder.listFiles().orEmpty().filter { it.isFile && Photos.isPhoto(it.name) }
        val key = files.sumOf { it.lastModified() xor it.length() } + files.size
        held?.let { (seenKey, list) -> if (seenKey == key) return list }
        val index = File(context.filesDir, INDEX)
        val known = runCatching { read(index.readText()) }.getOrDefault(emptyList()).associateBy { it.name }
        var read = 0
        val photos = files.map { file ->
            known[file.name]?.takeIf { it.size == file.length() && it.modified == file.lastModified() }
                ?: describe(file).also { read++ }
        }.sortedBy { it.name }
        if (read > 0 || photos.size != known.size) {
            runCatching { index.writeText(write(photos)) }
            Out.i("dream: ${photos.size} photos, $read read anew")
        }
        held = key to photos
        return photos
    }

    /** A photo's EXIF (the day it was taken, its place, its orientation) and its size, without decoding it. */
    private fun describe(file: File): Photo {
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        val taken = exif?.let {
            (it.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: it.getAttribute(ExifInterface.TAG_DATETIME))
                ?.take(10)?.let { text -> runCatching { LocalDate.parse(text, stamp) }.getOrNull() }
        }
        val place = exif?.let { found ->
            val out = FloatArray(2)
            @Suppress("DEPRECATION")
            if (found.getLatLong(out)) doubleArrayOf(out[0].toDouble(), out[1].toDouble()) else null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.path, bounds) }
        return Photo(file.name, file.length(), file.lastModified(), taken, place?.get(0), place?.get(1),
            exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) ?: 1,
            max(bounds.outWidth, 0), max(bounds.outHeight, 0))
    }

    /** A photo decoded to cover [width] x [height] pixels (turned as its EXIF says), or null. */
    fun decode(photo: Photo, width: Int, height: Int): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file(photo))) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val turned = photo.orientation in 5..8
            val (shownW, shownH) = if (turned) h to w else w to h
            val sample = max(1, minOf(shownW / max(width, 1), shownH / max(height, 1)))
            decoder.setTargetSampleSize(Integer.highestOneBit(sample))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.onFailure { Out.w("dream: a photo did not decode (${it.javaClass.simpleName})") }.getOrNull()

    /** The place a photo was taken, found on the device; null without its coordinates or with nothing near. */
    fun place(context: Context, photo: Photo, spanish: Boolean): String? {
        val latitude = photo.latitude ?: return null
        val longitude = photo.longitude ?: return null
        val finder = places ?: runCatching {
            GZIPInputStream(context.assets.open("dream/places.tsv.gz")).bufferedReader().use { Places.read(it.readText()) }
        }.getOrNull()?.also { places = it } ?: return null
        return finder.near(latitude, longitude, spanish)
    }

    /**
     * The intake: Download's photos that have held still moved into Fotos (made here when missing), looked at again once
     * after [Photos.STABLE_MS] when some were still arriving. Only photos are ever touched; the count is logged.
     */
    suspend fun intake(): Int = withContext(Dispatchers.IO) {
        if (!access()) return@withContext 0
        val fotos = folder()
        if (!fotos.isDirectory && !fotos.mkdirs()) return@withContext 0
        var moved = 0
        repeat(2) { round ->
            val found = candidates(download())
            if (found.isEmpty()) return@repeat
            val kept = fotos.listFiles().orEmpty().associate { it.name.lowercase() to it.length() }
            val moves = synchronized(seen) { Photos.intake(found, kept, seen, System.currentTimeMillis()) }
            for (move in moves) {
                val source = File(move.source)
                val target = File(fotos, move.target)
                if (source.renameTo(target) || runCatching { source.copyTo(target); source.delete() }.getOrDefault(false)) moved++
            }
            // Some still arriving or first seen: one more look once they could have held still
            if (round == 0 && found.size > moves.size) delay(Photos.STABLE_MS + 2_000L) else return@repeat
        }
        if (moved > 0) {
            held = null
            Out.i("dream: $moved photos came into Fotos")
        }
        moved
    }

    /** Download's files, and those of its folders two deep (Send Files to TV writes at its top). */
    private fun candidates(folder: File): List<Seen> {
        if (!folder.isDirectory) return emptyList()
        return folder.walkTopDown().maxDepth(3).filter { it.isFile && Photos.isPhoto(it.name) }
            .map { Seen(it.path, it.name, it.length(), it.lastModified()) }.toList()
    }

    private fun write(photos: List<Photo>): String = JSONObject().put("photos", JSONArray(photos.map { photo ->
        JSONObject().put("name", photo.name).put("size", photo.size).put("modified", photo.modified)
            .put("taken", photo.taken?.toString() ?: "").put("lat", photo.latitude ?: JSONObject.NULL)
            .put("lon", photo.longitude ?: JSONObject.NULL).put("o", photo.orientation).put("w", photo.width).put("h", photo.height)
    })).toString()

    private fun read(text: String): List<Photo> {
        val array = JSONObject(text).getJSONArray("photos")
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Photo(item.getString("name"), item.getLong("size"), item.getLong("modified"),
                item.optString("taken").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                if (item.isNull("lat")) null else item.getDouble("lat"), if (item.isNull("lon")) null else item.getDouble("lon"),
                item.optInt("o", 1), item.optInt("w"), item.optInt("h"))
        }
    }
}
