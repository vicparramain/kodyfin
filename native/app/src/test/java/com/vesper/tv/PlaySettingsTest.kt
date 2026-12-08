package com.vesper.tv

import com.vesper.tv.player.AudioMark
import com.vesper.tv.player.Delays
import com.vesper.tv.player.EndedEpisode
import com.vesper.tv.player.IntroMode
import com.vesper.tv.player.RecapMode
import com.vesper.tv.player.Segment
import com.vesper.tv.player.SegmentKind
import com.vesper.tv.player.SeriesChoice
import com.vesper.tv.player.SeriesMemory
import com.vesper.tv.player.SkipRules
import com.vesper.tv.player.SkipWay
import com.vesper.tv.player.SubtitleColor
import com.vesper.tv.player.SubtitleEdge
import com.vesper.tv.player.SubtitleLook
import com.vesper.tv.player.SubtitleMark
import com.vesper.tv.player.SubtitleMode
import com.vesper.tv.player.SubtitlePick
import com.vesper.tv.player.SubtitlePlace
import com.vesper.tv.player.SubtitleSize
import com.vesper.tv.player.TrackInfo
import com.vesper.tv.player.TrackRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ajustes › Reproducción on the computer: the tracks each choice finds, a series' memory and the skips' rules. */
class PlaySettingsTest {
    private val fullEs = TrackInfo("es", null)
    private val forcedEs = TrackInfo("spa", "Castellano [Forzados]")
    private val english = TrackInfo("en", null)
    private val forcedEn = TrackInfo("en", "Signs", forcedFlag = true)

    @Test
    fun audioFollowsTheLanguageChosenWhereTheFileHasIt() {
        val audios = listOf(TrackInfo("ja", null, 2), TrackInfo("es", "Comentarios del director", 2), TrackInfo(null, "Castellano", 6),
            TrackInfo("en", "English AD", 2), TrackInfo("en", null, 6))
        // Original leaves the file's own
        assertNull(TrackRules.audioFor(null, audios))
        // A commentary is passed over; a title's words name the language
        assertEquals(2, TrackRules.audioFor("es", audios))
        assertEquals(4, TrackRules.audioFor("en", audios))
        assertEquals(0, TrackRules.audioFor("ja", audios))
        // Only a description in that language: it rather than nothing
        assertEquals(0, TrackRules.audioFor("en", listOf(TrackInfo("en", "Audiodescripción"), TrackInfo("ja", null))))
        // None in it: the file's own
        assertNull(TrackRules.audioFor("fr", audios))
    }

    @Test
    fun subtitlesFollowTheModeChosen() {
        val texts = listOf(forcedEs, english, fullEs, forcedEn)
        val japanese = TrackInfo("ja", null)
        val spanish = TrackInfo("es", null)
        // The rule: Spanish with audio in another language, only the forced ones with Spanish audio
        assertEquals(2, TrackRules.subtitleFor(SubtitleMode.RULE, japanese, texts))
        assertEquals(0, TrackRules.subtitleFor(SubtitleMode.RULE, spanish, texts))
        // Solo forzados: the Spanish forced ones, else the audio language's
        assertEquals(0, TrackRules.subtitleFor(SubtitleMode.FORCED, japanese, texts))
        assertEquals(1, TrackRules.subtitleFor(SubtitleMode.FORCED, TrackInfo("en", null), listOf(english, forcedEn)))
        assertNull(TrackRules.subtitleFor(SubtitleMode.FORCED, japanese, listOf(english, fullEs)))
        // Español siempre: a full Spanish track with Spanish audio too, else the forced one
        assertEquals(2, TrackRules.subtitleFor(SubtitleMode.ALWAYS, spanish, texts))
        assertEquals(0, TrackRules.subtitleFor(SubtitleMode.ALWAYS, spanish, listOf(forcedEs, english)))
        assertNull(TrackRules.subtitleFor(SubtitleMode.ALWAYS, japanese, listOf(english, forcedEn)))
        // Ninguno: none, not even the forced ones
        assertNull(TrackRules.subtitleFor(SubtitleMode.NONE, japanese, texts))
    }

    @Test
    fun aSeriesFindsItsAudioByLanguageThenTitleThenLayout() {
        val audios = listOf(TrackInfo("ja", "Japonés", 2, "audio/aac"), TrackInfo("es", "Castellano", 6, "audio/ac3"),
            TrackInfo("es", "Latino", 2, "audio/aac"))
        assertEquals(2, SeriesMemory.audioIn(AudioMark("es", "Latino", 2, "audio/aac", 2, 3), audios))
        // Another title: the same layout and format
        assertEquals(1, SeriesMemory.audioIn(AudioMark("es", "Spanish 5.1", 6, "audio/ac3", 0, 2), audios))
        assertEquals(0, SeriesMemory.audioIn(AudioMark("ja", null, 6, null, 0, 3), audios))
        assertNull(SeriesMemory.audioIn(AudioMark("en", null, 2, null, 0, 3), audios))
        // Without a language, by its place where the episode has as many tracks
        val unnamed = listOf(TrackInfo(null, null, 2), TrackInfo(null, null, 2))
        assertEquals(1, SeriesMemory.audioIn(AudioMark(null, null, 2, null, 1, 2), unnamed))
        assertNull(SeriesMemory.audioIn(AudioMark(null, null, 2, null, 1, 3), unnamed))
    }

    @Test
    fun aSeriesFindsItsSubtitlesByLanguageAndKind() {
        val texts = listOf(forcedEs, english, fullEs)
        assertEquals(SubtitlePick.Off, SeriesMemory.subtitleIn(SubtitleMark(true, null, false), texts))
        assertEquals(SubtitlePick.Track(1), SeriesMemory.subtitleIn(SubtitleMark(false, "en", false), texts))
        assertEquals(SubtitlePick.Track(0), SeriesMemory.subtitleIn(SubtitleMark(false, "es", true), texts))
        // None like them: the settings decide
        assertNull(SeriesMemory.subtitleIn(SubtitleMark(false, "en", true), texts))
        // The translation: a full Spanish track first, else the translation again
        assertEquals(SubtitlePick.Track(2), SeriesMemory.subtitleIn(SubtitleMark(false, "es", false, ai = true), texts))
        assertEquals(SubtitlePick.Ai, SeriesMemory.subtitleIn(SubtitleMark(false, "es", false, ai = true), listOf(forcedEs, english)))
    }

    @Test
    fun theSeriesMemoryIsKeptAndPruned() {
        val one = SeriesChoice(AudioMark("ja", null, 2, "audio/aac", 0, 2), SubtitleMark(false, "es", false, ai = true), 1_000L)
        val two = SeriesChoice(null, SubtitleMark(true, null, false), 2_000L)
        val read = SeriesMemory.read(SeriesMemory.write(mapOf("a" to one, "b" to two)))
        assertEquals(mapOf("a" to one, "b" to two), read)
        assertEquals(emptyMap<String, SeriesChoice>(), SeriesMemory.read("not json"))
        // A pick changes its part and keeps the other
        val changed = SeriesMemory.put(read, "b") { SeriesChoice(AudioMark("es", null, 6, null, 1, 2), it?.subtitles, 3_000L) }
        assertEquals(SubtitleMark(true, null, false), changed.getValue("b").subtitles)
        assertEquals("es", changed.getValue("b").audio?.language)
        // The newest are kept
        var many = emptyMap<String, SeriesChoice>()
        for (i in 0 until SeriesMemory.KEEP + 5) many = SeriesMemory.put(many, "s$i") { SeriesChoice(null, null, i.toLong()) }
        assertEquals(SeriesMemory.KEEP, many.size)
        assertFalse("s0" in many)
        assertTrue("s${SeriesMemory.KEEP + 4}" in many)
    }

    @Test
    fun delaysStepAsKodisAndSayTheirSign() {
        assertEquals("0 s", Delays.spoken(0, ','))
        assertEquals("+0,2 s", Delays.spoken(200, ','))
        assertEquals("−0,075 s", Delays.spoken(-75, ','))
        assertEquals("+1 s", Delays.spoken(1_000, ','))
        assertEquals("+10 s", Delays.spoken(10_000, ','))
        assertEquals("+1.5 s", Delays.spoken(1_500, '.'))
        // Kodi's steps, within 10 s either way
        assertEquals(25, Delays.step(0, Delays.AUDIO_STEP_MS))
        assertEquals(-100, Delays.step(0, -Delays.SUBTITLE_STEP_MS))
        assertEquals(Delays.MAX_MS, Delays.step(9_990, Delays.SUBTITLE_STEP_MS))
        assertEquals(-Delays.MAX_MS, Delays.step(-Delays.MAX_MS, -Delays.AUDIO_STEP_MS))
    }

    @Test
    fun aSeriesKeepsItsDelays() {
        val choice = SeriesChoice(null, null, 5L, audioDelayMs = -75, subtitleDelayMs = 1_200)
        assertEquals(choice, SeriesMemory.read(SeriesMemory.write(mapOf("x" to choice))).getValue("x"))
        // A pick of a track keeps them
        val picked = SeriesMemory.put(mapOf("x" to choice), "x") { (it ?: SeriesChoice(null, null, 6L)).copy(subtitles = SubtitleMark(true, null, false), savedMs = 6L) }
        assertEquals(-75, picked.getValue("x").audioDelayMs)
        assertEquals(1_200, picked.getValue("x").subtitleDelayMs)
    }

    @Test
    fun skipsGoAsAjustesSay() {
        fun intro(mode: IntroMode, binge: Boolean) = SkipRules.way(SegmentKind.INTRO, mode, RecapMode.ASK, binge, false)
        fun recap(mode: RecapMode, recent: Boolean) = SkipRules.way(SegmentKind.RECAP, IntroMode.ASK, mode, false, recent)
        assertEquals(SkipWay.ASK, intro(IntroMode.BINGE, binge = false))
        assertEquals(SkipWay.ALONE, intro(IntroMode.BINGE, binge = true))
        assertEquals(SkipWay.ASK, intro(IntroMode.ASK, binge = true))
        assertEquals(SkipWay.ALONE, intro(IntroMode.ALONE, binge = false))
        assertEquals(SkipWay.NONE, intro(IntroMode.QUIET, binge = true))
        assertEquals(SkipWay.ASK, recap(RecapMode.RECENT, recent = false))
        assertEquals(SkipWay.ALONE, recap(RecapMode.RECENT, recent = true))
        assertEquals(SkipWay.ASK, recap(RecapMode.ASK, recent = true))
        assertEquals(SkipWay.ALONE, recap(RecapMode.ALONE, recent = false))
        assertEquals(SkipWay.NONE, recap(RecapMode.QUIET, recent = true))
        // The credits are the card's, never a skip
        assertEquals(SkipWay.NONE, SkipRules.way(SegmentKind.OUTRO, IntroMode.ALONE, RecapMode.ALONE, true, true))
    }

    @Test
    fun theBingeLastsSixHoursAndTheRecapFollowsTheEpisodeBefore() {
        val hour = 3_600_000L
        val now = 100 * hour
        assertFalse(SkipRules.binge(null, now))
        assertTrue(SkipRules.binge(now - 5 * hour, now))
        assertFalse(SkipRules.binge(now - 6 * hour, now))
        val before = EndedEpisode(2, 4, now - hour)
        assertTrue(SkipRules.afterRecent(before, 2, 5, now))
        // Another episode, an unknown one, or too long ago
        assertFalse(SkipRules.afterRecent(before, 2, 6, now))
        assertFalse(SkipRules.afterRecent(before, null, 5, now))
        assertFalse(SkipRules.afterRecent(before.copy(atMs = now - 13 * hour), 2, 5, now))
        // A season's first after the one before's last
        assertTrue(SkipRules.afterRecent(EndedEpisode(1, 10, now - hour), 2, 1, now))
        assertFalse(SkipRules.afterRecent(EndedEpisode(1, 10, now - hour), 3, 1, now))
    }

    @Test
    fun whatFollowsAtOnceGoesInTheSameJump() {
        val recap = Segment(SegmentKind.RECAP, 0L, 60_000L)
        val intro = Segment(SegmentKind.INTRO, 60_500L, 150_000L)
        val later = Segment(SegmentKind.INTRO, 400_000L, 480_000L)
        val all = listOf(recap, intro, later)
        assertEquals(listOf(recap, intro), SkipRules.chain(recap, all) { true })
        // The intro only asks: the jump ends at the recap's end
        assertEquals(listOf(recap), SkipRules.chain(recap, all) { it.kind != SegmentKind.INTRO })
    }

    @Test
    fun theSubtitlesLookAsKodyfinsUntilChosen() {
        val look = SubtitleLook()
        assertEquals(SubtitleSize.NORMAL, look.size)
        assertEquals(SubtitleColor.WHITE, look.color)
        assertEquals(SubtitleEdge.OUTLINE, look.edge)
        // 44 px for 1080p, Media3's 8 % over the picture's foot, libass's own sizes
        assertEquals(44f, look.px(1080), 0f)
        assertEquals(88f, look.px(2160), 0f)
        assertEquals(.08f, look.place.bottom, 0f)
        assertEquals(1f, look.assScale, 0f)
    }

    @Test
    fun aSizeIsItsPixelsAt1080pAndLibassGrowsAlike() {
        assertEquals(36f, SubtitleLook(size = SubtitleSize.SMALL).px(1080), 0f)
        assertEquals(52f, SubtitleLook(size = SubtitleSize.LARGE).px(1080), 0f)
        assertEquals(60f, SubtitleLook(size = SubtitleSize.HUGE).px(1080), 0f)
        assertEquals(52f / 44f, SubtitleLook(size = SubtitleSize.LARGE).assScale, 1e-6f)
    }

    @Test
    fun higherRaisesPicturesAtTheFootAndLeavesSignsAtTheTop() {
        val higher = SubtitleLook(place = SubtitlePlace.HIGHER)
        // A PGS line at the foot rises as far as the text does: 8 % of the picture
        assertEquals(.77f, higher.raised(.85f, .1f), 1e-6f)
        // A sign at the top stays where the file puts it
        assertEquals(.05f, higher.raised(.05f, .1f), 0f)
        // Never above the picture's top
        assertEquals(0f, higher.raised(.05f, .6f), 0f)
        // Normal moves nothing
        assertEquals(.85f, SubtitleLook().raised(.85f, .1f), 0f)
    }
}
