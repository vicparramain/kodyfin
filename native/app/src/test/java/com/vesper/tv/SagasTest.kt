package com.vesper.tv

import com.vesper.tv.tmdb.Sagas
import com.vesper.tv.tmdb.TmdbRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A film's saga: its name, where its collection comes from and which films it holds. Invented ids and names. */
class SagasTest {
    @Test
    fun theNameLosesTmdbsWordForACollection() {
        assertEquals("Orilla Norte", Sagas.cleanName("Orilla Norte - Colección"))
        assertEquals("Orilla Norte", Sagas.cleanName("Orilla Norte Collection"))
        assertEquals("Hielo fino", Sagas.cleanName("Colección de Hielo fino"))
        assertEquals("Hielo fino", Sagas.cleanName("Hielo fino: Saga"))
        // A name that is only the word stays as it is
        assertEquals("Colección", Sagas.cleanName("Colección"))
    }

    @Test
    fun theServersCollectionCountsWhereItDiffersFromTheFilm() {
        assertEquals("900100", Sagas.ownCollection(mapOf("Tmdb" to "900001", "TmdbCollection" to "900100")))
        // The film's own id says nothing, nor a missing one
        assertNull(Sagas.ownCollection(mapOf("Tmdb" to "900001", "TmdbCollection" to "900001")))
        assertNull(Sagas.ownCollection(mapOf("Tmdb" to "900001")))
        assertNull(Sagas.ownCollection(null))
    }

    @Test
    fun aSagaHoldsItsReleasedFilmsAndTheOneOnShow() {
        val parts = listOf("1" to "1999-03-30", "2" to "2003-05-15", "3" to "", "4" to "2027-05-01")
        assertEquals(listOf("1", "2"), Sagas.released(parts, "2026-12-08", film = "2"))
        // The film on show stays, out or not, listed or not
        assertEquals(listOf("1", "2", "4"), Sagas.released(parts, "2026-12-08", film = "4"))
        assertEquals(listOf("1", "2", "9"), Sagas.released(parts, "2026-12-08", film = "9"))
    }

    @Test
    fun tmdbsAnswersAreRead() {
        assertEquals("900100", TmdbRead.movieCollection("""{"id":900001,"belongs_to_collection":{"id":900100,"name":"X"}}"""))
        assertEquals("", TmdbRead.movieCollection("""{"id":900001,"belongs_to_collection":null}"""))
        assertNull(TmdbRead.movieCollection("not json"))
        val collection = TmdbRead.collection("""{"id":900100,"name":"Orilla Norte - Colección","parts":[
            {"id":3,"release_date":""},{"id":2,"release_date":"2003-05-15"},{"id":1,"release_date":"1999-03-30"}]}""")!!
        assertEquals("Orilla Norte - Colección", collection.name)
        assertEquals(listOf("1", "2", "3"), collection.parts.map { it.first })
    }
}
