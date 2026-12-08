package com.vesper.tv

import android.content.Context
import android.content.ContextWrapper
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.resumen.PlayLog
import com.vesper.tv.services.KodyfinImport
import com.vesper.tv.services.KodyfinImport.APP_ROW
import com.vesper.tv.services.KodyfinImport.DISMISSED
import com.vesper.tv.services.KodyfinImport.ELSEWHERE
import com.vesper.tv.services.KodyfinImport.MY_LIST
import com.vesper.tv.services.KodyfinImport.PLAY_LOG
import com.vesper.tv.services.KodyfinImport.RATINGS
import com.vesper.tv.services.KodyfinImport.REFUSED
import com.vesper.tv.services.KodyfinImport.TAKEN
import com.vesper.tv.services.KodyfinImport.UNCHANGED
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** Kodyfin's records brought into Vesper as Kodi stops being used: their formats, the merge, taking them twice. */
class KodyfinImportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var context: Context

    /** Invented Jellyfin ids, as Jellyfin writes them. */
    private val a = "%032x".format(0x1a01)
    private val b = "%032x".format(0x1a02)

    private val summer = TmdbRef(Kind.MOVIE, 900201)
    private val coast = TmdbRef(Kind.SERIES, 900202)

    /** Kodyfin's elsewhere.json of two invented titles, the last saved first. */
    private val twoTitles = """{"titles": [
        {"kind": "Series", "tmdb": "900202", "title": "Costa Fría", "added": 1764600200},
        {"kind": "Movie", "tmdb": "900201", "title": "El último verano", "year": 2024, "poster": "/p.jpg", "added": 1764600100}]}"""

    @Before
    fun freshFiles() {
        val files = folder.newFolder("files")
        context = object : ContextWrapper(null) {
            override fun getFilesDir(): File = files
        }
        MyListDates.forget()
        SavedTitles.forget()
    }

    private fun send(name: String, text: String): KodyfinImport.Outcome {
        val incoming = KodyfinImport.incoming(context, name)
        incoming.writeText(text)
        return KodyfinImport.receive(context, name, incoming)
    }

    @Test
    fun kodyfinsTitlesFromElsewhereBecomeSavedTitlesInItsOrder() {
        val text = """{"titles": [
            {"kind": "Series", "tmdb": "900202", "title": "Costa Fría", "added": 1764600200},
            {"kind": "Movie", "tmdb": 900201, "title": "El último verano", "year": 2024, "poster": "/p.jpg", "added": 1764600100},
            {"kind": "Episode", "tmdb": "900203", "title": "Un episodio", "added": 3},
            {"kind": "Movie", "tmdb": "tt0900204", "title": "Sin número", "added": 2},
            {"kind": "Movie", "tmdb": "900205", "title": "", "added": 1},
            "not a title",
            {"kind": "Movie", "tmdb": "900201", "title": "El último verano otra vez", "added": 5}]}"""
        // Kodyfin kept the year alone, which stands for the date; savedAt in milliseconds
        assertEquals(listOf(
            SavedTitle(coast, "Costa Fría", null, "", 1_764_600_200_000L),
            SavedTitle(summer, "El último verano", "/p.jpg", "2024", 1_764_600_100_000L)),
            KodyfinImport.elsewhere(text))
    }

    @Test
    fun onlyKodyfinsFormatsAreTaken() {
        assertNull(KodyfinImport.elsewhere("[]"))
        assertNull(KodyfinImport.elsewhere("{}"))
        assertNull(KodyfinImport.elsewhere("""{"titles": {}}"""))
        assertNull(KodyfinImport.elsewhere("""{"titles": [{"kind": "Movie", "tm"""))
        assertNull(KodyfinImport.ratings("[]"))
        assertNull(KodyfinImport.dismissed("""{"titles": []}"""))
        assertNull(KodyfinImport.entries("other.json", "{}"))
        assertEquals(0, KodyfinImport.entries(MY_LIST, "{}"))
        assertEquals(0, KodyfinImport.entries(ELSEWHERE, """{"titles": []}"""))
    }

    @Test
    fun ratingsAndTitlesPutAsideAreCounted() {
        val ratings = """{"$a": {"r": "down", "t": 1764600000, "f": 0}, "$b": {"r": "love", "t": 1764600001, "f": 1},
            "${"%032x".format(0x1a03)}": {"r": "meh"}, "${"%032x".format(0x1a04)}": 3}"""
        assertEquals(2, KodyfinImport.ratings(ratings))
        val aside = """{"titles": {"Movie:900301": {"why": "no", "at": 1764600000}, "Series:900302": {"why": "seen", "at": 1764600001},
            "Movie:900303": "odd"}}"""
        assertEquals(2, KodyfinImport.dismissed(aside))
    }

    @Test
    fun kodyfinsTitlesJoinVespersByWhenTheyWereSaved() {
        fun saved(id: Int, at: Long, name: String = "Título $id") = SavedTitle(TmdbRef(Kind.MOVIE, id), name, null, "", at)
        val vesper = listOf(saved(900401, 5_000_000), saved(900402, 2_000_000))
        val kodyfin = listOf(saved(900403, 6_000_000), saved(900404, 4_000_000), saved(900405, 4_000_000),
            saved(900402, 9_000_000, "Otro nombre"))
        val merged = SavedTitles.merged(vesper, kodyfin)
        // A title saved in both stays Vesper's; equal dates keep Kodyfin's order
        assertEquals(listOf(900403, 900401, 900404, 900405, 900402), merged.map { it.ref.id })
        assertEquals(vesper[1], merged.last())
        assertEquals(merged, SavedTitles.merged(merged, kodyfin))
    }

    @Test
    fun theSameFilesTakenAgainChangeNothing() {
        val dates = """{"$a": 1764600000.5, "$b": 0.0}"""
        assertEquals(KodyfinImport.Outcome(MY_LIST, TAKEN, 2, 1), send(MY_LIST, dates).copy(at = 0))
        assertEquals(KodyfinImport.Outcome(ELSEWHERE, TAKEN, 2, 2), send(ELSEWHERE, twoTitles).copy(at = 0))
        assertEquals(mapOf(a to 1_764_600_000L), MyListDates.read(context))
        assertEquals(listOf(coast, summer), SavedTitles.all(context).map { it.ref })

        // Taken again, the same files change nothing: not even a title taken out of Mi lista since comes back
        SavedTitles.remove(context, coast)
        assertEquals(UNCHANGED, send(ELSEWHERE, twoTitles).result)
        assertEquals(UNCHANGED, send(MY_LIST, dates).result)
        MyListDates.forget()
        SavedTitles.forget()
        assertEquals(mapOf(a to 1_764_600_000L), MyListDates.read(context))
        assertEquals(listOf(summer), SavedTitles.all(context).map { it.ref })

        val counts = KodyfinImport.counts(context)
        assertEquals(1, counts["dates"])
        assertEquals(1, counts["saved"])
        assertEquals(1, counts["saved_kodyfin"])
        assertEquals(UNCHANGED, counts["elsewhere_result"])
        assertEquals(2, counts["elsewhere_entries"])
        assertEquals("none", counts["ratings_result"])
    }

    @Test
    fun theFirstWholeListingKeepsTheFavouritesDates() {
        send(MY_LIST, """{"$a": 1764600000, "$b": 1764600001}""")
        // b is no longer a favourite; a listing that answered empty for a moment forgets nothing
        assertEquals(mapOf(a to 1_764_600_000L, b to 1_764_600_001L), MyListDates.synced(context, emptyList()))
        val c = "%032x".format(0x1a05)
        assertEquals(mapOf(a to 1_764_600_000L, c to 0L), MyListDates.synced(context, listOf(a, c)))
        MyListDates.forget()
        assertEquals(mapOf(a to 1_764_600_000L, c to 0L), MyListDates.read(context))
    }

    @Test
    fun vespersOwnDatesStay() {
        MyListDates.saved(context, a, 1_765_000_000)
        // Only the id with no date of Vesper's takes Kodyfin's
        assertEquals(1, send(MY_LIST, """{"$a": 1764600000, "$b": 1764600001}""").added)
        assertEquals(mapOf(a to 1_765_000_000L, b to 1_764_600_001L), MyListDates.read(context))
    }

    @Test
    fun kodyfinsPlaysFromDecemberJoinTuResumensLogOnce() {
        fun at(month: Int, day: Int, hour: Int) = LocalDateTime.of(2026, month, day, hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        fun line(id: String, start: Long, minutes: Double) =
            "{\"id\": \"$id\", \"start\": $start, \"stop\": ${start + (minutes * 60).toLong()}, \"minutes\": $minutes}\n"
        val log = line(a, at(11, 28, 21), 50.0) + line(a, at(12, 3, 21), 45.0) + line(b, at(12, 5, 20), 100.0) + "{\"id\": \"$b\", \"sta"
        val taken = send(PLAY_LOG, log)
        assertEquals(listOf(TAKEN, 3, 2), listOf(taken.result, taken.entries, taken.added)) // November's is not Kodyfin's to tell
        assertEquals(listOf(at(12, 3, 21), at(12, 5, 20)), PlayLog.read(context).map { it.start })
        assertEquals(2, KodyfinImport.counts(context)["plays"])
        assertEquals(UNCHANGED, send(PLAY_LOG, log).result)
        assertEquals(REFUSED, send(PLAY_LOG, "{\"titles\": []}").result)
        assertEquals(2, PlayLog.read(context).size)
    }

    @Test
    fun aFileCutShortOrNotKodyfinsChangesNothing() {
        assertEquals(REFUSED, send(ELSEWHERE, """{"titles": [{"kind": "Movie", "tmdb": "900201", "ti""").result)
        assertEquals(REFUSED, send(RATINGS, "[1, 2]").result)
        val broken = KodyfinImport.incoming(context, DISMISSED).apply { writeText("""{"titles": {"Movie:9""") }
        assertEquals(REFUSED, KodyfinImport.brokenOff(context, DISMISSED, broken).result)
        assertTrue(SavedTitles.all(context).isEmpty())
        for (name in listOf(ELSEWHERE, RATINGS, DISMISSED)) {
            assertFalse(KodyfinImport.kept(context, name).exists())
            assertFalse(KodyfinImport.incoming(context, name).exists())
        }
        assertEquals(REFUSED, KodyfinImport.counts(context)["elsewhere_result"])
        // Sent whole afterwards, it is taken
        assertEquals(TAKEN, send(ELSEWHERE, twoTitles).result)
    }

    @Test
    fun ratingsAndTitlesPutAsideAreKeptAsTheyCame() {
        val ratings = """{"$a": {"r": "down", "t": 1764600000, "f": 0}, "$b": {"r": "love", "t": 1764600001, "f": 1}}"""
        val aside = """{"titles": {"Movie:900301": {"why": "no", "at": 1764600000}}}"""
        assertEquals(KodyfinImport.Outcome(RATINGS, TAKEN, 2, 0), send(RATINGS, ratings).copy(at = 0))
        assertEquals(KodyfinImport.Outcome(DISMISSED, TAKEN, 1, 0), send(DISMISSED, aside).copy(at = 0))
        assertEquals(ratings, KodyfinImport.kept(context, RATINGS).readText())
        assertEquals(aside, KodyfinImport.kept(context, DISMISSED).readText())
        val counts = KodyfinImport.counts(context)
        assertEquals(2, counts["ratings"])
        assertEquals(1, counts["dismissed"])
        // A newer file takes the old one's place
        val more = """{"$a": {"r": "up", "t": 1764700000, "f": 0}}"""
        assertEquals(TAKEN, send(RATINGS, more).result)
        assertEquals(more, KodyfinImport.kept(context, RATINGS).readText())
    }

    @Test
    fun theAppsRowIsKeptAsItCameWhereTheRowTakesItOver() {
        val row = """{"version": 1, "order": ["com.example.cine", "com.example.musica", "com.android.vending"],
            "removed": ["com.example.noticias"], "new": [], "known": ["com.example.cine"], "last": "com.example.cine",
            "last_at": 1764600000.0}"""
        assertEquals(KodyfinImport.Outcome(APP_ROW, TAKEN, 3, 0), send(APP_ROW, row).copy(at = 0))
        // Where the apps row looks for it, never converted
        val kept = File(context.filesDir, "kodyfin/approw.json")
        assertEquals(kept, KodyfinImport.kept(context, APP_ROW))
        assertEquals(row, kept.readText())
        val counts = KodyfinImport.counts(context)
        assertEquals(3, counts["apps"])
        assertEquals(1, counts["apps_removed"])
        assertEquals(TAKEN, counts["approw_result"])
        assertEquals(3, counts["approw_entries"])

        // Taken again, the same file keeps its time: the row takes over only a newer one
        assertTrue(kept.setLastModified(1_000_000_000_000L))
        assertEquals(UNCHANGED, send(APP_ROW, row).result)
        assertEquals(1_000_000_000_000L, kept.lastModified())

        // Only Kodyfin's version 1, counted as Kodyfin reads it: packages alone
        for (other in listOf("""{"version": 2, "order": []}""", """{"version": "1", "order": []}""",
                """{"version": true, "order": []}""", """{"order": ["com.example.cine"]}""", "[1]",
                """{"version": 1, "order": ["com.exa""")) {
            assertEquals(other, REFUSED, send(APP_ROW, other).result)
        }
        assertEquals(row, kept.readText())
        assertEquals(KodyfinImport.AppRowCounts(1, 0), KodyfinImport.appRow(
            """{"version": 1.0, "order": ["com.example.cine", 5, "no package", {"p": "com.example.x"}], "removed": "com.example.y"}"""))
    }
}
