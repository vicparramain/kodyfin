package com.vesper.tv.shots

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.PlayerWait
import com.vesper.tv.player.Playback
import com.vesper.tv.ui.AiRow
import com.vesper.tv.ui.BuscarContent
import com.vesper.tv.ui.FichaContent
import com.vesper.tv.ui.rememberPageMarks
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.MarkSize

/**
 * The player waiting, as PlayerScreen layers it: a Playback never started, what plays set by hand. [opening]: before
 * the next episode's first frame, the cover over the player's black; else a stall mid-play over a painted frame.
 */
@Composable
internal fun WaitShot(opening: Boolean) {
    val context = LocalContext.current
    val playback = remember { waiting(context.host(), opening) }
    val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 32), 1920, 1080).asImageBitmap() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!opening) Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        PlayerWait(playback)
    }
}

private fun Context.host(): ComponentActivity = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.host()
    else -> error("No activity")
}

/** T2 · E5 of Distrito Bruma: the episode that comes after Seguir viendo's. */
private val nextEpisode = Fakes.bruma.copy(id = Fakes.id("Distrito Bruma:2:5"), kind = Kind.EPISODE, episodeName = "Agua salada",
    season = 2, episode = 5, minutes = 51, seasons = null, seriesId = Fakes.bruma.id)

private fun waiting(activity: ComponentActivity, opening: Boolean): Playback {
    val playback = Playback(activity, PlayerArgs(item = null, case = "shots", startS = 0, seconds = 0, refresh = "off",
        overlay = "osd", subs = "auto", muted = true, channel = null, ass = "off"))
    state(playback, "nowPlaying").value = if (opening) {
        NowPlaying(nextEpisode, video = null, chapters = emptyList(), seriesId = Fakes.bruma.id)
    } else {
        NowPlaying(Fakes.altamar2, video = null, chapters = emptyList())
    }
    state(playback, "started").value = !opening
    state(playback, "buffering").value = true
    return playback
}

/** A Compose state Playback keeps behind a private setter. */
@Suppress("UNCHECKED_CAST")
private fun state(playback: Playback, name: String): MutableState<Any?> =
    Playback::class.java.getDeclaredField("$name\$delegate").apply { isAccessible = true }.get(playback) as MutableState<Any?>

/**
 * A title's page as FichaScreen draws it while Jellyfin answers: what the card that opened it knew, and the loading mark
 * where the rest will come (a film's rows, a series' episodes).
 */
@Composable
internal fun LoadingPage(start: Title) {
    val marks = rememberPageMarks(start.id, start.kind == Kind.SERIES, null, elsewhere = false)
    FichaContent(start, null, marks, onPlay = { _, _ -> }, onOpen = {}, onPerson = { _, _ -> }, onPlace = { false },
        onHome = {}, onBack = {}, loading = true)
}

/** Buscar after a request said with Voz, while Gemini answers: Para lo que pides' places, and the mark over them. */
@Composable
internal fun AskingShot() {
    val words = "una serie de misterio como Distrito Bruma pero más luminosa"
    BuscarContent(words, onQuery = {}, spoken = true, results = null, outside = null, ai = AiRow(words, asking = true),
        aiNote = true, onOpen = {}, onPerson = {}, onPlace = { false }, onBack = {}, onOutside = {})
}

/**
 * The loading mark alone (ui/look/Loading.kt): its three sizes in the page's text on the page's ground at the left, and
 * light with its halo over a painted picture at the right, as the player draws it. OK starts a wait; OK again ends it.
 */
@Composable
internal fun MarkShot() {
    val context = LocalContext.current
    val look = LocalLook.current
    var loading by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val picture = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 17), 960, 1080).asImageBitmap() }
    Box(Modifier
        .fillMaxSize()
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionCenter) return@onPreviewKeyEvent false
            loading = !loading
            true
        }
        .focusRequester(focus)
        .focusable()) {
        Row(Modifier.offset(168.dp, 480.dp), horizontalArrangement = Arrangement.spacedBy(96.dp),
            verticalAlignment = Alignment.CenterVertically) {
            for (size in MarkSize.entries) LoadingMark(loading, size = size)
        }
        Image(picture, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.offset(960.dp, 0.dp).size(960.dp, 1080.dp))
        Row(Modifier.offset(1128.dp, 480.dp), horizontalArrangement = Arrangement.spacedBy(96.dp),
            verticalAlignment = Alignment.CenterVertically) {
            for (size in MarkSize.entries) LoadingMark(loading, size = size, color = Look.Dark.text, halo = Look.Player.knobShadow)
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
}
