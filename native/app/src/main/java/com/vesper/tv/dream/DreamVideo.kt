package com.vesper.tv.dream

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one video the screensaver plays at a time (the Streamer has one video decoder to spare), under every scene: the
 * video scenes ask it for a clip and draw only their words over it. A change of clip never cuts: the frame on show is
 * held still over the change and fades into the new clip's first frame (600 ms), and a clip that loops does the same
 * over its seam. Muted always: a scene's sound plays on its own ([sound]), from its file or its address.
 */
interface DreamVideo {
    /** The video's surface and the still over a change: drawn first, under every scene. */
    @Composable
    fun Layers()

    /**
     * Shows [clip] from [startMs] (looping when [loop]): its file when it is whole on the device, else from its address
     * as it plays; suspends until its first frame is on screen. False when it cannot play.
     */
    suspend fun show(clip: Clip, loop: Boolean, startMs: Long = 0L): Boolean

    /** One more each time a clip that does not loop ends. */
    val ended: StateFlow<Int>

    /** Where the clip on show is, in milliseconds from its start (0 with none); on the main thread. */
    fun positionMs(): Long

    /** Plays [sound] (a sound of the manifest) as the scene's sound, looping, faded in; null fades the sound out. */
    fun sound(sound: Clip?)

    /** Stops the video and its sound, letting the decoder go. */
    fun stop()

    /** Lets everything go: the screensaver ends. */
    fun release()
}

/** No video at all (a device or a test without one): the video scenes never show. */
object NoVideo : DreamVideo {
    @Composable
    override fun Layers() = Unit

    override suspend fun show(clip: Clip, loop: Boolean, startMs: Long) = false

    override val ended: StateFlow<Int> = MutableStateFlow(0)

    override fun positionMs() = 0L

    override fun sound(sound: Clip?) = Unit

    override fun stop() = Unit

    override fun release() = Unit
}
