package com.kodyfin.home.kodi

import org.junit.Assert.assertEquals
import org.junit.Test

/** kodyfin.palette's theme names and colours, as the overlay draws them. */
class KodyfinLookTest {
    private fun hex(colour: Int) = "%08X".format(colour)

    @Test
    fun theHouseholdsLavender() {
        val look = KodyfinLook.of("Lavender")
        assertEquals("dark" to "lavender", look.mode to look.accent)
        assertEquals("FF0A0B0E", hex(look.ground))
        assertEquals("FFF4F5F7", hex(look.text))
        assertEquals("FFB49CFF", hex(look.accentColour))
    }

    @Test
    fun everyModeAndTheDefault() {
        assertEquals("dark" to "mint", KodyfinLook.of("SKINDEFAULT").let { it.mode to it.accent })
        assertEquals("FF5EE6B8", hex(KodyfinLook.of(null).accentColour))
        val black = KodyfinLook.of("Coral on black")
        assertEquals("FF000000", hex(black.ground))
        assertEquals("FFFF8A70", hex(black.accentColour))
        val light = KodyfinLook.of("amber ON WHITE.xml")
        assertEquals("light" to "amber", light.mode to light.accent)
        assertEquals("FFEDEFF3", hex(light.ground))
        assertEquals("FF111318", hex(light.text))
        assertEquals("FFB17A04", hex(light.accentColour))
        assertEquals("dark" to "mint", KodyfinLook.of("Something else").let { it.mode to it.accent })
    }
}
