package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
import com.vesper.tv.player.PlayerButton
import com.vesper.tv.player.SOFT
import com.vesper.tv.player.card
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.serializer.toUUID
import kotlin.math.roundToInt

// The notice's card, in board pixels: where the player's next episode's card stands (docs/redesign: ReproductorSiguiente)
private const val CARD_X = 1024
private const val CARD_Y = 776
private const val CARD_W = 800
private const val CARD_H = 208
private const val RADIUS = 26
/** Over the pages, Vesper Home's dark card, as tall as its pills need, its foot where the player's card has it. */
private const val PAGE_CARD_H = 226
private const val PAGE_RADIUS = 34
/** It rises this far as it fades in (Movimiento: 240 ms), and fades out in 160. */
private const val RISE = 16
/** With no key it goes by itself after this. */
private const val HOLD_MS = 30_000L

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

/**
 * A reminder told in Vesper (docs/redesign: ReproductorSiguiente's card, its place and its rise): the programme's picture,
 * else its channel's, or the series' backdrop; "EMPIEZA AHORA · LA 2" or "YA ESTÁ EN VESPER" over its name, when it is
 * on or which episode, then Ver ahora and Ahora no, the first focused. Over the player it is the player's dark card; over
 * the pages, Vesper Home's (a details card's ground and rim, its action pills). Back, Ahora no or half a minute without a
 * key let it go.
 */
@Composable
internal fun ReminderCard(reminder: Reminder, onVideo: Boolean, onWatch: () -> Unit, onLater: () -> Unit) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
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
    // Over the player its lift; over the pages Vesper Home's card stands on its own rim
    val shadow = if (onVideo) remember(scale) { Baked.shadow(CARD_W, CARD_H, RADIUS, VIDEO_LIFT, scale) } else null
    val styles = remember(look, onVideo) { NoticeStyles(look, onVideo) }
    val cardH = if (onVideo) CARD_H else PAGE_CARD_H
    val cardY = CARD_Y + CARD_H - cardH
    val eyebrow = when (reminder) {
        is ProgrammeReminder -> stringResource(R.string.reminder_now) + " · " + reminder.channelName
        is EpisodeReminder -> stringResource(R.string.reminder_in_vesper)
    }.uppercase()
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
            .offset { IntOffset(CARD_X.dp.roundToPx(), ((cardY + RISE * (1f - appear.value)).dp).roundToPx()) }
            .size(CARD_W.dp, cardH.dp)
            .graphicsLayer {
                alpha = appear.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .drawBehind {
                if (shadow != null) {
                    val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                    drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height))
                }
                if (onVideo) card(RADIUS.dp.toPx())
                else rimmed(Color(0xFF111520), PAGE_RADIUS.dp.toPx(), Color(0x45FFFFFF), 2.dp.toPx())
            }) {
            val top = if (onVideo) 0 else 6
            Box(Modifier.offset(18.dp, ((cardH - 171) / 2).dp).size(304.dp, 171.dp)
                .clip(RoundedCornerShape(if (onVideo) 14.dp else 20.dp))
                .background(if (onVideo) Look.Dark.chip else Color(0x1EFFFFFF))) {
                NoticePicture(reminder)
            }
            Row(Modifier.offset(346.dp, (24 + top).dp).width(426.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.bell, styles.eyebrow.color, size = 18.dp)
                BasicText(eyebrow, style = styles.eyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(x = 8.dp))
            }
            BasicText(heading, style = styles.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(346.dp, (52 + top).dp).width(426.dp))
            BasicText(line, style = styles.meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(346.dp, (88 + top).dp).width(426.dp))
            Row(Modifier.offset(346.dp, (if (onVideo) 128 else cardH - 68 - 22).dp).focusProperties {
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
            }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val watch = stringResource(R.string.live_watch)
                val later = stringResource(R.string.reminder_later)
                val firstModifier = Modifier.focusRequester(first).focusProperties { left = FocusRequester.Cancel }
                val lastModifier = Modifier.focusProperties { right = FocusRequester.Cancel }
                if (onVideo) {
                    PlayerButton(watch, Icons.play, small = true, onClick = { leave(onWatch) }, modifier = firstModifier)
                    PlayerButton(later, null, small = true, onClick = { leave(onLater) }, modifier = lastModifier)
                } else {
                    ActionPill(watch, Icons.play, onClick = { leave(onWatch) }, modifier = firstModifier, primary = true)
                    ActionPill(later, null, onClick = { leave(onLater) }, modifier = lastModifier)
                }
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

/** The card's words: the player's over the video, Vesper Home's elsewhere (the eyebrow in the accent, tracked). */
private class NoticeStyles(look: Look, onVideo: Boolean) {
    val eyebrow = if (onVideo) PlayerStyles.cardEyebrow else manrope(16, 700, look.accent, line = 20, tracking = .14f, tabular = true)
    val title = if (onVideo) PlayerStyles.cardTitle else manrope(26, 800, Cinema.text, line = 32, tracking = -.01f)
    val meta = if (onVideo) PlayerStyles.cardMeta else manrope(20, 500, Cinema.text.copy(alpha = .66f), line = 26)
}

private val VIDEO_LIFT = listOf(Shadow(16f, 30f, -12f, Look.Player.focusShadow))
