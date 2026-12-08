package com.vesper.tv

import com.vesper.tv.services.MyListDates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** When Mi lista's titles were saved, as Kodyfin's mylist.json kept it, and the order it gives. Invented ids. */
class MyListDatesTest {
    /** An invented Jellyfin id as Jellyfin writes it: 32 hex digits, no dashes. */
    private fun id(n: Int) = "%032x".format(0x7e57_0000 + n)

    @Test
    fun theLastSavedComeFirstThenTheRestInTheServersOrder() {
        // The server lists the newest on the server first; the dates come before that
        val (fresh, first, elsewhere, last, old) = (1..5).map(::id)
        val items = listOf(fresh, first, elsewhere, last, old)
        val records = mapOf(first to 100L, last to 300L, elsewhere to 0L)
        assertEquals(listOf(last, first, fresh, elsewhere, old), MyListDates.ordered(items, records) { it })
        // Nothing recorded yet: the server's order stands
        assertEquals(items, MyListDates.ordered(items, emptyMap()) { it })
        // Two saved at the same second keep the server's order
        assertEquals(listOf(first, last, fresh), MyListDates.ordered(listOf(fresh, first, last), mapOf(first to 9L, last to 9L)) { it })
    }

    @Test
    fun idsAreJellyfinsWhateverFormTheyComeIn() {
        val uuid = UUID(0x7E57_0A0B_0C0D_0E0FL, 0x1A2B_3C4D_5E6F_7A8BL)
        val plain = "7e570a0b0c0d0e0f1a2b3c4d5e6f7a8b"
        assertEquals(plain, MyListDates.key(uuid.toString()))
        assertEquals(plain, MyListDates.key(plain.uppercase()))
        // Saved by the heart with a UUID's text, found by the listing with the same
        val records = MyListDates.added(emptyMap(), uuid.toString(), 1_765_000_000)
        assertEquals(mapOf(plain to 1_765_000_000L), records)
        assertEquals(listOf(uuid.toString(), id(9)), MyListDates.ordered(listOf(id(9), uuid.toString()), records) { it })
        // Something that is no Jellyfin id is not kept
        assertEquals(records, MyListDates.added(records, "not an id", 5))
        assertEquals(emptyMap<String, Long>(), MyListDates.removed(records, listOf(uuid.toString())))
    }

    @Test
    fun aWholeListingKeepsTheFavouritesDatesAndForgetsTheRest() {
        val (kept, gone, fresh) = (1..3).map(::id)
        assertEquals(mapOf(kept to 200L, fresh to 0L), MyListDates.synced(mapOf(kept to 200L, gone to 100L), listOf(kept, fresh)))
    }

    @Test
    fun kodyfinsDatesFillOnlyWhatVesperHasNoDateFor() {
        val (own, unknown, newer, none) = (1..4).map(::id)
        val vesper = mapOf(own to 500L, unknown to 0L)
        val kodyfin = mapOf(own to 100L, unknown to 200L, newer to 300L, none to 0L)
        val filled = MyListDates.filled(vesper, kodyfin)
        assertEquals(mapOf(own to 500L, unknown to 200L, newer to 300L), filled)
        // Brought over again, nothing changes
        assertEquals(filled, MyListDates.filled(filled, kodyfin))
    }

    @Test
    fun theRecordReadsKodyfinsFileAndWritesItsFormat() {
        val (a, b, c) = (1..3).map(::id)
        // Kodyfin writes floats (time.time()) and 0.0 for a favourite saved elsewhere
        val kodyfin = """{"$a": 1764612345.678, "${b.uppercase()}": 0.0, "not-an-id": 5, "$c": "soon"}"""
        val records = MyListDates.decode(kodyfin)
        assertEquals(mapOf(a to 1_764_612_345L, b to 0L), records)
        assertEquals(records, MyListDates.decode(MyListDates.encode(records!!)))
        assertNull(MyListDates.decode("[]"))
        assertNull(MyListDates.decode("""{"$a": 17646"""))
        assertNull(MyListDates.decode(""))
    }
}
