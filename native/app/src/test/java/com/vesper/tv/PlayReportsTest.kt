package com.vesper.tv

import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.jellyfin.PlayState
import com.vesper.tv.player.Moment
import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.PlayReporter
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.ReportKind
import com.vesper.tv.player.ReportQueue
import com.vesper.tv.player.ReportRules
import com.vesper.tv.player.ReportedTitle
import com.vesper.tv.player.StreamIndexes
import com.vesper.tv.player.StreamIndexes.PlayerTrack
import com.vesper.tv.player.StreamIndexes.ServerTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executor

/**
 * Vesper's playback reports to Jellyfin, on the computer: the player, the clock and the server are fakes, and nothing
 * leaves the computer. Every id, address and title here is made up.
 */
class PlayReportsTest {
    companion object {
        init {
            // The SDK logs through kotlin-logging, which looks for slf4j (none here) unless told otherwise, as VesperApp does
            System.setProperty("kotlin-logging-to-android-native", "true")
        }
    }

    private val film = UUID.fromString("0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0")
    private val episode = UUID.fromString("1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    private val next = UUID.fromString("2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e")

    // ----- a play's reports, as the player makes them ------------------------------------------------------------

    /** A reporter whose reports are kept, its clock set by hand, its plays named play1, play2... */
    private class Plays {
        var now = 0L
        val offered = mutableListOf<PlayReport>()
        private var made = 0
        val reporter = PlayReporter(offer = { offered += it }, clock = { now }, newSession = { "play${++made}" })
    }

    private fun at(seconds: Long, paused: Boolean = false, audio: Int? = 1, subtitle: Int? = -1, lengthS: Long = 6_000) =
        Moment(seconds * 1000, lengthS * 1000, paused, audio, subtitle)

    private fun title(id: UUID = film, runtimeS: Long = 6_000, creditsS: Long? = null) =
        ReportedTitle(id, id.toString().replace("-", ""), runtimeS * 10_000_000, creditsS?.let { it * 1000 })

    @Test
    fun aPlayStartsAsItFirstPlaysSaysItsChangesAndStopsOnce() {
        val plays = Plays()
        val reporter = plays.reporter
        reporter.begin(title())
        // Before it plays, nothing: a file that never plays counts no play
        reporter.tick(at(300))
        reporter.changed(at(300, paused = true), "pause")
        assertTrue(plays.offered.isEmpty())
        reporter.playing(at(300))
        // A stall's end plays again: still one Start
        reporter.playing(at(301))
        plays.now = 9_999
        reporter.tick(at(310))
        plays.now = 10_000
        reporter.tick(at(310))
        plays.now = 12_000
        reporter.changed(at(312, paused = true), "pause")
        // While it waits paused, one a minute keeps the play alive
        plays.now = 40_000
        reporter.tick(at(312, paused = true))
        plays.now = 72_000
        reporter.tick(at(312, paused = true))
        plays.now = 73_000
        reporter.changed(at(312), "resume")
        plays.now = 75_000
        reporter.changed(at(900), "seek")
        // The same tracks say nothing; the subtitles turned on do
        reporter.tracks(at(900))
        reporter.tracks(at(900, subtitle = 4))
        plays.now = 80_000
        reporter.end(at(905), failed = false)
        // Once, and nothing of the play after it
        reporter.end(at(905), failed = false)
        reporter.tick(at(906))
        reporter.changed(at(906), "seek")
        reporter.tracks(at(906, subtitle = 5))

        assertEquals(listOf("start", "tick", "pause", "tick", "resume", "seek", "tracks", "stopped"), plays.offered.map { it.why })
        assertEquals(listOf(ReportKind.START) + List(6) { ReportKind.PROGRESS } + ReportKind.STOPPED, plays.offered.map { it.kind })
        assertTrue(plays.offered.all { it.itemId == film && it.playSessionId == "play1" && it.mediaSourceId == "0f1e2d3c4b5a49788796a5b4c3d2e1f0" })
        val start = plays.offered[0]
        assertEquals(3_000_000_000L, start.positionTicks)
        assertFalse(start.paused)
        assertEquals(1, start.audioStreamIndex)
        assertEquals(-1, start.subtitleStreamIndex)
        assertTrue(plays.offered[2].paused)
        assertEquals(3_120_000_000L, plays.offered[2].positionTicks)
        assertFalse(plays.offered[4].paused)
        assertEquals(4, plays.offered[6].subtitleStreamIndex)
        val stopped = plays.offered.last()
        assertEquals(9_050_000_000L, stopped.positionTicks)
        assertFalse(stopped.failed)
    }

    @Test
    fun theNextEpisodeStopsTheOneBeforeAndStartsAPlayOfItsOwn() {
        val plays = Plays()
        val reporter = plays.reporter
        reporter.begin(title(episode, runtimeS = 1_440, creditsS = 1_350))
        reporter.playing(at(0, lengthS = 1_440))
        // The card's count during the credits: the next one plays in the same player
        reporter.end(at(1_360, lengthS = 1_440), failed = false)
        reporter.begin(title(next, runtimeS = 1_420))
        reporter.playing(at(0, lengthS = 1_420))

        assertEquals(listOf(ReportKind.START to episode, ReportKind.STOPPED to episode, ReportKind.START to next),
            plays.offered.map { it.kind to it.itemId })
        assertEquals(listOf("play1", "play1", "play2"), plays.offered.map { it.playSessionId })
        // Past its credits the episode ended at its end, so Jellyfin marks it watched
        assertEquals(1_440L * 10_000_000, plays.offered[1].positionTicks)
    }

    @Test
    fun aPlayThatBrokeStopsFailedAndOneThatNeverPlayedSaysNothing() {
        val plays = Plays()
        val reporter = plays.reporter
        reporter.begin(title())
        reporter.end(at(0), failed = true)
        assertTrue(plays.offered.isEmpty())

        reporter.begin(title())
        reporter.playing(at(10))
        reporter.end(at(20), failed = true)
        val stopped = plays.offered.last()
        assertEquals(ReportKind.STOPPED, stopped.kind)
        assertTrue(stopped.failed)
        assertTrue(PlayState.stopped(stopped).failed)
    }

    @Test
    fun theActivityStoppingEndsThePlayAndPlayingAgainIsANewOne() {
        val plays = Plays()
        val reporter = plays.reporter
        reporter.begin(title())
        reporter.playing(at(100))
        reporter.end(at(200), failed = false)
        // Back in front, twice over: one play waits, and only playing starts it
        reporter.again()
        reporter.again()
        plays.now = 90_000
        reporter.tick(at(200, paused = true))
        reporter.changed(at(200, paused = true), "pause")
        reporter.playing(at(200))
        reporter.again()
        reporter.playing(at(201))

        assertEquals(listOf(ReportKind.START, ReportKind.STOPPED, ReportKind.START), plays.offered.map { it.kind })
        assertEquals(listOf("play1", "play1", "play2"), plays.offered.map { it.playSessionId })
        // Nothing of a play before any title
        val none = Plays()
        none.reporter.again()
        none.reporter.playing(at(0))
        assertTrue(none.offered.isEmpty())
    }

    @Test
    fun jellyfinCountsTenThousandTicksAMillisecond() {
        assertEquals(0L, ReportRules.ticks(-5))
        assertEquals(10_000L, ReportRules.ticks(1))
        assertEquals(54_000_000_000L, ReportRules.ticks(90 * 60 * 1000L))
    }

    @Test
    fun progressGoesEveryTenSecondsAndEveryMinuteWhilePaused() {
        assertFalse(ReportRules.progressDue(9_999, paused = false))
        assertTrue(ReportRules.progressDue(10_000, paused = false))
        assertFalse(ReportRules.progressDue(59_999, paused = true))
        assertTrue(ReportRules.progressDue(60_000, paused = true))
    }

    @Test
    fun pastItsCreditsATitleEndsAtItsEnd() {
        val withCredits = title(runtimeS = 1_440, creditsS = 1_350)
        assertEquals(ReportRules.ticks(1_349_000), ReportRules.stoppedTicks(withCredits, at(1_349, lengthS = 1_441)))
        assertEquals(1_440L * 10_000_000, ReportRules.stoppedTicks(withCredits, at(1_350, lengthS = 1_441)))
        // No chapter of its credits: where it is (the card's 30 s before the end are past Jellyfin's 90 %)
        assertEquals(ReportRules.ticks(1_420_000), ReportRules.stoppedTicks(title(runtimeS = 1_440), at(1_420, lengthS = 1_441)))
        // No length from Jellyfin: the file's
        assertEquals(ReportRules.ticks(1_441_000),
            ReportRules.stoppedTicks(ReportedTitle(film, null, null, 1_350_000), at(1_400, lengthS = 1_441)))
    }

    // ----- only the app's own plays: the spike's runs leave the household's history alone -----------------------------

    @Test
    fun onlyAPlayOpenedFromAPageIsReported() {
        assertTrue(PlayerArgs.play(film).reports)
        assertTrue(PlayerArgs.play(film, startS = 754).reports)
        // tools/tvspike.py's runs play the household's titles from minute 5 to test the decoders: never reported
        for (case in listOf("hdr", "ass", "dts", "film24", "free", "video", "live")) {
            assertFalse(case, PlayerArgs(film.toString(), case, 300, 60, "mode", "none", "auto", false, null, "canvas").reports)
        }
        // Live TV never, whoever opens it
        assertFalse(PlayerArgs(null, "live", 0, 0, "surface", "osd", "auto", false, "news", "canvas", page = true).reports)
        // The computer's way in never says it, whatever its case
        assertFalse(PlayerArgs.from(android.content.Intent()).reports)
    }

    // ----- the queue: in order, one at a time, off the player's thread ----------------------------------------------

    /** The queue's thread, run by hand. */
    private class Steps : Executor {
        private val waiting = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            waiting.addLast(command)
        }

        fun run() {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }
    }

    /** Jellyfin, made up: what it was sent, a report it holds in flight, failures to come. */
    private class FakeServer {
        val tried = mutableListOf<PlayReport>()
        var hold: CompletableDeferred<Unit>? = null
        var failing = 0
        private var inFlight = 0
        var mostInFlight = 0

        suspend fun send(report: PlayReport) {
            tried += report
            inFlight++
            mostInFlight = maxOf(mostInFlight, inFlight)
            try {
                hold?.await()
                if (failing > 0) {
                    failing--
                    throw SocketTimeoutException("timeout")
                }
            } finally {
                inFlight--
            }
        }

        fun release() {
            val held = hold ?: return
            hold = null
            held.complete(Unit)
        }
    }

    private class Line {
        val steps = Steps()
        val server = FakeServer()
        val pauses = mutableListOf<Long>()
        val queue = ReportQueue(CoroutineScope(steps.asCoroutineDispatcher()), server::send, clock = { 0L },
            pause = { pauses += it })
    }

    private fun report(kind: ReportKind, play: String = "play1", seconds: Long = 0, why: String = kind.label) =
        PlayReport(kind, film, "source", play, ReportRules.ticks(seconds * 1000), why = why)

    @Test
    fun reportsGoInOrderOneAtATimeAndPiledUpProgressFolds() {
        val line = Line()
        line.server.hold = CompletableDeferred()
        line.queue.offer(report(ReportKind.START))
        line.steps.run()
        line.queue.offer(report(ReportKind.PROGRESS, seconds = 10, why = "tick"))
        line.queue.offer(report(ReportKind.PROGRESS, seconds = 12, why = "pause"))
        line.queue.offer(report(ReportKind.PROGRESS, seconds = 20, why = "seek"))
        line.steps.run()
        // Nothing else leaves while the Start is in flight
        assertEquals(1, line.server.tried.size)
        line.server.release()
        line.steps.run()
        assertEquals(listOf("start", "seek"), line.server.tried.map { it.why })
        assertEquals(1, line.server.mostInFlight)
    }

    @Test
    fun progressFoldsOnlyIntoTheSamePlaysProgress() {
        val line = Line()
        line.server.hold = CompletableDeferred()
        line.queue.offer(report(ReportKind.START))
        line.steps.run()
        line.queue.offer(report(ReportKind.PROGRESS, seconds = 10, why = "tick"))
        line.queue.offer(report(ReportKind.STOPPED, seconds = 11))
        line.queue.offer(report(ReportKind.START, play = "play2"))
        line.queue.offer(report(ReportKind.PROGRESS, play = "play2", seconds = 5, why = "pause"))
        line.queue.offer(report(ReportKind.PROGRESS, play = "play2", seconds = 9, why = "seek"))
        line.server.release()
        line.steps.run()
        assertEquals(listOf("play1 start", "play1 tick", "play1 stopped", "play2 start", "play2 seek"),
            line.server.tried.map { "${it.playSessionId} ${it.why}" })
    }

    @Test
    fun aStoppedReportIsTriedOnceMoreAndNeverSentTwice() {
        val line = Line()
        line.queue.offer(report(ReportKind.START))
        line.steps.run()
        line.server.failing = 1
        assertTrue(line.queue.offer(report(ReportKind.STOPPED, seconds = 30)))
        line.steps.run()
        assertEquals(listOf("start", "stopped", "stopped"), line.server.tried.map { it.why })
        assertEquals(listOf(ReportRules.RETRY_MS), line.pauses)
        // The play is over: a second Stopped and anything more of it are refused
        assertFalse(line.queue.offer(report(ReportKind.STOPPED, seconds = 30)))
        assertFalse(line.queue.offer(report(ReportKind.PROGRESS, seconds = 31)))
        line.steps.run()
        assertEquals(3, line.server.tried.size)
    }

    @Test
    fun aStoppedThatFailsTwiceIsLeftAndTheNextPlayGoesOn() {
        val line = Line()
        line.queue.offer(report(ReportKind.START))
        line.steps.run()
        line.server.failing = 2
        line.queue.offer(report(ReportKind.STOPPED, seconds = 30))
        line.queue.offer(report(ReportKind.START, play = "play2"))
        line.steps.run()
        assertEquals(listOf("play1 start", "play1 stopped", "play1 stopped", "play2 start"),
            line.server.tried.map { "${it.playSessionId} ${it.why}" })
    }

    @Test
    fun aStartOrProgressThatFailsIsNotTriedAgain() {
        val line = Line()
        line.server.failing = 2
        line.queue.offer(report(ReportKind.START))
        line.steps.run()
        line.queue.offer(report(ReportKind.PROGRESS, seconds = 10, why = "tick"))
        line.steps.run()
        line.queue.offer(report(ReportKind.PROGRESS, seconds = 20, why = "tick"))
        line.steps.run()
        assertEquals(listOf("start", "tick", "tick"), line.server.tried.map { it.why })
        assertTrue(line.pauses.isEmpty())
    }

    @Test
    fun theLogNamesAFailuresKindsNeverItsMessage() {
        val error = IOException("POST https://media.example.test/Sessions/Playing failed", UnknownHostException("media.example.test"))
        val reason = ReportQueue.reason(error)
        assertEquals("IOException < UnknownHostException", reason)
        assertFalse(reason.contains("example"))
    }

    // ----- Jellyfin's indexes of the tracks that play -------------------------------------------------------------

    @Test
    fun media3sGroupsSayTheirPlaceInTheFile() {
        assertEquals(3, StreamIndexes.orderOf("3"))
        assertEquals(3, StreamIndexes.orderOf("0:3"))
        // A side-loaded file's track is none of the file's streams
        assertNull(StreamIndexes.orderOf("1:0"))
        assertNull(StreamIndexes.orderOf("main"))
    }

    @Test
    fun jellyfinsIndexesFollowTheFilePastAStreamMedia3LeavesOut() {
        // ffprobe's streams: the video (0), Japanese and Spanish audio, teletext, Spanish dialogue and signs, English PGS
        val audio = listOf(ServerTrack(1, "jpn", null, "aac"), ServerTrack(2, "spa", "Castellano", "eac3"))
        val subtitles = listOf(ServerTrack(3, null, null, "dvb_teletext"), ServerTrack(4, "spa", "Completos", "subrip"),
            ServerTrack(5, "spa", "Carteles", "ass"), ServerTrack(6, "eng", null, "PGSSUB"))
        // Media3's groups by their place: no teletext, so the subtitles' places run one short of Jellyfin's indexes
        val heard = listOf(PlayerTrack(1, "ja", null, "audio/mp4a-latm", "mp4a.40.2"),
            PlayerTrack(2, "es", "Castellano", "audio/eac3", null))
        val shown = listOf(PlayerTrack(3, "es", "Completos", "application/x-media3-cues", "application/x-subrip"),
            PlayerTrack(4, "es", "Carteles", "application/x-media3-cues", "text/x-ssa"),
            PlayerTrack(5, "en", null, "application/pgs", null))
        assertEquals(mapOf(1 to 1, 2 to 2), StreamIndexes.align(audio, heard))
        assertEquals(mapOf(3 to 4, 4 to 5, 5 to 6), StreamIndexes.align(subtitles, shown))
        assertEquals(2, StreamIndexes.reported(audio, heard, selected = 2, anySelected = true))
        assertEquals(5, StreamIndexes.reported(subtitles, shown, selected = 4, anySelected = true))
        // Subtitles off (the translation's lines too): none
        assertEquals(-1, StreamIndexes.reported(subtitles, shown, selected = null, anySelected = false))
        // A side-loaded file's track, or one no stream fits: unknown, so Jellyfin keeps no wrong choice
        assertNull(StreamIndexes.reported(subtitles, shown, selected = null, anySelected = true))
        assertNull(StreamIndexes.reported(subtitles, listOf(PlayerTrack(3, "fr", null, "application/x-subrip", null)),
            selected = 3, anySelected = true))
    }

    @Test
    fun formatsMeetByTheirFamily() {
        assertEquals("pgs", StreamIndexes.serverFamily("PGSSUB"))
        assertEquals("pcm", StreamIndexes.serverFamily("pcm_s24le"))
        assertEquals("dts", StreamIndexes.serverFamily("dca"))
        assertEquals("ass", StreamIndexes.playerFamily("application/x-media3-cues", "text/x-ssa"))
        assertEquals("eac3", StreamIndexes.playerFamily("audio/eac3-joc", null))
        assertNull(StreamIndexes.playerFamily("audio/x-made-up", null))
    }

    // ----- the bodies, as the SDK writes them -------------------------------------------------------------------

    private fun fieldsOf(json: JSONObject): Set<String> = json.keys().asSequence().toSet()

    @Test
    fun theBodiesHoldOnlyTheFieldsTheServersDocumentNames() {
        // native/tools/check_routes.py checks these names against the server's OpenAPI document
        val reportFields = setOf("CanSeek", "ItemId", "MediaSourceId", "AudioStreamIndex", "SubtitleStreamIndex", "IsPaused",
            "IsMuted", "PositionTicks", "PlayMethod", "PlaySessionId", "RepeatMode", "PlaybackOrder")
        val stopFields = setOf("ItemId", "MediaSourceId", "PositionTicks", "PlaySessionId", "Failed")
        val start = PlayReport(ReportKind.START, film, "0f1e2d3c4b5a49788796a5b4c3d2e1f0", "play1", 3_000_000_000L,
            audioStreamIndex = 1, subtitleStreamIndex = -1)
        val body = JSONObject(ApiSerializer.encodeRequestBody(PlayState.start(start))!!)
        assertEquals(reportFields, fieldsOf(body))
        assertEquals("DirectPlay", body.getString("PlayMethod"))
        assertEquals("RepeatNone", body.getString("RepeatMode"))
        assertEquals("Default", body.getString("PlaybackOrder"))
        assertEquals(3_000_000_000L, body.getLong("PositionTicks"))
        assertEquals(-1, body.getInt("SubtitleStreamIndex"))
        assertEquals("play1", body.getString("PlaySessionId"))
        assertTrue(body.getBoolean("CanSeek"))
        assertFalse(body.getBoolean("IsMuted"))
        assertFalse(body.getBoolean("IsPaused"))
        // An index that cannot be told stays out
        val progress = JSONObject(ApiSerializer.encodeRequestBody(
            PlayState.progress(start.copy(kind = ReportKind.PROGRESS, paused = true, audioStreamIndex = null)))!!)
        assertEquals(reportFields - "AudioStreamIndex", fieldsOf(progress))
        assertTrue(progress.getBoolean("IsPaused"))
        val stopped = JSONObject(ApiSerializer.encodeRequestBody(
            PlayState.stopped(start.copy(kind = ReportKind.STOPPED, failed = true)))!!)
        assertEquals(stopFields, fieldsOf(stopped))
        assertTrue(stopped.getBoolean("Failed"))
        assertEquals(3_000_000_000L, stopped.getLong("PositionTicks"))
    }

    // ----- the Guard: the reports reach the configured server alone ------------------------------------------------

    private val home = Guard.Home("media.example.test", 8096, "")

    @Test
    fun theGuardLetsThePlaybackReportsReachTheConfiguredServerAlone() {
        for (route in listOf("/Sessions/Playing", "/Sessions/Playing/Progress", "/Sessions/Playing/Stopped")) {
            assertNull(route, Guard.verdict("POST", route, "media.example.test", 8096, null, home))
            assertNull(route, Guard.verdict("POST", route, "MEDIA.example.test", 8096, "", home))
            // Another host or port, a query, another method, no server configured, a read: refused
            assertNotNull(route, Guard.verdict("POST", route, "other.example.test", 8096, null, home))
            assertNotNull(route, Guard.verdict("POST", route, "media.example.test", 443, null, home))
            assertNotNull(route, Guard.verdict("POST", route, "media.example.test", 8096, "api_key=x", home))
            assertNotNull(route, Guard.verdict("PUT", route, "media.example.test", 8096, null, home))
            assertNotNull(route, Guard.verdict("POST", route, "media.example.test", 8096, null, null))
            assertNotNull(route, Guard.verdict("GET", route, "media.example.test", 8096, null, home))
        }
    }

    @Test
    fun everyOtherWriteToTheServerStaysRefused() {
        val id = "0f1e2d3c4b5a49788796a5b4c3d2e1f0"
        for ((method, path) in listOf("POST" to "/Sessions/Playing/Ping", "POST" to "/Sessions/Capabilities",
                "POST" to "/Sessions/Capabilities/Full", "POST" to "/Sessions/Playing/Progress/more",
                "POST" to "/UserItems/$id/UserData", "POST" to "/Users/$id/PlayedItems/$id", "POST" to "/Items/$id/PlaybackInfo",
                "POST" to "/PlayingItems/$id", "POST" to "/socket", "DELETE" to "/Sessions/Playing", "POST" to "/Items/$id")) {
            assertNotNull("$method $path", Guard.verdict(method, path, "media.example.test", 8096, null, home))
        }
    }

    @Test
    fun aServerUnderAPathTakesItsReportsThereAlone() {
        val under = Guard.Home.of("https://media.example.test/jellyfin/")
        assertEquals(Guard.Home("media.example.test", 443, "/jellyfin"), under)
        assertNull(Guard.verdict("POST", "/jellyfin/Sessions/Playing", "media.example.test", 443, null, under))
        assertNotNull(Guard.verdict("POST", "/Sessions/Playing", "media.example.test", 443, null, under))
        assertNotNull(Guard.verdict("POST", "/jellyfinx/Sessions/Playing", "media.example.test", 443, null, under))
        assertEquals(Guard.Home("media.example.test", 8096, ""), Guard.Home.of("http://media.example.test:8096"))
        assertNull(Guard.Home.of(null))
        assertNull(Guard.Home.of("not an address"))
    }

    @Test
    fun theSdksReportsReachTheConfiguredServerThroughTheGuard() {
        val sent = Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder()
            .addInterceptor(Guard { "http://media.example.test:8096" })
            // The server stands in here, as Jellyfin answers a report: nothing leaves the computer
            .addInterceptor { chain ->
                val request = chain.request()
                sent += request.method + " " + request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(204).message("No Content")
                    .body("".toResponseBody()).build()
            }
            .build()
        val factory = OkHttpFactory(client)
        val api = factory.create("http://media.example.test:8096", "t0k3n", ClientInfo("Vesper", "0.0.1"),
            DeviceInfo("d3v1c3", "TV"), HttpClientOptions(), factory)
        runBlocking { for (kind in ReportKind.entries) PlayState.send(api, report(kind)) }
        assertEquals(listOf("POST /Sessions/Playing", "POST /Sessions/Playing/Progress", "POST /Sessions/Playing/Stopped"), sent)
    }

    @Test
    fun theGuardAsksTheConfigWhichServerItIs() {
        var configured: String? = "http://media.example.test:8096"
        val client = OkHttpClient.Builder()
            .addInterceptor(Guard { configured })
            // The server stands in here: nothing leaves the computer
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(204).message("No Content")
                    .body("".toResponseBody()).build()
            }
            .build()
        fun post(url: String): Result<Int> = runCatching {
            client.newCall(Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaType())).build())
                .execute().use { it.code }
        }
        assertEquals(204, post("http://media.example.test:8096/Sessions/Playing").getOrNull())
        assertTrue(post("http://other.example.test:8096/Sessions/Playing").exceptionOrNull() is IOException)
        assertTrue(post("http://media.example.test:8096/Sessions/Playing/Ping").exceptionOrNull() is IOException)
        configured = null
        assertTrue(post("http://media.example.test:8096/Sessions/Playing").exceptionOrNull() is IOException)
    }
}
