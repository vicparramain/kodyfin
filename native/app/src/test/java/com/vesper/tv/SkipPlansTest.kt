package com.vesper.tv

import com.vesper.tv.player.EndCredits
import com.vesper.tv.player.IntroMode
import com.vesper.tv.player.Moment
import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.PlayReporter
import com.vesper.tv.player.RecapMode
import com.vesper.tv.player.ReportedTitle
import com.vesper.tv.player.Segment
import com.vesper.tv.player.SegmentKind.INTRO
import com.vesper.tv.player.SegmentKind.OUTRO
import com.vesper.tv.player.SegmentKind.PREVIEW
import com.vesper.tv.player.SegmentKind.RECAP
import com.vesper.tv.player.SegmentKind
import com.vesper.tv.player.SegmentSource.ANISKIP
import com.vesper.tv.player.SegmentSource.CHAPTERS
import com.vesper.tv.player.SegmentSource.INTRODB
import com.vesper.tv.player.SegmentSource.SERIES
import com.vesper.tv.player.SegmentSource.THEINTRODB
import com.vesper.tv.player.SegmentSources.Answer
import com.vesper.tv.player.SegmentSources.State.FOUND
import com.vesper.tv.player.SkipPlan
import com.vesper.tv.player.SkipPlans
import com.vesper.tv.player.SkipRules
import com.vesper.tv.player.SkipWay
import com.vesper.tv.player.Span
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * The skips' plan from every source's marks (Kodyfin's kodyfin.segments): the databases' answers read, what cannot be
 * right dropped, the surest mark of each kind kept, and what may act by itself. Every answer is made up.
 */
class SkipPlansTest {
    private fun s(seconds: Int) = seconds * 1000L

    /** A 24-minute episode's file. */
    private val episode = s(1440)

    @Test
    fun theIntroDbsNullsAreTheFilesEdgesAndItsReleaseDecidesTrust() {
        val answer = JSONObject("""{"group_duration_ms": 1441000,
            "intro": [{"start_ms": null, "end_ms": 90000, "submission_count": 3}],
            "recap": [],
            "credits": [{"start_ms": 1350000, "end_ms": null, "submission_count": 1}, {"start_ms": 0, "end_ms": 0}],
            "preview": [{"start_ms": 1400000, "end_ms": null, "submission_count": 2}]}""")
        assertEquals(listOf(
            Segment(INTRO, 0, s(90), sure = true, source = THEINTRODB),
            // One submission: probable, though the release is the file's
            Segment(OUTRO, s(1350), episode, sure = false, source = THEINTRODB),
            Segment(PREVIEW, s(1400), episode, sure = true, source = THEINTRODB)), SkipPlans.fromTheIntroDb(answer, episode))
        // Another release, 20 s longer: nothing of it is sure
        val other = JSONObject(answer.toString()).put("group_duration_ms", 1461000)
        assertTrue(SkipPlans.fromTheIntroDb(other, episode).none { it.sure })
    }

    @Test
    fun aniSkipIsSureForTheFilesLengthAndLeavesSongsOverTheStory() {
        val answer = JSONObject("""{"found": true, "results": [
            {"interval": {"startTime": 85.5, "endTime": 175.5}, "skipType": "op", "episodeLength": 1441.2},
            {"interval": {"startTime": 1300.0, "endTime": 1390.0}, "skipType": "ed", "episodeLength": 1420.0},
            {"interval": {"startTime": 600.0, "endTime": 690.0}, "skipType": "mixed-ed", "episodeLength": 1441.2}]}""")
        assertEquals(listOf(Segment(INTRO, 85_500, 175_500, true, ANISKIP), Segment(OUTRO, s(1300), s(1390), false, ANISKIP)),
            SkipPlans.fromAniSkip(answer, episode))
    }

    @Test
    fun introDbIsProbableAndNamesAFilmsSceneAfterItsCredits() {
        val answer = JSONObject("""{"intro": null, "recap": {"start_ms": 0, "end_ms": 45000},
            "outro": {"start_ms": 6300000, "end_ms": 6540000}, "post_credits": {"start_ms": 6450000, "end_ms": 6500000}}""")
        assertEquals(listOf(Segment(RECAP, 0, s(45), false, INTRODB), Segment(OUTRO, s(6300), s(6540), false, INTRODB)),
            SkipPlans.fromIntroDb(answer))
        assertEquals(Span(s(6450), s(6500)), SkipPlans.introDbScene(answer))
    }

    @Test
    fun marksThatCannotBeRightAreDropped() {
        fun kept(kind: SegmentKind, from: Int, until: Int) = SkipPlans.plausible(Segment(kind, s(from), s(until), source = THEINTRODB), episode)
        assertNull(kept(INTRO, 100, 105))
        assertNull(kept(INTRO, 100, 300))
        // An opening in the last 40 %
        assertNull(kept(INTRO, 900, 990))
        assertNotNull(kept(RECAP, 0, 60))
        assertNull(kept(RECAP, 0, 300))
        assertNull(kept(OUTRO, 1430, 1438))
        // Credits run to their release's end: half a minute past the file's (another release, a little longer) is cut
        // there; two minutes past, they are not this file's
        assertEquals(episode, kept(OUTRO, 1350, 1441)?.endMs)
        assertEquals(episode, kept(OUTRO, 1350, 1472)?.endMs)
        assertNull(kept(OUTRO, 1350, 1560))
        assertNull(kept(PREVIEW, 1440, 1450))
    }

    @Test
    fun anotherReleasesCreditsStillBringTheCard() {
        // TheIntroDB's credits from a release 26 s longer end past the file's: cut there, and the card comes at their
        // start; probable, but running to the end they leave no room for a scene, so it counts down (the household,
        // 16 December 2026: «no tiene cuenta atrás, aunque esté configurado»)
        val theIntroDb = Segment(OUTRO, s(1320), s(1472), false, THEINTRODB)
        // IntroDB's, six minutes before the end, from another cut: not this file's credits, never a scene
        val introDb = Segment(OUTRO, s(1000), s(1080), false, INTRODB)
        val plan = SkipPlans.plan(listOf(introDb, theIntroDb), episode)
        assertEquals(listOf(Segment(OUTRO, s(1320), episode, false, THEINTRODB)), plan.segments)
        assertNull(plan.scene)
        assertEquals(s(1320), SkipPlans.cardAt(plan, episode))
        assertTrue(SkipPlans.counts(plan, episode))
        // IntroDB's alone: dropped, and the card comes 30 s before the end, as without credits
        val alone = SkipPlans.plan(listOf(introDb), episode)
        assertTrue(alone.segments.isEmpty())
        assertNull(alone.scene)
        assertEquals(episode - s(30), SkipPlans.cardAt(alone, episode))
        // Probable credits a minute short of the end: that release's slack, not a scene; but it may be an epilogue, so the
        // card only says what comes
        val short = SkipPlans.plan(listOf(Segment(OUTRO, s(1300), s(1380), false, THEINTRODB)), episode)
        assertNull(short.scene)
        assertEquals(s(1300), SkipPlans.cardAt(short, episode))
        assertFalse(SkipPlans.counts(short, episode))
        // The same marks sure: the minute after them is a scene, and no card
        val sure = SkipPlans.plan(listOf(Segment(OUTRO, s(1300), s(1380), true, THEINTRODB)), episode)
        assertEquals(Span(s(1380), episode), sure.scene)
        assertNull(SkipPlans.cardAt(sure, episode))
        // Probable credits in two pieces name their scene: kept, and the card waits for the second
        val pieces = SkipPlans.plan(listOf(Segment(OUTRO, s(1000), s(1080), false, THEINTRODB),
            Segment(OUTRO, s(1400), s(1440), false, THEINTRODB)), episode)
        assertEquals(Span(s(1080), s(1400)), pieces.scene)
        assertEquals(s(1400), SkipPlans.cardAt(pieces, episode))
    }

    @Test
    fun theSurestMarkOfEachKindWinsAndTheChaptersComeFirst() {
        val chapters = Segment(INTRO, s(60), s(150), sure = true, source = CHAPTERS)
        val theIntroDb = Segment(INTRO, s(62), s(152), sure = true, source = THEINTRODB)
        val introDb = Segment(INTRO, s(30), s(120), sure = false, source = INTRODB)
        assertEquals(listOf(chapters), SkipPlans.plan(listOf(theIntroDb, introDb, chapters), episode).segments)
        // A file of two chapters marks it probably: a sure database wins
        val few = Segment(INTRO, s(10), s(100), sure = false, source = CHAPTERS)
        assertEquals(listOf(theIntroDb), SkipPlans.plan(listOf(few, theIntroDb), episode).segments)
        // Each kind its own: the chapters' credits and TheIntroDB's recap together
        val merged = SkipPlans.plan(listOf(Segment(RECAP, 0, s(55), true, THEINTRODB), Segment(OUTRO, s(1300), s(1440), true, CHAPTERS)), episode)
        assertEquals(listOf(RECAP to THEINTRODB, OUTRO to CHAPTERS), merged.segments.map { it.kind to it.source })
    }

    @Test
    fun twoSourcesThatAgreeMakeAProbableMarkSure() {
        val introDb = Segment(INTRO, s(88), s(178), sure = false, source = INTRODB)
        val aniSkip = Segment(INTRO, s(89), s(179), sure = false, source = ANISKIP)
        assertEquals(listOf(introDb.copy(sure = true)), SkipPlans.plan(listOf(aniSkip, introDb), episode).segments)
        // Credits agree on their start alone, and keep the longest end
        val credits = SkipPlans.plan(listOf(Segment(OUTRO, s(1300), s(1380), false, INTRODB),
            Segment(OUTRO, s(1301), s(1420), false, ANISKIP)), episode)
        assertEquals(listOf(Segment(OUTRO, s(1300), s(1420), true, INTRODB)), credits.segments)
        // 4 s apart they do not agree
        assertFalse(SkipPlans.plan(listOf(introDb, aniSkip.copy(startMs = s(92), endMs = s(182))), episode).segments.single().sure)
    }

    @Test
    fun aPreviewRightAfterTheCreditsJoinsThem() {
        val plan = SkipPlans.plan(listOf(Segment(OUTRO, s(1300), s(1390), true, THEINTRODB),
            Segment(PREVIEW, s(1391), s(1440), true, THEINTRODB)), episode)
        assertEquals(listOf(Segment(OUTRO, s(1300), s(1440), true, THEINTRODB)), plan.segments)
        assertNull(plan.scene)
        assertEquals(s(1300), SkipPlans.cardAt(plan, episode))
        assertTrue(SkipPlans.counts(plan, episode))
    }

    @Test
    fun aSceneAfterTheCreditsIsNeverCovered() {
        // TheIntroDB's credits in two pieces: the card waits for the credits after the scene
        val pieces = SkipPlans.plan(listOf(Segment(OUTRO, s(1280), s(1340), true, THEINTRODB),
            Segment(OUTRO, s(1400), s(1440), true, THEINTRODB)), episode)
        assertEquals(listOf(Segment(OUTRO, s(1280), s(1340), true, THEINTRODB)), pieces.segments)
        assertEquals(Span(s(1340), s(1400)), pieces.scene)
        assertEquals(Span(s(1400), s(1440)), pieces.tail)
        assertEquals(s(1400), SkipPlans.cardAt(pieces, episode))
        // 30 s of picture after the credits and nothing more: a scene to the end, and no card (the next one follows at
        // the end)
        val scene = SkipPlans.plan(listOf(Segment(OUTRO, s(1300), s(1410), true, THEINTRODB)), episode)
        assertEquals(Span(s(1410), episode), scene.scene)
        assertNull(SkipPlans.cardAt(scene, episode))
        assertFalse(SkipPlans.counts(scene, episode))
    }

    @Test
    fun aFilmsCreditsFromIntroDbCountNearItsLastLineAlone() {
        val film = s(6600)
        val answer = JSONObject("""{"outro": {"start_ms": 6300000, "end_ms": 6440000},
            "post_credits": {"start_ms": 6450000, "end_ms": 6500000}}""")
        val plan = SkipPlans.of(mapOf(INTRODB to Answer(FOUND, answer)), film)
        assertEquals(Span(s(6450), s(6500)), plan.scene)
        val credits = SkipPlans.credits(plan, film)!!
        assertFalse(credits.sure)
        assertFalse(EndCredits.settles(credits, film))
        assertTrue(EndCredits.settles(credits.copy(sure = true), film))
        // Without dialogue its mark is taken, and the panel steps aside for the scene
        val ending = EndCredits.ending(film, credits, plan.scene, null, film = true)!!
        assertEquals(s(6300), ending.startMs)
        assertEquals(listOf(Span(s(6450), s(6500))), ending.scenes)
        // The last line 3 minutes before it: the dialogue decides
        val lines = listOf(Span(s(6000), s(6110)))
        assertEquals(EndCredits.Source.DIALOGUE, EndCredits.ending(film, credits, plan.scene, lines, film = true)!!.source)
        // A minute after the last line: the mark
        assertEquals(s(6300), EndCredits.ending(film, credits, plan.scene, listOf(Span(s(6100), s(6240))), film = true)!!.startMs)
        // A sure mark whatever the dialogue says
        assertEquals(EndCredits.Source.MARK, EndCredits.ending(film, credits.copy(sure = true), null, lines, film = true)!!.source)
    }

    @Test
    fun skipsLandOnASureEndAndASecondBeforeAProbableOne() {
        val sure = Segment(INTRO, s(60), s(150), true, THEINTRODB)
        val probable = sure.copy(sure = false)
        assertEquals(s(150), SkipPlans.landing(sure, episode))
        assertEquals(s(149), SkipPlans.landing(probable, episode))
        assertEquals(episode - 2_000, SkipPlans.landing(Segment(OUTRO, s(1400), episode, true, THEINTRODB), episode))
        // Past a probable mark's last second already: its end, never back
        assertEquals(s(150), SkipPlans.landing(probable, episode, positionMs = 149_500))
        // No button for that last second
        assertEquals(probable, SkipPlans.skippable(listOf(probable), s(100), episode))
        assertNull(SkipPlans.skippable(listOf(probable), 149_500, episode))
        assertEquals(sure, SkipPlans.skippable(listOf(sure), 149_500, episode))
    }

    @Test
    fun theCardCountsDownWhereNoSceneCanFollowTheCredits() {
        // No credits mark: Vesper's own card, 30 s before the end, counts as it always has
        assertEquals(episode - 30_000, SkipPlans.cardAt(SkipPlan(), episode))
        assertTrue(SkipPlans.counts(SkipPlan(), episode))
        // Probable credits to the end: the card comes at them and counts down; the title is not watched by them
        val probable = SkipPlans.plan(listOf(Segment(OUTRO, s(1320), s(1440), false, INTRODB)), episode)
        assertEquals(s(1320), SkipPlans.cardAt(probable, episode))
        assertTrue(SkipPlans.counts(probable, episode))
        assertNull(SkipPlans.watchedFrom(probable, episode))
        // 20 s of picture after them at most: no room for a scene
        assertTrue(SkipPlans.counts(SkipPlans.plan(listOf(Segment(OUTRO, s(1320), s(1420), false, ANISKIP)), episode), episode))
        // More (an anime's ending, then its epilogue): the card only says what comes, and the episode plays to its end
        val ending = SkipPlans.plan(listOf(Segment(OUTRO, s(1260), s(1350), false, ANISKIP)), episode)
        assertEquals(s(1260), SkipPlans.cardAt(ending, episode))
        assertFalse(SkipPlans.counts(ending, episode))
        // The series' guess says nothing of what follows it
        assertFalse(SkipPlans.counts(SkipPlans.plan(listOf(Segment(OUTRO, s(1350), episode, false, SERIES)), episode), episode))
        val sure = SkipPlans.plan(listOf(Segment(OUTRO, s(1320), s(1440), true, THEINTRODB)), episode)
        assertTrue(SkipPlans.counts(sure, episode))
        assertEquals(s(1320), SkipPlans.watchedFrom(sure, episode))
        // Credits more than 5 minutes before the end do not count down, sure or probable
        val special = s(5400)
        assertFalse(SkipPlans.counts(SkipPlans.plan(listOf(Segment(OUTRO, s(4800), special, true, THEINTRODB)), special), special))
        assertFalse(SkipPlans.counts(SkipPlans.plan(listOf(Segment(OUTRO, s(4800), special, false, THEINTRODB)), special), special))
    }

    @Test
    fun probableCreditsInTwoPiecesCountAtTheSecondWhenItRunsToTheEnd() {
        // A scene between the pieces: the card waits for the second, which runs to the end
        val pieces = SkipPlans.plan(listOf(Segment(OUTRO, s(1280), s(1340), false, THEINTRODB),
            Segment(OUTRO, s(1400), episode, false, THEINTRODB)), episode)
        assertEquals(s(1400), SkipPlans.cardAt(pieces, episode))
        assertTrue(SkipPlans.counts(pieces, episode))
        // The second piece a minute short of the end: what follows it may be a scene too
        val short = SkipPlans.plan(listOf(Segment(OUTRO, s(1280), s(1340), false, THEINTRODB),
            Segment(OUTRO, s(1360), s(1380), false, THEINTRODB)), episode)
        assertEquals(s(1360), SkipPlans.cardAt(short, episode))
        assertFalse(SkipPlans.counts(short, episode))
    }

    @Test
    fun aFilesChaptersAreSureFromThreeChapters() {
        val parts = listOf(Segment(INTRO, s(90), s(180)), Segment(OUTRO, s(1300), s(1440)))
        val full = SkipPlans.of(mapOf(CHAPTERS to Answer(FOUND, SkipPlans.chaptersKept(parts, 5))), episode)
        assertEquals(parts, full.segments)
        val two = SkipPlans.of(mapOf(CHAPTERS to Answer(FOUND, SkipPlans.chaptersKept(parts, 2))), episode)
        assertEquals(parts.map { it.copy(sure = false) }, two.segments)
    }

    @Test
    fun theSeriesOtherEpisodesGuessTheCreditsWhenTheyAgree() {
        assertEquals(Segment(OUTRO, episode - s(92), episode, false, SERIES), SkipPlans.fromSeries(listOf(s(94), s(90), s(92)), episode))
        assertNull(SkipPlans.fromSeries(listOf(s(90), s(100)), episode))
        assertNull(SkipPlans.fromSeries(listOf(s(90)), episode))
    }

    @Test
    fun onlySureMarksSkipByThemselvesButTheBingesOwnSource() {
        fun way(kind: SegmentKind, sure: Boolean, confirmed: Boolean = false, intro: IntroMode = IntroMode.BINGE,
                recap: RecapMode = RecapMode.RECENT) = SkipRules.way(kind, intro, recap, true, true, sure, confirmed)
        assertEquals(SkipWay.ALONE, way(INTRO, sure = true))
        assertEquals(SkipWay.ASK, way(INTRO, sure = false))
        // Saltar intro pressed on this source's mark: its probable intros skip too while the binge lasts
        assertEquals(SkipWay.ALONE, way(INTRO, sure = false, confirmed = true))
        assertEquals(SkipWay.ASK, way(INTRO, sure = false, confirmed = true, intro = IntroMode.ALONE))
        assertEquals(SkipWay.ALONE, way(INTRO, sure = true, intro = IntroMode.ALONE))
        assertEquals(SkipWay.ALONE, way(RECAP, sure = true))
        assertEquals(SkipWay.ASK, way(RECAP, sure = false))
        assertEquals(SkipWay.ASK, way(RECAP, sure = false, recap = RecapMode.ALONE))
        // As before for the chapters' marks, which are sure by default
        assertEquals(SkipWay.ALONE, SkipRules.way(INTRO, IntroMode.BINGE, RecapMode.RECENT, binge = true, afterRecent = false))
    }

    @Test
    fun creditsFoundAfterTheStartCountTheTitleWatched() {
        val offered = mutableListOf<PlayReport>()
        val reporter = PlayReporter(offer = { offered += it }, clock = { 0L }, newSession = { "play" })
        val id = UUID.nameUUIDFromBytes("an invented episode".toByteArray())
        reporter.begin(ReportedTitle(id, "source", episode * 10_000, null))
        reporter.playing(Moment(0, episode, false, 1, -1))
        // The look-up's sure credits come later; another title's are dropped
        reporter.credits(id, s(1320))
        reporter.credits(UUID.nameUUIDFromBytes("another".toByteArray()), null)
        reporter.end(Moment(s(1350), episode, false, 1, -1), failed = false)
        assertEquals(episode * 10_000, offered.last().positionTicks)
    }
}
