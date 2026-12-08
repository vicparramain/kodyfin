package com.vesper.tv

import com.vesper.tv.bench.FrameSample
import com.vesper.tv.bench.FrameSummary
import com.vesper.tv.bench.Plan
import com.vesper.tv.dev.Config
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.player.DisplayModes
import com.vesper.tv.player.ModeInfo
import com.vesper.tv.ui.Blur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The spike's pure logic, on the computer: no device, no server. Every value here is made up. */
class SpikeLogicTest {

    // ----- the guard: reads, and no write without the configured server (PlayReportsTest) -----------

    @Test
    fun theGuardLetsReadsThroughAndRefusesWritesWithNoServerConfigured() {
        assertNull(Guard.verdict("GET", "/Items"))
        assertNull(Guard.verdict("GET", "/Videos/0f1e2d3c/stream"))
        assertNull(Guard.verdict("HEAD", "/Items/0f1e2d3c/Images/Primary"))
        assertNotNull(Guard.verdict("POST", "/Items/0f1e2d3c/PlaybackInfo"))
        assertNotNull(Guard.verdict("DELETE", "/UserItems/0f1e2d3c/Rating"))
        assertNotNull(Guard.verdict("POST", "/Sessions/Playing"))
    }

    @Test
    fun theGuardRefusesPlaybackReportsMarksAndSocketsEvenAsReads() {
        for (path in listOf("/Sessions/Playing/Progress", "/Sessions/Playing/Stopped", "/UserPlayedItems/0f1e2d3c",
                "/UserFavoriteItems/0f1e2d3c", "/UserItems/0f1e2d3c/UserData", "/socket", "/Sessions/Capabilities/Full")) {
            assertNotNull(path, Guard.verdict("GET", path))
        }
    }

    // ----- the config the computer writes ---------------------------------------------------------

    @Test
    fun aConfigNeedsTheServerTheTokenAndTheDevice() {
        val config = Config.parse("""{"server":"https://jellyfin.example.org/","token":"t0k","deviceId":"d3v"}""")!!
        assertEquals("https://jellyfin.example.org", config.server)
        assertEquals("kodyfin-dev", config.client)
        assertEquals("kodyfin dev computer", config.device)
        assertEquals("0.1.0", config.version)
        assertFalse("never printed whole", config.toString().contains("t0k") || config.toString().contains("example"))
        assertNull(Config.parse("""{"server":"https://jellyfin.example.org","deviceId":"d3v"}"""))
        assertNull(Config.parse("""{"server":"ftp://jellyfin.example.org","token":"t","deviceId":"d"}"""))
        assertNull(Config.parse("not json"))
    }

    // ----- frame timings ---------------------------------------------------------------------------

    private fun frames(vararg totalsMs: Double, gapAfter: Int = -1): List<FrameSample> {
        var vsync = 0L
        return totalsMs.mapIndexed { index, ms ->
            vsync += if (index == gapAfter + 1 && gapAfter >= 0) 100_000_000L else 16_666_667L
            FrameSample(vsync, (ms * 1e6).toLong(), 16_666_667L, (ms * 0.6e6).toLong(), (ms * 0.3e6).toLong(), (ms * 0.2e6).toLong())
        }
    }

    @Test
    fun theSummaryCountsSlowFramesAndMissedVsyncs() {
        val summary = FrameSummary(frames(8.0, 9.0, 10.0, 12.0, 20.0, 40.0, 60.0, 9.0, 8.0, 7.0, gapAfter = 5), 16_666_667L)
        val json = summary.toJson()
        assertEquals(10, json.getInt("frames"))
        assertEquals(3, json.getInt("janky")) // 20, 40 and 60 ms past a 16.7 ms deadline
        assertEquals(2, json.getInt("over_33"))
        assertEquals(1, json.getInt("over_50"))
        assertEquals(1, json.getInt("gaps"))
        assertEquals(1, json.getInt("gaps_over_50"))
        assertEquals(60.0, json.getDouble("total_max"), 0.01)
        assertEquals(9.0, json.getDouble("total_p50"), 0.01)
    }

    @Test
    fun percentilesAreNearestRank() {
        val sorted = (1L..100L).toList()
        assertEquals(50L, FrameSummary.percentile(sorted, 50.0))
        assertEquals(95L, FrameSummary.percentile(sorted, 95.0))
        assertEquals(100L, FrameSummary.percentile(sorted, 100.0))
        assertEquals(0L, FrameSummary.percentile(emptyList(), 50.0))
    }

    // ----- the display's mode for a frame rate -------------------------------------------------------

    private val modes = listOf(
        ModeInfo(1, 3840, 2160, 60f), ModeInfo(2, 3840, 2160, 59.94006f), ModeInfo(3, 3840, 2160, 50f),
        ModeInfo(4, 3840, 2160, 30f), ModeInfo(5, 3840, 2160, 25f), ModeInfo(6, 3840, 2160, 24f),
        ModeInfo(7, 3840, 2160, 23.976025f), ModeInfo(8, 1920, 1080, 23.976025f), ModeInfo(9, 1920, 1080, 60f),
    )

    @Test
    fun filmsGetTheirOwnRateAtTheSameSize() {
        val current = modes[0]
        assertEquals(7, DisplayModes.choose(modes, current, 23.976025f)?.id)
        assertEquals(6, DisplayModes.choose(modes, current, 24f)?.id)
        assertEquals("PAL at 50 Hz, not 25", 3, DisplayModes.choose(modes, current, 25f)?.id)
    }

    @Test
    fun aRateThatAlreadyFitsKeepsTheModeAndNoResync() {
        assertNull(DisplayModes.choose(modes, modes[0], 30f)) // 60 Hz shows 30 fps evenly
        assertNull(DisplayModes.choose(modes, modes[2], 25f)) // 50 Hz shows 25 fps evenly
        assertNull(DisplayModes.choose(modes, modes[0], 0f))
        assertEquals(2, DisplayModes.choose(modes, modes[0], 29.97003f)?.id) // NTSC wants 59.94, not 60
    }

    @Test
    fun twentyFourAndTwentyThreeNineSevenSixAreToldApart() {
        assertFalse(DisplayModes.isMultiple(24f, 23.976025f))
        assertTrue(DisplayModes.isMultiple(47.95205f, 23.976025f))
        assertTrue(DisplayModes.isMultiple(59.94006f, 29.97003f))
        assertFalse(DisplayModes.isMultiple(60f, 29.97003f))
    }

    // ----- the autopilot's plans ------------------------------------------------------------------------

    @Test
    fun plansParseWithTheirDefaults() {
        val plan = Plan.parse("walk:rows:120:tap", rows = 5)!!
        assertEquals(120L, plan.intervalMs)
        assertFalse(plan.hold)
        assertEquals(5 * 25 + 5, plan.keys.size)
        assertTrue(Plan.parse("walk:column:50:hold", rows = 5)!!.hold)
        assertEquals(30L, Plan.parse("walk:osd:1:tap")!!.intervalMs)
        assertNull(Plan.parse("walk:nowhere:120:tap"))
        assertNull(Plan.parse("run"))
    }

    // ----- the CPU blur -----------------------------------------------------------------------------------

    @Test
    fun theBlurKeepsAFlatPictureFlatAndSpreadsAPoint() {
        val flat = IntArray(16 * 12) { 0xFF336699.toInt() }
        assertTrue(Blur.boxBlur3(flat, 16, 12, 2).all { it == 0xFF336699.toInt() })
        val point = IntArray(21 * 21) { 0xFF000000.toInt() }
        for (y in 9..11) for (x in 9..11) point[y * 21 + x] = 0xFFFFFFFF.toInt()
        val out = Blur.boxBlur3(point, 21, 21, 2)
        val centre = out[10 * 21 + 10] and 0xFF
        val near = out[10 * 21 + 12] and 0xFF
        assertTrue("the centre dims", centre in 1..254)
        assertTrue("its light spreads", near in 1 until centre + 1)
        assertEquals(0xFF, out[0] ushr 24)
    }
}
