package com.vesper.tv

import com.vesper.tv.apps.HomeCheck
import com.vesper.tv.apps.HomeCheck.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The start's check that Google TV stayed off once Vesper is the home (docs/launcher.md), on the computer. */
class HomeCheckTest {
    @Test
    fun beforeTheSwitchNothingIsSaid() {
        assertNull(HomeCheck.verdict(home = false, launcherx = true, setupwraith = true))
        assertNull(HomeCheck.verdict(home = false, launcherx = false, setupwraith = true))
    }

    @Test
    fun bothOffIsAsItShouldBe() {
        assertNull(HomeCheck.verdict(home = true, launcherx = false, setupwraith = false))
        assertNull(HomeCheck.verdict(home = true, launcherx = null, setupwraith = null))
    }

    @Test
    fun setupwraithBackWithoutTheLauncherIsTheDangerousOne() {
        assertEquals(Problem.SETUP_BACK, HomeCheck.verdict(home = true, launcherx = false, setupwraith = true))
        assertEquals(Problem.SETUP_BACK, HomeCheck.verdict(home = true, launcherx = null, setupwraith = true))
    }

    @Test
    fun theLauncherBackIsTold() {
        assertEquals(Problem.LAUNCHER_BACK, HomeCheck.verdict(home = true, launcherx = true, setupwraith = false))
        assertEquals(Problem.LAUNCHER_BACK, HomeCheck.verdict(home = true, launcherx = true, setupwraith = true))
    }
}
