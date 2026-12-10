package com.vesper.tv

import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.MusicSavedKept
import com.vesper.tv.music.MyMusicKind
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.RadioKept
import com.vesper.tv.music.RadioStream
import com.vesper.tv.music.Song
import com.vesper.tv.music.Station
import com.vesper.tv.music.StationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mi lista's music as the device keeps it (music/MusicSaved.kt): stations, albums, playlists and artists, the newest
 * first, each once; never a song or a podcast (a podcast's place in Mi lista is its follow); and the rows Mi lista
 * shows of them, each kind its own. Every id, name and address is invented.
 */
class MusicSavedTest {
    private val station = Station("radio-faro", "Radio Faro", "https://logos.invalid/faro.png", StationKind.MUSIC, null,
        listOf(RadioStream("https://streams.invalid/faro.aac", false), RadioStream("https://streams.invalid/faro.m3u8", true)))
    private val regional = Station("onda-bruma", "Onda Bruma", null, StationKind.REGIONAL, "Galicia",
        listOf(RadioStream("https://streams.invalid/bruma.mp3", false)))
    private val album = Collection("MPREb_testFaro", "OLAK5uy_test01", "El faro", "Álbum • Laria • 2025",
        "https://covers.invalid/faro=w544-h544", CollectionKind.ALBUM)
    private val single = Collection("MPREb_testBruma", null, "Bruma", "Single • Coral", null, CollectionKind.SINGLE)
    private val playlist = Collection("VLPLtest03", "PLtest03", "Noches de agosto", "Lista • 40 canciones", null, CollectionKind.PLAYLIST)
    private val mix = Collection("VLRDTMAKtest01", "RDTMAKtest01", "Mi mix 1", "Laria, Coral y más", null, CollectionKind.MIX)
    private val artist = Artist("UCtestLaria", "Laria", "Artista • 1,2 M usuarios mensuales", "https://photos.invalid/laria=w240")
    private val podcast = Podcast("900000001", "La sobremesa inventada", "Radio Faro Inventada", null,
        "https://feeds.invalid/sobremesa.xml", "Comedia")
    private val song = Song("testSong01", "Mareas")

    @Test
    fun keptAndReadBack() {
        var kept = MusicSavedKept(emptyList())
        for ((at, item) in listOf(station, regional, album, single, playlist, mix, artist).withIndex()) {
            kept = kept.with(item, true, 1_000L + at)
        }
        val read = MusicSavedKept.read(kept.write())
        // The newest first, each as it was saved
        assertEquals(listOf(artist, mix, playlist, single, album, regional, station), read.items.map { it.first })
        assertEquals(1_006L, read.items.first().second)
    }

    @Test
    fun neverASongNorAPodcast() {
        val kept = MusicSavedKept(emptyList()).with(song, true, 1L).with(podcast, true, 2L).with(album, true, 3L)
        assertEquals(listOf(album), kept.items.map { it.first })
        assertTrue(MusicSavedKept.kept(station))
        assertTrue(!MusicSavedKept.kept(song) && !MusicSavedKept.kept(podcast))
    }

    @Test
    fun savedAgainComesFirstAndTakenOutLeaves() {
        val kept = MusicSavedKept(emptyList()).with(album, true, 1L).with(artist, true, 2L).with(station, true, 3L)
        assertEquals(listOf(album, station, artist), kept.with(album, true, 4L).items.map { it.first })
        assertEquals(listOf(station, album), kept.with(artist, false, 5L).items.map { it.first })
        // Taking out what is not there changes nothing
        assertEquals(kept.items, kept.with(single, false, 6L).items)
    }

    @Test
    fun theNewestKeptAlone() {
        var kept = MusicSavedKept(emptyList())
        repeat(MusicSavedKept.MOST + 5) { kept = kept.with(Artist("UCtest$it", "Artista $it", "", null), true, it.toLong()) }
        assertEquals(MusicSavedKept.MOST, kept.items.size)
        assertEquals("UCtest${MusicSavedKept.MOST + 4}", (kept.items.first().first as Artist).id)
    }

    @Test
    fun aFileOfAnotherShapeReadsAsNothingOrAsWhatItCan() {
        assertTrue(MusicSavedKept.read(null).items.isEmpty())
        assertTrue(MusicSavedKept.read("not json").items.isEmpty())
        assertTrue(MusicSavedKept.read("""{"items": 3}""").items.isEmpty())
        val read = MusicSavedKept.read("""{"items": [
            {"type": "song", "id": "testSong01", "name": "Mareas", "saved": 9},
            {"type": "collection", "id": "MPREb_x", "name": "Sin tipo", "kind": "TAPE", "saved": 8},
            {"type": "artist", "name": "Sin id", "saved": 7},
            {"type": "station", "id": "radio-http", "name": "Solo http", "kind": "MUSIC",
             "streams": [{"url": "http://streams.invalid/a.mp3", "hls": false}], "saved": 6},
            {"type": "artist", "id": "UCtestCoral", "name": "Coral", "cover": "http://photos.invalid/coral", "saved": 5},
            {"type": "artist", "id": "UCtestCoral", "name": "Coral otra vez", "saved": 4}
        ]}""")
        // What it can: an artist once, its plain-http photo left out
        assertEquals(listOf(Artist("UCtestCoral", "Coral", "", null)), read.items.map { it.first })
    }

    @Test
    fun aStationReadsAsTheRadiosListKeepsIt() {
        // One shape for both files (StationJson): the radio's list kept on the device reads it the same
        val radio = RadioKept.read(RadioKept(1L, 2L, listOf(station, regional)).write())
        assertEquals(listOf(station, regional), radio?.stations)
    }

    @Test
    fun eachKindItsOwnRow() {
        val saved = listOf(artist, mix, album, station, playlist, single, regional)
        val rows = MusicSavedKept.byKind(saved, listOf(podcast))
        assertEquals(listOf(MyMusicKind.STATIONS, MyMusicKind.ALBUMS, MyMusicKind.PLAYLISTS, MyMusicKind.ARTISTS, MyMusicKind.PODCASTS),
            rows.map { it.first })
        assertEquals(listOf(station, regional), rows[0].second)
        assertEquals(listOf(album, single), rows[1].second)
        assertEquals(listOf(mix, playlist), rows[2].second)
        assertEquals(listOf(artist), rows[3].second)
        assertEquals(listOf(podcast), rows[4].second)
        // A kind with nothing is no row
        assertEquals(listOf(MyMusicKind.ALBUMS), MusicSavedKept.byKind(listOf(album), emptyList()).map { it.first })
        assertTrue(MusicSavedKept.byKind(emptyList(), emptyList()).isEmpty())
    }
}
