package com.vesper.tv.shots

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.TitleMarks
import com.vesper.tv.player.EndFor
import com.vesper.tv.player.EndPanel
import com.vesper.tv.player.EndRules
import com.vesper.tv.player.EndState
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.Playback
import com.vesper.tv.ui.PageMarks
import kotlinx.coroutines.CoroutineScope

/**
 * The end panel (player/EndPanel.kt) over the painted end of a film, as the player shows it once it is due: its
 * state set by hand as the read ahead sets it from Jellyfin (the title's marks, Más como esta through
 * [EndRules.picks]), and the focus where the panel puts it first. With [series], an invented series' last
 * episode: the rating alone. Nothing here reaches a server, and the plans press OK on no rating.
 */
@Composable
internal fun EndShot(series: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shown = remember { endStandIn(context.endHost(), scope, series) }
    val rise = with(LocalDensity.current) { 16.dp.roundToPx() }
    val frame = remember {
        Pictures.paint(context, Pictures.url(Art.BACKDROP, if (series) 41 else 32), 1920, 1080).asImageBitmap()
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        AnimatedVisibility(visible = true) {
            EndPanel(shown.end, shown.playback, rise, onOpen = {})
        }
    }
    // As PlayerControls focuses it: the rating on show, else Me encanta
    LaunchedEffect(shown) {
        val rating = shown.end.marks?.rating.orEmpty()
        repeat(3) {
            withFrameNanos { }
            if (shown.end.focus.restore(rating)) return@LaunchedEffect
        }
    }
}

private class EndStandIn(val end: EndState, val playback: Playback)

/** T3 · E6 of Distrito Bruma, the series' last on the server. */
private val lastEpisode: Title = Fakes.bruma.copy(id = Fakes.id("Distrito Bruma:3:6"), kind = Kind.EPISODE,
    episodeName = "Lo que la niebla guarda", season = 3, episode = 6, minutes = 52, seasons = null)

/** Más como esta as Jellyfin's similar titles come: the film itself among them, and one watched. */
private fun similar(): List<Title> =
    listOf(Fakes.altamar1.copy(played = true), Fakes.altamar2, Fakes.altamar3, Fakes.faro, Fakes.cobalto, Fakes.brujula,
        Fakes.marea).map { it.copy(art = it.backdrop?.replace("/backdrop/", "/card/"), cardLogo = it.logo) }

/** A Playback never started with the title playing set, and the panel's state as the read ahead leaves it. */
private fun endStandIn(activity: ComponentActivity, scope: CoroutineScope, series: Boolean): EndStandIn {
    val playback = Playback(activity, PlayerArgs(item = null, case = "shots", startS = 0, seconds = 0, refresh = "off",
        overlay = "osd", subs = "auto", muted = true, channel = null, ass = "off"))
    val title = if (series) lastEpisode else Fakes.altamar2
    endField(Playback::class.java, playback, "nowPlaying").value = NowPlaying(title, video = null, chapters = emptyList(),
        seriesId = if (series) Fakes.bruma.id else null, runtimeSeconds = (title.minutes ?: 0) * 60.0)
    val end = EndState(VesperApp.of(activity), playback, scope)
    // A film rated Me gusta; the series not rated yet
    val marks = PageMarks(activity, if (series) Fakes.bruma.id else title.id, series).apply {
        take(TitleMarks(played = !series, likes = if (series) null else true))
    }
    endField(EndState::class.java, end, "endFor").value = if (series) EndFor.SERIES else EndFor.FILM
    endField(EndState::class.java, end, "marks").value = marks
    endField(EndState::class.java, end, "seriesEnded").value = true
    if (!series) endField(EndState::class.java, end, "cards").value = EndRules.picks(similar(), title, emptySet())
    return EndStandIn(end, playback)
}

/** A Compose state kept behind a private setter. */
@Suppress("UNCHECKED_CAST")
private fun <T> endField(type: Class<T>, owner: T, name: String): MutableState<Any?> =
    type.getDeclaredField("$name\$delegate").apply { isAccessible = true }.get(owner) as MutableState<Any?>

private fun Context.endHost(): ComponentActivity = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.endHost()
    else -> error("No activity")
}
