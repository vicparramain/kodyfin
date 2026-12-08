package com.vesper.tv

import com.vesper.tv.dream.Art
import com.vesper.tv.dream.MosaicPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Cuadros de museos' sources (dream/Art.kt) and Mosaico's wall (dream/MosaicScene.kt). The museums' answers here are
 * invented in their shape: no work, id or picture of theirs.
 */
class ArtTest {
    @Test
    fun onlyCalmWorksShow() {
        assertTrue(Art.calm(listOf("landscapes", "rivers", "clouds"), "Morning on the River"))
        assertTrue(Art.calm(listOf("seascapes"), "Boats at Low Tide"))
        // A calm subject with something disturbing beside it: out
        assertFalse(Art.calm(listOf("landscapes", "battles"), "The Valley"))
        assertFalse(Art.calm(listOf("landscapes"), "Hunting Party in the Woods"))
        assertFalse(Art.calm(listOf("landscapes", "nudes"), "Bathers"))
        assertFalse(Art.calm(listOf("mythology", "death"), "Landscape with a Dying Hero"))
        // Nothing calm said of it: out
        assertFalse(Art.calm(listOf("portraits", "women"), "Portrait of a Lady"))
        // A word inside another is not that word: "warm" is no war
        assertTrue(Art.calm(listOf("landscapes"), "Warm Afternoon"))
    }

    private val aic = """
        {"config": {"iiif_url": "https://iiif.invalid/2"},
         "data": [
           {"id": 101, "title": "Quiet Harbour", "artist_title": "Ana Brisa", "date_display": "1881", "image_id": "img-a",
            "is_public_domain": true, "subject_titles": ["seascapes", "boats"], "term_titles": [], "thumbnail": {"width": 400, "height": 300}},
           {"id": 102, "title": "The Siege", "artist_title": "Bo Torre", "date_display": "1702", "image_id": "img-b",
            "is_public_domain": true, "subject_titles": ["landscapes", "war"], "term_titles": [], "thumbnail": {"width": 400, "height": 300}},
           {"id": 103, "title": "Tall Poplars", "artist_title": null, "date_display": "c. 1890", "image_id": "img-c",
            "is_public_domain": true, "subject_titles": ["landscapes", "trees"], "term_titles": [], "thumbnail": {"width": 200, "height": 600}},
           {"id": 104, "title": "Garden in June", "artist_title": "Cira Luz", "date_display": "1910", "image_id": null,
            "is_public_domain": true, "subject_titles": ["gardens"], "term_titles": []},
           {"id": 105, "title": "Fields", "artist_title": "Dan Prado", "date_display": "1930", "image_id": "img-e",
            "is_public_domain": false, "subject_titles": ["landscapes"], "term_titles": []}
         ]}
    """.trimIndent()

    @Test
    fun theArtInstitutesAnswerGivesItsCalmWidePublicDomainPaintings() {
        val found = Art.fromAic(aic)
        assertEquals(listOf("aic-101"), found.map { it.id })
        val harbour = found.single()
        assertEquals("Quiet Harbour", harbour.title)
        assertEquals("Ana Brisa", harbour.artist)
        assertEquals("1881", harbour.year)
        assertEquals("https://iiif.invalid/2/img-a/full/1686,/0/default.jpg", harbour.image)
        assertEquals(Art.AIC, harbour.museum)
        assertTrue(Art.aicSearch(2).startsWith("https://api.artic.edu/api/v1/artworks/search?params="))
    }

    @Test
    fun theMetsObjectIsTakenWhenAPublicDomainCalmPainting() {
        val calm = """{"objectID": 9001, "isPublicDomain": true, "classification": "Paintings", "title": "Snow at Dusk",
            "artistDisplayName": "Eva Nieve", "objectDate": "1895", "primaryImage": "https://images.invalid/9001.jpg",
            "objectURL": "https://museum.invalid/9001", "tags": [{"term": "Landscapes"}, {"term": "Snow"}]}"""
        val painting = Art.fromMet(calm)
        assertNotNull(painting)
        assertEquals("met-9001", painting!!.id)
        assertEquals("Eva Nieve", painting.artist)
        assertNull(Art.fromMet(calm.replace("\"isPublicDomain\": true", "\"isPublicDomain\": false")))
        assertNull(Art.fromMet(calm.replace("Paintings", "Drawings")))
        assertNull(Art.fromMet(calm.replace("\"Snow\"", "\"Skulls\"")))
        assertEquals(listOf(1L, 2L), Art.metIds("""{"total": 2, "objectIDs": [1, 2]}"""))
        // What is kept reads back
        assertEquals(listOf(painting), Art.read(Art.write(listOf(painting))))
    }

    @Test
    fun theMosaicChangesATileAtATimeAllOverTheWall() {
        val wall = MosaicPlan.wall(pool = 40, tiles = 24)
        assertEquals((0 until 24).toList(), wall.toList())
        val random = Random(7)
        val recent = ArrayList<Int>()
        repeat(60) {
            val (tile, picture) = MosaicPlan.next(wall, 40, recent, random)!!
            // Never a tile just changed, never a picture already on the wall
            assertFalse(tile in recent.takeLast(MosaicPlan.REST))
            assertFalse(picture in wall.toList())
            wall[tile] = picture
            recent += tile
        }
        assertEquals(24, wall.toSet().size)
        // A pool no larger than the wall has nothing to bring
        assertNull(MosaicPlan.next(MosaicPlan.wall(10, 24), 10, emptyList(), random))
    }
}
