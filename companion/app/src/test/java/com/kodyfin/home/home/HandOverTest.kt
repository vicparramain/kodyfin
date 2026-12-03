package com.kodyfin.home.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandOverTest {
    private fun press(source: Signal = Signal.DIALOGS, front: Front = Front.KODI) =
        HandOver(number = 1, startedAt = 0, source = source, front = front, settleMs = 300, stableMs = 800)

    /** What a press did, as RedirectService would carry it out every 10 ms. */
    private class Run(val raises: List<Long>, val doneAt: Long?, val done: HandOver.Step.Done?)

    private fun run(p: HandOver, until: Long, events: Map<Long, (Long) -> Unit> = emptyMap()): Run {
        val raises = mutableListOf<Long>()
        var t = 0L
        while (t <= until) {
            events[t]?.invoke(t)
            when (val step = p.next(t)) {
                HandOver.Step.Raise -> {
                    raises += t
                    p.onRaised(t)
                }
                is HandOver.Step.Done -> return Run(raises, t, step)
                HandOver.Step.Wait -> Unit
            }
            t += 10
        }
        return Run(raises, null, null)
    }

    @Test
    fun oneCoverForTheWholePressThroughReRaises() {
        val p = press()
        p.onKodiRunning(true)
        val run = run(p, 5_000, mapOf(
            20L to { t -> p.onInicio(t, "sent") },
            200L to { t -> p.onStockHome(t) }, // Google TV's own Home launch
            560L to { t -> p.onKodiFront(t) },
            700L to { t -> p.onStockHome(t) }, // back over Kodi: a re-raise, same press
            900L to { t -> p.onKodiFront(t) },
        ))
        assertEquals("Kodi forward after the settle, then again after the re-raise", listOf(500L, 850L), run.raises)
        assertEquals("the cover goes once, when Kodi stayed 800 ms", 1_700L, run.doneAt)
        assertTrue(run.done!!.reason.contains("stayed"))
        assertTrue(run.done.guard)
        assertEquals(1, p.reraises)
        assertEquals(2, p.asks)
    }

    @Test
    fun neverOverBeforeInicioWasDealtWith() {
        val p = press(Signal.WINDOW, Front.STOCK_HOME)
        p.onKodiRunning(true)
        val run = run(p, 5_000, mapOf(
            400L to { t -> p.onKodiFront(t) },
            2_000L to { t -> p.onInicio(t, "already on Inicio") },
        ))
        assertEquals(listOf(300L), run.raises)
        assertEquals(2_000L, run.doneAt)
    }

    @Test
    fun anEarlySignWaitsForGoogleTvsHomeToComeAndGo() {
        // Home over Kodi and no home window ever: Kodi stayed, but only once the launch had its time
        val p = press()
        p.onKodiRunning(true)
        val run = run(p, 5_000, mapOf(30L to { t -> p.onInicio(t, "sent") }))
        assertTrue("Kodi is in front: never asked", run.raises.isEmpty())
        assertEquals(HandOver.LAUNCH_WAIT_MS, run.doneAt)
        // Home over another app: Kodi forward once the launch's time is up
        val other = press(Signal.BROADCAST, Front.OTHER)
        other.onKodiRunning(true)
        val late = run(other, 5_000, mapOf(
            30L to { t -> other.onInicio(t, "sent") },
            1_600L to { t -> other.onKodiFront(t) },
        ))
        assertEquals(listOf(HandOver.LAUNCH_WAIT_MS), late.raises)
        assertEquals(2_400L, late.doneAt)
    }

    @Test
    fun googleTvsHomeAlreadyInFrontGetsKodiAfterTheSettle() {
        val p = press(Signal.KEY, Front.STOCK_HOME)
        p.onKodiRunning(true)
        p.onInicio(0, "sent")
        val run = run(p, 5_000, mapOf(400L to { t -> p.onKodiFront(t) }))
        assertEquals(listOf(300L), run.raises)
        assertEquals(1_200L, run.doneAt)
    }

    @Test
    fun kodiIsAskedAgainWhileItDoesNotCome() {
        val p = press(Signal.WINDOW, Front.STOCK_HOME)
        p.onKodiRunning(true)
        p.onInicio(0, "sent")
        val run = run(p, 5_000, mapOf(1_750L to { t -> p.onKodiFront(t) }))
        assertEquals(listOf(300L, 1_000L, 1_700L), run.raises)
        assertEquals(2_550L, run.doneAt)
    }

    @Test
    fun kodiIsAskedOnlyOnceItIsKnownToRun() {
        val p = press(Signal.WINDOW, Front.STOCK_HOME)
        val run = run(p, 5_000, mapOf(
            450L to { _ -> p.onKodiRunning(true) },
            500L to { t -> p.onKodiFront(t) },
            510L to { t -> p.onInicio(t, "sent") },
        ))
        assertEquals(listOf(450L), run.raises)
        assertEquals(1_300L, run.doneAt)
    }

    @Test
    fun aColdKodiIsNeverAskedAndHasLonger() {
        val p = press(Signal.WINDOW, Front.STOCK_HOME)
        p.coldStart()
        assertEquals(HandOver.COLD_CAP_MS, p.capMs)
        val run = run(p, 40_000, mapOf(
            5_000L to { t -> p.onKodiFront(t) }, // Kodi's Splash, then its Main
            9_000L to { t -> p.onInicio(t, "sent") }, // KodiCommandService, once Kodi answered
        ))
        assertTrue(run.raises.isEmpty())
        assertEquals(9_000L, run.doneAt)
        assertEquals(true, p.kodiRunning)
    }

    @Test
    fun anotherAppTheAssistantOrTheFallbackEndThePressAtOnce() {
        for (end in listOf<(HandOver, Long) -> Unit>(
            { p, t -> p.onOtherApp(t, "com.netflix.ninja") },
            { p, t -> p.onAssistant(t) },
            { p, t -> p.onFallback(t) },
        )) {
            val p = press()
            p.onKodiRunning(true)
            val run = run(p, 5_000, mapOf(200L to { t -> p.onStockHome(t) }, 400L to { t -> end(p, t) }))
            assertEquals(400L, run.doneAt)
            assertFalse("no late re-raise after another app's turn", run.done!!.guard)
        }
    }

    @Test
    fun theCapEndsAStuckPress() {
        val p = press(Signal.WINDOW, Front.STOCK_HOME)
        p.onKodiRunning(true)
        p.onInicio(0, "sent")
        val run = run(p, 10_000)
        assertEquals(HandOver.WARM_CAP_MS, run.doneAt)
        assertTrue(run.done!!.reason.contains("cap"))
        assertTrue(run.done.gaveUp)
    }

    @Test
    fun aLateReRaiseBringsKodiBackSoonerAndKeepsInicio() {
        val p = press(Signal.LATE, Front.STOCK_HOME)
        p.onKodiRunning(true)
        p.onInicio(0, "kept")
        val run = run(p, 5_000, mapOf(250L to { t -> p.onKodiFront(t) }))
        assertEquals(listOf(HandOver.RERAISE_SETTLE_MS), run.raises)
        assertEquals(1_050L, run.doneAt)
    }

    @Test
    fun aLateReRaiseThatWasARealPressWaitsForItsInicio() {
        val p = press(Signal.LATE, Front.STOCK_HOME)
        p.onKodiRunning(true)
        p.onInicio(0, "kept")
        val run = run(p, 5_000, mapOf(
            100L to { t -> p.signal(Signal.BROADCAST, t); p.upgrade(t) },
            250L to { t -> p.onKodiFront(t) },
            1_200L to { t -> p.onInicio(t, "sent") },
        ))
        assertTrue(p.upgraded)
        assertEquals(1_200L, run.doneAt)
    }

    @Test
    fun theSummarySaysEverySignAndWhen() {
        val p = press()
        p.onKodiRunning(true)
        p.path = "running"
        p.signal(Signal.BROADCAST, 140)
        p.signal(Signal.BROADCAST, 400) // only its first arrival counts
        run(p, 5_000, mapOf(
            10L to { t -> p.onCoverDrawn(t) },
            20L to { t -> p.onInicio(t, "sent") },
            200L to { t -> p.signal(Signal.WINDOW, t); p.onStockHome(t) },
            560L to { t -> p.onKodiFront(t) },
        ))
        val line = p.summary(1_360, "Kodi stayed in front 800 ms", 200, "off")
        assertTrue(line, line.startsWith("#1 [closeSystemDialogs]"))
        assertTrue(line, line.contains("signs: closeSystemDialogs +0, homekey broadcast +140, Google TV's home window +200; " +
            "cover drawn +10 ms; Google TV's home +200 ms (1)"))
        assertTrue(line, line.contains("Kodi running, asked +500 ms (1), in front +560 ms"))
        assertTrue(line, line.contains("cover down +1360 ms (Kodi stayed in front 800 ms)"))
        assertTrue(line, line.contains("trail: Google TV's home +200, Kodi asked +500, Kodi +560"))
    }

    @Test
    fun keyDelaysSayHowLongKeysTookToReachTheFilter() {
        val delays = KeyDelays(size = 100)
        assertTrue(delays.summary().contains("no key"))
        for (ms in 1L..100L) delays.note(ms)
        delays.note(-3) // a clock oddity counts as nothing
        val line = delays.summary()
        assertEquals(101L, delays.count)
        assertTrue(line, line.contains("101 keys"))
        assertTrue(line, line.contains("max 100 ms"))
        assertNotNull(Regex("p95 (\\d+) ms").find(line))
    }
}
