package com.vesper.tv.phone

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.vesper.tv.player.Playback
import java.lang.ref.WeakReference

/** What the phone asks of Vesper's screen, which MainActivity takes as it comes ([PhoneBridge.ask]). */
sealed interface PhoneAsk {
    /** Escribir's words: Buscar with them. */
    data class Search(val words: String) : PhoneAsk

    /** A YouTube video shared: it plays over whatever shows, as a trailer does. */
    data class Watch(val videoId: String, val title: String) : PhoneAsk
}

/**
 * Between the phone's server (its threads) and Vesper's screen: the activity while it is in front ([front]), the video
 * that plays in it ([playback]), whether anything plays over the screen ([busy]), what the phone asked of the screen
 * ([ask]) and the photo it shows ([photo]). The snapshot state is written on the main thread.
 */
object PhoneBridge {
    @Volatile
    private var resumed: WeakReference<ComponentActivity>? = null

    /** Vesper's player, while a video plays in it. */
    @Volatile
    var playback: Playback? = null

    /** A video, a trailer, a pódcast's video or a game on the screen: the phone's words and videos wait for it to end. */
    @Volatile
    var busy = false

    /** The last thing asked and not yet done; MainActivity empties it as it does it. */
    var ask by mutableStateOf<PhoneAsk?>(null)

    /** Whether the phone's photo shows, over everything until a key. */
    var showing by mutableStateOf(false)
        private set

    /** The photo on show, or the last while it fades away; never written anywhere. */
    var photo by mutableStateOf<ImageBitmap?>(null)
        private set

    /** One more for each photo, so the next crossfades in even when it is the same picture. */
    var photos by mutableIntStateOf(0)
        private set

    /** Whether the photo on show paused the video under it, which then plays again as the photo goes. */
    var pausedVideo = false

    fun show(picture: ImageBitmap) {
        photo = picture
        photos++
        showing = true
    }

    /** The photo goes (any key): the video it paused plays again. */
    fun hide() {
        showing = false
        if (pausedVideo) {
            pausedVideo = false
            playback?.player?.takeIf { !it.isPlaying }?.play()
        }
    }

    /** The photo let go once it faded away, or at once (Home: what played under it closes anyway). */
    fun drop() {
        showing = false
        pausedVideo = false
        photo = null
    }

    fun resumed(activity: ComponentActivity?) {
        resumed = activity?.let(::WeakReference)
    }

    /** Vesper's activity, when it is the one in front. */
    fun front(): ComponentActivity? = resumed?.get()
}
