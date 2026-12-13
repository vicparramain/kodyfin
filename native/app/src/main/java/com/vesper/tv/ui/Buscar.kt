package com.vesper.tv.ui

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.Ask
import com.vesper.tv.ai.AskCard
import com.vesper.tv.ai.AskRow
import com.vesper.tv.ai.BuscarAsk
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.dream.DreamStore
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.SearchResults
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.OnServiceTitle
import com.vesper.tv.services.OutsideResults
import com.vesper.tv.services.OutsideSearch
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.VoiceBars
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.Sheet
import com.vesper.tv.ui.look.SheetGlass
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.focusGlass
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

// Buscar, in board pixels: Vesper Home's search sheet (SearchSheet.java) made for the sofa, the keys at its left and the
// results at its right (the household's keys since Kodyfin: Netflix's)
/** A key, the gap between two, and the keys' column: seven keys and their gaps. */
private const val KEY_W = 68
private const val KEY_H = 64
private const val KEY_GAP = 12
private const val KEY_RADIUS = 18
private const val KEYS_W = 7 * KEY_W + 6 * KEY_GAP
/** The field (Vesper Home's input box: the magnifier, the words, the × that clears them), the keys 28 under it. */
private const val FIELD_TOP = 84
private const val FIELD_H = 76
private const val KEYS_TOP = FIELD_TOP + FIELD_H + 28
/** Voz, Espacio and Borrar under the four rows of letters. */
private const val ACTIONS_TOP = KEYS_TOP + 4 * (KEY_H + KEY_GAP)
/** Sugerencias' heading 40 under them, its chips 16 under the heading. */
private const val SUGGESTIONS_TOP = ACTIONS_TOP + KEY_H + 40
private const val CHIP_H = 56
private const val CHIP_GAP = 12
/** The results' column: 72 right of the keys, from the field's top to the sheet's foot. */
private const val RESULTS_X = GUTTER + KEYS_W + 72
private const val RESULTS_TOP = FIELD_TOP
private const val RESULTS_H = Sheet.TOP + Sheet.HEIGHT - RESULTS_TOP
/**
 * Where a row's last card stops: 48 inside the sheet's right edge, so it shows whole with its focus's zoom and ring (the
 * rows ran to the screen's edge, 96 from it, and the last card went past the sheet's: the user, 13 December 2026).
 */
private const val ROW_END = 1920 - Sheet.LEFT - Sheet.WIDTH + 48
/** A pause in the typing before Jellyfin is asked. */
private const val TYPING_PAUSE = 300L
/** And a pause more, once Jellyfin's titles show, before TMDb is asked for the services' (as the typing rests). */
private const val OUTSIDE_PAUSE = 600L
/** How long a request waits for Jellyfin's titles for its words (a title of the library is no request). */
private const val LIBRARY_WAIT = 3_000L

// The results' rows, read from the sofa (the user on the TV, 9 December 2026: «Los resultados de la búsqueda son muy
// pequeños y cuesta verlos»): Inicio's posters and round photos (CardShape: 288x432, the one poster size, and 240, the
// ficha's Reparto's), three whole posters beside the keys and the fourth cut at the sheet's edge, under Inicio's headings
/** A row's heading: Inicio's (tracked capitals at 24, its note after them). */
private const val HEADING_H = 38
/** From a row's top to its cards, room for the focused one's zoom and ring under the heading. */
private val CARDS_TOP = CardShape.POSTER.titleToCards
private val CARD_GAP = CardShape.POSTER.gap
/** A card's line 20 under it (clear of the focused one's ring), at 21; 44 from the last line to the next heading. */
private const val LINE_GAP = 20
private const val LINE_H = 28
private const val ROW_GAP = 44
/** A row of titles from its top to the next one's. */
private val TITLES_ROW = CARDS_TOP + CardShape.POSTER.h + LINE_GAP + LINE_H + ROW_GAP
/** Para lo que pides' reasons under its cards, in three lines at most; the note of what goes to Gemini under them. */
private const val AI_REASON_LINES = 3
private val AI_ROW = CARDS_TOP + CardShape.POSTER.h + LINE_GAP + AI_REASON_LINES * LINE_H + ROW_GAP
/**
 * The picks' places while Gemini answers: those whole between the row's start (24 into the results) and the sheet's edge,
 * the mark over them, and one more cut at the edge as a row's last card.
 */
private val AI_PLACES_WHOLE = (Sheet.LEFT + Sheet.WIDTH - RESULTS_X - 24 + CARD_GAP) / (CardShape.POSTER.w + CARD_GAP)
private val AI_PLACES = AI_PLACES_WHOLE + 1
/** Someone's photo under the heading as Ficha's Reparto's (CardShape.PERSON), their name under it in two lines at most. */
private val PEOPLE_TOP = CardShape.PERSON.titleToCards
private val PEOPLE_GAP = CardShape.PERSON.gap
private val PEOPLE_ROW = PEOPLE_TOP + CardShape.PERSON.h + LINE_GAP + 2 * LINE_H + ROW_GAP
/**
 * Buscar opening as Vesper Home's search (SearchSheet.show): what lay under it dims in 200 ms as the sheet comes in a
 * fade, growing from .95 to its size in 240 ms, decelerating (DecelerateInterpolator(1.6f)); with Menos animaciones,
 * the fade alone.
 */
private const val OPEN_MS = 240
private const val OPEN_FADE_MS = 200
private const val OPEN_FROM = .05f
private val OpenEase = Easing { 1f - (1f - it).pow(3.2f) }

private val LETTERS = listOf("abcdefg", "hijklmn", "ñopqrst", "uvwxyz")
private val DIGITS = listOf("1234567", "890-'.,", "!?&:()/", "¿¡+#%@")

/**
 * Buscar con IA's row for [words] (docs/redesign: BuscarIA): until it is known whether it shows, then its places
 * while Gemini answers ([asking]), then its [row].
 */
internal data class AiRow(val words: String, val row: AskRow? = null, val asking: Boolean = false) {
    val shows: Boolean get() = asking || row != null
}

/**
 * Buscar with nothing typed (just opened, or after Borrar todo): this week's Top 10, Kodyfin's rule (its spec,
 * Borrar todo), Jellyfin's [titles] in their order, and the first one's backdrop small and blurred by Jellyfin for the
 * light behind them ([ambient]), as the results' first title gives theirs.
 */
internal data class SearchTop(val titles: List<Title>, val ambient: String?) {
    companion object {
        /** None without a title of Jellyfin's. */
        fun of(titles: List<Title>): SearchTop? = titles.filter { it.elsewhere == null }.takeIf { it.isNotEmpty() }?.let { shown ->
            SearchTop(shown, shown.firstNotNullOfOrNull { it.blurred ?: it.backdrop?.let(Server::blurred) })
        }
    }
}

/**
 * Buscar (docs/redesign: Buscar): the words typed with the keys on the left, the remote's digits or a
 * keyboard, or said (Voz, the TV's own recogniser); Jellyfin's films, series and people with those words
 * on the right, a few suggestions under the keys. OK on a title opens its page; on someone, theirs.
 * Words that read as a request ("una serie como … pero más adulta") also ask Gemini once the keys rest
 * (Buscar con IA, docs/redesign: BuscarIA, ai/Ask.kt): its picks show over the results, Para lo que pides,
 * each with its reason, and Más ideas asks again without them. Jellyfin's titles never wait for it. With nothing
 * typed, this week's Top 10 stands where the results come ([SearchTop]). Opened from Inicio's ¿Qué vemos? ([listen]), it
 * listens at once: what is heard is the request, and nothing said takes it away again. Opened by a phone's Escribir
 * ([initial]), it starts with those words typed.
 */
@Composable
fun BuscarScreen(onOpen: (Title) -> Unit, onPerson: (Person) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit,
                 listen: Boolean = false, initial: String = "") {
    val context = LocalContext.current
    var query by remember { mutableStateOf(initial) }
    // Said with Voz, not typed: Gemini is asked almost at once, and the field shows the mic
    var spoken by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    // Jellyfin asked for the words: before its first results the loading mark shows where they come
    var searching by remember { mutableStateOf(false) }
    // The films watched in another copy, for the results' ticks (Seen), unless heard a moment ago
    LaunchedEffect(Unit) { VesperApp.of(context).server()?.let { Seen.refresh(it) } }
    // Nothing typed: this week's Top 10 as Inicio last listed it (DreamStore), asked for only when Inicio kept none, or
    // kept it before its posters were (no card of it has one)
    // Whether it is known yet if there is a Top 10: none (a fresh install) leaves a sentence on glass where it would stand
    var topHeard by remember { mutableStateOf(false) }
    val top by produceState<SearchTop?>(null) {
        value = withContext(Dispatchers.IO) {
            DreamStore.top10(context).takeIf { kept -> kept.any { it.art != null } }?.let(SearchTop::of) ?: try {
                VesperApp.of(context).server()?.let { SearchTop.of(it.topTitles(DailyKeeper.top10(context))) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("buscar: the Top 10 did not come", failed)
                null
            }
        }
        topHeard = true
    }
    LaunchedEffect(query.trim()) {
        val words = query.trim()
        if (words.isEmpty()) {
            results = null
            searching = false
            return@LaunchedEffect
        }
        delay(TYPING_PAUSE)
        val server = VesperApp.of(context).server() ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        searching = true
        runCatching { withContext(Dispatchers.IO) { server.search(words) } }
            .onSuccess {
                results = it
                Out.i("buscar: ${it.movies.size} films, ${it.series.size} series, ${it.people.size} people in " +
                    "${SystemClock.uptimeMillis() - started} ms")
            }
            .onFailure { if (it !is CancellationException) Out.failure("buscar: Jellyfin failed", it) }
        // Newer words took over when this ask was cancelled: they say when they are done
        if (isActive) searching = false
    }
    // The household's services' titles for the same words, once Jellyfin's show and the typing rests a moment
    // more (OutsideSearch: TMDb's search and where its first few are, kept a while)
    var outside by remember { mutableStateOf<OutsideResults?>(null) }
    LaunchedEffect(results) {
        val found = results
        if (found == null || outside?.query != found.query) outside = null
        if (found == null) return@LaunchedEffect
        delay(OUTSIDE_PAUSE)
        val app = VesperApp.of(context)
        val key = app.server()?.config?.tmdbKey ?: return@LaunchedEffect
        val started = SystemClock.uptimeMillis()
        runCatching {
            withContext(Dispatchers.IO) {
                val index = DailyKeeper.index(context)
                OutsideSearch.find(context, Tmdb(app.http, key), found.query, { ref -> index?.find(ref) }, found.movies + found.series)
            }
        }.onSuccess { heard ->
            if (heard == null) return@onSuccess
            outside = heard
            if (heard.titles.isNotEmpty()) {
                Out.i("buscar: ${heard.titles.size} on the household's services in ${SystemClock.uptimeMillis() - started} ms")
            }
        }.onFailure { if (it !is CancellationException) Out.failure("buscar: TMDb failed", it) }
    }
    // Buscar con IA (ai/BuscarAsk.kt): only with a Gemini key, and only for words that read as a request. A query
    // goes once no key at all came for a second (arrows and OK count: a word typed on the remote takes a press
    // every third of a second or so), with the focus off the results, so nothing moves under it as the row comes;
    // words said, almost at once. A newer query cancels the request under way.
    val keyAt = remember { longArrayOf(0L) }
    var resultsFocused by remember { mutableStateOf(false) }
    var ai by remember { mutableStateOf<AiRow?>(null) }
    var moreFor by remember { mutableStateOf<AskRow?>(null) }
    val aiOn = remember { BuscarAsk.available(context) }
    LaunchedEffect(query.trim()) {
        val words = query.trim()
        moreFor = null
        val asked = aiOn && Ask.wantsAi(words)
        ai = if (asked) AiRow(words) else null
        if (!asked) return@LaunchedEffect
        val settle = if (spoken) Ask.SPOKEN_MS else Ask.SETTLE_MS
        while (true) {
            snapshotFlow { resultsFocused }.first { !it }
            val wait = keyAt[0] + settle - SystemClock.uptimeMillis()
            if (wait <= 0 && !resultsFocused) break
            if (wait > 0) delay(wait)
        }
        // Jellyfin's titles for the same words first: one of the library's titles or people is no request
        val library = withTimeoutOrNull(LIBRARY_WAIT) { snapshotFlow { results }.first { it?.query == words } }
        val row = BuscarAsk.first(context, words, library) { ai = AiRow(words, asking = true) }
        ai = row?.let { AiRow(words, it) }
    }
    // Más ideas: the same request again without the titles on show; with no answer it goes, the row stays
    LaunchedEffect(moreFor) {
        val row = moreFor ?: return@LaunchedEffect
        val next = BuscarAsk.more(context, row)
        if (ai?.row === row) ai = AiRow(row.query, next ?: row.copy(more = false, fresh = null))
        moreFor = null
    }
    val scope = rememberCoroutineScope()
    BuscarContent(query, {
        query = it
        spoken = false
    }, {
        query = it
        spoken = true
    }, spoken, results, outside, ai?.takeIf { it.shows && it.words == query.trim() }, aiNote = aiOn,
        aiPending = ai?.takeIf { !it.shows }?.words, moreAsking = moreFor != null, searching = searching,
        onOpen, onPerson, onPlace, onBack, onOutside = { on ->
            // Its app on the TV, on the title's search where it has one (as someone's page does)
            scope.launch {
                if (!AppCatalog.openService(context, on.service, on.found.name)) Out.i("buscar: ${on.service.key}'s app did not open")
            }
        }, onElsewhere = { title ->
            // A title of the household's services: its app, on the title's search where it has one (as Inicio's cards)
            title.elsewhere?.let { Services.of(it.service) }?.let { service ->
                scope.launch {
                    if (!AppCatalog.openService(context, service, title.name)) Out.i("buscar: ${service.key}'s app did not open")
                }
            }
        }, onMore = { row -> if (moreFor == null && ai?.row === row) moreFor = row },
        onKey = { keyAt[0] = SystemClock.uptimeMillis() }, onResultsFocus = { resultsFocused = it }, top = top, listen = listen,
        topHeard = topHeard)
}

/** Whether a place of Buscar is among the results on the right (a title, someone, the AI row's cards). */
private fun inResults(place: String): Boolean =
    place.startsWith("title:") || place.startsWith("out:") || place.startsWith("person:") || place.startsWith("ai:") ||
        place.startsWith("top:")

/**
 * Buscar's screen (Vesper Home's search sheet, SearchSheet.java, made for the sofa): one sheet of glass over what lay under
 * it; at its left the field (the magnifier, the words, the × that clears them), the keys as Vesper Home's glass chips, then
 * Voz, Espacio and Borrar, and Sugerencias as chips; at its right the results' rows under Inicio's headings. [searching]
 * while Jellyfin is asked for the words (the loading mark until the first results); [top] where the results come while
 * nothing is typed, [topHeard] once it is known whether there is one (a sentence on glass stands there when there is none);
 * [listen]: Voz at once, asking ¿Qué te apetece ver?, and [onBack] when nothing was said (¿Qué vemos?).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BuscarContent(query: String, onQuery: (String) -> Unit, onSpoken: (String) -> Unit = onQuery,
                           spoken: Boolean = false, results: SearchResults?, outside: OutsideResults?, ai: AiRow? = null,
                           aiNote: Boolean = false, aiPending: String? = null, moreAsking: Boolean = false, searching: Boolean = false,
                           onOpen: (Title) -> Unit, onPerson: (Person) -> Unit, @Suppress("UNUSED_PARAMETER") onPlace: (Place) -> Boolean,
                           onBack: () -> Unit, onOutside: (OnServiceTitle) -> Unit, onElsewhere: (Title) -> Unit = {},
                           onMore: (AskRow) -> Unit = {}, onKey: () -> Unit = {}, onResultsFocus: (Boolean) -> Unit = {},
                           top: SearchTop? = null, listen: Boolean = false, topHeard: Boolean = true) {
    val look = LocalLook.current
    val density = LocalDensity.current
    val covered = LocalCovered.current
    var digits by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // Every place the focus can be, by a name of its own, so it comes back there over a closed page
    val requesters = remember { HashMap<String, FocusRequester>() }
    var last by remember { mutableStateOf("key:a") }
    fun requester(name: String) = requesters.getOrPut(name) { FocusRequester() }
    fun place(name: String): Modifier = Modifier
        .focusRequester(requester(name))
        .onFocusChanged { if (it.isFocused) last = name }
    // Where the AI row's focus goes after Más ideas: the first title it added, else its last card
    fun aiAfterMore(row: AskRow): String? =
        (row.fresh?.takeIf { row.rounds > 0 } ?: row.cards.lastOrNull()?.title?.id)?.let { "ai:$it" }
    fun focusBack() {
        if (runCatching { requesters[last]?.requestFocus() == true }.getOrDefault(false)) return
        // A place gone with its row (Más ideas once it has no more to ask): the AI row's card it leads to
        if (last.startsWith("ai:")) {
            val card = ai?.row?.let(::aiAfterMore)
            if (card != null && runCatching { requesters[card]?.requestFocus() == true }.getOrDefault(false)) return
        }
        runCatching { requester("key:a").requestFocus() }
    }
    LaunchedEffect(last) { onResultsFocus(inResults(last)) }
    // After Más ideas brought titles, the focus goes from it to the first of them
    LaunchedEffect(ai?.row) {
        val row = ai?.row ?: return@LaunchedEffect
        if (last != "ai:more" || row.rounds == 0 || row.fresh == null) return@LaunchedEffect
        awaitFrame()
        aiAfterMore(row)?.let { card -> runCatching { requesters[card]?.requestFocus() } }
    }
    // ¿Qué vemos?'s listening: nothing said (cancelled, or silence) takes Buscar away again, the focus back on Inicio's pill
    var asking by remember { mutableStateOf(false) }
    // Vesper's own listening (VoiceInput.kt): the words in the field as they come; Google's window only where it cannot
    val ear = rememberEar(onHeard = { heard ->
        asking = false
        onSpoken(heard)
    }, onNothing = {
        val fromAsk = asking
        asking = false
        if (fromAsk) onBack()
    })

    /** Voz: Vesper listening, asking [prompt] where one is asked; false when the TV has no recogniser. */
    fun hear(prompt: String? = null): Boolean = ear.listen(prompt)

    /** A key typed while Vesper listens: the typing wins, and the listening ends without a word. */
    fun quiet() {
        if (!ear.on) return
        asking = false
        ear.cancel(tell = false)
    }

    // Opened from ¿Qué vemos?: listening once Buscar is drawn; with no recogniser the keys stay, for the request typed
    LaunchedEffect(Unit) {
        if (!listen) return@LaunchedEffect
        awaitFrame()
        asking = hear(context.getString(R.string.ask_prompt))
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        focusBack()
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
            return@LaunchedEffect
        }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        focusBack()
    }
    // A suggestion taken, or the words cleared with the ×, goes away with what it was: the focus it had comes back to the keys
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(holding, covered) {
        if (holding || covered) return@LaunchedEffect
        awaitFrame()
        if (!holding) focusBack()
    }
    fun type(text: String) {
        quiet()
        onQuery((query + text).take(60))
    }
    fun erase() {
        quiet()
        onQuery(query.dropLast(1))
    }
    val opening = remember { Animatable(0f) }
    LaunchedEffect(Unit) { opening.animateTo(1f, tween(OPEN_MS, easing = OpenEase)) }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            // Any key holds Buscar con IA's request back a while: the hand is still on the remote
            if (event.type == KeyEventType.KeyDown) onKey()
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val native = event.nativeKeyEvent
            when {
                // Back while Vesper listens ends the listening (¿Qué vemos?'s, Buscar with it), else leaves Buscar
                event.key == Key.Back -> {
                    if (ear.on) ear.cancel() else onBack()
                    true
                }
                // A keyboard's or the remote's keys type too
                event.key == Key.Backspace -> {
                    erase()
                    true
                }
                native.unicodeChar != 0 && !Character.isISOControl(native.unicodeChar) &&
                    event.key != Key.DirectionCenter && event.key != Key.Enter -> {
                    type(String(Character.toChars(native.unicodeChar)).lowercase(Locale.getDefault()))
                    true
                }
                else -> false
            }
        }
        .onFocusChanged { holding = it.hasFocus }
        .focusable()
    ) {
        // Vesper Home's search: what lay under it, dimmed, and one sheet of glass that holds the whole page, both coming in
        val blank = query.isBlank()
        ArtUnder(0f)
        if (LocalFrost.current?.art != null) {
            Spacer(Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (opening.value * OPEN_MS / OPEN_FADE_MS).coerceAtMost(1f) }
                .background(Color.Black.copy(alpha = SHEET_DIM)))
        }
        Box(Modifier.fillMaxSize().graphicsLayer {
            val t = opening.value
            alpha = (t * OPEN_MS / OPEN_FADE_MS).coerceAtMost(1f)
            val grow = 1f - Motion.zoom(OPEN_FROM) * (1f - t)
            scaleX = grow
            scaleY = grow
        }) {
        SheetGlass()

        // The words, on one line: a long request shows its end (the keys never move under the focus as it grows)
        SearchField(query, spoken, ear, place("fn:clear")) { onQuery("") }

        // The keys: Vesper Home's glass chips, a letter or a sign each; then Voz, Espacio and Borrar
        Column(Modifier.offset(GUTTER.dp, KEYS_TOP.dp), verticalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
            val rows = if (digits) DIGITS else LETTERS
            rows.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
                    row.forEachIndexed { column, char ->
                        // A key keeps its place's name across the two pages, so the focus stays where it is
                        key(rowIndex, column) {
                            Key(char.toString(), KEY_W, place(if (rowIndex == 0 && column == 0) "key:a" else "key:$rowIndex.$column")) {
                                type(char.toString())
                            }
                        }
                    }
                    if (rowIndex == rows.lastIndex) {
                        Key(if (digits) stringResource(R.string.search_letters) else "123", KEY_W, place("key:switch"), small = true) {
                            digits = !digits
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
                // Listening, Voz says Parar: OK takes what was said so far
                Key(stringResource(if (ear.on) R.string.voice_stop else R.string.search_voice), 2 * KEY_W + KEY_GAP, place("fn:voice"),
                    icon = Icons.mic, small = true) { if (ear.on) ear.stop() else hear() }
                Key(stringResource(R.string.search_space), 3 * KEY_W + 2 * KEY_GAP, place("fn:space"), small = true) {
                    if (query.isNotEmpty() && !query.endsWith(" ")) type(" ")
                }
                Key(stringResource(R.string.search_erase), 2 * KEY_W + KEY_GAP, place("fn:erase"), icon = Icons.erase, small = true) { erase() }
            }
        }

        // Sugerencias: the titles and people found, to take whole, as Vesper Home's chips (its recent searches)
        val extra = outside?.takeIf { results != null && it.query == results.query }
        val suggestions = results?.let { found ->
            val words = found.query.lowercase(Locale.getDefault())
            ((found.movies + found.series).map { it.name } + extra?.titles.orEmpty().map { it.found.name })
                .filter { it.lowercase(Locale.getDefault()) != words }.distinct().take(3)
                .map { it to false } + found.people.take(1).map { it.name to true }
        }.orEmpty()
        if (suggestions.isNotEmpty()) {
            Column(Modifier.offset(GUTTER.dp, SUGGESTIONS_TOP.dp).width(KEYS_W.dp)) {
                Caps(stringResource(R.string.search_suggestions), 21, Cinema.text.copy(alpha = .7f))
                Spacer(Modifier.height(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(CHIP_GAP.dp)) {
                    suggestions.forEachIndexed { index, (text, person) ->
                        key(index) {
                            Suggestion(text, if (person) Icons.user else Icons.search, place("sug:$index")) { onQuery(text) }
                        }
                    }
                }
            }
        }

        // What Gemini picked for a request (Para lo que pides), then what Jellyfin has, then what the household's services
        // have ("1 en tus servicios"); with nothing typed, this week's Top 10. The column moves only as the focus goes to
        // another row: that row's heading to the column's top, in one glide ([Landing]); a row that comes or goes above the
        // focused one never moves it ([ResultsColumn]). A new set of results starts at the column's top
        val resultsKey: String? = if (blank) null else results?.query ?: ""
        val landing = rememberLanding(resultsKey)
        val places = remember(resultsKey) { ColumnPlaces() }
        fun land(block: String) {
            if (places.anchor == block) return
            val at = places.tops[block] ?: return
            val from = at - places.offset
            places.anchor = block
            landing.land(from.toFloat())
        }
        val moviesName = stringResource(R.string.place_movies)
        val seriesName = stringResource(R.string.place_series)
        val blocks = buildList {
            if (blank) {
                when {
                    top != null -> add(ResultBlock("top") { TopBlock(top, ::place, onOpen) })
                    topHeard -> add(ResultBlock("start") {
                        GlassSentence(stringResource(if (aiNote) R.string.search_start_ai else R.string.search_start), Icons.search,
                            Modifier.padding(start = 24.dp))
                    })
                }
            } else {
                ai?.let { shown -> add(ResultBlock("ai") { AiBlock(shown, moreAsking, aiNote, ::place, onOpen, onElsewhere, onMore) }) }
                results?.let { found ->
                    val outsideMovies = extra?.titles.orEmpty().filter { it.found.ref.kind == Kind.MOVIE }
                    val outsideSeries = extra?.titles.orEmpty().filter { it.found.ref.kind == Kind.SERIES }
                    if (found.empty && outsideMovies.isEmpty() && outsideSeries.isEmpty() && ai == null && aiPending != found.query) {
                        add(ResultBlock("none") {
                            GlassSentence(stringResource(R.string.search_none, found.query), Icons.search, Modifier.padding(start = 24.dp))
                        })
                    }
                    for ((rowKey, name, pair) in listOf(Triple("movies", moviesName, found.movies to outsideMovies),
                        Triple("series", seriesName, found.series to outsideSeries))) {
                        val (titles, others) = pair
                        if (titles.isEmpty() && others.isEmpty()) continue
                        add(ResultBlock(rowKey) {
                            TitlesBlock(name, when {
                                others.isEmpty() -> stringResource(R.string.in_vesper, titles.size)
                                titles.isEmpty() -> stringResource(R.string.in_services, others.size)
                                else -> stringResource(R.string.in_vesper_and_services, titles.size, others.size)
                            }, titles, others, extra?.logos.orEmpty(), ::place, onOpen, onOutside)
                        })
                    }
                    if (found.people.isNotEmpty()) add(ResultBlock("people") { PeopleBlock(found.people, ::place, onPerson) })
                }
            }
        }
        val anchorAt = blocks.indexOfFirst { it.key == places.anchor }
        // Before Jellyfin's first results: the loading mark where they come (Para lo que pides has its own)
        LoadingMark(searching && results == null && ai == null,
            Modifier.offset(RESULTS_X.dp, RESULTS_TOP.dp).size((1920 - RESULTS_X - ROW_END).dp, RESULTS_H.dp))
        // Up and Down go from row to row of the results, never to the chips at their left: with posters of 288 x 432,
        // Sugerencias lay nearer to a card's foot than the next row's heading. Down at the last row stays
        Box(Modifier.fillMaxSize().clip(Sheet.shape)) {
            ResultsColumn(places, landing, Modifier
                .offset(x = (RESULTS_X - 24).dp, y = RESULTS_TOP.dp)
                .width((1920 - RESULTS_X + 24).dp)
                .height(RESULTS_H.dp)
                .graphicsLayer { alpha = landing.fade.value }
                .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }
                .focusGroup()) {
                val pivot = remember(density) { PivotSpec(with(density) { 24.dp.toPx() }) }
                blocks.forEachIndexed { index, block ->
                    key(block.key) { Block(block.key, above = index < anchorAt, pivot, ::land, block.body) }
                }
            }
        }
        }
    }
}

/** One of the results' rows by its name ([ResultsColumn] keeps the focused one in its place by it), and what it draws. */
private class ResultBlock(val key: String, val body: @Composable () -> Unit)

/** Where the results' column's rows lay in its last layout and how far up it was drawn; the row it keeps in its place. */
private class ColumnPlaces {
    val tops = HashMap<String, Int>()
    var offset = 0
    /** The row the focus is in, or was in last (the column stays as the focus goes back to the keys). */
    var anchor by mutableStateOf<String?>(null)
}

/**
 * The results' column: its rows one under another, drawn from where the row the focus is in lies ([ColumnPlaces.anchor])
 * and [landing]'s shift below the column's top, in the same pass as the rows are laid out, so a row that comes or goes
 * above the focused one (Para lo que pides' places, a row of the household's services) never moves it on the screen.
 */
@Composable
private fun ResultsColumn(places: ColumnPlaces, landing: Landing, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.clipToBounds()) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val placeables = measurables.map { it.measure(loose) }
        val keys = measurables.map { it.layoutId as? String }
        layout(constraints.maxWidth, constraints.maxHeight) {
            var y = 0
            val tops = IntArray(placeables.size) { i -> y.also { y += placeables[i].height } }
            places.tops.clear()
            keys.forEachIndexed { i, key -> if (key != null) places.tops[key] = tops[i] }
            val at = places.anchor?.let { places.tops[it] }
            val wanted = if (at != null) at - landing.shift.roundToInt() else places.offset
            // The last row may come up to the column's top too
            places.offset = wanted.coerceIn(0, tops.lastOrNull() ?: 0)
            placeables.forEachIndexed { i, placeable -> placeable.place(0, tops[i] - places.offset) }
        }
    }
}

/**
 * One of the results' rows: [above] the one the focus is in, it fades away as it goes up out of the column (as Inicio's
 * shelves above the focused one); along it, the focused card comes to the row's first place ([pivot]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Block(key: String, above: Boolean, pivot: BringIntoViewSpec, onFocused: (String) -> Unit, content: @Composable () -> Unit) {
    val shown by animateFloatAsState(if (above) 0f else 1f, tween(200, easing = FastOutSlowInEasing), label = "row")
    Box(Modifier
        .layoutId(key)
        .fillMaxWidth()
        .graphicsLayer {
            alpha = shown
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .onFocusChanged { if (it.hasFocus) onFocused(key) }) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) { content() }
    }
}

/**
 * The field, Vesper Home's input box made for the sofa: a faint capsule in a hairline, the magnifier at 72 % (the mic when
 * the words were said), the words on one line, their end in view as a request outgrows it, the caret in the accent after
 * them; with words, the × that clears them ([clear]: Borrar todo), lit with the focus as Vesper Home's.
 */
@Composable
private fun SearchField(query: String, spoken: Boolean, ear: Ear, clear: Modifier, onClear: () -> Unit) {
    val look = LocalLook.current
    val words = remember { manrope(30, 600, Cinema.text, line = 38) }
    Row(Modifier
        .offset(GUTTER.dp, FIELD_TOP.dp)
        .size(KEYS_W.dp, FIELD_H.dp)
        .drawBehind { rimmed(Color(0x18FFFFFF), size.height / 2, Color(0x3DFFFFFF), 1.8.dp.toPx()) }
        .padding(start = 26.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Vesper listening: the voice's bars where the magnifier was, what it asks until the words come, then the words
        if (ear.on) VoiceBars(28.dp, look.accent, { ear.level }, still = VoiceInput.standIn != null)
        else Icon(if (spoken) Icons.mic else Icons.search, Cinema.text.copy(alpha = .72f), 28.dp)
        Spacer(Modifier.width(16.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (ear.on) {
                val said = ear.words
                if (said.isEmpty()) BasicText(ear.prompt ?: stringResource(R.string.voice_listening),
                    style = words.copy(color = Cinema.text.copy(alpha = .72f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                else BasicText(said, style = words, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            } else if (query.isEmpty()) {
                Caret(look.accent)
                Spacer(Modifier.width(4.dp))
                BasicText(stringResource(R.string.search_hint), style = words.copy(color = Cinema.text.copy(alpha = .47f)), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            } else {
                BasicText(query, style = words, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(3.dp))
                Caret(look.accent)
            }
        }
        if (query.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            ClearButton(clear, onClear)
        }
    }
}

@Composable
private fun Caret(color: Color) {
    Spacer(Modifier.size(3.dp, 34.dp).background(color))
}

/** The field's × (Vesper Home's clear button): its glyph at 72 %; focused, the light fill inside the ring. */
@Composable
private fun ClearButton(modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val label = stringResource(R.string.search_clear)
    Box(modifier
        .size(56.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer { val s = 1f + Motion.zoom(Cinema.ZOOM) * p; scaleX = s; scaleY = s }
        .drawBehind { cinemaSurface(size.height / 2, p) }, contentAlignment = Alignment.Center) {
        Image(rememberVectorPainter(Icons.close), contentDescription = label,
            colorFilter = ColorFilter.tint(lerp(Cinema.text.copy(alpha = .72f), Cinema.text, p)), modifier = Modifier.size(26.dp))
    }
}

/**
 * A key, one of Vesper Home's glass chips: a faint fill in a hairline; with the focus its focus glass (light at the top
 * fading into dark glass inside the bright ring), larger by no more than its gap allows, so it never covers the key
 * beside it (the user, 13 December 2026: Espacio, white and 10 % larger, covered the keys beside it). A letter at 28;
 * [small], a word at 22 (Voz, Espacio, Borrar, 123), after its [icon] where it has one.
 */
@Composable
private fun Key(label: String, width: Int, modifier: Modifier, icon: ImageVector? = null, small: Boolean = false,
                onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Row(modifier
        .size(width.dp, KEY_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grow = 1f + Motion.zoom(minOf(Cinema.ZOOM, 2f * (KEY_GAP - 2) / width)) * p
            scaleX = grow
            scaleY = grow
        }
        .drawBehind { focusGlass(look, KEY_RADIUS.dp.toPx(), p) },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(Cinema.text.copy(alpha = .86f), Cinema.text, p)
        if (icon != null) {
            Image(rememberVectorPainter(icon), contentDescription = if (small) null else label, colorFilter = ColorFilter.tint(ink),
                modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
        }
        BasicText(label, style = if (small) manrope(22, 650, ink) else manrope(28, 600, ink), maxLines = 1)
    }
}

/** A suggestion, one of Vesper Home's chips: its icon and words, as wide as they are; lit with the focus as a key is. */
@Composable
private fun Suggestion(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val shown by animateFloatAsState(1f, tween(200, easing = FastOutSlowInEasing), label = "sug")
    Row(modifier
        .widthIn(max = KEYS_W.dp)
        .height(CHIP_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            alpha = shown
            val grow = 1f + Motion.zoom(.04f) * p
            scaleX = grow
            scaleY = grow
        }
        .drawBehind { focusGlass(look, size.height / 2, p) }
        .padding(start = 20.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(Cinema.text.copy(alpha = .86f), Cinema.text, p)
        Image(rememberVectorPainter(icon), contentDescription = null, colorFilter = ColorFilter.tint(ink), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        BasicText(text, style = manrope(22, 600, ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A sentence on glass where nothing else is (nothing found; nothing typed and no Top 10 yet): look.md's intended states. */
@Composable
private fun GlassSentence(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(modifier
        .widthIn(max = 900.dp)
        .drawBehind { rimmed(Color(0x12FFFFFF), 28.dp.toPx(), Color(0x22FFFFFF), 1.6.dp.toPx()) }
        .padding(horizontal = 32.dp, vertical = 26.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, Cinema.text.copy(alpha = .72f), 28.dp)
        Spacer(Modifier.width(20.dp))
        BasicText(text, style = manrope(24, 500, Cinema.text.copy(alpha = .88f), line = 34))
    }
}

/**
 * A row's heading, Inicio's (its shelves' ShelfHeading): the name in tracked capitals at 24, its note after it on one
 * baseline; the AI row's with the spark before it.
 */
@Composable
private fun ResultsHeading(name: String, note: String?, spark: Boolean = false) {
    Row(Modifier.padding(start = 24.dp).height(HEADING_H.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spark) {
            Icon(Icons.spark, LocalLook.current.accent, 26.dp)
            Spacer(Modifier.width(12.dp))
        }
        Caps(name, 24, Cinema.text.copy(alpha = .92f), Modifier.alignByBaseline(), tracking = .1f)
        note?.let {
            BasicText(it, Modifier.alignByBaseline().padding(start = 20.dp), style = manrope(24, 500, Cinema.text.copy(alpha = .8f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A card's line under it (its year, its place in Top 10, its service): 21 px, light as the card takes the focus. */
@Composable
private fun CardLine(text: String, lit: Float, modifier: Modifier = Modifier, lines: Int = 1) {
    val look = LocalLook.current
    BasicText(text, style = manrope(21, 500, lerp(look.meta, Cinema.text, lit), line = LINE_H), maxLines = lines,
        overflow = TextOverflow.Ellipsis, modifier = modifier.width(CardShape.POSTER.w.dp).zIndex(2f))
}

/** A poster's corner, as Inicio's: a service's logo on its title, else the tick of a title watched (Seen). */
@Composable
private fun BoxScope.Corner(title: Title) {
    val mark = title.elsewhere
    when {
        mark != null -> ServiceMark(mark.logo, mark.serviceName, Modifier.padding(start = 10.dp, top = 10.dp))
        Seen.of(title) -> Spacer(Modifier.padding(start = 10.dp, top = 10.dp).size(28.dp).drawBehind { seenMark(Offset.Zero, 28.dp) })
    }
}

/** A poster and its line under it, the line lit with the card's focus. */
@Composable
private fun PosterItem(line: String?, modifier: Modifier, card: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lit by cinemaFocus(focused)
    Column(modifier.liftedItem().onFocusChanged { focused = it.hasFocus }) {
        card()
        Spacer(Modifier.height(LINE_GAP.dp))
        line?.let { CardLine(it, lit) }
    }
}

/** A row of posters CARDS_TOP under its heading (the zoom's room above them), cut at the sheet's edge. */
@Composable
private fun PosterRow(height: Int, content: LazyListScope.(LazyListState) -> Unit) {
    val rowState = rememberLazyListState()
    LazyRow(Modifier.fillMaxWidth().height((height - HEADING_H).dp).offset(y = (CARDS_TOP - HEADING_H - LIFT_ROOM_TOP).dp),
        state = rowState,
        contentPadding = PaddingValues(start = 24.dp, end = ROW_END.dp, top = LIFT_ROOM_TOP.dp),
        horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
        content(rowState)
    }
}

/**
 * This week's Top 10 with nothing typed ([SearchTop]): Inicio's row's heading and note over its posters, each one's place
 * and year under it. In with a fade; a letter typed takes it away for the results.
 */
@Composable
private fun TopBlock(top: SearchTop, place: (String) -> Modifier, onOpen: (Title) -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Column(Modifier.height(TITLES_ROW.dp).graphicsLayer { alpha = shown.value }) {
        ResultsHeading(stringResource(R.string.row_top10), stringResource(R.string.row_top10_note))
        PosterRow(TITLES_ROW) { rowState ->
            itemsIndexed(top.titles, key = { _, title -> "top:${title.id}" }) { index, title ->
                PosterItem(listOfNotNull(stringResource(R.string.search_top_place, index + 1), title.year?.toString()).joinToString(" · "),
                    Modifier.leavingFade(rowState, index, CARD_GAP.dp)) {
                    LiftCard(CardShape.POSTER, onClick = { onOpen(title) }, modifier = place("top:${title.id}"),
                        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                        overlay = { Corner(title) })
                }
            }
        }
    }
}

/**
 * Películas or Series: Jellyfin's titles first, each with its year under it, then the household's services' ("2017 ·
 * Filmin", TMDb's poster with the service's logo in its corner).
 */
@Composable
private fun TitlesBlock(name: String, note: String, titles: List<Title>, others: List<OnServiceTitle>, logos: Map<Int, String>,
                        place: (String) -> Modifier, onOpen: (Title) -> Unit, onOutside: (OnServiceTitle) -> Unit) {
    Column(Modifier.height(TITLES_ROW.dp)) {
        ResultsHeading(name, note)
        PosterRow(TITLES_ROW) { rowState ->
            itemsIndexed(titles, key = { _, title -> title.id }) { index, title ->
                PosterItem(title.year?.toString(), Modifier.leavingFade(rowState, index, CARD_GAP.dp)) {
                    LiftCard(CardShape.POSTER, onClick = { onOpen(title) }, modifier = place("title:${title.id}"),
                        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                        overlay = { Corner(title) })
                }
            }
            itemsIndexed(others, key = { _, on -> "out:${on.found.ref.kind}:${on.found.ref.id}" }) { i, on ->
                PosterItem(listOfNotNull(on.found.year?.toString(), on.service.name).joinToString(" · "),
                    Modifier.leavingFade(rowState, titles.size + i, CARD_GAP.dp)) {
                    LiftCard(CardShape.POSTER, onClick = { onOutside(on) },
                        modifier = place("out:${on.found.ref.kind}:${on.found.ref.id}"),
                        art = { Picture(on.found.poster?.let { path -> Tmdb.picture(path, 342) }, Server.POSTER_W,
                            Server.POSTER_H, it, coverOf(on.found.name, on.found.ref.kind, on.found.year,
                                "tmdb:${on.found.ref.kind}:${on.found.ref.id}")) },
                        overlay = {
                            ServiceMark(Services.logoOf(on.service, logos), on.service.name, Modifier.padding(start = 10.dp, top = 10.dp))
                        })
                }
            }
        }
    }
}

/** Personas: Ficha's round photos, each name under its photo in two lines at most, a little wider than it. */
@Composable
private fun PeopleBlock(people: List<Person>, place: (String) -> Modifier, onPerson: (Person) -> Unit) {
    val look = LocalLook.current
    Column(Modifier.height(PEOPLE_ROW.dp)) {
        ResultsHeading(stringResource(R.string.search_people), null)
        val peopleState = rememberLazyListState()
        LazyRow(Modifier.fillMaxWidth().height((PEOPLE_ROW - HEADING_H).dp).offset(y = (PEOPLE_TOP - HEADING_H - LIFT_ROOM_TOP).dp),
            state = peopleState,
            contentPadding = PaddingValues(start = 24.dp, end = ROW_END.dp, top = LIFT_ROOM_TOP.dp),
            horizontalArrangement = Arrangement.spacedBy(PEOPLE_GAP.dp)) {
            itemsIndexed(people, key = { _, person -> person.id }) { index, person ->
                var focused by remember { mutableStateOf(false) }
                val lit by cinemaFocus(focused)
                Column(Modifier.liftedItem().leavingFade(peopleState, index, PEOPLE_GAP.dp).onFocusChanged { focused = it.hasFocus }
                    .width(CardShape.PERSON.w.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LiftCard(CardShape.PERSON, onClick = { onPerson(person) }, modifier = place("person:${person.id}"),
                        art = { modifier -> PersonPhoto(person.photo, Server.PHOTO, Server.PHOTO, look.surface, look.meta, modifier) })
                    Spacer(Modifier.height(LINE_GAP.dp))
                    BasicText(person.name, style = manrope(22, 600, lerp(look.body, Cinema.text, lit), line = LINE_H)
                        .copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.requiredWidth((CardShape.PERSON.w + 24).dp).zIndex(2f))
                }
            }
        }
    }
}

/**
 * Para lo que pides: the spark and the row's heading with its count, then Gemini's picks as Inicio's posters with each
 * one's reason under it, the library's first and the household's services' after them, and Más ideas last; while Gemini
 * answers, the cards' places, faint glass of a card's size, the loading mark over them. Under the row, what goes to
 * Gemini ([note]).
 */
@Composable
private fun AiBlock(ai: AiRow, moreAsking: Boolean, note: Boolean, place: (String) -> Modifier,
                    onOpen: (Title) -> Unit, onElsewhere: (Title) -> Unit, onMore: (AskRow) -> Unit) {
    val row = ai.row
    // In with a fade as its places come; its cards then take them with nothing moving
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Column(Modifier.graphicsLayer { alpha = shown.value }) {
        ResultsHeading(stringResource(R.string.search_ai_title), row?.let {
            if (it.services.isEmpty()) stringResource(R.string.in_vesper, it.library.size)
            else stringResource(R.string.in_vesper_and_services, it.library.size, it.services.size)
        }, spark = true)
        if (row == null) {
            Box(Modifier.fillMaxWidth().height((AI_ROW - HEADING_H - ROW_GAP).dp)) {
                // Laid out whole, the last cut at the sheet's edge as a row's last card
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                    .padding(start = 24.dp, top = (CARDS_TOP - HEADING_H).dp), horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
                    repeat(AI_PLACES) {
                        Spacer(Modifier.size(CardShape.POSTER.w.dp, CardShape.POSTER.h.dp).drawBehind {
                            rimmed(Color(0x0EFFFFFF), CardShape.POSTER.radius.dp.toPx(), Color(0x1CFFFFFF), 1.6.dp.toPx())
                        })
                    }
                }
                // Gemini takes seconds: the loading mark over the whole places, gone with them as the picks take them
                LoadingMark(true, Modifier.padding(start = 24.dp, top = (CARDS_TOP - HEADING_H).dp)
                    .size((AI_PLACES_WHOLE * CardShape.POSTER.w + (AI_PLACES_WHOLE - 1) * CARD_GAP).dp, CardShape.POSTER.h.dp))
            }
        } else {
            // The cards CARDS_TOP under the heading (the zoom's room above them), each reason under its card
            PosterRow(AI_ROW - ROW_GAP) { rowState ->
                itemsIndexed(row.cards, key = { _, card -> "ai:${card.title.id}" }) { index, card ->
                    AiCard(card, place("ai:${card.title.id}"), Modifier.leavingFade(rowState, index, CARD_GAP.dp)) {
                        if (card.title.elsewhere != null) onElsewhere(card.title) else onOpen(card.title)
                    }
                }
                if (row.more) {
                    item(key = "ai:more") {
                        MoreIdeas(row.few, moreAsking, place("ai:more"), Modifier.leavingFade(rowState, row.cards.size, CARD_GAP.dp)) {
                            onMore(row)
                        }
                    }
                }
            }
        }
        if (note) {
            BasicText(stringResource(R.string.search_ai_note), style = manrope(20, 500, Cinema.text.copy(alpha = .55f), line = 28),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 24.dp, end = ROW_END.dp, top = 4.dp))
        }
        Spacer(Modifier.height(ROW_GAP.dp))
    }
}

/** One of Gemini's picks: its poster with its service's logo where it has one, its reason under it, lit with the focus. */
@Composable
private fun AiCard(card: AskCard, modifier: Modifier, leaving: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lit by cinemaFocus(focused)
    Column(Modifier.liftedItem().then(leaving).width(CardShape.POSTER.w.dp).onFocusChanged { focused = it.hasFocus }) {
        LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier,
            art = { Picture(card.title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(card.title)) },
            overlay = { Corner(card.title) })
        Spacer(Modifier.height(LINE_GAP.dp))
        if (card.reason.isNotEmpty()) CardLine(card.reason, lit, lines = AI_REASON_LINES)
    }
}

/**
 * Más ideas: a card of glass with the spark, Vesper Home's focus on it as on a card (the zoom and the ring); OK asks the
 * same again without the titles on show, and its line under it says so.
 */
@Composable
private fun MoreIdeas(few: Boolean, asking: Boolean, modifier: Modifier, leaving: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val shape = CardShape.POSTER
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Column(Modifier.liftedItem().then(leaving).width(shape.w.dp)) {
        Box(modifier
            .zIndex(if (focused) 1f else 0f)
            .size(shape.w.dp, shape.h.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .graphicsLayer {
                // Vesper Home's card: a zoom and the ring, no rise, no shadow, never a white fill
                scaleX = 1f + Motion.zoom(Cinema.ZOOM) * p
                scaleY = 1f + Motion.zoom(Cinema.ZOOM) * p
            }
            .drawBehind {
                val radius = shape.radius.dp.toPx()
                focusGlass(look, radius, 0f)
                cinemaGlass(radius, p)
            }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.spark, lerp(look.accent, Cinema.text, p), size = 44.dp)
                BasicText(stringResource(R.string.search_ai_more), style = manrope(24, 700, Cinema.text, line = 30), maxLines = 1)
                BasicText(stringResource(when {
                    asking -> R.string.search_ai_more_asking
                    few -> R.string.search_ai_more_few
                    else -> R.string.search_ai_more_note
                }), style = manrope(21, 500, lerp(look.meta, Cinema.text.copy(alpha = .85f), p), line = 28)
                    .copy(textAlign = TextAlign.Center), maxLines = 2, modifier = Modifier.padding(horizontal = 18.dp))
            }
        }
        Spacer(Modifier.height(LINE_GAP.dp))
        CardLine(stringResource(R.string.search_ai_more_reason), p, lines = AI_REASON_LINES)
    }
}
