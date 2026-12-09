package com.vesper.tv

import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Copies.Copy
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.TitleMarks
import com.vesper.tv.player.PickedCopy
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.tmdb.TmdbRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** A film in several libraries (jellyfin/Copies.kt, Kodyfin's duplicates): which copy plays, where it goes on, its marks. Invented ids. */
class CopiesTest {
    private fun id(n: Int) = UUID(0L, n.toLong())

    @Test
    fun aPictureIsRankedByItsHeightOrItsWidth() {
        assertEquals(2160, Copies.rank(3840, 2160))
        assertEquals(2160, Copies.rank(3840, 1600)) // a letterboxed 4K
        assertEquals(1080, Copies.rank(1920, 800))
        assertEquals(720, Copies.rank(1280, 536))
        assertEquals(576, Copies.rank(720, 576))
        assertEquals(0, Copies.rank(0, 0))
    }

    @Test
    fun theHighestResolutionPlaysThenTheHighestBitrateThenTheOneAsked() {
        val hd = Copy(id(1), 1920, 1080, bitrate = 30_000_000)
        val uhd = Copy(id(2), 3840, 2160, bitrate = 20_000_000)
        assertEquals(id(2), Copies.best(listOf(hd, uhd), asked = id(1))?.id)
        val richer = Copy(id(3), 1920, 1040, bitrate = 12_000_000)
        val leaner = Copy(id(4), 1920, 1080, bitrate = 8_000_000)
        assertEquals(id(3), Copies.best(listOf(leaner, richer), asked = id(4))?.id)
        val twin = Copy(id(5), 1920, 1080, bitrate = 8_000_000)
        assertEquals(id(5), Copies.best(listOf(leaner, twin), asked = id(5))?.id)
        assertEquals(id(4), Copies.best(listOf(leaner, twin), asked = id(9))?.id) // the first of equals
        // A copy Jellyfin says nothing of (no video stream) never wins over one it describes
        assertEquals(id(4), Copies.best(listOf(Copy(id(6)), leaner), asked = id(6))?.id)
        assertNull(Copies.best(emptyList(), id(1)))
    }

    @Test
    fun copiesWhoseLengthsDisagreeAreToldApartByTheFilmsLength() {
        // A copy cut short beside the whole film: same class, the cut one richer
        val cut = Copy(id(1), 1920, 1080, bitrate = 9_000_000, minutes = 101)
        val whole = Copy(id(2), 1920, 800, bitrate = 7_800_000, minutes = 167)
        assertEquals(true, Copies.disagree(listOf(cut, whole)))
        assertEquals(id(1), Copies.best(listOf(cut, whole), asked = id(1))?.id) // without the film's length, the usual pick
        assertEquals(id(2), Copies.best(listOf(cut, whole), asked = id(1), film = 166)?.id)
        // Another film under the same id, in 4K: never played for the film
        val other = Copy(id(3), 3840, 2160, bitrate = 20_000_000, minutes = 160)
        val film = Copy(id(4), 1920, 1080, bitrate = 6_000_000, minutes = 99)
        assertEquals(id(4), Copies.best(listOf(other, film), asked = id(3), film = 99)?.id)
        // Among the copies as long as the film, the usual order: the 4K within its spread wins
        val uhd = Copy(id(5), 3840, 2160, bitrate = 20_000_000, minutes = 104)
        assertEquals(id(5), Copies.best(listOf(film, uhd, other), asked = id(4), film = 99)?.id)
        // None as long as the film (TMDb's length off, or an extended cut only): the usual pick among all
        assertEquals(id(3), Copies.best(listOf(other, film), asked = id(4), film = 200)?.id)
        // Lengths within a tenth agree, as do copies Jellyfin gives no length
        assertEquals(false, Copies.disagree(listOf(Copy(id(6), minutes = 100), Copy(id(7), minutes = 92))))
        assertEquals(false, Copies.disagree(listOf(Copy(id(6), minutes = 100), Copy(id(7)))))
        assertEquals(false, Copies.disagree(listOf(Copy(id(6), minutes = 100))))
    }

    @Test
    fun aCopyLeftUnfinishedGoesOnInItselfWhereLengthsDisagree() {
        // The 4K of 226 minutes left at 36 beside a 1080p of 177, TMDb saying 173: its place means the same only in itself
        val uhd = Copy(id(1), 3840, 2160, bitrate = 22_000_000, minutes = 226, positionTicks = 36 * 600_000_000L, lastPlayed = 5L)
        val hd = Copy(id(2), 1920, 1080, bitrate = 8_000_000, minutes = 177)
        assertEquals(false, Copies.needsFilm(listOf(uhd, hd)))
        assertEquals(id(1), Copies.best(listOf(uhd, hd), asked = id(2), film = 173)?.id)
        // Lengths that agree: the usual pick, whichever was left
        val left = Copy(id(3), 1920, 1080, bitrate = 8_000_000, minutes = 170, positionTicks = 600_000_000L, lastPlayed = 5L)
        val sharper = Copy(id(4), 3840, 2160, bitrate = 20_000_000, minutes = 172)
        assertEquals(id(4), Copies.best(listOf(left, sharper), asked = id(3))?.id)
        // Nothing left unfinished: TMDb's length decides
        assertEquals(true, Copies.needsFilm(listOf(uhd.copy(positionTicks = 0L), hd)))
        assertEquals(id(2), Copies.best(listOf(uhd.copy(positionTicks = 0L), hd), asked = id(1), film = 173)?.id)
    }

    @Test
    fun aPageGoesOnFromTheLatestUnfinishedPlayOfAnyCopy() {
        val old = Copy(id(1), positionTicks = 30_000_000_000L, lastPlayed = 1_000L)
        val recent = Copy(id(2), positionTicks = 12_000_000_000L, lastPlayed = 2_000L)
        val finished = Copy(id(3), played = true, lastPlayed = 3_000L)
        assertEquals(id(2), Copies.resumed(listOf(old, recent, finished))?.id)
        assertNull(Copies.resumed(listOf(finished, Copy(id(4)))))
    }

    @Test
    fun theTitlesMarksAreAnyCopys() {
        val opened = Copy(id(1))
        val saved = Copy(id(2), favourite = true, likes = false)
        val watched = Copy(id(3), played = true, likes = true)
        assertEquals(TitleMarks(favourite = true, played = true, likes = false), Copies.marks(listOf(opened, saved, watched), id(1)))
        // The copy opened speaks first for the rating
        assertEquals(true, Copies.marks(listOf(opened.copy(likes = true), saved), id(1)).likes)
        assertEquals(TitleMarks(), Copies.marks(listOf(opened, Copy(id(4))), id(1)))
    }

    @Test
    fun aCopyWatchedMarksTheOthersNotMarkedYet() {
        val played = Copy(id(1), played = true)
        val begun = Copy(id(2), positionTicks = 9_000_000_000L)
        val done = Copy(id(3), played = true)
        assertEquals(listOf(id(2)), Copies.toMark(listOf(played, begun, done), id(1)))
        // A play that did not finish marks nothing
        assertEquals(emptyList<UUID>(), Copies.toMark(listOf(Copy(id(1)), begun), id(1)))
        // A copy of another length is another cut, or another film under the same TMDb id: not watched for this play
        val film = Copy(id(1), played = true, minutes = 167)
        assertEquals(listOf(id(3)), Copies.toMark(listOf(film, Copy(id(2), minutes = 101), Copy(id(3), minutes = 160)), id(1)))
    }

    @Test
    fun twoCopiesAreOneFilmWithinATenthOfTheirLengthsOrWithALengthUnknown() {
        assertEquals(true, Copies.sameLength(Copy(id(1), minutes = 120), Copy(id(2), minutes = 108)))
        assertEquals(false, Copies.sameLength(Copy(id(1), minutes = 120), Copy(id(2), minutes = 107)))
        assertEquals(true, Copies.sameLength(Copy(id(1), minutes = 120), Copy(id(2))))
        assertEquals(true, Copies.sameLength(Copy(id(1)), Copy(id(2))))
    }

    @Test
    fun theDailySweepMarksTheCopiesNotWatchedAtTheLatestDateOfTheirTwins() {
        val early = Copy(id(1), played = true, lastPlayed = 1_000L, minutes = 120)
        val late = Copy(id(2), played = true, lastPlayed = 5_000L, minutes = 118)
        val hd = Copy(id(3), minutes = 121)
        val short = Copy(id(4), minutes = 90)
        val unknown = Copy(id(5))
        assertEquals(listOf(id(3) to 5_000L, id(5) to 5_000L), Copies.sweep(listOf(early, late, hd, short, unknown)))
        // Its twin of the same length only: the other's date is not this one's play
        val cut = Copy(id(6), played = true, lastPlayed = 9_000L, minutes = 90)
        assertEquals(listOf(id(3) to 5_000L, id(4) to 9_000L, id(5) to 9_000L), Copies.sweep(listOf(early, late, cut, hd, short, unknown)))
        // Nothing watched, or every copy watched: nothing to mark
        assertEquals(emptyList<Pair<UUID, Long>>(), Copies.sweep(listOf(hd, short)))
        assertEquals(emptyList<Pair<UUID, Long>>(), Copies.sweep(listOf(early, late)))
        // A watched twin with no date leaves the copy: marked now, it would be a play today
        assertEquals(emptyList<Pair<UUID, Long>>(), Copies.sweep(listOf(Copy(id(1), played = true, minutes = 120), hd)))
    }

    @Test
    fun versionsAreNamedAsKodyfinNamedThem() {
        val uhd = Copy(id(1), 3840, 1600, bitrate = 40_000_000, hdr = true)
        val hd = Copy(id(2), 1920, 1080, bitrate = 12_000_000)
        val small = Copy(id(3), 720, 576)
        assertEquals("4K HDR", Copies.label(uhd))
        assertEquals("1080p", Copies.label(hd))
        assertEquals("720p", Copies.label(Copy(id(4), 1280, 536)))
        assertEquals("SD", Copies.label(small))
        assertEquals("HD", Copies.plain(hd))
        assertEquals("HD", Copies.plain(Copy(id(4), 1280, 720)))
        assertEquals("4K", Copies.plain(uhd))
        assertEquals("SD", Copies.plain(small))
    }

    @Test
    fun versionListsTheBestFirstAndTellsTwinsApartByTheirBitrate() {
        val leaner = Copy(id(1), 1920, 1080, bitrate = 8_200_000)
        val uhd = Copy(id(2), 3840, 2160, bitrate = 30_000_000)
        val richer = Copy(id(3), 1920, 800, bitrate = 11_600_000)
        val ordered = Copies.ordered(listOf(leaner, uhd, richer))
        assertEquals(listOf(id(2), id(3), id(1)), ordered.map { it.id })
        assertEquals(listOf("4K", "1080p · 12 Mb/s", "1080p · 8 Mb/s"), Copies.names(ordered))
        // Twins of an unknown bitrate keep their bare names
        assertEquals(listOf("1080p", "1080p"), Copies.names(listOf(Copy(id(4), 1920, 1080), Copy(id(5), 1920, 1080))))
    }

    @Test
    fun versionsWhoseLengthsDisagreeSayTheirLengths() {
        // A 4K cut short beside the whole film: the names alone would read as the same film
        val cut = Copy(id(1), 3840, 2160, bitrate = 30_000_000, minutes = 101)
        val whole = Copy(id(2), 1920, 1080, bitrate = 8_000_000, minutes = 167)
        assertEquals(listOf("4K · 1 h 41 min", "1080p · 2 h 47 min"), Copies.names(listOf(cut, whole)))
        // Twins of one class: the bitrate first, then the length; a copy of an unknown length says none
        val richer = Copy(id(3), 1920, 1080, bitrate = 12_000_000, minutes = 120)
        val unknown = Copy(id(4), 1280, 720)
        assertEquals(listOf("1080p · 12 Mb/s · 2 h", "1080p · 8 Mb/s · 2 h 47 min", "720p"),
            Copies.names(listOf(richer, whole, unknown)))
        // Lengths within a tenth: the names as before
        assertEquals(listOf("4K", "1080p"), Copies.names(listOf(cut.copy(minutes = 160), whole)))
    }

    @Test
    fun elegirVersionGoesOnWhereTheFilmWasLeftInACopyOfItsLength() {
        val uhd = Copy(id(1), 3840, 2160, bitrate = 30_000_000, minutes = 170)
        // Left at 1:35:10 in the HD copy
        val hd = Copy(id(2), 1920, 1080, bitrate = 8_000_000, minutes = 171, positionTicks = 5_710 * 10_000_000L, lastPlayed = 5L)
        assertEquals(listOf(Copies.Version(id(1), "4K", 5_710), Copies.Version(id(2), "1080p", 5_710)),
            Copies.versions(listOf(hd, uhd), resumable = true))
        // A mark set since cleared the resume point: both from the start
        assertEquals(listOf(0, 0), Copies.versions(listOf(hd, uhd), resumable = false).map { it.resumeAt })
        // Nothing left unfinished
        assertEquals(listOf(0, 0), Copies.versions(listOf(hd.copy(positionTicks = 0L), uhd), resumable = true).map { it.resumeAt })
        // The latest unfinished play counts, whichever copy it was in
        val older = uhd.copy(positionTicks = 600 * 10_000_000L, lastPlayed = 1L)
        assertEquals(5_710, Copies.resumeIn(listOf(older, hd), id(1)))
        // Left in another cut (a 4K of 226 minutes beside a 1080p of 177): only that cut goes on, the other from the start
        val long = Copy(id(3), 3840, 2160, bitrate = 22_000_000, minutes = 226, positionTicks = 36 * 600_000_000L, lastPlayed = 9L)
        val short = Copy(id(4), 1920, 1080, bitrate = 8_000_000, minutes = 177)
        assertEquals(listOf(Copies.Version(id(3), "4K · 3 h 46 min", 2_160), Copies.Version(id(4), "1080p · 2 h 57 min", 0)),
            Copies.versions(listOf(short, long), resumable = true))
        // A copy not among them goes on nowhere
        assertEquals(0, Copies.resumeIn(listOf(long, short), id(9)))
        assertEquals(emptyList<Copies.Version>(), Copies.versions(emptyList(), resumable = true))
    }

    @Test
    fun theCopyPickedPlaysAsItIsOnlyInThePlayThatFollows() {
        // Picked and played at once: that copy, as it is
        PickedCopy.pick(id(1), now = 1_000L)
        assertTrue(PickedCopy.take(id(1), now = 1_400L))
        // Taken once: the next play of it is the film's again
        assertFalse(PickedCopy.take(id(1), now = 1_500L))
        // Another play first takes the pick away
        PickedCopy.pick(id(1), now = 2_000L)
        assertFalse(PickedCopy.take(id(2), now = 2_100L))
        assertFalse(PickedCopy.take(id(1), now = 2_200L))
        // A play long after finds none
        PickedCopy.pick(id(1), now = 3_000L)
        assertFalse(PickedCopy.take(id(1), now = 3_000L + PickedCopy.HOLD_MS + 1))
        // The player's arguments carry it: the best copy plays otherwise
        assertFalse(PlayerArgs.play(id(1), 60).exact)
        PickedCopy.pick(id(1))
        val picked = PlayerArgs.play(id(1), 60)
        assertTrue(picked.exact)
        assertEquals(60, picked.startS)
        assertTrue(picked.reports)
    }

    @Test
    fun theIndexGivesEveryCopyOfATitle() {
        val index = ServerIndex(100, 100, linkedMapOf(
            id(1) to IndexEntry(Kind.MOVIE, "900001"),
            id(2) to IndexEntry(Kind.SERIES, "900001"), // a series of the same TMDb number: another title
            id(3) to IndexEntry(Kind.MOVIE, "900001"),
            id(4) to IndexEntry(Kind.MOVIE, null),
            id(5) to IndexEntry(Kind.MOVIE, "900005"),
        ))
        assertEquals(listOf(id(1), id(3)), index.copies(id(3)))
        assertEquals(listOf(id(2)), index.copies(id(2)))
        assertEquals(listOf(id(4)), index.copies(id(4)))
        assertEquals(listOf(id(5)), index.copies(id(5)))
        assertEquals(listOf(id(9)), index.copies(id(9))) // not in the index
        assertEquals(id(1), index.find(TmdbRef(Kind.MOVIE, 900001)))
    }
}
