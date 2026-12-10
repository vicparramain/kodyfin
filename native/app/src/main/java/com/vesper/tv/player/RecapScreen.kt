package com.vesper.tv.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.CatchUpView
import com.vesper.tv.ai.Last
import com.vesper.tv.ai.NoText
import com.vesper.tv.ai.Recap
import com.vesper.tv.ai.RecapState
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.ui.GUTTER
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import kotlinx.coroutines.android.awaitFrame
import java.time.Instant
import java.util.Locale

/** The paragraphs' column (PonmeAlDia: 980 wide, lines 38 apart, 20 between paragraphs). */
private const val RECAP_WIDTH = 980
private const val RECAP_LINE = 38
private const val RECAP_GAP = 20
/**
 * The paragraphs' room: from 324 (the eyebrow, the logo and the line above them) to 842, which leaves the
 * buttons (44 + 64) clear of the note at the foot (at 990).
 */
private const val RECAP_ROOM = 518

/** Whether paragraphs fit Ponme al día's column, measured as they will draw (Recap.fitted cuts them to it). */
@Composable
internal fun rememberRecapFits(): (List<String>) -> Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(measurer, density) {
        { paragraphs: List<String> ->
            val width = with(density) { RECAP_WIDTH.dp.roundToPx() }
            val lines = paragraphs.sumOf {
                measurer.measure(it, PlayerStyles.recapText, constraints = Constraints(maxWidth = width)).lineCount
            }
            lines * RECAP_LINE + (paragraphs.size - 1).coerceAtLeast(0) * RECAP_GAP <= RECAP_ROOM
        }
    }
}

/**
 * Ponme al día's screen (docs/redesign: PonmeAlDia), and ¿Qué me he perdido?'s: over the paused video or
 * the title's backdrop, the dim, the eyebrow with its spark, the logo, where the text stops, the text (or
 * Gemini at work, or why there is none), the buttons and the note at the foot. Dark in every mode. The
 * text fades in and the buttons glide down with it; the first button keeps the focus all along. [inset]: where the
 * column starts, 120 over the video, the page's gutter over a page, whose rail stays on show (from 120 the text ran
 * under it).
 */
@Composable
internal fun RecapScreen(
    eyebrow: String,
    title: Title,
    line: String?,
    state: RecapState,
    working: String,
    empty: String,
    note: String,
    first: FocusRequester,
    onResume: () -> Unit,
    onClose: (() -> Unit)?,
    inset: Int = 120,
) {
    val locale = LocalContext.current.resources.configuration.locales[0] ?: Locale.ROOT
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(Look.Player.recapDim))) {
        Column(Modifier.offset(inset.dp, 120.dp).width(RECAP_WIDTH.dp)) {
            Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.spark, LocalLook.current.accentOnArt, size = 22.dp)
                BasicText(eyebrow.uppercase(locale), style = PlayerStyles.recapEyebrow, maxLines = 1)
            }
            Spacer(Modifier.height(22.dp))
            PlayerLogo(title.logo, title.name, 420, 78, nameWidth = RECAP_WIDTH)
            Spacer(Modifier.height(20.dp))
            BasicText(line.orEmpty(), style = PlayerStyles.recapLine, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.height(28.dp))
            Spacer(Modifier.height(34.dp))
            AnimatedContent(state, label = "recap",
                transitionSpec = {
                    fadeIn(tween(FADE_IN_MS, delayMillis = 60, easing = SOFT)) togetherWith fadeOut(tween(FADE_OUT_MS)) using
                        SizeTransform(clip = false) { _, _ -> tween(PANEL_MS, easing = SOFT) }
                }) { shown ->
                when (shown) {
                    is RecapState.Ready -> Column(verticalArrangement = Arrangement.spacedBy(RECAP_GAP.dp)) {
                        // Recap.fitted cut them to the room; one sentence still too long ends in an ellipsis
                        for (paragraph in shown.paragraphs) {
                            BasicText(paragraph, style = PlayerStyles.recapText, maxLines = RECAP_ROOM / RECAP_LINE,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    is RecapState.Working -> BasicText(if (shown.reading) stringResource(R.string.recap_reading) else working,
                        style = PlayerStyles.recapText.copy(color = Look.Dark.meta))
                    is RecapState.Empty -> BasicText(empty, style = PlayerStyles.recapText)
                }
            }
            Spacer(Modifier.height(44.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PlayerButton(stringResource(R.string.player_keep_watching), Icons.play, onClick = onResume,
                    modifier = Modifier.focusRequester(first).focusProperties {
                        left = FocusRequester.Cancel
                        up = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                        if (onClose == null) right = FocusRequester.Cancel
                    })
                if (onClose != null) {
                    PlayerButton(stringResource(R.string.recap_close), null, onClick = onClose,
                        modifier = Modifier.focusProperties {
                            right = FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        })
                }
            }
        }
        BasicText(note, style = PlayerStyles.recapNote, maxLines = 2,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = inset.dp, bottom = 64.dp).width(1100.dp))
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

private const val FADE_IN_MS = 220
private const val FADE_OUT_MS = 160

/** Why a recap has no text, in words. [minutes]: ¿Qué me he perdido?'s window. */
@Composable
private fun emptyText(why: NoText?, minutes: Int = 10): String = when (why) {
    NoText.NO_KEY -> stringResource(R.string.recap_no_key)
    NoText.NOTHING_SEEN -> stringResource(R.string.recap_nothing_seen)
    NoText.NO_SUBTITLES -> stringResource(R.string.recap_no_subtitles)
    NoText.QUIET -> pluralStringResource(R.plurals.missed_quiet, minutes, minutes)
    NoText.QUOTA -> stringResource(R.string.recap_quota)
    NoText.KEY -> stringResource(R.string.recap_key)
    // ¿Quién es este?'s and Buscar una escena's alone
    NoText.FAILED, NoText.NOBODY, NoText.NOT_FOUND, NoText.NOT_HEARD, NoText.NO_VOICE, null -> stringResource(R.string.recap_failed)
}

/** "Hasta T1 · E2, minuto 35 · lo dejaste hace 12 días" (PonmeAlDia). */
@Composable
private fun catchUpLine(last: Last?, lastPlayed: String): String? {
    last ?: return null
    val until = when {
        last.ref.isEmpty() -> stringResource(R.string.recap_until_minute, last.until ?: 0)
        last.until != null -> stringResource(R.string.recap_until_episode_minute, last.ref, last.until)
        else -> stringResource(R.string.recap_until_end, last.ref)
    }
    val ago = leftAgo(lastPlayed)
    return if (ago == null) until else "$until · $ago"
}

/** When the title was last played, "lo dejaste hace 12 días": days under two weeks, then weeks, then months. */
@Composable
internal fun leftAgo(lastPlayed: String): String? = Recap.ago(lastPlayed, Instant.now())?.let { (unit, count) ->
    when (unit) {
        Recap.Ago.TODAY -> stringResource(R.string.recap_left_today)
        Recap.Ago.YESTERDAY -> stringResource(R.string.recap_left_yesterday)
        Recap.Ago.DAYS -> pluralStringResource(R.plurals.recap_left_days, count, count)
        Recap.Ago.WEEKS -> pluralStringResource(R.plurals.recap_left_weeks, count, count)
        Recap.Ago.MONTHS -> pluralStringResource(R.plurals.recap_left_months, count, count)
    }
}

/**
 * Ponme al día over a title's page (Pelicula, Serie): made once for the point where it was left, kept,
 * and shown as it comes. [onResume] goes on with it (Reanudar, Seguir con); [onClose] back to the page.
 */
@Composable
internal fun CatchUpScreen(title: Title, film: Boolean, first: FocusRequester, onResume: () -> Unit, onClose: () -> Unit) {
    val app = VesperApp.of(LocalContext.current)
    val fits = rememberRecapFits()
    var view by remember(title.id) { mutableStateOf(CatchUpView()) }
    LaunchedEffect(title.id) {
        app.recaps.catchUp(title.id, film, fits) { view = it }
    }
    RecapScreen(stringResource(R.string.catch_up), title, catchUpLine(view.last, view.lastPlayed), view.state,
        working = stringResource(R.string.recap_working), empty = emptyText((view.state as? RecapState.Empty)?.why),
        note = stringResource(if (film) R.string.recap_note_film else R.string.recap_note_series),
        first = first, onResume = onResume, onClose = onClose, inset = GUTTER)
}

/**
 * Ponme al día from its offer at playback (Kodyfin's): the recap the offer made for where the title was left, never
 * asked again, over the video the offer paused; [onResume] closes it and the video plays again.
 */
@Composable
internal fun OfferedCatchUp(title: Title, film: Boolean, view: CatchUpView, onResume: () -> Unit) {
    val first = remember { FocusRequester() }
    RecapScreen(stringResource(R.string.catch_up), title, catchUpLine(view.last, view.lastPlayed), view.state,
        working = stringResource(R.string.recap_working), empty = emptyText((view.state as? RecapState.Empty)?.why),
        note = stringResource(if (film) R.string.recap_note_film else R.string.recap_note_series),
        first = first, onResume = onResume, onClose = null)
}

/**
 * ¿Qué me he perdido? over the paused video: the last ten minutes up to the moment playing, from its
 * dialogue (read ahead while it played). [onResume] closes it, and the video plays again.
 */
@Composable
internal fun MissedScreen(playback: Playback, positionMs: Long, onResume: () -> Unit) {
    val now = playback.nowPlaying ?: return
    val app = VesperApp.of(LocalContext.current)
    val fits = rememberRecapFits()
    val first = remember { FocusRequester() }
    var state by remember(now.title.id, positionMs) { mutableStateOf<RecapState>(RecapState.Working()) }
    LaunchedEffect(now.title.id, positionMs) {
        app.recaps.missed(now.title.id, now.sourceId, now.texts, now.runtimeSeconds / 60.0, positionMs / 1000.0, fits) { state = it }
    }
    val minutes = ((positionMs / 1000.0).coerceAtMost(Recap.WINDOW) / 60.0).let { kotlin.math.ceil(it).toInt() }.coerceAtLeast(1)
    RecapScreen(stringResource(R.string.player_missed), now.title,
        pluralStringResource(R.plurals.missed_last_minutes, minutes, minutes), state,
        working = stringResource(R.string.missed_working), empty = emptyText((state as? RecapState.Empty)?.why, minutes),
        note = stringResource(R.string.missed_note), first = first, onResume = onResume, onClose = null)
}
