package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.live.Channel
import com.vesper.tv.live.EpisodeReminder
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Programme
import com.vesper.tv.live.ProgrammeReminder
import com.vesper.tv.live.Reminder
import com.vesper.tv.live.ReminderTexts
import com.vesper.tv.live.Reminders
import com.vesper.tv.player.SOFT
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Pane
import com.vesper.tv.ui.look.panel
import com.vesper.tv.ui.look.unblurred
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.serializer.toUUID
import com.vesper.tv.ui.look.edgeBumps

// The notice's card, in board pixels: a card of glass at the screen's bottom right, 128 from its right edge as every
// page's side, as tall as its words and Vesper Home's pills need
private const val CARD_W = 800
private const val CARD_H = 240
private const val CARD_X = 1920 - 128 - CARD_W
private const val CARD_Y = 984 - CARD_H
private const val RADIUS = 34
/** Its picture, 16:9, and the words' column after it. */
private const val PICTURE_W = 304
private const val PICTURE_H = 171
private const val WORDS_X = 24 + PICTURE_W + 28
/** It rises this far as it fades in (240 ms; none with Menos animaciones), and fades out in 160. */
private const val RISE = 16
/** With no key it goes by itself after this. */
private const val HOLD_MS = 30_000L
/**
 * Its glass's tint. A sheet's without its blur is .81, which let a page's words under it show through the eyebrow: over
 * the pages it hides what lies under it as much as a frosted sheet does (its frost covers .92 of what lies under it, and
 * its tint .72 of the rest: .98 in all), and over the video it stays a translucent tint, as every panel there is.
 */
private const val NOTICE_TINT_PAGE = .975f
private const val NOTICE_TINT_VIDEO = .9f

/**
 * Vesper's notices of the household's reminders (live/ReminderAlarms.kt), over whatever shows, the player too: the first
 * one waiting, in a window of its own that takes the keys while it shows, so the screen under it keeps its focus where it
 * was. It tells Reminders whether Vesper is in front, as its activity starts and stops. A programme of the channel already
 * playing is not told ([watching]: the live player's channel).
 */
@Composable
internal fun ReminderHost(onVideo: Boolean, watching: () -> String?, onWatch: (Reminder) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val app = context.applicationContext
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> Reminders.inFront(app, true)
                Lifecycle.Event.ON_STOP -> Reminders.inFront(app, false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val notice = Reminders.notices.firstOrNull() ?: return
    if (notice is ProgrammeReminder && watching() == notice.channel) {
        LaunchedEffect(notice) { Reminders.dismissed(notice) }
        return
    }
    key(notice.id) {
        Popup(properties = PopupProperties(focusable = true, dismissOnBackPress = false, dismissOnClickOutside = false,
            clippingEnabled = false), onDismissRequest = { Reminders.dismissed(notice) }) {
            Board {
                // Its own window: its own root bumps at the pills' ends (ui/look/Bump.kt)
                Box(Modifier.edgeBumps()) {
                    ReminderCard(notice, onVideo,
                        onWatch = {
                            Reminders.dismissed(notice)
                            onWatch(notice)
                        },
                        onLater = { Reminders.dismissed(notice) })
                }
            }
        }
    }
}

/**
 * A reminder told in Vesper: a card of Vesper Home's glass, over the pages as over the player (where the glass is the
 * kit's tint with nothing blurred, [glass]: the Streamer cannot blur video), the same words and pills on both: the
 * programme's picture, else its channel's, or the series' backdrop; "EMPIEZA AHORA · LA 2" or "YA ESTÁ EN VESPER" in the
 * accent's capitals with the bell, over its name, when it is on or which episode, then Ver ahora and Ahora no (Vesper
 * Home's action pills), the first focused. Back, Ahora no or half a minute without a key let it go.
 */
@Composable
internal fun ReminderCard(reminder: Reminder, onVideo: Boolean, onWatch: () -> Unit, onLater: () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val appear = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    var keys by remember { mutableIntStateOf(0) }
    fun leave(then: () -> Unit) {
        if (leaving) return
        leaving = true
        scope.launch {
            appear.animateTo(0f, tween(160))
            then()
        }
    }
    LaunchedEffect(Unit) {
        launch { appear.animateTo(1f, tween(240, easing = SOFT)) }
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(keys) {
        delay(HOLD_MS)
        leave(onLater)
    }
    val styles = remember(look) { NoticeStyles(look) }
    val eyebrow = when (reminder) {
        is ProgrammeReminder -> stringResource(R.string.reminder_now) + " · " + reminder.channelName
        is EpisodeReminder -> stringResource(R.string.reminder_in_vesper)
    }
    val heading = when (reminder) {
        is ProgrammeReminder -> reminder.title
        is EpisodeReminder -> reminder.name
    }
    val line = when (reminder) {
        is ProgrammeReminder -> listOfNotNull(ReminderTexts.times(reminder.start, reminder.stop), reminder.subtitle).joinToString(" · ")
        is EpisodeReminder -> ReminderTexts.line(context, reminder)
    }
    Box(Modifier
        .fillMaxSize()
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent leaving
            keys++
            when {
                leaving -> true
                event.key == Key.Back -> {
                    leave(onLater)
                    true
                }
                else -> false
            }
        }) {
        Box(Modifier
            .offset { IntOffset(CARD_X.dp.roundToPx(), ((CARD_Y + RISE * Motion.moves * (1f - appear.value)).dp).roundToPx()) }
            .size(CARD_W.dp, CARD_H.dp)
            .graphicsLayer {
                alpha = appear.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            // Vesper Home's glass with nothing blurred under it (the Streamer cannot blur video, and its window lies over
            // pages whose frost it does not have), its tint as dense as a frosted sheet over the pages, so that their
            // words never show through its own, and a translucent tint over the video
            .drawBehind {
                val tint = if (onVideo) NOTICE_TINT_VIDEO else NOTICE_TINT_PAGE
                panel(RADIUS.dp.toPx(), unblurred(look.glassTint).copy(alpha = tint), Pane.SHEET)
            }) {
            Box(Modifier.offset(24.dp, ((CARD_H - PICTURE_H) / 2).dp).size(PICTURE_W.dp, PICTURE_H.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0x1EFFFFFF))) {
                NoticePicture(reminder)
            }
            Column(Modifier.offset(WORDS_X.dp, 24.dp).width((CARD_W - WORDS_X - 24).dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.bell, look.accent, size = 24.dp)
                    Spacer(Modifier.width(10.dp))
                    Caps(eyebrow, 20, look.accent)
                }
                Spacer(Modifier.height(8.dp))
                BasicText(heading, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                BasicText(line, style = styles.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.offset(WORDS_X.dp, (CARD_H - 68 - 24).dp).focusProperties {
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
            }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val watch = stringResource(R.string.live_watch)
                val later = stringResource(R.string.reminder_later)
                ActionPill(watch, Icons.play, onClick = { leave(onWatch) },
                    modifier = Modifier.focusRequester(first).focusProperties { left = FocusRequester.Cancel }, primary = true)
                ActionPill(later, Icons.close, onClick = { leave(onLater) }, modifier = Modifier.focusProperties { right = FocusRequester.Cancel })
            }
        }
    }
}

/** A reminder's channel as En directo offers it now: the lineup's, the library's, or an app's while its app is on the TV. */
internal suspend fun reminderChannel(context: Context, key: String): Channel? {
    val app = context.applicationContext
    LiveKeeper.load(app)
    LiveKeeper.find(key)?.let { return it }
    val apps = LiveApps.last ?: withContext(Dispatchers.IO) { LiveApps.read(app) }
    return LiveChannels.offered(LiveKeeper.lineup, apps.labels).firstOrNull { it.key == key }
}

/** What Ver ahora plays of a series that came: the household's next episode of it (as its page's button), null unknown. */
internal suspend fun reminderEpisode(context: Context, seriesId: String): Title? {
    val server = VesperApp.of(context).server() ?: return null
    val id = runCatching { seriesId.toUUID() }.getOrNull() ?: return null
    return try {
        withContext(Dispatchers.IO) { server.episodeToPlay(id) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Out.failure("reminders: the series' next episode not read", failed)
        null
    }
}

/** The card's picture: the programme's, else its channel's tone and letters; the series' backdrop; else a bell. */
@Composable
private fun NoticePicture(reminder: Reminder) {
    val art = when (reminder) {
        is ProgrammeReminder -> reminder.art
        is EpisodeReminder -> reminder.art
    }
    val channel = (reminder as? ProgrammeReminder)?.let { LiveKeeper.find(it.channel) }
    when {
        art != null -> Picture(artAt(art, 304, 171), 304, 171, Modifier.fillMaxSize())
        channel != null -> ChannelArt(channel, null as Programme?, 304, 171, Modifier.fillMaxSize())
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(Icons.bell, LocalLook.current.meta, size = 48.dp) }
    }
}

/** The card's words, Vesper Home's (the eyebrow is [Caps] in the accent): its name at 28, its line at 22. */
private class NoticeStyles(@Suppress("UNUSED_PARAMETER") look: Look) {
    val title = manrope(28, 800, Cinema.text, line = 36, tracking = -.01f)
    val meta = manrope(22, 500, Cinema.text.copy(alpha = .7f), line = 30)
}
