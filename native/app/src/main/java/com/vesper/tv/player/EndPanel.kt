package com.vesper.tv.player

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.SubtitleText
import com.vesper.tv.jellyfin.NowPlaying
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.Ratings
import com.vesper.tv.ui.LIFT_ROOM_BOTTOM
import com.vesper.tv.ui.LIFT_ROOM_TOP
import com.vesper.tv.ui.LandCard
import com.vesper.tv.ui.PageMarks
import com.vesper.tv.ui.PivotSpec
import com.vesper.tv.ui.RatingIcons
import com.vesper.tv.ui.RowFocus
import com.vesper.tv.ui.Seen
import com.vesper.tv.ui.liftedItem
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.Styles
import com.vesper.tv.ui.look.focusLift
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The ratings in the panel's order (ReproductorFinal: No me gusta, Me gusta, Me encanta). */
private val RATINGS = listOf(Ratings.DOWN, Ratings.UP, Ratings.LOVE)
/** The round buttons (76 px), their icons (.ic.l) and the room between them. */
private const val RATE_SIZE = 76
private const val RATE_ICON = 34
private const val RATE_GAP = 34
/** A focused round button's shadow (.pbtn.f). */
private val RATE_LIFT = listOf(Shadow(18f, 34f, -12f, Look.Player.buttonShadow))
/** The board's places: the left block, Más como esta's name, its cards and the hint under them. */
private const val LEFT_X = 120
private const val LEFT_Y = 560
private const val LEFT_W = 640
private const val ROW_X = 820
private const val ROW_TITLE_Y = 640
private const val CARDS_Y = 690
private const val HINT_Y = 962
private const val CARD_GAP = 24
/** Room left of the cards for the focused one's lift: the gap's width, so the card before it is out of sight. */
private const val ROW_ROOM = 24
private const val SCREEN_W = 1920
/** The scrim's band, from its top (the credits roll on above it). */
private const val SCRIM_Y = 380
private const val SCRIM_H = 700
/** The cards whose pictures load ahead: those in sight as it opens, and the next. */
private const val CARDS_AHEAD = 4
/** How long the line that says a rating was not saved stays. */
private const val NOTE_HOLD_MS = 3_200L
/** A read that failed (the server away) is tried again this much later, a few times at most. */
private const val READ_AGAIN_MS = 60_000L
private const val READ_TRIES = 3

/**
 * Where the panel's focus is kept while it hides (the controls over it, Back) and as it comes back: a rating,
 * or the card Más como esta was left on, its row where it was scrolled.
 */
@Stable
internal class EndFocus {
    val ratings = List(RATINGS.size) { FocusRequester() }
    val row = RowFocus()
    val list = LazyListState()
    /** The rating last focused; null before the panel first took the focus. */
    var rating: Int? = null
    var onCards = false

    /** The focus back where it was left; the first time on the rating on show ([shown]), else on Me encanta. */
    fun restore(shown: String): Boolean {
        if (onCards && row.restore()) return true
        val index = rating ?: RATINGS.indexOf(shown).takeIf { it >= 0 } ?: RATINGS.lastIndex
        return runCatching { ratings[index].requestFocus() }.getOrDefault(false)
    }
}

/**
 * The end panel's state for the title playing (spec: When a film ends, kept from Kodyfin's skipping.Session and
 * filmend): for a film, and for an episode its series' look-up found none after (the series' last on the server),
 * unless Ajustes' Al acabar una película says No mostrar. What it shows is read ahead, never at the credits: half
 * way through, the title's marks (a series' for its last episode) and, for a film, Más como esta; the cards'
 * pictures load a minute and a half before it opens. Where the credits start ([EndCredits.ending]): a sure credits mark
 * of the skips' plan (SkipPlans), or the file's credits chapter, else the dialogue (a probable mark of the segment
 * databases near its last line), read 45 s into playback with the same fetch as ¿Qué me he perdido? (one request,
 * the server's first reading of a file is slow), else the length; where the dialogue can be read it waits for it,
 * so a title resumed near its end is not covered by the length's guess. It is [due] while playback is in one of its
 * windows (it steps aside for a scene after the credits); Back hides it until a seek before them.
 */
@Stable
internal class EndState(private val app: VesperApp, private val playback: Playback, private val scope: CoroutineScope) {
    /** What it is for; null where it never shows (or while an episode's look-up has not answered). */
    var endFor by mutableStateOf<EndFor?>(null)
        private set
    /** Playback is in one of its windows, what it shows is read and Back has not hidden it. */
    var due by mutableStateOf(false)
        private set
    /** Its rating: the film's marks, or its series', once Jellyfin said them. */
    var marks by mutableStateOf<PageMarks?>(null)
        private set
    /** Más como esta, a film's (none for a series). */
    var cards by mutableStateOf<List<Title>>(emptyList())
        private set
    /** A series' last episode: whether the series has ended (Último capítulo, else Último disponible). */
    var seriesEnded by mutableStateOf(false)
        private set
    var focus by mutableStateOf(EndFocus())
        private set

    private var title: UUID? = null
    private var on = true
    /** Where playback began: the dialogue is read once 45 s have played from there. */
    private var startedAt = -1L
    private var lengthMs = 0L
    private var windows: List<Span> = emptyList()
    /** The speech lines, once read; null while unknown. */
    private var found: List<Span>? = null
    private var stale = true
    /** The skips' plan the windows were last worked out from: a new one works them out again. */
    private var planRead: SkipPlan? = null
    /** The title has a text track to read its dialogue from. */
    private var readable = false
    private var dialogueAsked = false
    /** Where the credits start is as sure as it gets: a chapter says it, or the dialogue was read or cannot be. */
    private var settled = false
    private var reading = false
    private var read = false
    private var tries = 0
    private var readAgainAt = 0L
    private var preloaded = false
    private var away = false
    private val jobs = mutableListOf<Job>()

    /** Where playback is (the controls' loop, four times a second): reads ahead, works out the windows, and whether it is due. */
    fun follow(positionMs: Long, durationMs: Long) {
        val now = playback.nowPlaying ?: return
        if (now.title.id != title) start(now)
        if (startedAt < 0) startedAt = positionMs
        if (endFor == null) endFor = EndRules.endFor(now.title.kind, playback.nextKnown, playback.next != null, on)
        val kind = endFor ?: return
        if (durationMs <= 0) return
        // The skips' plan: the file's chapters at once, the segment databases' marks as they answer (SkipPlans)
        val plan = playback.plan
        if (plan !== planRead) {
            planRead = plan
            stale = true
        }
        val credits = SkipPlans.credits(plan, durationMs)
        val scene = plan.scene.takeIf { credits != null }
        if (!settled && (EndCredits.settles(credits, durationMs) || !readable)) settled = true
        if (!settled && !dialogueAsked && EndRules.dialogueNow(startedAt, positionMs)) {
            dialogueAsked = true
            readDialogue(now)
        }
        if (stale || durationMs != lengthMs) {
            stale = false
            lengthMs = durationMs
            EndCredits.ending(durationMs, credits, scene, found, film = kind == EndFor.FILM)?.let { ending ->
                windows = EndCredits.windows(ending, durationMs)
                Out.i("end: ${kind.name.lowercase()}, credits by ${ending.source.name.lowercase()} at ${ending.startMs / 1000} s " +
                    "of ${durationMs / 1000} s, ${ending.scenes.size} scenes after them, ${windows.size} windows")
            }
        }
        if (!read && !reading && tries < READ_TRIES && EndRules.readNow(positionMs, durationMs) &&
            SystemClock.elapsedRealtime() >= readAgainAt) {
            readAhead(now, kind)
        }
        val first = windows.firstOrNull()
        if (read && !preloaded && first != null && positionMs >= first.fromMs - EndRules.PRELOAD_MS) {
            preloaded = true
            preload(now)
        }
        if (away && EndRules.hiddenEnds(windows, positionMs)) away = false
        val was = due
        due = read && settled && !away && EndRules.due(windows, positionMs)
        if (due && !was) Out.i("end: shown at ${positionMs / 1000} s")
    }

    /** Back: the credits run on without it; a seek back before them brings it again. */
    fun hide() {
        away = true
        due = false
        Out.i("end: hidden")
    }

    /** A new title in this player: nothing of the last one's. */
    private fun start(now: NowPlaying) {
        jobs.forEach { it.cancel() }
        jobs.clear()
        title = now.title.id
        on = playback.settings.filmEnd
        endFor = null
        due = false
        marks = null
        cards = emptyList()
        seriesEnded = false
        focus = EndFocus()
        startedAt = -1L
        lengthMs = 0L
        windows = emptyList()
        found = null
        stale = true
        planRead = null
        readable = now.sourceId != null && SubtitleText.ranked(now.texts).isNotEmpty()
        dialogueAsked = false
        settled = false
        reading = false
        read = false
        tries = 0
        readAgainAt = 0L
        preloaded = false
        away = false
    }

    /** The dialogue's lines, from its best full text track, kept or fetched (the recaps' own fetch). */
    private fun readDialogue(now: NowPlaying) {
        val server = app.server()
        val source = now.sourceId
        if (server == null || source == null) {
            settled = true
            return
        }
        val id = now.title.id
        jobs += scope.launch {
            val started = SystemClock.elapsedRealtime()
            val cues = try {
                app.recaps.dialogue(server, id, source, now.texts, now.runtimeSeconds / 60.0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("end: dialogue not read", e)
                null
            }
            if (title != id) return@launch
            // Without a full track the length decides
            if (cues != null) {
                val lines = withContext(Dispatchers.Default) { EndCredits.lines(cues, listOf(now.title.name)) }
                found = lines
                Out.i("end: ${lines.size} lines of ${cues.size} cues in ${SystemClock.elapsedRealtime() - started} ms")
            }
            stale = true
            settled = true
        }
    }

    /** The rating's marks and the record's word on them, and a film's cards, without its No me gusta titles. */
    private fun readAhead(now: NowPlaying, kind: EndFor) {
        val server = app.server() ?: return
        val id = (if (kind == EndFor.SERIES) now.seriesId else now.title.id) ?: return
        reading = true
        tries++
        jobs += scope.launch {
            val started = SystemClock.elapsedRealtime()
            try {
                val record = withContext(Dispatchers.IO) { runCatching { Ratings.read(app) }.getOrDefault(emptyMap()) }
                val known = withContext(Dispatchers.IO) { server.endMarks(id) }
                val similar = if (kind != EndFor.FILM) emptyList() else try {
                    withContext(Dispatchers.IO) { server.similarCards(id) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Out.failure("end: similar titles not read", e)
                    emptyList()
                }
                if (title != now.title.id) return@launch
                marks = PageMarks(app, id, kind == EndFor.SERIES).apply {
                    take(known.marks, known.copies)
                    takeEntry(record[MyListDates.key(id.toString())])
                }
                cards = EndRules.picks(similar, now.title, record.filterValues { it.rating == Ratings.DOWN }.keys) { Seen.of(it) }
                seriesEnded = known.ended
                read = true
                Out.i("end: read in ${SystemClock.elapsedRealtime() - started} ms, ${cards.size} cards")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Out.failure("end: marks not read", e)
                readAgainAt = SystemClock.elapsedRealtime() + READ_AGAIN_MS
            } finally {
                // A read cancelled for the next title leaves that title's alone
                if (title == now.title.id) reading = false
            }
        }
    }

    /** The logo's and the first cards' pictures into memory, as the panel asks for them, so they show as it opens. */
    private fun preload(now: NowPlaying) {
        val loader = SingletonImageLoader.get(app)
        val requests = buildList {
            now.title.logo?.let { add(ImageRequest.Builder(app).data(it).size(Server.LOGO_W, Server.LOGO_H).scale(Scale.FIT).build()) }
            for (card in cards.take(CARDS_AHEAD)) {
                card.art?.let {
                    add(ImageRequest.Builder(app).data(it).size(Server.LANDSCAPE_W, Server.LANDSCAPE_H).scale(Scale.FILL).build())
                }
                card.cardLogo?.let {
                    add(ImageRequest.Builder(app).data(it).size(Server.CARD_LOGO_W, Server.CARD_LOGO_H).scale(Scale.FIT).build())
                }
            }
        }
        jobs += scope.launch { for (request in requests) loader.execute(request) }
    }
}

@Composable
internal fun rememberEndState(playback: Playback, scope: CoroutineScope): EndState {
    val app = VesperApp.of(LocalContext.current)
    return remember(playback) { EndState(app, playback, scope) }
}

/**
 * The end panel (docs/redesign: ReproductorFinal; Kodyfin's, spec: When a film ends): over the credits, which roll
 * on above its scrim, what ended (Has terminado and the logo; a series' last episode by its numbers), ¿Qué te ha
 * parecido? with No me gusta, Me gusta and Me encanta (written as the page's Valorar writes them, [PageMarks]),
 * and for a film Más como esta, whose OK opens the title's page in place of the player ([onOpen]). Left and Right
 * go along the ratings and the cards; Back and Up and Down are the controls' ([PlayerControls]). It rises 16 px as
 * it fades in.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun AnimatedVisibilityScope.EndPanel(end: EndState, playback: Playback, rise: Int, onOpen: ((Title) -> Unit)?) {
    val now = playback.nowPlaying ?: return
    val marks = end.marks ?: return
    val kind = end.endFor ?: return
    val cards = end.cards
    // The player's layers are dark in every mode: the cards take Oscuro's look, with the household's accent
    val look = LocalLook.current
    val dark = remember(look.accentName) { Look(Mode.OSCURO, look.accentName) }
    val styles = remember(dark) { Styles(dark) }
    CompositionLocalProvider(LocalLook provides dark, LocalStyles provides styles) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.offset(y = SCRIM_Y.dp).fillMaxWidth().height(SCRIM_H.dp).background(Brush.verticalGradient(
                0f to Look.Player.endScrim[0], .38f to Look.Player.endScrim[1], 1f to Look.Player.endScrim[2])))
            Box(Modifier.fillMaxSize()
                .animateEnterExit(enter = slideInVertically(tween(RISE_MS, easing = SOFT)) { rise }, exit = ExitTransition.None)) {
                RatingBlock(end, now, marks, kind, cards.isNotEmpty(), Modifier.offset(LEFT_X.dp, LEFT_Y.dp))
                if (cards.isNotEmpty()) SimilarRow(end.focus, cards, onOpen)
            }
        }
    }
}

/** The left block: what ended, its logo, the question, the three ratings and the line under them. */
@Composable
private fun RatingBlock(end: EndState, now: NowPlaying, marks: PageMarks, kind: EndFor, hasCards: Boolean, modifier: Modifier) {
    val focus = end.focus
    val shown = marks.rating
    var focused by remember { mutableStateOf<String?>(null) }
    Column(modifier.width(LEFT_W.dp)) {
        val eyebrow = when (kind) {
            EndFor.FILM -> stringResource(R.string.end_finished)
            // "T3 · E6 · Último capítulo"
            EndFor.SERIES -> {
                val season = now.title.season
                val number = now.title.episode
                val numbers = if (season != null && number != null) stringResource(R.string.season_episode, season, number)
                    else now.title.episodeName
                listOfNotNull(numbers, stringResource(if (end.seriesEnded) R.string.end_last_episode else R.string.end_last_available))
                    .joinToString(" · ")
            }
        }
        BasicText(eyebrow.uppercase(), style = PlayerStyles.endEyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))
        PlayerLogo(now.title.logo, now.title.name, 460, 90, nameWidth = LEFT_W)
        Spacer(Modifier.height(30.dp))
        val question = when {
            kind == EndFor.FILM -> R.string.end_question
            end.seriesEnded -> R.string.end_question_series
            else -> R.string.end_question_current
        }
        BasicText(stringResource(question), style = PlayerStyles.endQuestion, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(RATE_GAP.dp)) {
            RATINGS.forEachIndexed { index, rating ->
                val last = index == RATINGS.lastIndex
                RateButton(rating, picked = rating == shown, focus.ratings[index],
                    Modifier
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                            if (index == 0) left = FocusRequester.Cancel
                            if (last && !hasCards) right = FocusRequester.Cancel
                        }
                        // Right from Me encanta: the card Más como esta was left on
                        .then(if (last && hasCards) Modifier.onPreviewKeyEvent { event ->
                            event.key == Key.DirectionRight && event.type == KeyEventType.KeyDown && focus.row.restore()
                        } else Modifier),
                    onFocus = { has ->
                        if (has) {
                            focused = rating
                            focus.rating = index
                            focus.onCards = false
                        } else if (focused == rating) focused = null
                    },
                    onClick = { marks.rate(rating) })
            }
        }
        Spacer(Modifier.height(26.dp))
        // A refusal for a while; on the rating on show, that OK takes it back; else what a rating does
        val refusal = marks.note
        LaunchedEffect(refusal) {
            if (refusal == null) return@LaunchedEffect
            delay(NOTE_HOLD_MS)
            marks.note = null
        }
        val line = refusal ?: if (focused != null && focused == shown && shown != Ratings.NONE) stringResource(R.string.end_yours)
            else stringResource(R.string.end_note)
        Crossfade(line, animationSpec = tween(160), label = "note") { text ->
            BasicText(text, style = PlayerStyles.endNote, maxLines = 2)
        }
        // Without cards the hint stays in this block
        if (!hasCards) {
            Spacer(Modifier.height(8.dp))
            BasicText(stringResource(R.string.end_hint), style = PlayerStyles.endNote, maxLines = 2)
        }
    }
}

/**
 * A rating's round button (.pbtn on .tint-s, 76 px): focused, light and 6 % larger with its shadow; the rating on
 * show ([picked]) in the open pill's veil and ring, its icon in the accent. Its name under it, crossfading to the
 * focused weight, both laid out so the buttons never move.
 */
@Composable
private fun RateButton(rating: String, picked: Boolean, requester: FocusRequester, modifier: Modifier, onFocus: (Boolean) -> Unit,
                       onClick: () -> Unit) {
    val scale = LocalDensity.current.density
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val shadow = remember(scale) { Baked.shadow(RATE_SIZE, RATE_SIZE, RATE_SIZE / 2, RATE_LIFT, scale) }
    val accent = LocalLook.current.accentOnArt
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(modifier
            .size(RATE_SIZE.dp)
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .graphicsLayer {
                val grown = 1f + .06f * lift.value
                scaleX = grown
                scaleY = grown
            }
            .drawBehind {
                val p = lift.value
                val radius = size.height / 2
                if (p > .01f) {
                    val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                    drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
                }
                if (p < .99f) {
                    if (picked) chosen(radius) else tint(radius)
                }
                if (p > .01f) drawRoundRect(Look.Dark.text.copy(alpha = p), cornerRadius = CornerRadius(radius))
            },
            contentAlignment = Alignment.Center) {
            Icon(RatingIcons.of(rating), lerp(if (picked) accent else Look.Dark.text, Look.Dark.ink, lift.value), size = RATE_ICON.dp)
        }
        Box(contentAlignment = Alignment.Center) {
            val label = stringResource(RatingIcons.label(rating))
            BasicText(label, style = PlayerStyles.endLabel, maxLines = 1, modifier = Modifier.graphicsLayer { alpha = 1f - lift.value })
            BasicText(label, style = PlayerStyles.endLabelOn, maxLines = 1, modifier = Modifier.graphicsLayer { alpha = lift.value })
        }
    }
}

/** The rating on show, as the pill whose panel is open (QuienEsEste): a light veil inside a ring. */
private fun DrawScope.chosen(radius: Float) {
    val ring = 1.5.dp.toPx()
    drawRoundRect(Look.Player.pillActive, cornerRadius = CornerRadius(radius))
    drawRoundRect(Look.Player.pillActiveRing, topLeft = Offset(ring / 2, ring / 2), size = Size(size.width - ring, size.height - ring),
        cornerRadius = CornerRadius(radius - ring / 2), style = Stroke(ring))
}

/**
 * Más como esta: its name, the landscape cards with their line ("2016 · 1 h 56 min · Vista"), and the hint under
 * them. The focused card settles where the first one starts, as Inicio's rows and Kodyfin's (focusposition 0), the
 * ones before it gliding out past the row's left edge.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SimilarRow(focus: EndFocus, cards: List<Title>, onOpen: ((Title) -> Unit)?) {
    val density = LocalDensity.current
    val pivot = remember(density) { PivotSpec(with(density) { ROW_ROOM.dp.toPx() }) }
    BasicText(stringResource(R.string.row_similar), style = PlayerStyles.endRow, maxLines = 1,
        modifier = Modifier.offset(ROW_X.dp, ROW_TITLE_Y.dp))
    CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
        LazyRow(
            state = focus.list,
            modifier = Modifier.offset((ROW_X - ROW_ROOM).dp, (CARDS_Y - LIFT_ROOM_TOP).dp).width((SCREEN_W - ROW_X + ROW_ROOM).dp)
                .then(focus.row.row()),
            contentPadding = PaddingValues(start = ROW_ROOM.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp, bottom = LIFT_ROOM_BOTTOM.dp),
            horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp),
        ) {
            itemsIndexed(cards, key = { _, title -> title.id }) { index, title ->
                val modifier = focus.row.card(index, cards.size).focusProperties {
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                    if (index == 0) left = focus.ratings.last()
                    if (index == cards.lastIndex) right = FocusRequester.Cancel
                }
                Column(Modifier.liftedItem()) {
                    LandCard(title, modifier, onFocused = { focus.onCards = true }, onClick = { onOpen?.invoke(title) },
                        mark = false, seen = Seen.of(title))
                    Spacer(Modifier.height(14.dp))
                    BasicText(caption(title), style = PlayerStyles.endCaption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(CardShape.LAND.w.dp))
                }
            }
        }
    }
    BasicText(stringResource(R.string.end_hint), style = PlayerStyles.endNote, maxLines = 1, modifier = Modifier.offset(ROW_X.dp, HINT_Y.dp))
}

/** A card's line: its year, its length and whether it was watched (as its tick, ui/Seen.kt). */
@Composable
private fun caption(title: Title): String {
    val seen = stringResource(R.string.saga_seen)
    return listOfNotNull(title.year?.toString(), title.minutes?.let { spokenMinutes(it) }, seen.takeIf { Seen.of(title) })
        .joinToString(" · ")
}
