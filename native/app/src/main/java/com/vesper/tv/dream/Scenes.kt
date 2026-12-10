package com.vesper.tv.dream

import java.time.LocalTime

/**
 * The screensaver's scenes (the household's wish of 8 December 2026: more scenes "no como reemplazo sino como
 * ampliación"): today's titles and nine more, which the screensaver alternates and Ajustes › Salvapantallas
 * switches on and off. [key] is what the device keeps; [video] scenes play a clip downloaded beforehand.
 */
enum class Scene(val key: String, val video: Boolean = false) {
    /** Cielo Vesper: a sky of Vesper's own that follows the real day (the household's favourite). */
    SKY("sky"),
    /** Tu biblioteca: Seguir viendo, Mi lista, the Top 10 and the new titles over their backdrops (phase 1's). */
    LIBRARY("library"),
    FIRE("fire", video = true),
    AERIAL("aerial", video = true),
    NATURE("nature", video = true),
    PHOTOS("photos"),
    MOSAIC("mosaic"),
    ART("art"),
    AGENDA("agenda"),
    NOW_PLAYING("playing");

    companion object {
        fun of(key: String): Scene? = entries.firstOrNull { it.key == key }
    }
}

/** A turn of the screensaver: its scene, and where the cycle stands after it (as it was, for a scene out of turn). */
data class Pick(val scene: Scene, val position: Scene?)

/**
 * Which scene comes next (pure). With one scene chosen in Ajustes ([chosen], the household's wish of 10 December 2026:
 * "un menú donde elegir el que queremos, no que todos salgan en loop"), that scene alone, Sonando ahora while music
 * plays (when Ajustes lets it), and Cielo Vesper where the one chosen cannot show. With all of them by turns ([chosen]
 * null): the first is Sonando ahora while music plays, else Cielo Vesper (its pride of place), else the cycle's from
 * where the last start left it. Then the cycle goes on in [CYCLE]'s order, which takes generated and video scenes by
 * turns, so the one video decoder rests between clips: a video scene never follows another while a scene that is not
 * can, which then comes out of turn and leaves the cycle where it was, so every scene keeps its turn. While music plays,
 * Sonando ahora comes back every other turn.
 */
object SceneRotation {
    val CYCLE = listOf(Scene.SKY, Scene.LIBRARY, Scene.FIRE, Scene.MOSAIC, Scene.AERIAL, Scene.ART, Scene.AGENDA,
        Scene.NATURE, Scene.PHOTOS)

    /** The scene a start opens with, of those that can show ([shown]: switched on and ready); null when none can. */
    fun first(shown: Set<Scene>, start: Int, chosen: Scene? = null): Pick? = when {
        Scene.NOW_PLAYING in shown -> Pick(Scene.NOW_PLAYING, null)
        chosen != null -> Pick(alone(shown, chosen), null)
        Scene.SKY in shown -> Pick(Scene.SKY, Scene.SKY)
        else -> inTurn(shown, start.mod(CYCLE.size), last = null)?.let { Pick(it, it) }
    }

    /** The scene after [last], the cycle standing at [position] (the last scene it gave in turn). */
    fun next(shown: Set<Scene>, last: Scene, position: Scene?, chosen: Scene? = null): Pick? {
        if (chosen != null) return Pick(if (Scene.NOW_PLAYING in shown) Scene.NOW_PLAYING else alone(shown, chosen), null)
        if (Scene.NOW_PLAYING in shown && last != Scene.NOW_PLAYING) return Pick(Scene.NOW_PLAYING, position)
        val from = position?.let { CYCLE.indexOf(it) + 1 } ?: 0
        val due = inTurn(shown, from, last) ?: return Scene.NOW_PLAYING.takeIf { it in shown }?.let { Pick(it, position) }
        if (last.video && due.video) {
            // Out of turn: a scene that is no video, the cycle left where it was
            order(shown, from).firstOrNull { !it.video && it != last }?.let { return Pick(it, position) }
        }
        return Pick(due, due)
    }

    /** The scene chosen where it can show, else Cielo Vesper, which needs nothing. */
    private fun alone(shown: Set<Scene>, chosen: Scene): Scene = if (chosen in shown) chosen else Scene.SKY

    private fun order(shown: Set<Scene>, from: Int) = (0 until CYCLE.size).map { CYCLE[(from + it) % CYCLE.size] }.filter { it in shown }

    /** The cycle's first shown scene from [from] on, going round: not [last] again while another can show. */
    private fun inTurn(shown: Set<Scene>, from: Int, last: Scene?): Scene? {
        val order = order(shown, from)
        return order.firstOrNull { it != last } ?: order.firstOrNull()
    }
}

/** How often the scenes change (Ajustes › Salvapantallas › Cambiar de escena), in minutes. */
object DreamPace {
    val CHOICES = listOf(2, 5, 10, 30)
    const val DEFAULT = 5

    fun sceneMs(minutes: Int): Long = (if (minutes in CHOICES) minutes else DEFAULT) * 60_000L
}

/**
 * The darker night version (Ajustes › Salvapantallas › Más oscuro de noche): from the hour chosen until 7 in the
 * morning the whole screensaver dims to [DIM] and no sound plays. [from] null: never.
 */
object NightHours {
    val CHOICES = listOf(22, 23, 0, 1)
    const val DEFAULT = 23
    const val UNTIL = 7
    /** The share of light left at night: the scenes under a veil, the clock as dim as they are. */
    const val DIM = 0.45f

    fun night(now: LocalTime, from: Int?): Boolean {
        from ?: return false
        val hour = now.hour
        return if (from > UNTIL) hour >= from || hour < UNTIL else hour in from until UNTIL
    }
}
