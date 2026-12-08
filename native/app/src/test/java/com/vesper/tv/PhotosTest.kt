package com.vesper.tv

import com.vesper.tv.dream.Photo
import com.vesper.tv.dream.PhotoMove
import com.vesper.tv.dream.Photos
import com.vesper.tv.dream.Places
import com.vesper.tv.dream.Seen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Tus fotos (dream/Photos.kt, dream/Places.kt): what the intake moves from Download, the captions, the order, and the
 * place found on the device. Every file and photo here is invented; the places are GeoNames' public list.
 */
class PhotosTest {
    private val now = 1_800_000_000_000L

    @Test
    fun onlyPhotosThatHeldStillComeIn() {
        val before = HashMap<String, Triple<Long, Long, Long>>()
        val old = now - 60_000
        val files = listOf(
            Seen("/d/Cala.jpg", "Cala.jpg", 1_000, old),
            Seen("/d/notes.pdf", "notes.pdf", 500, old),
            Seen("/d/.thumb.jpg", ".thumb.jpg", 20, old),
            Seen("/d/Faro.HEIC", "Faro.HEIC", 3_000, old),
            Seen("/d/Ola.jpg.part", "Ola.jpg.part", 100, old),
        )
        // The first look only notes them
        assertEquals(emptyList<PhotoMove>(), Photos.intake(files, emptyMap(), before, now))
        assertEquals(setOf("/d/Cala.jpg", "/d/Faro.HEIC"), before.keys)
        // Held still for the time: the photos move, nothing else of Download is touched
        val moves = Photos.intake(files, emptyMap(), before, now + Photos.STABLE_MS)
        assertEquals(listOf(PhotoMove("/d/Cala.jpg", "Cala.jpg"), PhotoMove("/d/Faro.HEIC", "Faro.HEIC")), moves)
    }

    @Test
    fun aPhotoStillArrivingWaits() {
        val before = HashMap<String, Triple<Long, Long, Long>>()
        Photos.intake(listOf(Seen("/d/Big.jpg", "Big.jpg", 1_000, now - 60_000)), emptyMap(), before, now)
        // It grew since: it starts its wait again
        val grown = listOf(Seen("/d/Big.jpg", "Big.jpg", 4_000, now + 9_000))
        assertTrue(Photos.intake(grown, emptyMap(), before, now + 10_000).isEmpty())
        assertTrue(Photos.intake(grown, emptyMap(), before, now + 15_000).isEmpty())
        assertEquals(1, Photos.intake(grown, emptyMap(), before, now + 22_000).size)
    }

    @Test
    fun aNameFotosHasComesUnderAnother() {
        val before = HashMap<String, Triple<Long, Long, Long>>()
        val files = listOf(Seen("/d/IMG_0001.jpg", "IMG_0001.jpg", 2_000, now - 60_000), Seen("/d/IMG_0002.jpg", "IMG_0002.jpg", 900, now - 60_000))
        val kept = mapOf("img_0001.jpg" to 1_500L, "img_0002.jpg" to 900L, "img_0001 (2).jpg" to 10L)
        Photos.intake(files, kept, before, now)
        // The same name and size is the same photo: left in Download; another size comes as the next free name
        assertEquals(listOf(PhotoMove("/d/IMG_0001.jpg", "IMG_0001 (3).jpg")), Photos.intake(files, kept, before, now + 20_000))
        assertEquals("Mar.png", Photos.freeName("Mar.png", setOf("sol.png")))
    }

    @Test
    fun theCaptionSaysPlaceAndMonthAndTheAnniversary() {
        val monthYear = Photos.monthYear("MMMM 'de' yyyy", Locale("es", "ES"))
        val taken = LocalDate.of(2024, 8, 14)
        assertEquals("Valencia · agosto de 2024", Photos.line("Valencia", taken, monthYear))
        assertEquals("agosto de 2024", Photos.line(null, taken, monthYear))
        assertEquals("Valencia", Photos.line("Valencia", null, monthYear))
        assertNull(Photos.line(null, null, monthYear))
        assertEquals(1, Photos.yearsAgo(taken, LocalDate.of(2025, 8, 14)))
        assertEquals(3, Photos.yearsAgo(LocalDate.of(2023, 12, 8), LocalDate.of(2026, 12, 8)))
        assertNull(Photos.yearsAgo(taken, LocalDate.of(2025, 8, 15)))
        assertNull(Photos.yearsAgo(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8)))
    }

    private fun photo(name: String, taken: LocalDate?) = Photo(name, 1, 1, taken, null, null, 1, 4000, 3000)

    @Test
    fun theDaysOwnPhotosComeFirst() {
        val today = LocalDate.of(2026, 12, 8)
        val photos = listOf(photo("a.jpg", LocalDate.of(2025, 3, 1)), photo("b.jpg", LocalDate.of(2023, 12, 8)),
            photo("c.jpg", null), photo("d.jpg", LocalDate.of(2025, 12, 8)), photo("e.jpg", LocalDate.of(2024, 7, 2)))
        val order = Photos.order(photos, today)
        assertEquals(listOf("d.jpg", "b.jpg"), order.take(2).map { it.name })
        assertEquals(photos.toSet(), order.toSet())
        // The same all day
        assertEquals(order, Photos.order(photos.reversed(), today))
        assertFalse(Photos.isPhoto("clip.mp4"))
        assertTrue(Photos.isPhoto("Selfie.WEBP"))
    }

    private val places: Places by lazy {
        Places.read(GZIPInputStream(File("src/main/assets/dream/places.tsv.gz").inputStream()).bufferedReader().readText())
    }

    @Test
    fun aPlaceIsFoundOnTheDeviceAlone() {
        assertTrue(places.size > 10_000)
        // City centres and a beach town (public places)
        assertEquals("Valencia", places.near(39.4699, -0.3763, spanish = true))
        assertEquals("Madrid", places.near(40.4168, -3.7038, spanish = true))
        assertEquals("Benidorm", places.near(38.5372, -0.1290, spanish = true))
        // Foreign cities in Spanish where Spanish names them otherwise
        assertEquals("Londres", places.near(51.5074, -0.1278, spanish = true))
        assertEquals("London", places.near(51.5074, -0.1278, spanish = false))
        assertEquals("Roma", places.near(41.9028, 12.4964, spanish = true))
        // The open sea far from anything: nothing; no coordinates at all: nothing
        assertNull(places.near(36.0, -30.0, spanish = true))
        assertNull(places.near(0.0, 0.0, spanish = true))
    }
}
