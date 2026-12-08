package com.vesper.tv

import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.daily.Top10
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Top 10 de la semana: TMDb's trending page, the library's index and the ranking. Invented ids. */
class Top10Test {
    private fun id(n: Int) = UUID(0L, n.toLong())

    @Test
    fun aTrendingPageGivesFilmsAndSeriesInOrder() {
        val page = Top10Test::class.java.getResource("/tmdb/trending.json")!!.readText()
        val trending = TmdbRead.trending(page)!!
        assertEquals(listOf(TmdbRef(Kind.SERIES, 900001), TmdbRef(Kind.MOVIE, 900002), TmdbRef(Kind.MOVIE, 900004)),
            trending.refs)
        assertEquals(500, trending.pages)
        assertNull(TmdbRead.trending("""{"page":1}"""))
        assertNull(TmdbRead.trending("not json"))
    }

    @Test
    fun theIndexIsKeptAndReadBack() {
        val index = ServerIndex(1765170000, 1765180000, linkedMapOf(
            id(2) to IndexEntry(Kind.MOVIE, "900002"),
            id(1) to IndexEntry(Kind.SERIES, "900001"),
            id(5) to IndexEntry(Kind.MOVIE, null),  // no TMDb id: kept for the counts
        ))
        val read = ServerIndex.read(ServerIndex.write(index))!!
        assertEquals(index, read)
        assertEquals(id(1), read.find(TmdbRef(Kind.SERIES, 900001)))
        // A film and a series may share a TMDb id: they are told apart
        assertNull(read.find(TmdbRef(Kind.MOVIE, 900001)))
        assertEquals(2, read.count(Kind.MOVIE))
        assertNull(ServerIndex.read("something else\n"))
        assertNull(ServerIndex.read("vesper-index 1 0\n"))
        assertNull(ServerIndex.read(""))
    }

    @Test
    fun anUpdateReplacesWhatTheServerSavedAgain() {
        val index = ServerIndex(100, 100, linkedMapOf(id(1) to IndexEntry(Kind.MOVIE, null), id(2) to IndexEntry(Kind.MOVIE, "900002")))
        val updated = index.updated(mapOf(id(1) to IndexEntry(Kind.MOVIE, "900001"), id(3) to IndexEntry(Kind.SERIES, "900003")), at = 200)
        assertEquals(100L, updated.builtAt)
        assertEquals(200L, updated.syncedAt)
        assertEquals(id(1), updated.find(TmdbRef(Kind.MOVIE, 900001)))
        assertEquals(2, updated.count(Kind.MOVIE))
        assertEquals(1, updated.count(Kind.SERIES))
        assertEquals("603", ServerIndex.tmdbOf(" 603 "))
        assertNull(ServerIndex.tmdbOf("tt0133093"))
        assertNull(ServerIndex.tmdbOf(""))
    }

    @Test
    fun theRankingKeepsTheLibrarysTitlesNotFinished() {
        val entries = LinkedHashMap<UUID, IndexEntry>()
        (1..20).forEach { entries[id(it)] = IndexEntry(Kind.MOVIE, "${900000 + it}") }
        entries[id(101)] = IndexEntry(Kind.MOVIE, "900001")  // a second copy of film 1: the first is found
        val index = ServerIndex(0, 0, entries)
        val trending = listOf(TmdbRef(Kind.MOVIE, 900003), TmdbRef(Kind.MOVIE, 777777), TmdbRef(Kind.MOVIE, 900001),
            TmdbRef(Kind.MOVIE, 900001), TmdbRef(Kind.MOVIE, 900002)) + (4..20).map { TmdbRef(Kind.MOVIE, 900000 + it) }
        val ranked = Top10.rank(trending, index, finished = setOf(id(2)))
        assertEquals(listOf(3, 1, 4, 5, 6).map { id(it) }, ranked.take(5))
        assertEquals(Top10.SHOWN + Top10.SPARE, ranked.size)
        assertFalse(id(2) in ranked)
        assertFalse(id(101) in ranked)
    }

    @Test
    fun theDaysListIsKeptForAFewDays() {
        val text = Top10.write(20430, listOf(id(3), id(1)))
        val kept = Top10.read(text)
        assertEquals(20430L to listOf(id(3), id(1)), kept)
        assertEquals(listOf(id(3), id(1)), Top10.current(kept, today = 20430L + Top10.KEEP_DAYS))
        assertTrue(Top10.current(kept, today = 20430L + Top10.KEEP_DAYS + 1).isEmpty())
        assertTrue(Top10.current(null, today = 20430L).isEmpty())
        assertNull(Top10.read("vesper-index 1 0\n"))
    }

    @Test
    fun aV4TokenGoesAsABearer() {
        assertFalse(Tmdb.isToken("0123456789abcdef0123456789abcdef"))
        assertTrue(Tmdb.isToken("eyJhbGciOiJIUzI1NiJ9." + "a".repeat(60) + ".signature"))
    }
}
