package com.vesper.tv

import com.vesper.tv.player.LogoShown
import com.vesper.tv.player.LogoVerdicts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerLogoTest {
    private val logo = "https://pictures.invalid/logo.png"

    @Test
    fun aLogoShowsOnlyOnceItIsKnownNotToBeDark() {
        assertEquals(LogoShown.NAME, LogoVerdicts.shown(null, null))
        // Nothing while it is read: a dark logo never flashes before the name
        assertEquals(LogoShown.WAIT, LogoVerdicts.shown(logo, null))
        assertEquals(LogoShown.NAME, LogoVerdicts.shown(logo, true))
        assertEquals(LogoShown.PICTURE, LogoVerdicts.shown(logo, false))
    }

    @Test
    fun theVerdictsKeepTheNewestPictures() {
        val first = "https://pictures.invalid/first.png"
        LogoVerdicts.note(first, true)
        assertEquals(true, LogoVerdicts.verdict(first))
        repeat(LogoVerdicts.KEEP) { LogoVerdicts.note("https://pictures.invalid/$it.png", false) }
        assertNull(LogoVerdicts.verdict(first))
        assertEquals(false, LogoVerdicts.verdict("https://pictures.invalid/${LogoVerdicts.KEEP - 1}.png"))
    }
}
