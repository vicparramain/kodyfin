package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Ficha
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.marathon.Goal
import com.vesper.tv.marathon.Marathon
import com.vesper.tv.marathon.MarathonWords
import com.vesper.tv.marathon.Marathons
import com.vesper.tv.marathon.Plan
import com.vesper.tv.marathon.PlanReads
import com.vesper.tv.marathon.PlanWords
import com.vesper.tv.marathon.Progress
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.PillButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Otra fecha starts a week from today (today counted), as Kodyfin's date dialog did, and goes a year ahead at most. */
private const val TYPED_FIRST_DAYS = 6L
private const val TYPED_MOST_DAYS = 365L

/**
 * What a plan's dialogs offer, read as the button took the focus: the episode it counts [from], the minutes each episode
 * left takes, the goals, where a running plan stands, all as of [today].
 */
internal class PlanAsk(val from: UUID, val minutes: List<Double>, val goals: List<Goal>, val progress: Progress?, val today: LocalDate)

/** The plan's dialog on show: the goals, Otra fecha's day, or Tu maratón. */
internal sealed interface PlanDialog {
    class Goals(val ask: PlanAsk) : PlanDialog
    data class Typed(val ask: PlanAsk, val day: LocalDate) : PlanDialog
    class Standing(val ask: PlanAsk) : PlanDialog
}

/**
 * Plan de maratón on a series' page (Kodyfin's spec: Plan de maratón; docs/redesign: Serie's round calendar between Ponme al
 * día and the heart): the button shows while there is an episode to go on with and [Marathon.MIN_LEFT] unwatched, or
 * while the series' plan runs (its calendar in the accent). Its focus reads the episodes from the one the household is at
 * (read only) and what TMDb says comes next, so OK opens at once the goals in the glass dialog, each with its pace; with
 * the series' plan running, Tu maratón says where it stands, with Cambiar la fecha and Cancelar el plan. A goal picked
 * starts the plan, said at the page's top. One plan at a time: a new one replaces another series' (the dialog says so).
 * Kept on the device alone ([Marathons]).
 */
@Stable
internal class MarathonPage(val series: UUID, val name: String, private val reads: PlanReads) {
    val button = FocusRequester()
    /** This series' plan while it runs. */
    var plan by mutableStateOf<Plan?>(null)
    /** Another series' plan, which a new one replaces. */
    var other by mutableStateOf<Plan?>(null)
    var dialog by mutableStateOf<PlanDialog?>(null)
    /** The plan made, said at the page's top. */
    var note by mutableStateOf<String?>(null)
    /** The focus goes back to the button as a dialog closes. */
    var back by mutableStateOf(false)
    /** The episode to go on with, and the series' TMDb id: the page's, as it reads them. */
    var next: UUID? = null
    var tmdb: Int? = null
    private var asked: Deferred<PlanAsk?>? = null
    private var opening = false

    /** The plans kept, read again as the page opens and as a plan changes. */
    suspend fun load(context: Context) {
        val kept = withContext(Dispatchers.IO) { Marathons.read(context) }?.takeIf { !it.last.isBefore(LocalDate.now()) }
        plan = kept?.takeIf { it.series == series }
        other = kept?.takeIf { it.series != series }
    }

    /** Whether the page shows the button: something to go on with and two unwatched, or the series' plan running. */
    fun shows(ficha: Ficha?): Boolean {
        ficha ?: return false
        if (ficha.next == null) return false
        val unwatched = ficha.seasons.filter { it.number != 0 }.sumOf { (it.episodes - it.watched).coerceAtLeast(0) }
        return plan != null || unwatched >= Marathon.MIN_LEFT
    }

    /** What was read goes: the page was read again (after the player, a mark), or the plan changed. */
    fun forget() {
        asked = null
    }

    /** The reads the dialogs need, once: as the button takes the focus, else as OK is pressed. */
    fun ahead(scope: CoroutineScope): Deferred<PlanAsk?> = asked?.takeIf { !it.isCancelled } ?: scope.async {
        val running = plan
        val from = running?.start ?: next ?: return@async null
        val today = LocalDate.now()
        try {
            val coming = async { runCatching { reads.coming(series, tmdb) }.getOrNull() }
            val episodes = reads.episodes(series, from)
            val minutes = Marathon.durations(Marathon.pending(episodes))
            val goals = Marathon.goals(minutes, today, Marathon.premiere(coming.await(), today))
            PlanAsk(from, minutes, goals, running?.let { Marathon.progress(it, episodes, today, ZoneId.systemDefault()) }, today)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("marathon: Jellyfin failed", failed)
            null
        }
    }.also { asked = it }

    /** OK on the button: Tu maratón while the series' plan runs, else the goals; a note when Jellyfin did not answer. */
    fun open(context: Context, scope: CoroutineScope) {
        if (dialog != null || opening) return
        opening = true
        scope.launch {
            val ask = try {
                ahead(scope).await()
            } finally {
                opening = false
            }
            when {
                ask == null -> {
                    forget()
                    note = context.getString(R.string.marathon_failed)
                }
                plan != null -> dialog = PlanDialog.Standing(ask)
                ask.minutes.isNotEmpty() -> dialog = PlanDialog.Goals(ask)
            }
        }
    }

    /** [goal] picked: the plan starts (another series' goes), said at the page's top. */
    fun start(context: Context, ask: PlanAsk, goal: Goal, words: MarathonWords) {
        val made = Marathon.make(series, name, ask.from, goal, ask.today)
        Marathons.keep(context, made)
        Out.i("marathon: a plan of ${goal.share} a day for ${goal.days} days")
        plan = made
        other = null
        note = Marathon.summary(goal, ask.today, words)
        forget()
    }

    /** Cancelar el plan. */
    fun cancel(context: Context) {
        Marathons.keep(context, null)
        Out.i("marathon: the plan cancelled")
        plan = null
        forget()
    }
}

/** The page's [MarathonPage] for a series with [reads] (none for a film, nor without Jellyfin). */
@Composable
internal fun rememberMarathonPage(title: Title, ficha: Ficha?, reads: PlanReads?): MarathonPage? {
    val context = LocalContext.current
    val page = remember(title.id, reads) { if (reads == null || title.kind != Kind.SERIES) null else MarathonPage(title.id, title.name, reads) }
    page ?: return null
    page.next = ficha?.next?.id
    page.tmdb = ficha?.trailers?.tmdb
    val version = Marathons.version
    LaunchedEffect(title.id, version) { page.load(context) }
    LaunchedEffect(ficha) { page.forget() }
    return page
}

/** The round calendar: Plan de maratón, Tu maratón while the series' plan runs (the calendar in the accent). */
@Composable
internal fun MarathonButton(page: MarathonPage, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val running = page.plan != null
    PillButton(stringResource(if (running) R.string.marathon_running else R.string.marathon_title), Icons.calendar,
        onClick = { page.open(context, scope) },
        modifier = modifier.focusRequester(page.button).onFocusChanged { if (it.isFocused) page.ahead(scope) },
        round = true, iconColor = if (running) LocalLook.current.accent else null)
}

/**
 * The plan's glass dialogs over the page, and the line that says a plan was made. The goals: each with its pace, Otra
 * fecha last, what is left under the title and, with another series' plan running, that this one replaces it. Otra fecha:
 * a day, ◀ ▶ moving it, its pace beside it. Tu maratón: where the plan stands, Cambiar la fecha (the goals again, from
 * the episode it began at) and Cancelar el plan. Back closes; the focus goes back to the button ([onLost] where it went).
 */
@Composable
internal fun BoxScope.MarathonDialogs(page: MarathonPage, onLost: () -> Unit) {
    val context = LocalContext.current
    val words = remember(context) { PlanWords(context) }
    var next by remember { mutableStateOf<PlanDialog?>(null) }
    val eyebrow = page.name.uppercase()
    LaunchedEffect(page.back) {
        if (!page.back) return@LaunchedEffect
        awaitFrame()
        if (!runCatching { page.button.requestFocus() }.getOrDefault(false)) onLost()
        page.back = false
    }
    fun closed() {
        page.dialog = next
        next = null
        if (page.dialog == null) page.back = true
    }
    when (val shown = page.dialog) {
        null -> Unit
        is PlanDialog.Goals -> {
            val ask = shown.ask
            GlassDialog(stringResource(R.string.marathon_title),
                ask.goals.map { DialogChoice(Marathon.goalLabel(it, ask.today, words), hint = Marathon.goalValue(it, words)) } +
                    DialogChoice(stringResource(R.string.marathon_other_date)),
                focusAt = 0,
                onPick = { index ->
                    val goal = ask.goals.getOrNull(index)
                    if (goal != null) page.start(context, ask, goal, words)
                    else next = PlanDialog.Typed(ask, ask.today.plusDays(TYPED_FIRST_DAYS))
                },
                onClose = ::closed, eyebrow = eyebrow, sub = Marathon.leftLine(ask.minutes, words),
                note = page.other?.let { stringResource(R.string.marathon_replaces, it.title) })
        }
        is PlanDialog.Typed -> {
            val ask = shown.ask
            val goal = Marathon.goal(ask.minutes, ask.today, shown.day)
            // Left and Right move the day (held, they repeat), read before the glass dialog's own keys, which keep them
            // from the page
            Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -1L
                    Key.DirectionRight -> 1L
                    else -> return@onPreviewKeyEvent false
                }
                val typed = page.dialog as? PlanDialog.Typed
                if (event.type == KeyEventType.KeyDown && typed != null) {
                    val day = typed.day.plusDays(step)
                    if (!day.isBefore(ask.today) && !day.isAfter(ask.today.plusDays(TYPED_MOST_DAYS))) page.dialog = typed.copy(day = day)
                }
                true
            }) {
                GlassDialog(stringResource(R.string.marathon_when),
                    listOf(DialogChoice(goal?.let { Marathon.goalLabel(it, ask.today, words) }.orEmpty(),
                        hint = goal?.let { Marathon.goalValue(it, words) })),
                    focusAt = 0,
                    onPick = { if (goal != null) page.start(context, ask, goal, words) },
                    onClose = ::closed, eyebrow = eyebrow, sub = Marathon.leftLine(ask.minutes, words),
                    note = stringResource(R.string.marathon_step_note))
            }
        }
        is PlanDialog.Standing -> {
            val ask = shown.ask
            GlassDialog(stringResource(R.string.marathon_running),
                listOf(DialogChoice(stringResource(R.string.marathon_change_date)), DialogChoice(stringResource(R.string.marathon_cancel))),
                focusAt = 0,
                onPick = { index -> if (index == 0) next = PlanDialog.Goals(ask) else page.cancel(context) },
                onClose = ::closed, eyebrow = eyebrow, sub = ask.progress?.let { Marathon.status(it, ask.today, words) })
        }
    }
    Notice(page.note, onGone = { page.note = null }, holdMs = PLAN_NOTE_MS)
}

/** The plan made names its pace, its day's time and its last day: time to read them. */
private const val PLAN_NOTE_MS = 5000L
