package com.vesper.tv.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** The device Jellyfin sees: its id from Android's (the same after a reinstall) and its name. Invented ids. */
class IdentityTest {
    @Test
    fun theIdIsAHashOfAndroidsAndTheSameEachTime() {
        val id = Identity.deviceId("a1b2c3d4e5f60718")!!
        assertEquals(32, id.length)
        assertTrue(id.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(id, Identity.deviceId(" a1b2c3d4e5f60718 "))
        val digest = MessageDigest.getInstance("SHA-256").digest("vesper:a1b2c3d4e5f60718".toByteArray())
        assertEquals(digest.take(16).joinToString("") { "%02x".format(it) }, id)
        // Never Android's id itself, and another device's is another
        assertNotEquals("a1b2c3d4e5f60718", id)
        assertNotEquals(id, Identity.deviceId("a1b2c3d4e5f60719"))
    }

    @Test
    fun noIdWithoutAndroidsOwn() {
        assertNull(Identity.deviceId(null))
        assertNull(Identity.deviceId(""))
        assertNull(Identity.deviceId("9774d56d682e549c"))
    }

    @Test
    fun theNameIsTheTvsElseItsModel() {
        assertEquals("Salón", Identity.deviceName("Salón", "Google TV Streamer"))
        assertEquals("Google TV Streamer", Identity.deviceName("  ", "Google TV Streamer"))
        assertEquals("Google TV", Identity.deviceName(null, null))
        assertEquals("Salón", Identity.deviceName("Sal\u0000ón\n", null))
        assertEquals(64, Identity.deviceName("x".repeat(100), null).length)
    }
}
