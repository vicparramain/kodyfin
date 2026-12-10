package com.vesper.tv

import com.vesper.tv.dream.Clip
import com.vesper.tv.dream.Clips
import com.vesper.tv.dream.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URI

/**
 * The screensaver's clips (dream/Clips.kt): the manifest's rules (assets/dream/clips.json, read as the app reads it),
 * the order downloads go in, and the room they may take.
 */
class ClipsTest {
    private val manifest: List<Clip> = Clips.read(File("src/main/assets/dream/clips.json").readText())

    @Test
    fun theManifestKeepsTheHouseholdsRules() {
        assertTrue(manifest.isNotEmpty())
        assertEquals("ids are unique", manifest.size, manifest.map { it.id }.toSet().size)
        for (clip in manifest) {
            assertTrue("${clip.id}: a licence that allows it", clip.licence in Clips.LICENCES)
            assertTrue("${clip.id}: its file on a known host", URI(clip.url).host in Clips.HOSTS)
            assertTrue("${clip.id}: over https", clip.url.startsWith("https://") && clip.page.startsWith("https://"))
            assertTrue("${clip.id}: a size", clip.bytes > 0)
            // None of these licences asks for credit: an author would mean one that does, which Acerca de must name
            assertNull("${clip.id}: no author needed", clip.author)
            if (clip.sound) continue
            assertTrue("${clip.id}: a caption in both languages", !clip.captionEs.isNullOrBlank() && !clip.captionEn.isNullOrBlank())
            assertTrue("${clip.id}: a codec the Streamer decodes", clip.codec in setOf("avc1", "hvc1", "hev1"))
            assertTrue("${clip.id}: at most 4K", clip.width in 1280..4096 && clip.height in 720..2160)
            // A film plays from its address, never downloaded: its footage's window inside its length
            if (clip.stream) assertTrue("${clip.id}: its footage", clip.from >= 0 && clip.to > clip.from && clip.to <= clip.seconds)
            else assertTrue("${clip.id}: under 150 MB", clip.bytes < 150_000_000)
            clip.soundId?.let { sound -> assertTrue("${clip.id}: its sound listed", manifest.any { it.id == sound && it.sound }) }
        }
        // Every video scene has clips, one of them at 4K and 30 frames a second at most (the TV's surest decode)
        for (scene in Clips.SCENES) {
            val videos = manifest.filter { it.scene == scene && !it.sound }
            assertTrue("$scene has clips", videos.isNotEmpty())
            assertTrue("$scene has a clip any decoder takes", videos.any { it.fps <= 30.5 })
        }
        // The Earth from the International Space Station, NASA's
        assertTrue(manifest.any { it.scene == Scene.AERIAL && it.source == "NASA" })
        // Everything downloaded fits in the room Ajustes gives by default
        assertTrue(manifest.filter { !it.stream }.sumOf { it.bytes } < 2048L * 1024 * 1024)
        // NASA's Earth in 4K streamed, with a rendition any decoder takes after its 4K one
        val film = manifest.filter { it.group == "iss-earth-in-4k" }
        assertEquals(listOf(4096, 1920), film.map { it.width })
        assertTrue(film.all { it.stream && it.scene == Scene.AERIAL })
    }

    @Test
    fun eachSceneGetsItsFirstClipBeforeAnySecond() {
        val order = Clips.order(manifest)
        // Every clip but the films, which are never downloaded
        assertEquals(manifest.count { !it.stream }, order.size)
        val firstOfEach = Clips.SCENES.map { scene -> order.indexOfFirst { it.scene == scene && !it.sound } }
        val secondOfAny = Clips.SCENES.map { scene -> order.withIndex().filter { it.value.scene == scene && !it.value.sound }[1].index }
        assertTrue(firstOfEach.max() < secondOfAny.min())
        // A video's sound right after it
        val fire = order.indexOfFirst { it.scene == Scene.FIRE && !it.sound }
        assertEquals(order[fire].soundId, order[fire + 1].id)
    }

    private fun clip(id: String, scene: Scene, bytes: Long, sound: Boolean = false, soundId: String? = null,
                     stream: Boolean = false, group: String? = null) = Clip(
        id = id, scene = scene, sound = sound, soundId = soundId, captionEs = "Lugar", captionEn = "Place", source = "Pexels",
        page = "https://pages.invalid/$id", licence = "Pexels License", author = null, url = "https://files.invalid/$id.mp4",
        bytes = bytes, codec = "avc1", width = 3840, height = 2160, fps = 30.0, seconds = 20.0, stream = stream, group = group)

    @Test
    fun theSceneChosenComesFirstAndFilmsAreNeverDownloaded() {
        val clips = listOf(
            clip("f1", Scene.FIRE, 50, soundId = "s1"), clip("a1", Scene.AERIAL, 60), clip("n1", Scene.NATURE, 30),
            clip("a2", Scene.AERIAL, 10), clip("s1", Scene.FIRE, 5, sound = true),
            clip("film", Scene.AERIAL, 4_000_000_000, stream = true, group = "g"),
        )
        assertEquals(listOf("f1", "s1", "a1", "n1", "a2"), Clips.order(clips).map { it.id })
        assertEquals(listOf("a1", "a2", "f1", "s1", "n1"), Clips.order(clips, prefer = Scene.AERIAL).map { it.id })
        assertEquals("a1", Clips.next(clips, emptyMap(), emptySet(), 1000, prefer = Scene.AERIAL)?.id)
        // The film is never asked for, whatever the room
        assertNull(Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L, "a1" to 60L, "n1" to 30L, "a2" to 10L), emptySet(), Long.MAX_VALUE))
    }

    @Test
    fun aSceneChosenPlaysAtOnceFromItsAddresses() {
        val clips = listOf(
            clip("film-4k", Scene.AERIAL, 4_000_000_000, stream = true, group = "g"),
            clip("film-hd", Scene.AERIAL, 2_000_000_000, stream = true, group = "g"),
            clip("a1", Scene.AERIAL, 60), clip("a2", Scene.AERIAL, 10), clip("n1", Scene.NATURE, 30),
        )
        // Online: the film's first rendition and every place, downloaded or not
        assertEquals(listOf("film-4k", "a1", "a2"), Clips.playable(clips, Scene.AERIAL, emptySet(), emptySet(), online = true).map { it.id })
        // A 4K rendition the device cannot decode gives way to the next of its group
        assertEquals(listOf("film-hd", "a1", "a2"), Clips.playable(clips, Scene.AERIAL, emptySet(), setOf("film-4k"), online = true).map { it.id })
        // Offline: only what is whole on the device
        assertEquals(listOf("a2"), Clips.playable(clips, Scene.AERIAL, setOf("a2"), emptySet(), online = false).map { it.id })
        assertTrue(Clips.playable(clips, Scene.AERIAL, emptySet(), emptySet(), online = false).isEmpty())
        // Ready (on the device) never counts a film
        assertEquals(listOf("a1"), Clips.ready(clips, Scene.AERIAL, setOf("a1", "film-4k")).map { it.id })
    }

    @Test
    fun downloadsStayUnderTheRoomAndSkipWhatCannotPlay() {
        val clips = listOf(
            clip("f1", Scene.FIRE, 50, soundId = "s1"), clip("f2", Scene.FIRE, 40),
            clip("a1", Scene.AERIAL, 60), clip("a2", Scene.AERIAL, 10),
            clip("n1", Scene.NATURE, 30), clip("s1", Scene.FIRE, 5, sound = true),
        )
        assertEquals("f1", Clips.next(clips, emptyMap(), emptySet(), 1000)?.id)
        assertEquals("s1", Clips.next(clips, mapOf("f1" to 50L), emptySet(), 1000)?.id)
        // One the device cannot decode is passed over
        assertEquals("n1", Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L), setOf("a1"), 1000)?.id)
        // The room: 50 + 5 kept, the next that fits is a smaller one further on
        assertEquals("a2", Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L), emptySet(), 70)?.id)
        assertNull(Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L, "a2" to 10L), emptySet(), 70))
    }

    @Test
    fun aSmallerRoomLetsTheLastClipsGo() {
        val clips = listOf(clip("f1", Scene.FIRE, 50), clip("a1", Scene.AERIAL, 60), clip("n1", Scene.NATURE, 30),
            clip("f2", Scene.FIRE, 40))
        val have = mapOf("f1" to 50L, "a1" to 60L, "n1" to 30L, "f2" to 40L, "dropped" to 99L)
        // The dropped one always; then the last in order until it fits: f2 (the fire's second) first
        assertEquals(listOf("dropped", "f2"), Clips.over(clips, have, 150))
        assertEquals(listOf("dropped"), Clips.over(clips, have, 500))
        assertEquals(listOf("dropped", "f2", "n1", "a1"), Clips.over(clips, have, 60))
    }
}
