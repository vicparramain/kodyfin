package com.vesper.tv

import com.vesper.tv.jellyfin.Server
import com.vesper.tv.player.Chapter
import com.vesper.tv.player.Chapters
import com.vesper.tv.player.chapterPicture
import com.vesper.tv.player.chaptersOf
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ChapterInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.util.UUID

/**
 * Capítulos (player/Chapters.kt): which names are a chapter's own, the rows listed for none, one or many chapters, the one
 * playing at a place, and a chapter's picture asked at its row's size. Every id, tag and address here is made up.
 */
class ChaptersTest {
    companion object {
        init {
            // The SDK logs through kotlin-logging, which looks for slf4j (none here) unless told otherwise, as VesperApp does
            System.setProperty("kotlin-logging-to-android-native", "true")
        }
    }

    private fun s(seconds: Int) = seconds * 1000L
    private fun names(rows: List<Chapters.Row>) = rows.map { it.name }

    @Test
    fun aNameThatOnlyNumbersTheChapterIsNone() {
        for (name in listOf("Chapter 04", "Chapter 1", "CHAPTER 12", "chapter4", "Capítulo 04", "Capitulo 4", "Scene 12",
                "Escena 3", "Scène 2", "Chapitre 3", "Kapitel 5", "Capitolo 6", "Ch. 7", "Chapter #2", "Part 2", "Parte 2", "04",
                "1", "00:21:00.000", "0:21:00", "21:00", "", "   ", null)) {
            assertNull("«$name» only numbers it", Chapters.ownName(name))
        }
    }

    @Test
    fun aNameOfItsOwnStaysAsTheFileWritesIt() {
        assertEquals("La partida", Chapters.ownName("La partida"))
        assertEquals("Part A", Chapters.ownName("Part A"))
        assertEquals("Opening", Chapters.ownName(" Opening "))
        assertEquals("Main", Chapters.ownName("Main"))
        // A year is a name, not a number
        assertEquals("1969", Chapters.ownName("1969"))
        assertEquals("Chapter 1: The Beginning", Chapters.ownName("Chapter 1: The Beginning"))
    }

    @Test
    fun aNameReadInTheWrongEncodingIsMended() {
        // UTF-8 read as Latin-1, as 13 of the friend's names are
        assertEquals("Capítulo", Chapters.mended("CapÃ­tulo"))
        assertNull(Chapters.ownName("CapÃ­tulo 04"))
        assertEquals("Créditos finales", Chapters.ownName("CrÃ©ditos finales"))
        // UTF-8 read as Windows-1252
        assertEquals("Dragon’s lair", Chapters.mended("Dragonâ€™s lair"))
        // Latin-1 text and plain text stay as they are
        for (name in listOf("Señor de los anillos", "São Paulo", "Ça commence", "Éxodo", "La isla", "Ãngel")) {
            assertEquals(name, Chapters.mended(name))
        }
    }

    @Test
    fun noneOrOneChapterIsNoChoice() {
        assertTrue(Chapters.rows(emptyList(), s(6000)).isEmpty())
        assertTrue(Chapters.rows(listOf(Chapter(0, "La partida")), s(6000)).isEmpty())
        // Two marks of one place are one chapter
        assertTrue(Chapters.rows(listOf(Chapter(0, "Chapter 1"), Chapter(400, "Chapter 2")), s(6000)).isEmpty())
        // Only one of them before the end
        assertTrue(Chapters.rows(listOf(Chapter(0, "Chapter 1"), Chapter(s(6000), "Chapter 2")), s(6000)).isEmpty())
    }

    @Test
    fun theChaptersAreListedByStartEachNumberedByItsPlace() {
        val rows = Chapters.rows(listOf(Chapter(s(1260), "El mapa robado"), Chapter(0, "Chapter 01"), Chapter(s(2880), "Chapter 03"),
            Chapter(s(4620), "El estrecho")), s(8460))
        assertEquals(listOf(1, 2, 3, 4), rows.map { it.number })
        assertEquals(listOf(0L, s(1260), s(2880), s(4620)), rows.map { it.startMs })
        assertEquals(listOf(null, "El mapa robado", null, "El estrecho"), names(rows))
    }

    @Test
    fun aDoubledMarkIsOneRowWithTheNameAndPictureEitherHas() {
        val rows = Chapters.rows(listOf(Chapter(0, "Chapter 1"), Chapter(s(600), "Chapter 2", "a.jpg"), Chapter(s(600) + 300, "La tormenta"),
            Chapter(s(1200), "Chapter 3")), s(3000))
        assertEquals(3, rows.size)
        assertEquals("La tormenta", rows[1].name)
        assertEquals("a.jpg", rows[1].picture)
        assertEquals(s(600), rows[1].startMs)
    }

    @Test
    fun whatStartsPastTheEndOrBeforeTheStartIsKeptInTheFile() {
        val rows = Chapters.rows(listOf(Chapter(-500, "Prólogo"), Chapter(s(60), "Uno"), Chapter(s(119) + 500, "Fin"),
            Chapter(s(200), "Después")), s(120))
        assertEquals(listOf("Prólogo", "Uno"), names(rows))
        assertEquals(0L, rows[0].startMs)
        // A length not known yet keeps them all
        assertEquals(4, Chapters.rows(listOf(Chapter(0, "A"), Chapter(s(60), "B"), Chapter(s(119), "C"), Chapter(s(200), "D")), 0L).size)
    }

    @Test
    fun theChapterPlayingIsTheLastOneBegun() {
        val rows = Chapters.rows(listOf(Chapter(s(5), "Uno"), Chapter(s(60), "Chapter 2"), Chapter(s(120), "Tres")), s(300))
        assertEquals(-1, Chapters.current(rows, 0L))
        assertEquals(0, Chapters.current(rows, s(5)))
        assertEquals(0, Chapters.current(rows, s(58)))
        // A seek to a start lands a little before it: that chapter
        assertEquals(1, Chapters.current(rows, s(60) - 400))
        assertEquals(1, Chapters.current(rows, s(61)))
        assertEquals(2, Chapters.current(rows, s(299)))
        assertEquals("Uno", Chapters.nameAt(rows, s(30)))
        assertNull(Chapters.nameAt(rows, s(90)))
        assertNull(Chapters.nameAt(rows, 0L))
        assertEquals(-1, Chapters.current(emptyList(), s(30)))
    }

    @Test
    fun aChaptersPictureIsAskedByItsPlaceInJellyfinsListAtItsRowsSize() {
        val item = UUID.fromString("00000000-0000-4000-8000-0000000c4a91")
        val factory = OkHttpFactory(OkHttpClient())
        val api = factory.create("http://media.example.test:8096", "t0k3n", ClientInfo("Vesper", "0.0.1"),
            DeviceInfo("d3v1c3", "TV"), HttpClientOptions(), factory)
        val made = LocalDateTime.of(2026, 12, 9, 12, 0)
        // Jellyfin's list out of order: the pictures go by its places, the rows by start
        val dto = BaseItemDto(id = item, type = BaseItemKind.MOVIE, chapters = listOf(
            ChapterInfo(s(1260) * 10_000L, "El mapa robado", imageDateModified = made, imageTag = "t1"),
            ChapterInfo(0L, "La partida", imageDateModified = made, imageTag = "t0"),
            ChapterInfo(s(2880) * 10_000L, "La tormenta", imageDateModified = made),
        ))
        val chapters = chaptersOf(dto) { index, tag -> chapterPicture(api, item, index, tag) }
        assertEquals(listOf("La partida", "El mapa robado", "La tormenta"), chapters.map { it.name })
        assertEquals(listOf(0L, s(1260), s(2880)), chapters.map { it.startMs })
        val first = chapters[0].picture!!
        assertTrue(first, first.startsWith("http://media.example.test:8096/Items/"))
        assertTrue(first, first.contains(item.toString().replace("-", "")) || first.contains(item.toString()))
        assertTrue(first, first.contains("/Images/Chapter/1?"))
        for (part in listOf("tag=t0", "fillWidth=${Server.CHAPTER_W}", "fillHeight=${Server.CHAPTER_H}", "quality=90")) {
            assertTrue("$first has $part", first.contains(part))
        }
        assertTrue(chapters[1].picture!!.contains("/Images/Chapter/0?"))
        // No picture, no address: nothing is asked for it
        assertNull(chapters[2].picture)
        // At most the plate's drawn size, 168x94, in a focused row 3 % larger
        assertTrue(Server.CHAPTER_W <= 173 && Server.CHAPTER_H <= 97)
    }
}
