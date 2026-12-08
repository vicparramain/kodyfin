package com.vesper.tv

import com.vesper.tv.services.Ratings
import com.vesper.tv.services.Ratings.DOWN
import com.vesper.tv.services.Ratings.Entry
import com.vesper.tv.services.Ratings.LOVE
import com.vesper.tv.services.Ratings.NONE
import com.vesper.tv.services.Ratings.Step
import com.vesper.tv.services.Ratings.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Valorar's rules, Kodyfin's (kodyfin.ratings): what a press sends to Jellyfin, what shows, and the record that tells
 * Me gusta from Me encanta and whether Me encanta added the favourite. Every id here is made up.
 */
class RatingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val film = "0f1e2d3c4b5a49788796a5b4c3d2e1f0"
    private val other = "1a2b3c4d5e6f40718293a4b5c6d7e8f9"

    // ----- what shows ---------------------------------------------------------------------------------

    @Test
    fun jellyfinsLikesComeFromLikesElseFromTheRating() {
        assertEquals(true, Ratings.likesOf(true, 1.0))
        assertEquals(false, Ratings.likesOf(false, null))
        assertEquals(true, Ratings.likesOf(null, 10.0))
        assertEquals(true, Ratings.likesOf(null, 6.5))
        assertEquals(false, Ratings.likesOf(null, 1.0))
        assertNull(Ratings.likesOf(null, null))
    }

    @Test
    fun aLikeOnAFavouriteIsMeEncantaUnlessTheRecordSaysMeGusta() {
        assertEquals(LOVE, Ratings.state(likes = true, favourite = true))
        assertEquals(UP, Ratings.state(likes = true, favourite = false))
        assertEquals(DOWN, Ratings.state(likes = false, favourite = true))
        assertEquals(NONE, Ratings.state(likes = null, favourite = true))
        // Me gusta given to a title in Mi lista stays Me gusta; anything else is the server's
        assertEquals(UP, Ratings.reconcile(LOVE, UP))
        assertEquals(LOVE, Ratings.reconcile(LOVE, NONE))
        assertEquals(LOVE, Ratings.reconcile(LOVE, LOVE))
        assertEquals(DOWN, Ratings.reconcile(DOWN, UP))
        assertEquals(NONE, Ratings.reconcile(NONE, LOVE))
    }

    @Test
    fun pressingTheRatingOnShowTakesItBack() {
        assertEquals(NONE, Ratings.target(UP, UP))
        assertEquals(NONE, Ratings.target(LOVE, LOVE))
        assertEquals(LOVE, Ratings.target(UP, LOVE))
        assertEquals(DOWN, Ratings.target(NONE, DOWN))
    }

    // ----- what a press sends -------------------------------------------------------------------------

    @Test
    fun meEncantaLikesTheTitleAndSavesItUnlessItIsSavedAlready() {
        assertEquals(listOf(Step.Likes(true), Step.Favourite(true)) to true,
            Ratings.steps(LOVE, likes = null, favourite = false, entry = null))
        // Already in Mi lista: only the like, and the favourite is not Me encanta's
        assertEquals(listOf<Step>(Step.Likes(true)) to false, Ratings.steps(LOVE, likes = null, favourite = true, entry = null))
        // From Me gusta, the like is there already
        assertEquals(listOf<Step>(Step.Favourite(true)) to true,
            Ratings.steps(LOVE, likes = true, favourite = false, entry = Entry(UP, 1, false)))
    }

    @Test
    fun leavingMeEncantaRemovesTheFavouriteOnlyWhenMeEncantaAddedIt() {
        val added = Entry(LOVE, 1, loveAdded = true)
        val saved = Entry(LOVE, 1, loveAdded = false)
        assertEquals(listOf<Step>(Step.Favourite(false)) to false, Ratings.steps(UP, likes = true, favourite = true, entry = added))
        assertEquals(emptyList<Step>() to false, Ratings.steps(UP, likes = true, favourite = true, entry = saved))
        assertEquals(listOf(Step.Likes(false), Step.Favourite(false)) to false,
            Ratings.steps(DOWN, likes = true, favourite = true, entry = added))
        // Taken back: the rating goes, and Me encanta's favourite with it
        assertEquals(listOf(Step.Likes(null), Step.Favourite(false)) to false,
            Ratings.steps(NONE, likes = true, favourite = true, entry = added))
        assertEquals(listOf<Step>(Step.Likes(null)) to false, Ratings.steps(NONE, likes = true, favourite = true, entry = saved))
        // Already out of Mi lista (the heart took it out): nothing to remove
        assertEquals(listOf<Step>(Step.Likes(null)) to false, Ratings.steps(NONE, likes = true, favourite = false, entry = added))
        // A mark of Me encanta's on another rating's entry means nothing
        assertEquals(listOf<Step>(Step.Likes(null)) to false,
            Ratings.steps(NONE, likes = true, favourite = true, entry = Entry(UP, 1, loveAdded = true)))
    }

    @Test
    fun meGustaAndNoMeGustaSetOnlyTheLikes() {
        assertEquals(listOf<Step>(Step.Likes(true)) to false, Ratings.steps(UP, likes = false, favourite = false, entry = null))
        assertEquals(listOf<Step>(Step.Likes(false)) to false, Ratings.steps(DOWN, likes = null, favourite = true, entry = null))
        assertEquals(listOf<Step>(Step.Likes(null)) to false, Ratings.steps(NONE, likes = false, favourite = false, entry = null))
        // Nothing to send when Jellyfin has it so already
        assertEquals(emptyList<Step>() to false, Ratings.steps(UP, likes = true, favourite = false, entry = null))
    }

    // ----- the record ---------------------------------------------------------------------------------

    @Test
    fun theRecordFollowsWhatTheServerTook() {
        val before = mapOf(other to Entry(DOWN, 5, false))
        val todo = listOf(Step.Likes(true), Step.Favourite(true))
        // All of it: Me encanta, and its favourite noted
        assertEquals(before + (film to Entry(LOVE, 9, true)), Ratings.recorded(before, film, LOVE, todo, todo, true, 9))
        // The likes refused: nothing changed on the server, nor here
        assertEquals(before, Ratings.recorded(before, film, LOVE, todo, emptyList(), true, 9))
        // The favourite refused after the like: Me encanta, but no favourite of its own to take back later
        assertEquals(before + (film to Entry(LOVE, 9, false)), Ratings.recorded(before, film, LOVE, todo, todo.take(1), true, 9))
        // Taken back: the entry goes
        val rated = mapOf(film to Entry(UP, 5, false))
        assertEquals(emptyMap<String, Entry>(), Ratings.recorded(rated, film, NONE, listOf(Step.Likes(null)),
            listOf(Step.Likes(null)), false, 9))
        // Ids as Jellyfin writes them, whatever form they came in
        assertEquals(setOf(film), Ratings.withRating(emptyMap(), "0F1E2D3C-4B5A-4978-8796-A5B4C3D2E1F0", UP, false, 1).keys)
        assertEquals(emptyMap<String, Entry>(), Ratings.withRating(emptyMap(), "tt0133093", UP, false, 1))
    }

    @Test
    fun theRecordReadsKodyfinsFormat() {
        val text = """{"0F1E2D3C-4B5A-4978-8796-A5B4C3D2E1F0": {"r": "love", "t": 1764590000.75, "f": 1},
            "$other": {"r": "down", "t": 1764590001, "f": 0}, "2b3c4d5e6f708192a3b4c5d6e7f8091a": {"r": "meh", "t": 1},
            "3c4d5e6f708192a3b4c5d6e7f8091a2b": 7, "not-an-id": {"r": "up"}, "4d5e6f708192a3b4c5d6e7f8091a2b3c": {"r": "up", "f": true}}"""
        assertEquals(mapOf(film to Entry(LOVE, 1764590000, true), other to Entry(DOWN, 1764590001, false),
            "4d5e6f708192a3b4c5d6e7f8091a2b3c" to Entry(UP, 0, true)), Ratings.decode(text))
        assertNull(Ratings.decode("[1, 2]"))
        assertNull(Ratings.decode("not json"))
        val records = mapOf(film to Entry(LOVE, 7, true), other to Entry(DOWN, 8, false))
        assertEquals(records, Ratings.decode(Ratings.encode(records)))
    }

    @Test
    fun vespersOwnRecordStartsFromKodyfinsAndThenStandsAlone() {
        val own = File(folder.root, Ratings.FILE)
        val kodyfin = File(folder.newFolder("kodyfin"), "ratings.json")
        assertEquals(emptyMap<String, Entry>(), Ratings.read(own, kodyfin))
        kodyfin.writeText("""{"$film": {"r": "up", "t": 3, "f": 0}}""")
        assertEquals(mapOf(film to Entry(UP, 3, false)), Ratings.read(own, kodyfin))
        // The first write starts from Kodyfin's; from then on Vesper's alone is read
        Ratings.write(own, Ratings.withRating(Ratings.read(own, kodyfin), other, DOWN, false, 4))
        assertEquals(mapOf(film to Entry(UP, 3, false), other to Entry(DOWN, 4, false)), Ratings.read(own, kodyfin))
        Ratings.write(own, Ratings.withRating(Ratings.read(own, kodyfin), film, NONE, false, 5))
        assertEquals(mapOf(other to Entry(DOWN, 4, false)), Ratings.read(own, kodyfin))
        assertFalse(File(folder.root, Ratings.FILE + ".part").exists())
        assertTrue(own.readText().contains("\"r\":\"down\""))
        // A record that cannot be read is none
        own.writeText("{broken")
        assertEquals(emptyMap<String, Entry>(), Ratings.read(own, kodyfin))
    }
}
