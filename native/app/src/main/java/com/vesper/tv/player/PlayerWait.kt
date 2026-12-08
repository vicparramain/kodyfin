package com.vesper.tv.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.MarkTiming
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.rememberLoadingShown

/** The title's backdrop under the wait's cover: this much of it over the player's black, dimmed as streaming apps dim it. */
private const val COVER_PICTURE = .4f
/** The cover's logo, and the episode under it, end this far above the mark's middle (the picture's: 540), 56 over the mark. */
private const val COVER_FOOT = 540 - 44 - 56
private const val COVER_LOGO_W = 560
private const val COVER_LOGO_H = 120
private const val COVER_LINE_W = 1100

/**
 * What the player shows while it waits: Vesper's loading mark, large and light, in the picture's middle. From the
 * player's opening until the first frame, and again while the next episode loads, it lies on a cover: the title's
 * backdrop dimmed, its logo and the episode, once the server has said what plays (black before), as streaming apps
 * do. Mid-play, while Media3 waits for data (a seek, a track switch, a slow network), the mark alone. Never while
 * paused, as a paused player is not loading. PlayerScreen draws it in the board's pixels over the video and under the
 * controls, so the end panel and the side panels lie over it; the mark shows only once a wait has lasted 400 ms.
 */
@Composable
internal fun PlayerWait(playback: Playback) {
    val opening = !playback.started
    val waiting = playback.finished == null && !playback.paused && (opening || playback.buffering)
    val cover = rememberLoadingShown(waiting && opening)
    val coverShown by remember { derivedStateOf { cover.value > 0f } }
    val now = playback.nowPlaying
    // Read as it opens (most often in memory already: the page's own backdrop, at the size the page asks), kept while the
    // cover goes, then let go
    val wanted = now?.title?.backdrop?.takeIf { opening || coverShown }
    val context = LocalPlatformContext.current
    val picture by produceState<ImageBitmap?>(null, wanted) {
        value = null
        val url = wanted ?: return@produceState
        val request = ImageRequest.Builder(context).data(url).size(1920, 1080).build()
        value = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
    }
    // A picture that comes while the cover shows fades in over it
    val pictureShown = animateFloatAsState(if (picture != null) 1f else 0f, tween(MarkTiming.IN_MS.toInt()), label = "cover")
    Box(Modifier.fillMaxSize()) {
        if (coverShown) WaitCover(now, picture, pictureShown, cover)
        LoadingMark(waiting, Modifier.fillMaxSize(), MarkSize.LARGE, Look.Dark.text, halo = Look.Player.knobShadow)
    }
}

/** The cover: the backdrop dimmed, the logo and the episode's line, all faded by [shown] (no buffer: ModulateAlpha). */
@Composable
private fun WaitCover(now: NowPlaying?, picture: ImageBitmap?, pictureShown: State<Float>, shown: State<Float>) {
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = shown.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        picture?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = COVER_PICTURE * pictureShown.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
        }
        now?.let { playing ->
            Column(Modifier.fillMaxWidth().height(COVER_FOOT.dp), verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally) {
                PlayerLogo(playing.title.logo, playing.title.name, COVER_LOGO_W, COVER_LOGO_H, centered = true)
                episodeLine(playing)?.let { line ->
                    Spacer(Modifier.height(16.dp))
                    BasicText(line, style = PlayerStyles.episode.copy(textAlign = TextAlign.Center), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.width(COVER_LINE_W.dp))
                }
            }
        }
    }
}
