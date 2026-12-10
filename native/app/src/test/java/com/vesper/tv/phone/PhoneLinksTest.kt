package com.vesper.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Escribir's pasted text is read as: a YouTube video by its id, or words to look for. Invented ids and posts. */
class PhoneLinksTest {
    @Test
    fun youtubesAddressesNameTheirVideo() {
        val id = "AbCdEfGhIj0"
        for (link in listOf(
            "https://www.youtube.com/watch?v=$id",
            "https://youtube.com/watch?feature=share&v=$id&t=42",
            "https://m.youtube.com/watch?v=$id",
            "https://music.youtube.com/watch?v=$id&list=RDAMVM",
            "https://youtu.be/$id?si=abc",
            "https://www.youtube.com/shorts/$id",
            "https://www.youtube.com/live/$id?feature=shared",
            "https://www.youtube-nocookie.com/embed/$id",
            "www.youtube.com/watch?v=$id",
            "HTTPS://YOUTU.BE/$id",
        )) {
            assertEquals(link, id, PhoneLinks.videoOf(link))
        }
    }

    @Test
    fun otherAddressesNameNone() {
        for (link in listOf(
            "https://www.youtube.com/@canal",
            "https://www.youtube.com/watch?v=corto",
            "https://www.youtube.com/playlist?list=PL123",
            "https://youtube.com.evil.example/watch?v=AbCdEfGhIj0",
            "https://evil.example/youtu.be/AbCdEfGhIj0",
            "https://www.instagram.com/reel/AbCdEfGhIj0/",
            "not a link",
        )) {
            assertNull(link, PhoneLinks.videoOf(link))
        }
    }

    @Test
    fun aTextsFirstYoutubeLinkIsItsVideoWhateverSurroundsIt() {
        assertEquals("AbCdEfGhIj0", PhoneLinks.videoIn("Mira esto (https://youtu.be/AbCdEfGhIj0).¡Qué bueno!"))
        assertEquals("AbCdEfGhIj0", PhoneLinks.videoIn("https://example.com y luego «https://youtu.be/AbCdEfGhIj0»"))
        assertNull(PhoneLinks.videoIn("Sin enlaces aquí"))
    }

    @Test
    fun aPostsWordsLeaveOutLinksMentionsAndEmoji() {
        assertEquals("Qué ganas de ver Dune Parte Dos", PhoneLinks.words("Qué ganas de ver #DuneParteDos 🍿🔥 @amiga https://example.com/x"))
        assertEquals("Stranger Things temporada 5", PhoneLinks.words("#StrangerThings temporada 5 \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"))
        assertEquals("La Casa de Papel", PhoneLinks.words("#La_Casa_de_Papel"))
        assertEquals("correo@ejemplo.es sigue", PhoneLinks.words("correo@ejemplo.es sigue"))
        assertEquals("", PhoneLinks.words("🎬✨ @alguien https://example.com"))
    }

    @Test
    fun longWordsAreCutAtAWord() {
        val text = (1..40).joinToString(" ") { "palabra$it" }
        val words = PhoneLinks.words(text, longest = 50)
        assertTrue(words.length <= 50)
        assertFalse(words.endsWith(" "))
        assertTrue(text.startsWith(words))
        assertTrue(words.split(' ').all { it.startsWith("palabra") && it.removePrefix("palabra").isNotEmpty() })
    }

    @Test
    fun anIdIsElevenOfItsCharacters() {
        assertTrue(PhoneLinks.isVideoId("AbCdEfGhIj0"))
        assertTrue(PhoneLinks.isVideoId("a-b_c-d_e-f"))
        assertFalse(PhoneLinks.isVideoId("AbCdEfGhIj"))
        assertFalse(PhoneLinks.isVideoId("AbCdEfGhIj0x"))
        assertFalse(PhoneLinks.isVideoId("AbCdEfGh/j0"))
    }
}
