package com.vesper.tv.quick

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.player.Playback

/**
 * What Panel rápido borrows from the rest of Vesper, lent by its owners (on the main thread): the video playing, for the
 * Temporizador (MainActivity), and the soundbar ([Soundbar]).
 */
object QuickHooks {
    private var owner: Any? = null
    private var playing: (() -> Playback?)? = null

    /** [owner] lends what plays while it is started (MainActivity, from its start to its end). */
    fun lend(owner: Any, playback: () -> Playback?) {
        this.owner = owner
        playing = playback
    }

    fun release(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        playing = null
    }

    /** The video playing in Vesper behind the panel, if any: none while another app is in front. */
    fun playback(): Playback? = playing?.invoke()

    /**
     * A soundbar's volume, were one ever lent: none is. The Guard lets Vesper ask a Sonos speaker its EQ alone (Modo noche
     * and Mejora de diálogos, QuickPanel's SoundbarTiles), never its volume, which the TV keeps over HDMI-CEC.
     */
    var soundbar by mutableStateOf<Soundbar?>(null)
}

/**
 * The soundbar in Panel rápido's Sonido tile (docs/redesign: PanelRapido, "Sonido · Sonos Beam", its volume 0 to 100, what
 * it plays, Modo noche and Mejora de diálogos).
 *
 * Not lent (9 December 2026): the Guard lets Vesper ask a Sonos speaker its EQ alone, so the tile stays Android's volume,
 * which over HDMI-CEC reaches the TV and the soundbar without knowing their level; Modo noche and Mejora de diálogos are
 * tiles of their own under it (QuickPanel's SoundbarTiles). Were a soundbar's volume ever lent, the tile would name it,
 * show its volume and what it plays (Dolby Atmos), and Left, Right and OK would go to it.
 */
interface Soundbar {
    /** Its name as the household reads it ("Sonos Beam"). */
    val name: String

    /** What it plays now ("Dolby Atmos"), if it says. */
    val playing: String?

    /** Its volume, 0 to 100, null while unknown. */
    val volume: Int?
    val muted: Boolean

    fun step(up: Boolean)
    fun toggleMute()
}
