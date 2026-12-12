package com.vesper.tv

import com.vesper.tv.dream.Clip
import com.vesper.tv.dream.Clips
import com.vesper.tv.dream.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URI

/**
 * The screensaver's clips (dream/Clips.kt): the manifest's rules (assets/dream/clips.json, read as the app reads it),
 * the order downloads go in, and the room they may take. Vistas aéreas are Apple's, read on the TV (AppleAerialsTest).
 */
class ClipsTest {
    private val manifest: List<Clip> = Clips.read(File("src/main/assets/dream/clips.json").readText())

    @Test
    fun theManifestKeepsTheHouseholdsRules() {
        assertTrue(manifest.isNotEmpty())
        assertEquals("ids are unique", manifest.size, manifest.map { it.id }.toSet().size)
        for (clip in manifest) {
            assertTrue("${clip.id}: a scene it downloads for", clip.scene in Clips.SCENES)
            assertTrue("${clip.id}: a licence that allows it", clip.licence in Clips.LICENCES)
            assertTrue("${clip.id}: its file on a known host", URI(clip.url).host in Clips.HOSTS)
            assertTrue("${clip.id}: over https", clip.url.startsWith("https://") && clip.page.startsWith("https://"))
            assertTrue("${clip.id}: a size", clip.bytes > 0)
            assertFalse("${clip.id}: downloaded, not streamed", clip.stream)
            // None of these licences asks for credit: an author would mean one that does, which Acerca de must name
            assertNull("${clip.id}: no author needed", clip.author)
            if (clip.sound) continue
            assertTrue("${clip.id}: a caption in both languages", !clip.captionEs.isNullOrBlank() && !clip.captionEn.isNullOrBlank())
            assertTrue("${clip.id}: a codec the Streamer decodes", clip.codec in setOf("avc1", "hvc1", "hev1"))
            assertTrue("${clip.id}: at most 4K", clip.width in 1280..4096 && clip.height in 720..2160)
            assertTrue("${clip.id}: under 150 MB", clip.bytes < 150_000_000)
            // Every video with its sound (the household's wish of 12 December 2026: «no hay sonidos»)
            val sound = clip.soundId
            assertTrue("${clip.id}: its sound listed", sound != null && manifest.any { it.id == sound && it.sound })
        }
        // Every video scene has clips, one of them at 4K and 30 frames a second at most (the TV's surest decode)
        for (scene in Clips.SCENES) {
            val videos = manifest.filter { it.scene == scene && !it.sound }
            assertTrue("$scene has clips", videos.isNotEmpty())
            assertTrue("$scene has a clip any decoder takes", videos.any { it.fps <= 30.5 })
        }
        // Everything downloaded fits in the room Ajustes gives by default
        assertTrue(manifest.sumOf { it.bytes } < 2048L * 1024 * 1024)
    }

    @Test
    fun eachSceneGetsItsFirstClipBeforeAnySecond() {
        val order = Clips.order(manifest)
        assertEquals(manifest.size, order.size)
        val firstOfEach = Clips.SCENES.map { scene -> order.indexOfFirst { it.scene == scene && !it.sound } }
        val secondOfAny = Clips.SCENES.map { scene -> order.withIndex().filter { it.value.scene == scene && !it.value.sound }[1].index }
        assertTrue(firstOfEach.max() < secondOfAny.min())
        // A video's sound right after it
        val fire = order.indexOfFirst { it.scene == Scene.FIRE && !it.sound }
        assertEquals(order[fire].soundId, order[fire + 1].id)
    }

    private fun clip(id: String, scene: Scene, bytes: Long, sound: Boolean = false, soundId: String? = null,
                     stream: Boolean = false) = Clip(
        id = id, scene = scene, sound = sound, soundId = soundId, captionEs = "Lugar", captionEn = "Place", source = "Pexels",
        page = "https://pages.invalid/$id", licence = "Pexels License", author = null, url = "https://files.invalid/$id.mp4",
        bytes = bytes, codec = "avc1", width = 3840, height = 2160, fps = 30.0, seconds = 20.0, stream = stream)

    @Test
    fun theSceneChosenComesFirstAndStreamsAreNeverDownloaded() {
        val clips = listOf(
            clip("f1", Scene.FIRE, 50, soundId = "s1"), clip("n1", Scene.NATURE, 60), clip("f2", Scene.FIRE, 30),
            clip("n2", Scene.NATURE, 10), clip("s1", Scene.FIRE, 5, sound = true),
            clip("stream", Scene.NATURE, 4_000_000_000, stream = true),
        )
        assertEquals(listOf("f1", "s1", "n1", "f2", "n2"), Clips.order(clips).map { it.id })
        assertEquals(listOf("n1", "n2", "f1", "s1", "f2"), Clips.order(clips, prefer = Scene.NATURE).map { it.id })
        assertEquals("n1", Clips.next(clips, emptyMap(), emptySet(), 1000, prefer = Scene.NATURE)?.id)
        // A stream is never asked for, whatever the room
        assertNull(Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L, "n1" to 60L, "f2" to 30L, "n2" to 10L), emptySet(), Long.MAX_VALUE))
    }

    @Test
    fun aSceneChosenPlaysAtOnceFromItsAddresses() {
        val clips = listOf(clip("n1", Scene.NATURE, 60), clip("n2", Scene.NATURE, 10), clip("f1", Scene.FIRE, 30),
            clip("s1", Scene.NATURE, 5, sound = true))
        // Online: every clip of the scene, downloaded or not; never a sound
        assertEquals(listOf("n1", "n2"), Clips.playable(clips, Scene.NATURE, emptySet(), emptySet(), online = true).map { it.id })
        // Never one the device cannot decode, or that failed
        assertEquals(listOf("n2"), Clips.playable(clips, Scene.NATURE, emptySet(), setOf("n1"), online = true).map { it.id })
        // Offline: only what is whole on the device
        assertEquals(listOf("n2"), Clips.playable(clips, Scene.NATURE, setOf("n2"), emptySet(), online = false).map { it.id })
        assertTrue(Clips.playable(clips, Scene.NATURE, emptySet(), emptySet(), online = false).isEmpty())
        assertEquals(listOf("n1"), Clips.ready(clips, Scene.NATURE, setOf("n1", "f1")).map { it.id })
    }

    @Test
    fun downloadsStayUnderTheRoomAndSkipWhatCannotPlay() {
        val clips = listOf(
            clip("f1", Scene.FIRE, 50, soundId = "s1"), clip("f2", Scene.FIRE, 40),
            clip("n1", Scene.NATURE, 60), clip("n2", Scene.NATURE, 10),
            clip("n3", Scene.NATURE, 30), clip("s1", Scene.FIRE, 5, sound = true),
        )
        assertEquals("f1", Clips.next(clips, emptyMap(), emptySet(), 1000)?.id)
        assertEquals("s1", Clips.next(clips, mapOf("f1" to 50L), emptySet(), 1000)?.id)
        // One the device cannot decode is passed over
        assertEquals("f2", Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L), setOf("n1"), 1000)?.id)
        // The room: 50 + 5 kept, the next that fits is a smaller one further on
        assertEquals("n2", Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L), emptySet(), 70)?.id)
        assertNull(Clips.next(clips, mapOf("f1" to 50L, "s1" to 5L, "n2" to 10L), emptySet(), 70))
    }

    @Test
    fun aSmallerRoomLetsTheLastClipsGo() {
        val clips = listOf(clip("f1", Scene.FIRE, 50), clip("n1", Scene.NATURE, 60), clip("f2", Scene.FIRE, 30),
            clip("n2", Scene.NATURE, 40))
        // An aerial clip the manifest no longer lists goes first, whatever the room
        val have = mapOf("f1" to 50L, "n1" to 60L, "f2" to 30L, "n2" to 40L, "aerial-dropped" to 99L)
        // Then the last in order until it fits: n2 (nature's second) first
        assertEquals(listOf("aerial-dropped", "n2"), Clips.over(clips, have, 150))
        assertEquals(listOf("aerial-dropped"), Clips.over(clips, have, 500))
        assertEquals(listOf("aerial-dropped", "n2", "f2", "n1"), Clips.over(clips, have, 60))
    }
}
