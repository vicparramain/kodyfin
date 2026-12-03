package com.kodyfin.home.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val stock = HomeRedirect.STOCK_LAUNCHER
    private val home = "com.google.android.apps.tv.launcherx.home.HomeActivity"
    private val dashboard = "com.google.android.apps.tv.launcherx.dashboard.DashboardActivity"
    private val kodi = "org.xbmc.kodi"

    private fun redirect() = HomeRedirect(stockHome = setOf(home))

    @Test
    fun googleTvsHomeGivesWayToKodyfin() {
        val r = redirect()
        assertTrue(r.onWindow(stock, home, 100_000).redirect)
        // Its dashboard (settings, profiles) and other apps stay
        val panel = r.onWindow(stock, dashboard, 101_000)
        assertFalse(panel.redirect)
        assertTrue(panel.reason.contains("panel"))
        assertFalse(r.onWindow("com.netflix.ninja", "com.netflix.ninja.MainActivity", 102_000).redirect)
        assertFalse(r.onWindow(null, null, 103_000).redirect)
    }

    @Test
    fun theAssistantsResultsStayUntilHome() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        assertFalse(r.onWindow(HomeRedirect.ASSISTANT, "AssistantWindow", 101_000).redirect)
        val results = r.onWindow(stock, home, 105_000)
        assertFalse(results.redirect)
        assertTrue(results.reason.contains("results"))
        // Scrolling the results, long after: still the results
        assertFalse(r.onStockActivity(200_000).redirect)
        assertFalse(r.onWindow(stock, home, 210_000).redirect)
        // Home: Kodyfin, at once
        assertTrue(r.onHomeKey(220_000).redirect)
        r.onWindow(kodi, "org.xbmc.kodi.Main", 221_000)
        r.complete(221_900)
        assertTrue(r.onWindow(stock, home, 300_000).redirect)
    }

    @Test
    fun theExceptionIsOnlyForResultsThatFollowTheAssistant() {
        val r = redirect()
        r.onAssist(100_000)
        assertTrue("too late to be its results", r.onWindow(stock, home, 120_000).redirect)
        val other = redirect()
        other.onWindow(HomeRedirect.ASSISTANT, "AssistantWindow", 100_000)
        other.onWindow("com.netflix.ninja", "Main", 102_000) // "abre Netflix": the person moved on
        assertTrue(other.onWindow(stock, home, 104_000).redirect)
        val link = redirect()
        assertFalse(link.onWindow(stock, "com.google.android.apps.tv.launcherx.gateway.LauncherDeepLink", 100_000).redirect)
        assertFalse(link.onWindow(stock, home, 101_000).redirect)
    }

    @Test
    fun onePressIsOnePressWhateverReportsIt() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 99_000)
        // closeSystemDialogs to the cover's window first: the press begins before Google TV's home
        assertTrue(r.onHomeKey(100_000).redirect)
        assertTrue(r.inFlight(100_010))
        // Google TV's own Home launch, then the broadcast 130 ms after its window: the same press
        assertEquals(HomeRedirect.Action.RERAISE, r.onWindow(stock, home, 100_200).action)
        assertEquals(HomeRedirect.Action.SKIP, r.onHomeKey(100_330).action)
        assertEquals(HomeRedirect.Action.SKIP, r.onStockActivity(100_400).action)
        // Back over Kodi during the press: still the press, however long it takes
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_600)
        assertEquals(HomeRedirect.Action.RERAISE, r.onWindow(stock, home, 100_800).action)
        r.onWindow(kodi, "org.xbmc.kodi.Main", 101_000)
        assertTrue(r.inFlight(101_700))
        r.complete(101_800)
        assertFalse(r.inFlight(101_810))
        // Back by itself just after the cover went: a short press of its own begins (a late re-raise)
        assertEquals(HomeRedirect.Action.RERAISE, r.onWindow(stock, home, 103_000).action)
        assertTrue(r.inFlight(103_010))
        r.onWindow(kodi, "org.xbmc.kodi.Main", 103_300)
        r.complete(104_200)
        // A real Home press, even within the guard: a new press at once
        assertTrue(r.onHomeKey(105_000).redirect)
        r.complete(106_500)
        // Long after: Google TV's home window alone begins a press
        assertTrue(r.onWindow(stock, home, 120_000).redirect)
    }

    @Test
    fun googleTvsHomeStillOnShowWithNoWindowEvent() {
        val r = redirect()
        assertTrue(r.onWindow(stock, home, 100_000).redirect)
        assertEquals("Kodyfin is on its way", HomeRedirect.Action.SKIP, r.onStockActivity(101_000).action)
        // The press gave up (its cap) with Google TV's home still in front: a late re-raise, then a press
        r.complete(103_000)
        assertEquals(HomeRedirect.Action.RERAISE, r.onStockActivity(104_000).action)
        r.complete(105_000)
        assertTrue(r.onStockActivity(109_000).redirect)
    }

    @Test
    fun homeOverAnyAppBeginsThePressAtOnce() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        assertEquals(Front.KODI, r.frontNow)
        assertTrue("over Kodi: Google TV's home is on its way", r.onHomeKey(101_000).redirect)
        r.complete(102_000)
        r.onWindow("com.netflix.ninja", "Main", 110_000)
        assertEquals(Front.OTHER, r.frontNow)
        assertTrue(r.onHomeKey(111_000).redirect)
        r.complete(112_000)
        r.onWindow(stock, dashboard, 120_000)
        assertEquals(Front.STOCK_PANEL, r.frontNow)
        assertTrue(r.onHomeKey(121_000).redirect)
        // Home brings launcherx's home over its panel, with no window of its own to come
        assertEquals(Front.STOCK_HOME, r.frontNow)
    }

    @Test
    fun aPressEndedByAnotherAppLeavesNoGuard() {
        val r = redirect()
        assertTrue(r.onHomeKey(100_000).redirect)
        r.onWindow("com.netflix.ninja", "Main", 100_300)
        r.complete(100_350, guard = false)
        assertTrue("a press of its own, with Inicio", r.onWindow(stock, home, 101_000).redirect)
    }

    @Test
    fun theHomeKeyThroughTheFilter() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        assertTrue(r.onHomeKeyReleased(101_000, heldMs = 120, longPressMs = 400, canceled = false).redirect)
        r.complete(102_000)
        // A long press is Google TV's own; a canceled key nothing
        assertEquals(HomeRedirect.Action.SKIP, r.onHomeKeyReleased(110_000, 650, 400, false).action)
        assertEquals(HomeRedirect.Action.SKIP, r.onHomeKeyReleased(111_000, 100, 400, true).action)
        // Over a screensaver Home only ends it, and Kodi under it stays as it was
        r.onDreamStarted()
        assertTrue(r.dreaming)
        assertEquals(HomeRedirect.Action.SKIP, r.onHomeKeyReleased(112_000, 100, 400, false).action)
        assertFalse(r.onDreamStopped(112_100).redirect)
        assertFalse(r.dreaming)
        assertTrue(r.onHomeKeyReleased(113_000, 100, 400, false).redirect)
    }

    @Test
    fun windowsOverTheAppInFrontDoNotChangeIt() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        r.onWindow("com.android.systemui", "VolumeDialog", 101_000)
        r.onWindow(HomeRedirect.OWN, "com.kodyfin.home.HomeActivity", 102_000)
        assertEquals(kodi, r.front)
        assertTrue(r.isNeutral(HomeRedirect.OWN))
        assertFalse(r.onDreamStopped(103_000).redirect)
        r.onWindow(stock, home, 200_000)
        r.complete(201_000)
        assertTrue(r.onDreamStopped(300_000).redirect)
    }

    @Test
    fun aPressNeverCompletedStopsCountingAfterItsBackstop() {
        val r = HomeRedirect(stockHome = setOf(home), pressMaxMs = 40_000)
        assertTrue(r.onHomeKey(100_000).redirect)
        assertTrue(r.inFlight(139_000))
        assertFalse(r.inFlight(140_000))
    }

    @Test
    fun twoPressesThatGaveUpPauseTheRedirectButNotHome() {
        val r = redirect()
        assertTrue(r.onWindow(stock, home, 100_000).redirect)
        r.complete(104_000, gaveUp = true) // Kodi never stayed: the cap
        assertEquals(HomeRedirect.Action.RERAISE, r.onWindow(stock, home, 104_500).action)
        r.complete(108_500, gaveUp = true) // again: no more covers by themselves for a minute
        assertTrue(r.paused(108_600))
        val alone = r.onWindow(stock, home, 109_000)
        assertFalse(alone.redirect)
        assertTrue(alone.reason.contains("paused"))
        assertFalse(r.onStockActivity(120_000).redirect)
        // Home itself still begins a press
        assertTrue(r.onHomeKey(130_000).redirect)
        r.complete(131_000)
        assertTrue("after the pause", r.onWindow(stock, home, 170_000).redirect)
        // One give-up between good presses pauses nothing
        r.complete(171_000, gaveUp = true)
        assertTrue(r.onHomeKey(180_000).redirect)
        r.complete(181_000)
        assertTrue(r.onWindow(stock, home, 190_000).redirect)
        r.complete(194_000, gaveUp = true)
        assertFalse(r.paused(194_100))
    }

    private val frame = "android.widget.FrameLayout"
    private val kodiAlone = listOf(ScreenWindow(kodi, application = true, active = true))

    /** Home inside Kodyfin's key filter is on (RedirectService.kodiInFront). */
    private fun kodiInFront(r: HomeRedirect, now: Long) = r.frontNow == Front.KODI && !r.dreaming && !r.inFlight(now)

    @Test
    fun launcherxsLateEventAfterKodiCameBackGivesWayToTheScreen() {
        // The TV, 2 December 2026: a press over Kodi, then launcherx's FrameLayout 45 ms after the cover went
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        assertTrue(kodiInFront(r, 100_100))
        assertTrue(r.onHomeKey(100_400).redirect)
        assertEquals(HomeRedirect.Action.RERAISE, r.onWindow(stock, home, 100_625).action)
        r.onWindow(kodi, "org.xbmc.kodi.Main", 101_100)
        r.complete(101_900)
        assertTrue(kodiInFront(r, 101_910))
        // As a window it leaves one of launcherx's panels in front, and Kodi sends nothing more
        assertEquals(HomeRedirect.Action.SKIP, r.onWindow(stock, frame, 101_945).action)
        assertTrue(r.panelInFront)
        assertFalse("the key filter went off: the next Home took the cover's path", kodiInFront(r, 102_000))
        // Its home still going, over Kodi's window: not yet
        r.onScreen(listOf(ScreenWindow(stock, application = true, active = false), ScreenWindow(kodi, true, true)), 102_095)
        assertEquals(Front.STOCK_PANEL, r.frontNow)
        // Then Kodi's window alone, active (the cover's overlay beside it, its app not read)
        val back = r.onScreen(kodiAlone + ScreenWindow(null, application = false, active = false), 102_545)
        assertEquals(HomeRedirect.Action.SKIP, back.action)
        assertEquals(Front.KODI, r.frontNow)
        assertTrue("Home inside Kodyfin again", kodiInFront(r, 102_600))
        // Read again later, nothing changes
        r.onScreen(kodiAlone, 103_000)
        assertEquals(Front.KODI, r.frontNow)
    }

    @Test
    fun aPaneThatWentBringsNothingToTheFront() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        // Google TV's home hidden as Kodi comes back: its panes go
        assertEquals(HomeRedirect.Action.SKIP, r.onWindow(stock, frame, 100_045, paneGone = true).action)
        assertTrue(kodiInFront(r, 100_050))
        // The Assistant's pane going arms nothing: Google TV's home later is a press, not its results
        r.onWindow(HomeRedirect.ASSISTANT, frame, 101_000, paneGone = true)
        assertEquals(Front.KODI, r.frontNow)
        assertTrue(r.onWindow(stock, home, 102_000).redirect)
        // During the press a pane gone is no Google TV's home over Kodi, nor another app
        assertEquals(HomeRedirect.Action.SKIP, r.onWindow(stock, frame, 102_100, paneGone = true).action)
        assertEquals(HomeRedirect.Action.SKIP, r.onWindow("com.netflix.ninja", frame, 102_200, paneGone = true).action)
        assertEquals(Front.STOCK_HOME, r.frontNow)
        assertTrue(r.inFlight(102_300))
    }

    @Test
    fun aLauncherxPanelTrulyOverKodiStaysUntilItGoes() {
        val r = redirect()
        r.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        r.onWindow(stock, dashboard, 101_000)
        assertEquals(Front.STOCK_PANEL, r.frontNow)
        // Its window on screen, active or not (an overlay of launcherx's over Kodi's active window too)
        r.onScreen(listOf(ScreenWindow(stock, true, true), ScreenWindow(kodi, true, false)), 101_150)
        r.onScreen(listOf(ScreenWindow(stock, false, false), ScreenWindow(kodi, true, true)), 101_600)
        // An application window whose app cannot be read could be launcherx's; nothing read, nothing active
        r.onScreen(listOf(ScreenWindow(null, true, false), ScreenWindow(kodi, true, true)), 102_500)
        r.onScreen(emptyList(), 105_000)
        r.onScreen(listOf(ScreenWindow(kodi, true, false)), 105_100)
        assertEquals(Front.STOCK_PANEL, r.frontNow)
        assertFalse(kodiInFront(r, 105_200))
        // Back closes it: Kodi's window alone, active, with no event of Kodi's
        r.onScreen(kodiAlone, 110_000)
        assertTrue(kodiInFront(r, 110_010))
    }

    @Test
    fun theScreenLeavesTheAssistantOtherAppsAndTheScreensaverAlone() {
        // The Assistant's results on their way through launcherx's deep link: they stay
        val voice = redirect()
        voice.onWindow(kodi, "org.xbmc.kodi.Main", 100_000)
        voice.onWindow(stock, "com.google.android.apps.tv.launcherx.gateway.LauncherDeepLink", 101_000)
        voice.onScreen(kodiAlone, 101_150)
        assertEquals(Front.STOCK_PANEL, voice.frontNow)
        val results = voice.onWindow(stock, home, 102_000)
        assertFalse(results.redirect)
        assertTrue(results.reason.contains("results"))
        // Another app's window active: it comes to the front with a window event of its own
        val other = redirect()
        other.onWindow(stock, dashboard, 100_000)
        other.onScreen(listOf(ScreenWindow("com.netflix.ninja", true, true)), 100_150)
        assertEquals(Front.STOCK_PANEL, other.frontNow)
        // A screensaver on show; after it, Kodi's window alone
        val dream = redirect()
        dream.onWindow(stock, dashboard, 100_000)
        dream.onDreamStarted()
        dream.onScreen(kodiAlone, 100_150)
        assertEquals(Front.STOCK_PANEL, dream.frontNow)
        assertFalse(dream.onDreamStopped(200_000).redirect)
        dream.onScreen(kodiAlone, 200_150)
        assertEquals(Front.KODI, dream.frontNow)
        // Google TV's home itself in front: its press brings Kodi, which says so with its own window event
        val stockHome = redirect()
        assertTrue(stockHome.onWindow(stock, home, 100_000).redirect)
        stockHome.onScreen(kodiAlone, 100_150)
        assertEquals(Front.STOCK_HOME, stockHome.frontNow)
    }

    @Test
    fun theGuardLetsHomeBePressedButNotLoopForever() {
        val guard = LaunchGuard(maxStarts = 5, windowMs = 20_000)
        var starts = emptyList<Long>()
        for (t in listOf(0L, 3_000, 6_000, 9_000, 12_000)) {
            assertTrue(guard.allowed(starts, t))
            starts = guard.record(starts, t)
        }
        assertFalse(guard.allowed(starts, 13_000)) // the fifth start in 20 s: the fallback instead
        assertTrue(guard.allowed(starts, 40_000)) // later on, Kodi again
        // A redirect and its recheck a second apart count once
        assertEquals(listOf(50_000L), guard.record(guard.record(emptyList(), 50_000), 51_000))
    }
}
