package com.vesper.tv.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Jellyfin's answers to its discovery ("Who is JellyfinServer?" on UDP 7359), invented. */
class ServerFinderTest {
    private val id = "0f3c1a2b4d5e6f708192a3b4c5d6e7f8"

    @Test
    fun readsJellyfinsAnswer() {
        val found = ServerFinder.parse("""{"Address":"http://192.168.1.50:8096","Id":"$id","Name":"Jellyfin de casa","EndpointAddress":null}""")
        assertEquals(FoundServer(id, "Jellyfin de casa", "http://192.168.1.50:8096"), found)
    }

    @Test
    fun theAddressIsKeptAsVesperKeepsAddresses() {
        val found = ServerFinder.parse("""{"Address":"http://192.168.1.50:8096/","Id":"$id","Name":"  Salón\u0007 "}""")
        assertEquals("http://192.168.1.50:8096", found?.address)
        assertEquals("Salón", found?.name)
    }

    @Test
    fun anAnswerWithoutAnIdOrAnAddressIsNone() {
        assertNull(ServerFinder.parse("""{"Address":"http://192.168.1.50:8096","Name":"Jellyfin"}"""))
        assertNull(ServerFinder.parse("""{"Address":"http://192.168.1.50:8096","Id":"  ","Name":"Jellyfin"}"""))
        assertNull(ServerFinder.parse("""{"Address":"ftp://192.168.1.50","Id":"$id"}"""))
        assertNull(ServerFinder.parse("""{"Id":"$id","Name":"Jellyfin"}"""))
        assertNull(ServerFinder.parse("Who is JellyfinServer?"))
        assertNull(ServerFinder.parse("""{"Address":"http://192.168.1.50:8096","Id":"$id","Name":"${"x".repeat(2100)}"}"""))
    }

    @Test
    fun aLongNameIsCut() {
        val found = ServerFinder.parse("""{"Address":"http://192.168.1.50:8096","Id":"$id","Name":"${"Jellyfin ".repeat(20)}"}""")
        assertEquals("Jellyfin ".repeat(7).take(60), found?.name)
    }

    @Test
    fun theQuestionIsJellyfins() {
        assertEquals("Who is JellyfinServer?", ServerFinder.ASK)
        assertEquals(7359, ServerFinder.PORT)
    }
}
