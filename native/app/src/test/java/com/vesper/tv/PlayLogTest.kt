package com.vesper.tv

import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.ReportKind
import com.vesper.tv.resumen.LoggedPlay
import com.vesper.tv.resumen.PlayLogFile
import com.vesper.tv.resumen.PlayWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** Tu resumen's play log: the reports folded into plays, and the file. Every id and time here is invented. */
class PlayLogTest {
    private val film = UUID(0, 41)
    private val episode = UUID(0, 42)
    private var now = 0L
    private val wallStart = 1_796_000_000_000L
    private val watch = PlayWatch(clock = { now }, wall = { wallStart + now })

    private fun report(kind: ReportKind, item: UUID = film, session: String = "s1", paused: Boolean = false) =
        PlayReport(kind, item, null, session, 0L, paused = paused)

    /** Reports every 10 s for [seconds] while it plays, as PlayReporter sends them. */
    private fun plays(seconds: Long, session: String = "s1", item: UUID = film) {
        repeat((seconds / 10).toInt()) {
            now += 10_000L
            assertNull(watch.heard(report(ReportKind.PROGRESS, item, session)))
        }
    }

    @Test
    fun aPlayIsWhatWasWatchedWithoutItsPauses() {
        assertNull(watch.heard(report(ReportKind.START)))
        plays(600)
        now += 2_000L
        watch.heard(report(ReportKind.PROGRESS, paused = true)) // the pause: 2 s more, then nothing
        repeat(5) {
            now += 60_000L
            watch.heard(report(ReportKind.PROGRESS, paused = true))
        }
        now += 30_000L
        watch.heard(report(ReportKind.PROGRESS)) // playing again
        plays(300)
        now += 4_000L
        val play = watch.heard(report(ReportKind.STOPPED))!!
        assertEquals(film, play.id)
        assertEquals((wallStart) / 1000, play.start)
        assertEquals((wallStart + now) / 1000, play.stop)
        assertEquals(15.1, play.minutes, 1e-9) // 600 + 2 + 300 + 4 s
    }

    @Test
    fun aPeekIsNoPlayAndAStalledThreadAddsLittle() {
        watch.heard(report(ReportKind.START))
        plays(50)
        assertNull(watch.heard(report(ReportKind.STOPPED)))
        watch.heard(report(ReportKind.START, episode, "s2"))
        now += 600_000L // ten minutes with no report: 15 s at most
        watch.heard(report(ReportKind.PROGRESS, episode, "s2"))
        plays(60, "s2", episode)
        assertEquals(1.3, watch.heard(report(ReportKind.STOPPED, episode, "s2"))!!.minutes, 1e-9)
        assertNull(watch.heard(report(ReportKind.STOPPED, episode, "s2"))) // its Stopped once
    }

    @Test
    fun kodyfinsLinesAreReadAndTheSamePlayIsKeptOnce() {
        val text = """
            {"id": "0000000000000000000000000000002a", "start": 1796100000, "stop": 1796102400, "minutes": 38.5}
            {"id": "00000000-0000-0000-0000-000000000029", "start": 1796000000, "stop": 1796006000, "minutes": 97.0}
            {"id": "0000000000000000000000000000002a", "start": 17961
            not json
        """.trimIndent()
        val read = PlayLogFile.read(text)
        assertEquals(listOf(LoggedPlay(film, 1_796_000_000, 1_796_006_000, 97.0), LoggedPlay(episode, 1_796_100_000, 1_796_102_400, 38.5)),
            read)
        assertEquals(2, PlayLogFile.count(text))
        assertNull(PlayLogFile.count("{\"mylist\": true}"))
        assertEquals(0, PlayLogFile.count(""))
        assertEquals(read, PlayLogFile.read(PlayLogFile.write(read)))
        val again = PlayLogFile.merged(read, read + LoggedPlay(film, 1_796_200_000, 1_796_206_000, 90.0), now = 1_796_300_000)
        assertEquals(3, again.size)
        // A year and more later the oldest go
        val later = PlayLogFile.merged(again, emptyList(), now = 1_796_000_000 + PlayLogFile.KEEP_DAYS * 86_400L + 50_000)
        assertEquals(listOf(1_796_100_000L, 1_796_200_000L), later.map { it.start })
    }
}
