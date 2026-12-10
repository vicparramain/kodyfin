package com.vesper.tv.setup

import com.vesper.tv.dev.Config
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The keys' forms, as the phone's page checks them (invented keys: none is anyone's). */
class KeysTest {
    private val tmdbV3 = "0123456789abcdef0123456789ABCDEF"
    private val tmdbV4 = "eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiJpbnZlbnRlZCJ9.aW52ZW50ZWQtc2lnbmF0dXJl"
    private val gemini = "AIzaSyInvented_key-for-the-tests000000"
    private val trakt = "0123456789abcdef".repeat(4)
    private val subs = "InventedKey0123456789abcdEFGHijk"

    @Test
    fun eachKeyHasItsForm() {
        assertTrue(KeyKind.TMDB.fits(tmdbV3))
        assertTrue(KeyKind.TMDB.fits(tmdbV4))
        assertFalse(KeyKind.TMDB.fits(tmdbV3.drop(1)))
        assertFalse(KeyKind.TMDB.fits(tmdbV3.replace('a', 'g')))
        assertFalse(KeyKind.TMDB.fits("eyJ" + "a".repeat(1100) + ".b.c"))
        assertTrue(KeyKind.GEMINI.fits(gemini))
        assertFalse(KeyKind.GEMINI.fits("AIzaSy short"))
        assertFalse(KeyKind.GEMINI.fits("AIzaSy"))
        assertTrue(KeyKind.TRAKT.fits(trakt))
        assertFalse(KeyKind.TRAKT.fits(trakt.drop(1)))
        assertTrue(KeyKind.OPENSUBTITLES.fits(subs))
        assertFalse(KeyKind.OPENSUBTITLES.fits(subs.drop(1)))
        assertFalse(KeyKind.OPENSUBTITLES.fits(subs.replace('k', '-')))
        // A key pasted into the wrong field does not pass
        assertFalse(KeyKind.TRAKT.fits(tmdbV3))
        assertFalse(KeyKind.TMDB.fits(trakt))
        assertFalse(KeyKind.OPENSUBTITLES.fits(trakt))
    }

    @Test
    fun whatWasPastedIsCleanedOfSpacesAndQuotes() {
        assertEquals(tmdbV3, KeyKind.clean("  \"$tmdbV3\"\n"))
        assertEquals(gemini, KeyKind.clean("'$gemini'"))
        assertEquals(trakt, KeyKind.clean("`$trakt` "))
        assertEquals("", KeyKind.clean("  "))
    }

    @Test
    fun aKeyGivenReplacesItsOwnAloneAndTheOthersStay() {
        val config = Config("https://media.example.net", "token", "0123456789abcdef0123456789abcdef", "Vesper", "Salón", "0.1",
            tmdbKey = tmdbV3, geminiKey = gemini)
        val made = KeyKind.into(config, mapOf(KeyKind.TRAKT to trakt, KeyKind.TMDB to tmdbV4))
        assertEquals(tmdbV4, KeyKind.TMDB.of(made))
        assertEquals(gemini, KeyKind.GEMINI.of(made))
        assertEquals(trakt, KeyKind.TRAKT.of(made))
        assertEquals(config.token, made.token)
        assertNull(KeyKind.TRAKT.of(null))
        assertNull(KeyKind.OPENSUBTITLES.of(made))
        assertEquals(subs, KeyKind.OPENSUBTITLES.of(KeyKind.into(made, mapOf(KeyKind.OPENSUBTITLES to subs))))
    }

    @Test
    fun openSubtitlesAccountIsBothOrNeitherAndNeverAnEmail() {
        assertNull(SubsAccount.problem("", ""))
        assertNull(SubsAccount.problem("noa-vidal", "una contraseña inventada"))
        assertEquals(Note.SUBS_EMAIL, SubsAccount.problem("noa@correo.example", "una contraseña inventada"))
        assertEquals(Note.SUBS_EMAIL, SubsAccount.problem("noa@correo.example", ""))
        assertEquals(Note.SUBS_HALF, SubsAccount.problem("noa-vidal", ""))
        assertEquals(Note.SUBS_HALF, SubsAccount.problem("", "una contraseña inventada"))
        assertEquals(Note.SUBS_HALF, SubsAccount.problem("n".repeat(65), "una contraseña inventada"))
    }
}
