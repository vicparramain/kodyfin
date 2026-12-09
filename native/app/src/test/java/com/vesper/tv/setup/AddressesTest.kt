package com.vesper.tv.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jellyfin's address as the household gives it, and the addresses tried for it (invented hosts). */
class AddressesTest {
    @Test
    fun aNameAloneTriesHttpsThenJellyfinsPortThenPlainHttp() {
        assertEquals(listOf("https://jellyfin.example.org", "http://jellyfin.example.org:8096", "http://jellyfin.example.org"),
            Addresses.candidates("jellyfin.example.org"))
        assertEquals(listOf("https://media.example.net/jellyfin", "http://media.example.net:8096/jellyfin",
            "http://media.example.net/jellyfin"), Addresses.candidates(" media.example.net/jellyfin/ "))
    }

    @Test
    fun aPortGivenIsKept() {
        assertEquals(listOf("https://192.168.1.50:8920", "http://192.168.1.50:8920"), Addresses.candidates("192.168.1.50:8920"))
        assertEquals(listOf("https://[fd00::5]:8096", "http://[fd00::5]:8096"), Addresses.candidates("[fd00::5]:8096"))
        assertEquals(listOf("https://[fd00::5]", "http://[fd00::5]:8096", "http://[fd00::5]"), Addresses.candidates("[fd00::5]"))
    }

    @Test
    fun aSchemeGivenIsTheOnlyTry() {
        assertEquals(listOf("http://192.168.1.50:8096"), Addresses.candidates("http://192.168.1.50:8096/"))
        assertEquals(listOf("https://media.example.net/jellyfin"), Addresses.candidates("HTTPS://media.example.net/jellyfin/"))
    }

    @Test
    fun whatCannotBeAnAddressTriesNothing() {
        for (input in listOf("", "   ", "jelly fin.example.org", "ftp://media.example.net", "http://alba:secreto@media.example.net",
                "https://media.example.net/?x=1", "https://media.example.net/#top", "media.example.net\u0007", "x".repeat(600))) {
            assertEquals(input, emptyList<String>(), Addresses.candidates(input))
        }
    }

    @Test
    fun theBaseIsWhereThePublicInfoCameFrom() {
        assertEquals("https://media.example.net/jellyfin", Addresses.baseOf("https://media.example.net/jellyfin/System/Info/Public"))
        assertEquals("http://192.168.1.50:8096", Addresses.baseOf("http://192.168.1.50:8096/System/Info/Public"))
        assertEquals("https://media.example.net", Addresses.baseOf("https://media.example.net/system/info/public"))
        assertNull(Addresses.baseOf("https://media.example.net/web/index.html"))
        assertNull(Addresses.baseOf("not an address"))
    }

    @Test
    fun theScreensShowTheHostAlone() {
        assertEquals("media.example.net", Addresses.hostOf("https://media.example.net/jellyfin"))
        assertEquals("192.168.1.50", Addresses.hostOf("http://192.168.1.50:8096"))
        assertTrue(Addresses.plain("http://192.168.1.50:8096"))
        assertFalse(Addresses.plain("https://media.example.net"))
    }
}
