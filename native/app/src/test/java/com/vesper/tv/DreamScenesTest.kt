package com.vesper.tv

import com.vesper.tv.dream.DreamPace
import com.vesper.tv.dream.NightHours
import com.vesper.tv.dream.Scene
import com.vesper.tv.dream.SceneRotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/** The screensaver's turns of scenes, its pace and its night version (dream/Scenes.kt). */
class DreamScenesTest {
    private val all = Scene.entries.toSet() - Scene.NOW_PLAYING

    /** The scenes a screensaver goes through from its first, [turns] of them. */
    private fun walk(shown: Set<Scene>, turns: Int, start: Int = 0): List<Scene> {
        val out = ArrayList<Scene>()
        var last: Scene? = null
        var position: Scene? = null
        repeat(turns) {
            val pick = (if (last == null) SceneRotation.first(shown, start) else SceneRotation.next(shown, last!!, position)) ?: return out
            out += pick.scene
            position = pick.position
            last = pick.scene
        }
        return out
    }

    @Test
    fun cieloVesperOpensAndEveryOtherSceneFollowsInTurn() {
        val turns = walk(all, 10)
        assertEquals(Scene.SKY, turns.first())
        // Every scene once before any comes back, then the sky again
        assertEquals(SceneRotation.CYCLE, turns.take(9))
        assertEquals(Scene.SKY, turns[9])
    }

    @Test
    fun aVideoSceneNeverFollowsAnotherWhileSomethingElseCan() {
        val shown = setOf(Scene.FIRE, Scene.AERIAL, Scene.NATURE, Scene.MOSAIC)
        val turns = walk(shown, 12)
        for ((a, b) in turns.zipWithNext()) assertFalse("$a then $b", a.video && b.video)
        // The mosaic comes between them out of turn, and every video scene still has its turn
        assertEquals(listOf(Scene.FIRE, Scene.MOSAIC, Scene.AERIAL, Scene.MOSAIC, Scene.NATURE, Scene.MOSAIC, Scene.FIRE,
            Scene.MOSAIC, Scene.AERIAL), turns.take(9))
        // Only video scenes: they take turns all the same, never one twice in a row
        val videos = walk(setOf(Scene.FIRE, Scene.AERIAL), 6)
        assertEquals(listOf(Scene.FIRE, Scene.AERIAL, Scene.FIRE, Scene.AERIAL, Scene.FIRE, Scene.AERIAL), videos)
    }

    @Test
    fun sonandoAhoraComesFirstAndEveryOtherTurnWhileMusicPlays() {
        val shown = setOf(Scene.SKY, Scene.LIBRARY, Scene.AGENDA, Scene.NOW_PLAYING)
        val turns = walk(shown, 7)
        assertEquals(listOf(Scene.NOW_PLAYING, Scene.SKY, Scene.NOW_PLAYING, Scene.LIBRARY, Scene.NOW_PLAYING, Scene.AGENDA,
            Scene.NOW_PLAYING), turns)
    }

    @Test
    fun withoutTheSkyEachStartBeginsElsewhere() {
        val shown = setOf(Scene.LIBRARY, Scene.MOSAIC, Scene.ART)
        assertEquals(Scene.LIBRARY, SceneRotation.first(shown, 0)?.scene)
        assertEquals(Scene.MOSAIC, SceneRotation.first(shown, 2)?.scene)
        assertEquals(Scene.ART, SceneRotation.first(shown, 4)?.scene)
        assertNull(SceneRotation.first(emptySet(), 0))
        // One scene alone stays
        assertEquals(listOf(Scene.MOSAIC, Scene.MOSAIC, Scene.MOSAIC), walk(setOf(Scene.MOSAIC), 3))
    }

    @Test
    fun aSceneChosenShowsAloneAndSonandoAhoraWhileMusicPlays() {
        // Vistas aéreas chosen: it alone, turn after turn
        assertEquals(Scene.AERIAL, SceneRotation.first(all, 3, chosen = Scene.AERIAL)?.scene)
        assertEquals(Scene.AERIAL, SceneRotation.next(all, Scene.AERIAL, null, chosen = Scene.AERIAL)?.scene)
        // Music plays: Sonando ahora, and the scene chosen once it stops
        assertEquals(Scene.NOW_PLAYING, SceneRotation.first(all + Scene.NOW_PLAYING, 0, chosen = Scene.AERIAL)?.scene)
        assertEquals(Scene.NOW_PLAYING, SceneRotation.next(all + Scene.NOW_PLAYING, Scene.NOW_PLAYING, null, chosen = Scene.AERIAL)?.scene)
        assertEquals(Scene.AERIAL, SceneRotation.next(all, Scene.NOW_PLAYING, null, chosen = Scene.AERIAL)?.scene)
        // One that cannot show (no photos, no network for the clips): Cielo Vesper
        assertEquals(Scene.SKY, SceneRotation.first(all - Scene.PHOTOS, 0, chosen = Scene.PHOTOS)?.scene)
        assertEquals(Scene.SKY, SceneRotation.next(setOf(Scene.SKY), Scene.SKY, null, chosen = Scene.AERIAL)?.scene)
    }

    @Test
    fun thePaceIsOneOfAjustesChoices() {
        assertEquals(5 * 60_000L, DreamPace.sceneMs(5))
        assertEquals(30 * 60_000L, DreamPace.sceneMs(30))
        // Anything else read back from the device: the default
        assertEquals(DreamPace.DEFAULT * 60_000L, DreamPace.sceneMs(7))
    }

    @Test
    fun theNightVersionRunsFromItsHourToSevenInTheMorning() {
        assertTrue(NightHours.night(LocalTime.of(23, 0), 23))
        assertTrue(NightHours.night(LocalTime.of(2, 30), 23))
        assertTrue(NightHours.night(LocalTime.of(6, 59), 23))
        assertFalse(NightHours.night(LocalTime.of(7, 0), 23))
        assertFalse(NightHours.night(LocalTime.of(22, 59), 23))
        // From past midnight
        assertTrue(NightHours.night(LocalTime.of(0, 10), 0))
        assertFalse(NightHours.night(LocalTime.of(23, 50), 0))
        assertTrue(NightHours.night(LocalTime.of(1, 0), 1))
        assertFalse(NightHours.night(LocalTime.of(0, 30), 1))
        // Never
        assertFalse(NightHours.night(LocalTime.of(3, 0), null))
    }
}
