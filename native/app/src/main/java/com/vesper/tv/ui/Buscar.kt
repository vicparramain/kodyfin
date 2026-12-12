package com.vesper.tv.ui

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.SearchResults
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.OnServiceTitle
import com.vesper.tv.services.OutsideResults
import com.vesper.tv.services.OutsideSearch
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.Sheet
import com.vesper.tv.ui.look.SheetGlass
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.drawLibraryMark
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.Fonts
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rememberKeepRoom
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
import kotlin.math.roundToInt

// Buscar, in board pixels (docs/redesign: Buscar)
private const val LEFT_W = 496
private const val KEY = 64
private const val KEY_GAP = 8
private const val RESULTS_X = 744
/** A pause in the typing before Jellyfin is asked. */
private const val TYPING_PAUSE = 300L
/** And a pause more, once Jellyfin's titles show, before TMDb is asked for the services' (as the typing rests). */
private const val OUTSIDE_PAUSE = 600L
/** How long a request waits for Jellyfin's titles for its words (a title of the library is no request). */
private const val LIBRARY_WAIT = 3_000L

// Buscar con IA, in board pixels (docs/redesign: BuscarIA)
/** The words' room in the field, between its icon and its padding: past it they take two lines, the field grows. */
private const val FIELD_TEXT = 496 - 2 * 24 - 26 - 14 - 5
private const val FIELD_LONG_TEXT = 496 - 2 * 24 - 28 - 14
/** What the keys and suggestions move down as the field takes two lines (76 to 104). */
private const val FIELD_GROWS = 28
/** The AI row's reasons 20 under its cards, in three lines at most. */
private const val AI_REASON_GAP = 20
private const val AI_REASON_LINES = 3
/** The picks' places while Gemini answers, the fifth cut at the screen's edge as a row's; the mark over the four whole. */
private const val AI_PLACES = 5
private const val AI_PLACES_WHOLE = 4
/** The note of what goes to Gemini, at the screen's foot while the results leave room (board's top 1000). */
private const val NOTE_TOP = 1000

// The results, read from the sofa (the user on the TV, 9 December 2026: «Los resultados de la búsqueda son muy pequeños y
// cuesta verlos»): the standard posters and round photos (CardShape: 240x360 and 180), not the boards' 168x252, 200x300
// and 112; four whole posters a row beside the keys
/** A row's name, and from its top to the cards: room for the lifted card under it, as Inicio's poster rows. */
private const val NAME_H = 36
private val CARDS_TOP = titleToCards(RowShape.POSTER)
private val CARD_GAP = CardShape.POSTER.gap
/** A card's line (its year, its service) 14 under it, as Inicio's captions; 40 from the last line to the next name. */
private const val LINE_GAP = 14
private const val LINE_H = 24
private const val ROW_GAP = 40
/** A row of titles from its name to the next one's. */
private val TITLES_ROW = CARDS_TOP + CardShape.POSTER.h + LINE_GAP + LINE_H + ROW_GAP
/** Para lo que pides from its name to the next row's: its reasons under the cards. */
private val AI_BLOCK = CARDS_TOP + CardShape.POSTER.h + AI_REASON_GAP + AI_REASON_LINES * LINE_H + ROW_GAP
/** Someone's photo under the row's name as Ficha's Reparto's (CardShape.PERSON), 40 from the next one's, their name in two lines at most. */
private val PEOPLE_TOP = CardShape.PERSON.titleToCards
private val PEOPLE_GAP = CardShape.PERSON.gap
private val PEOPLE_ROW = PEOPLE_TOP + CardShape.PERSON.h + LINE_GAP + 2 * LINE_H + ROW_GAP
/** What the column keeps in view under a focused card: the most any row has there, Para lo que pides' reasons. */
private const val UNDER_CARDS = AI_REASON_GAP + AI_REASON_LINES * LINE_H + 8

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
        onKey = { keyAt[0] = SystemClock.uptimeMillis() }, onResultsFocus = { resultsFocused = it }, top = top, listen = listen)
}

/** Whether a place of Buscar is among the results on the right (a title, someone, the AI row's cards). */
private fun inResults(place: String): Boolean =
    place.startsWith("title:") || place.startsWith("out:") || place.startsWith("person:") || place.startsWith("ai:") ||
        place.startsWith("top:")

/**
 * Buscar's screen; [searching] while Jellyfin is asked for the words (the loading mark until the first results); [top] where
 * the results come while nothing is typed; [listen]: Voz at once, asking ¿Qué te apetece ver?, and [onBack] when nothing
 * was said (¿Qué vemos?).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BuscarContent(query: String, onQuery: (String) -> Unit, onSpoken: (String) -> Unit = onQuery,
                           spoken: Boolean = false, results: SearchResults?, outside: OutsideResults?, ai: AiRow? = null,
                           aiNote: Boolean = false, aiPending: String? = null, moreAsking: Boolean = false, searching: Boolean = false,
                           onOpen: (Title) -> Unit, onPerson: (Person) -> Unit, onPlace: (Place) -> Boolean,
                           onBack: () -> Unit, onOutside: (OnServiceTitle) -> Unit, onElsewhere: (Title) -> Unit = {},
                           onMore: (AskRow) -> Unit = {}, onKey: () -> Unit = {}, onResultsFocus: (Boolean) -> Unit = {},
                           top: SearchTop? = null, listen: Boolean = false) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    var digits by remember { mutableStateOf(false) }
    var railOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val libraryMark = remember(look, density.density) { Baked.libraryMark(look, density.density, Fonts.serifTypeface(context)) }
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
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = if (result.resultCode != Activity.RESULT_OK) null
        else result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }
        val fromAsk = asking
        asking = false
        if (heard != null) onSpoken(heard) else if (fromAsk) onBack()
    }

    /** Voz: the TV's recogniser ([VoiceInput.aimed]), saying [prompt] where one is asked; false when there is none. */
    fun hear(prompt: String? = null): Boolean = runCatching {
        voice.launch(VoiceInput.aimed(context, Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            .apply { if (prompt != null) putExtra(RecognizerIntent.EXTRA_PROMPT, prompt) }))
    }.onFailure { Out.i("buscar: no voice recogniser (${it.javaClass.simpleName})") }.isSuccess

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
    // A suggestion taken goes away with the old results: the focus it had comes back to the keys
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(holding, covered) {
        if (holding || covered) return@LaunchedEffect
        awaitFrame()
        if (!holding) focusBack()
    }
    fun type(text: String) = onQuery((query + text).take(60))
    fun erase() = onQuery(query.dropLast(1))

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            // Any key holds Buscar con IA's request back a while: the hand is still on the remote
            if (event.type == KeyEventType.KeyDown) onKey()
            if (event.type != KeyEventType.KeyDown || railOpen) return@onPreviewKeyEvent false
            val native = event.nativeKeyEvent
            when {
                event.key == Key.Back -> {
                    onBack()
                    true
                }
                event.key == Key.DirectionLeft -> {
                    if (!focusManager.moveFocus(FocusDirection.Left)) railOpen = true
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
        // Vesper Home's search: what lay under it, dimmed, and one sheet of glass that holds the whole page
        val blank = query.isBlank()
        ArtUnder(SHEET_DIM)
        SheetGlass()

        // The words: one line, or two smaller ones once they outgrow it (a request: the board BuscarIA), the field
        // 28 taller and the keys under it gliding down as much; said with Voz, the mic before them. Weight 620 (.qfield), not the
        // page title's 720
        val field = manrope(32, 620, styles.title.color, line = 36)
        val longField = manrope(28, 620, styles.title.color, line = 34)
        val measurer = rememberTextMeasurer()
        val long = remember(query, field, density) {
            query.isNotEmpty() &&
                measurer.measure(query, field, maxLines = 1, softWrap = false).size.width > with(density) { FIELD_TEXT.dp.roundToPx() }
        }
        val grown by animateFloatAsState(if (long) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "field")
        if (!long) {
            Row(Modifier
                .offset(GUTTER.dp, 92.dp)
                .width(LEFT_W.dp)
                .height(76.dp)
                .drawBehind { glass(look, 24.dp.toPx()) }
                .padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                FieldIcon(spoken, 26)
                Spacer(Modifier.width(14.dp))
                if (query.isEmpty()) {
                    BasicText(stringResource(R.string.search_hint), style = field.copy(color = look.quiet), maxLines = 1)
                } else {
                    BasicText(query, style = field, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.weight(1f, fill = false))
                }
                Spacer(Modifier.width(2.dp))
                Spacer(Modifier.width(3.dp).height(36.dp).background(look.accent))
            }
        } else {
            // Its last two lines' worth, from a word's start, when the words outgrow even those
            val shown = remember(query, longField, density) {
                val room = Constraints(maxWidth = with(density) { (FIELD_LONG_TEXT - 5).dp.roundToPx() })
                var text = query
                var start = 0
                while (start < query.length && measurer.measure(text, longField, constraints = room).lineCount > 2) {
                    start = query.indexOf(' ', start + 1).takeIf { it > start } ?: (start + 1)
                    text = "…" + query.substring(start).trimStart()
                }
                text
            }
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            Row(Modifier
                .offset(GUTTER.dp, 92.dp)
                .width(LEFT_W.dp)
                .height((76 + FIELD_GROWS).dp)
                .drawBehind { glass(look, 24.dp.toPx()) }
                .padding(start = 24.dp, end = 24.dp, top = 18.dp)) {
                FieldIcon(spoken, 28, Modifier.padding(top = 4.dp))
                Spacer(Modifier.width(14.dp))
                // The caret after the last letter, on whichever line it ends
                BasicText(shown, style = longField, maxLines = 2, onTextLayout = { layout = it },
                    modifier = Modifier.width(FIELD_LONG_TEXT.dp).drawWithContent {
                        drawContent()
                        val laid = layout ?: return@drawWithContent
                        val end = laid.layoutInput.text.length
                        val line = laid.getLineForOffset(end)
                        val height = 32.dp.toPx()
                        val top = (laid.getLineTop(line) + laid.getLineBottom(line) - height) / 2
                        drawRect(look.accent, Offset(laid.getHorizontalPosition(end, true) + 2.dp.toPx(), top),
                            Size(3.dp.toPx(), height))
                    })
            }
        }

        // The keys
        Row(Modifier.offset { IntOffset(GUTTER.dp.roundToPx(), (194 + FIELD_GROWS * grown).dp.roundToPx()) },
            horizontalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
            Key(icon = Icons.mic, label = stringResource(R.string.search_voice), width = KEY, glassy = true,
                modifier = place("fn:voice")) { hear() }
            Key(text = stringResource(R.string.search_space), width = KEY * 3 + KEY_GAP * 2, glassy = true, small = true,
                modifier = place("fn:space")) { if (query.isNotEmpty() && !query.endsWith(" ")) type(" ") }
            Key(text = stringResource(R.string.search_clear), width = KEY * 2 + KEY_GAP, glassy = true, small = true,
                modifier = place("fn:clear")) { onQuery("") }
            Key(icon = Icons.erase, label = stringResource(R.string.search_erase), width = KEY, glassy = true,
                modifier = place("fn:erase")) { erase() }
        }
        Column(Modifier.offset { IntOffset(GUTTER.dp.roundToPx(), (276 + FIELD_GROWS * grown).dp.roundToPx()) },
            verticalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
            val rows = if (digits) DIGITS else LETTERS
            rows.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP.dp)) {
                    row.forEachIndexed { column, char ->
                        // A key keeps its place's name across the two pages, so the focus stays where it is
                        key(rowIndex, column) {
                            Key(text = char.toString(), width = KEY, modifier = place(if (rowIndex == 0 && column == 0) "key:a" else "key:$rowIndex.$column")) {
                                type(char.toString())
                            }
                        }
                    }
                    if (rowIndex == rows.lastIndex) {
                        Key(text = if (digits) stringResource(R.string.search_letters) else "123", width = KEY, small = true,
                            modifier = place("key:switch")) { digits = !digits }
                    }
                }
            }
        }

        // Suggestions: the titles and people found, to take whole
        val extra = outside?.takeIf { results != null && it.query == results.query }
        val suggestions = results?.let { found ->
            val words = found.query.lowercase(Locale.getDefault())
            ((found.movies + found.series).map { it.name } + extra?.titles.orEmpty().map { it.found.name })
                .filter { it.lowercase(Locale.getDefault()) != words }.distinct().take(3)
                .map { it to false } + found.people.take(1).map { it.name to true }
        }.orEmpty()
        if (suggestions.isNotEmpty()) {
            BasicText(stringResource(R.string.search_suggestions).uppercase(), style = styles.eyebrow,
                modifier = Modifier.offset { IntOffset(188.dp.roundToPx(), (594 + FIELD_GROWS * grown).dp.roundToPx()) })
            Column(Modifier.offset { IntOffset(GUTTER.dp.roundToPx(), (626 + FIELD_GROWS * grown).dp.roundToPx()) }.width(LEFT_W.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                suggestions.forEachIndexed { index, (text, person) ->
                    key(index) {
                        Suggestion(text, if (person) Icons.user else Icons.search, place("sug:$index")) { onQuery(text) }
                    }
                }
            }
        }

        // What Gemini picked for a request (Para lo que pides, the board BuscarIA), then what Jellyfin has, then what
        // the household's services have (the board Buscar: "1 en tus servicios"); while the AI row shows, what goes
        // to Gemini at the foot
        val scroll = rememberScrollState()
        LaunchedEffect(query.trim()) { scroll.scrollTo(0) }
        // Before Jellyfin's first results: the loading mark where they come (Para lo que pides has its own), under them
        LoadingMark(searching && results == null && ai == null,
            Modifier.offset(RESULTS_X.dp, 92.dp).size((1920 - RESULTS_X - 96).dp, (NOTE_TOP - 92).dp))
        if (blank && top != null) {
            ResultsColumn(scroll, null) {
                val pivot = remember(density) { PivotSpec(with(density) { 24.dp.toPx() }) }
                CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                    TopBlock(top, libraryMark, ::place, onOpen)
                }
            }
        }
        if (!blank && (results != null || ai != null)) {
            ResultsColumn(scroll, if (aiNote && ai != null) stringResource(R.string.search_ai_note) else null) {
                ai?.let { shown ->
                    val pivot = remember(density) { PivotSpec(with(density) { 24.dp.toPx() }) }
                    CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                        AiBlock(shown, moreAsking, libraryMark, ::place, onOpen, onElsewhere, onMore)
                    }
                }
                results?.let { found ->
                    val outsideMovies = extra?.titles.orEmpty().filter { it.found.ref.kind == Kind.MOVIE }
                    val outsideSeries = extra?.titles.orEmpty().filter { it.found.ref.kind == Kind.SERIES }
                    Column {
                        if (found.empty && outsideMovies.isEmpty() && outsideSeries.isEmpty() && ai == null &&
                            aiPending != found.query) {
                            BasicText(stringResource(R.string.search_none, found.query), style = styles.body,
                                modifier = Modifier.padding(start = 24.dp))
                        }
                        val pivot = remember(density) { PivotSpec(with(density) { 24.dp.toPx() }) }
                        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                            for ((name, titles, others) in listOf(Triple(stringResource(R.string.place_movies), found.movies, outsideMovies),
                                    Triple(stringResource(R.string.place_series), found.series, outsideSeries))) {
                                if (titles.isEmpty() && others.isEmpty()) continue
                                key(name) {
                                    val rowState = rememberLazyListState()
                                    ResultsTitle(name, when {
                                        others.isEmpty() -> stringResource(R.string.in_vesper, titles.size)
                                        titles.isEmpty() -> stringResource(R.string.in_services, others.size)
                                        else -> stringResource(R.string.in_vesper_and_services, titles.size, others.size)
                                    })
                                    // Inicio's posters, CARDS_TOP under the name, each one's line under it at the cards'
                                    // lines' size (Tipografía's Pie, 19)
                                    LazyRow(Modifier.fillMaxWidth().height((TITLES_ROW - NAME_H).dp)
                                        .offset(y = (CARDS_TOP - NAME_H - LIFT_ROOM_TOP).dp),
                                        state = rowState,
                                        contentPadding = PaddingValues(start = 24.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp),
                                        horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
                                        itemsIndexed(titles, key = { _, title -> title.id }) { index, title ->
                                            Column(Modifier.liftedItem().leavingFade(rowState, index, CARD_GAP.dp)) {
                                                // The V that says Vesper has it, and a tick when watched (the board's .vm and .seen)
                                                LiftCard(CardShape.POSTER, onClick = { onOpen(title) },
                                                    modifier = place("title:${title.id}"),
                                                    art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                                                    overlay = {
                                                        // Watched as its page says it (Seen)
                                                        val seen = Seen.of(title)
                                                        Spacer(Modifier.matchParentSize().drawBehind {
                                                            drawLibraryMark(libraryMark)
                                                            if (seen) seenMark(Offset(size.width - 44.dp.toPx(), 12.dp.toPx()))
                                                        })
                                                    })
                                                Spacer(Modifier.height(LINE_GAP.dp))
                                                title.year?.let {
                                                    BasicText(it.toString(), style = styles.caption, maxLines = 1, modifier = Modifier.zIndex(2f))
                                                }
                                            }
                                        }
                                        // A service's title: TMDb's poster with the service's logo where the V goes, "2024 · HBO Max"
                                        itemsIndexed(others, key = { _, on -> "out:${on.found.ref.kind}:${on.found.ref.id}" }) { i, on ->
                                            Column(Modifier.liftedItem().leavingFade(rowState, titles.size + i, CARD_GAP.dp)) {
                                                LiftCard(CardShape.POSTER, onClick = { onOutside(on) },
                                                    modifier = place("out:${on.found.ref.kind}:${on.found.ref.id}"),
                                                    art = { Picture(on.found.poster?.let { path -> Tmdb.picture(path, 342) }, Server.POSTER_W,
                                                        Server.POSTER_H, it, coverOf(on.found.name, on.found.ref.kind, on.found.year,
                                                            "tmdb:${on.found.ref.kind}:${on.found.ref.id}")) },
                                                    overlay = {
                                                        ServiceMark(Services.logoOf(on.service, extra?.logos.orEmpty()), on.service.name,
                                                            Modifier.padding(start = 12.dp, top = 12.dp))
                                                    })
                                                Spacer(Modifier.height(LINE_GAP.dp))
                                                BasicText(listOfNotNull(on.found.year?.toString(), on.service.name).joinToString(" · "),
                                                    style = styles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.width(CardShape.POSTER.w.dp).zIndex(2f))
                                            }
                                        }
                                    }
                                }
                            }
                            if (found.people.isNotEmpty()) {
                                val peopleState = rememberLazyListState()
                                ResultsTitle(stringResource(R.string.search_people), null)
                                // Ficha's round photos, each name under its photo in two lines at most, a little wider than it
                                LazyRow(Modifier.fillMaxWidth().height((PEOPLE_ROW - NAME_H).dp)
                                    .offset(y = (PEOPLE_TOP - NAME_H - LIFT_ROOM_TOP).dp),
                                    state = peopleState,
                                    contentPadding = PaddingValues(start = 24.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp),
                                    horizontalArrangement = Arrangement.spacedBy(PEOPLE_GAP.dp)) {
                                    itemsIndexed(found.people, key = { _, person -> person.id }) { index, person ->
                                        Column(Modifier.liftedItem().leavingFade(peopleState, index, PEOPLE_GAP.dp)
                                            .width(CardShape.PERSON.w.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            LiftCard(CardShape.PERSON, onClick = { onPerson(person) },
                                                modifier = place("person:${person.id}"),
                                                art = { modifier ->
                                                    PersonPhoto(person.photo, Server.PHOTO, Server.PHOTO, look.surface, look.meta, modifier)
                                                })
                                            Spacer(Modifier.height(LINE_GAP.dp))
                                            BasicText(person.name, style = styles.castName.copy(textAlign = TextAlign.Center), maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.requiredWidth((CardShape.PERSON.w + 24).dp).zIndex(2f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Rail(Place.SEARCH, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.SEARCH && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
    }
}

/**
 * This week's Top 10 with nothing typed ([SearchTop]): Inicio's row's name and note over the results' posters, Jellyfin's
 * titles with the V and the watched tick (Seen), each one's place and year under it. In with a fade as Para lo que
 * pides; a letter typed takes it away for the results.
 */
@Composable
private fun TopBlock(top: SearchTop, libraryMark: ImageBitmap, place: (String) -> Modifier, onOpen: (Title) -> Unit) {
    val styles = LocalStyles.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Column(Modifier.graphicsLayer { alpha = shown.value }) {
        ResultsTitle(stringResource(R.string.row_top10), stringResource(R.string.row_top10_note))
        val rowState = rememberLazyListState()
        LazyRow(Modifier.fillMaxWidth().height((TITLES_ROW - NAME_H).dp).offset(y = (CARDS_TOP - NAME_H - LIFT_ROOM_TOP).dp),
            state = rowState,
            contentPadding = PaddingValues(start = 24.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp),
            horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
            itemsIndexed(top.titles, key = { _, title -> "top:${title.id}" }) { index, title ->
                Column(Modifier.liftedItem().leavingFade(rowState, index, CARD_GAP.dp)) {
                    LiftCard(CardShape.POSTER, onClick = { onOpen(title) }, modifier = place("top:${title.id}"),
                        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                        overlay = {
                            val seen = Seen.of(title)
                            Spacer(Modifier.matchParentSize().drawBehind {
                                drawLibraryMark(libraryMark)
                                if (seen) seenMark(Offset(size.width - 44.dp.toPx(), 12.dp.toPx()))
                            })
                        })
                    Spacer(Modifier.height(LINE_GAP.dp))
                    BasicText(listOfNotNull(stringResource(R.string.search_top_place, index + 1), title.year?.toString())
                        .joinToString(" · "), style = styles.caption, maxLines = 1, modifier = Modifier.zIndex(2f))
                }
            }
        }
    }
}

/**
 * A row's name over its cards, with its count after it on one baseline, as Inicio's rows' (docs/redesign: .rt and its
 * small); the AI row's with the spark before it, 12 apart (BuscarIA).
 */
@Composable
private fun ResultsTitle(name: String, note: String?, spark: Boolean = false) {
    val styles = LocalStyles.current
    Row(Modifier.padding(start = 24.dp).height(NAME_H.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spark) {
            Icon(Icons.spark, LocalLook.current.accent)
            Spacer(Modifier.width(12.dp))
        }
        BasicText(name, style = styles.rowTitle, maxLines = 1, modifier = Modifier.alignByBaseline())
        note?.let {
            Spacer(Modifier.width(if (spark) 12.dp else 14.dp))
            BasicText(it, style = styles.rowNote, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}

/**
 * The results' column, from the field's top down: it scrolls only as far as a focused card must to show its row
 * whole, its name over it and its line or reasons under it ([KeepRoom]: with Inicio's cards, the card alone
 * brought into view left its row's name above the screen); [note] at the screen's foot while the results leave
 * room for it, after them when they do not.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultsColumn(scroll: ScrollState, note: String?, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    // Cut to the sheet: a row going along or the column rising goes under its edges
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(CARDS_TOP.dp, UNDER_CARDS.dp)) {
        Box(Modifier.fillMaxSize().clip(Sheet.shape)) {
        Column(Modifier
            .offset(x = (RESULTS_X - 24).dp, y = 92.dp)
            .width((1920 - RESULTS_X + 24).dp)
            .height((1080 - 92).dp)
            .verticalScroll(scroll)) {
            Column(Modifier.fillMaxWidth().heightIn(min = (NOTE_TOP - 92 + 24).dp), verticalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.fillMaxWidth(), content = content)
                note?.let {
                    BasicText(it, style = styles.caption.copy(color = look.quiet), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp, end = 96.dp))
                }
            }
        }
        }
    }
}

/**
 * Para lo que pides (docs/redesign: BuscarIA): the spark and the row's name with its count, then Gemini's picks
 * as Inicio's posters with each one's reason under it, the library's first and the household's services' after
 * them, and Más ideas last; while Gemini answers, the cards' places, as plain as a card before its picture.
 */
@Composable
private fun AiBlock(ai: AiRow, moreAsking: Boolean, libraryMark: ImageBitmap, place: (String) -> Modifier,
                    onOpen: (Title) -> Unit, onElsewhere: (Title) -> Unit, onMore: (AskRow) -> Unit) {
    val look = LocalLook.current
    val row = ai.row
    // In with a fade as its places come; its cards then take them with nothing moving
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Column(Modifier.graphicsLayer { alpha = shown.value }) {
        ResultsTitle(stringResource(R.string.search_ai_title), row?.let {
            if (it.services.isEmpty()) stringResource(R.string.in_vesper, it.library.size)
            else stringResource(R.string.in_vesper_and_services, it.library.size, it.services.size)
        }, spark = true)
        if (row == null) {
            Box(Modifier.fillMaxWidth().height((AI_BLOCK - NAME_H).dp)) {
                // Laid out whole, the fifth cut at the screen's edge as a row's last card
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                    .padding(start = 24.dp, top = (CARDS_TOP - NAME_H).dp), horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
                    repeat(AI_PLACES) {
                        Spacer(Modifier.size(CardShape.POSTER.w.dp, CardShape.POSTER.h.dp)
                            .background(look.surface, RoundedCornerShape(CardShape.POSTER.radius.dp)))
                    }
                }
                // Gemini takes seconds: the loading mark over the whole places, gone with them as the picks take them
                LoadingMark(true, Modifier.padding(start = 24.dp, top = (CARDS_TOP - NAME_H).dp)
                    .size((AI_PLACES_WHOLE * CardShape.POSTER.w + (AI_PLACES_WHOLE - 1) * CARD_GAP).dp, CardShape.POSTER.h.dp))
            }
        } else {
            // The cards CARDS_TOP under the name (the lift's room above them), each reason 20 under its card
            val rowState = rememberLazyListState()
            LazyRow(Modifier.fillMaxWidth().height((AI_BLOCK - NAME_H).dp).offset(y = (CARDS_TOP - NAME_H - LIFT_ROOM_TOP).dp),
                state = rowState,
                contentPadding = PaddingValues(start = 24.dp, end = 96.dp, top = LIFT_ROOM_TOP.dp),
                horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
                itemsIndexed(row.cards, key = { _, card -> "ai:${card.title.id}" }) { index, card ->
                    AiCard(card, libraryMark, place("ai:${card.title.id}"), Modifier.leavingFade(rowState, index, CARD_GAP.dp)) {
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
    }
}

/**
 * One of Gemini's picks: its poster with Vesper's V or its service's logo, its reason under it at the cards' lines' size
 * (Tipografía's Pie, 19; the board's 17 read small from the sofa), lit with the focus.
 */
@Composable
private fun AiCard(card: AskCard, libraryMark: ImageBitmap, modifier: Modifier, leaving: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val reason = LocalStyles.current.caption
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Column(Modifier.liftedItem().then(leaving).width(CardShape.POSTER.w.dp).onFocusChanged { focused = it.hasFocus }) {
        LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier,
            art = { Picture(card.title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(card.title)) },
            overlay = {
                val mark = card.title.elsewhere
                if (mark != null) {
                    ServiceMark(mark.logo, mark.serviceName, Modifier.padding(start = 12.dp, top = 12.dp))
                } else {
                    Spacer(Modifier.matchParentSize().drawBehind {
                        drawLibraryMark(libraryMark)
                    })
                }
            })
        Spacer(Modifier.height(AI_REASON_GAP.dp))
        if (card.reason.isNotEmpty()) {
            BasicText(card.reason, style = reason.copy(color = lerp(look.meta, look.text, lift.value)), maxLines = AI_REASON_LINES,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.zIndex(2f))
        }
    }
}

/**
 * Más ideas (docs/redesign: BuscarIA): glass with the spark, lit with the page's fill as it takes the focus, as a
 * card lifts; OK asks the same again without the titles on show, and its line under it says so.
 */
@Composable
private fun MoreIdeas(few: Boolean, asking: Boolean, modifier: Modifier, leaving: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val shape = CardShape.POSTER
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val shadow = remember(look, scale) { Baked.lift(shape, look, scale) }
    val name = remember(look) { manrope(24, 680, look.text, line = 28) }
    // Its note and its line at the cards' lines' size, as the picks' reasons
    val note = remember(look) { manrope(19, 500, look.meta, line = 24) }
    val reason = LocalStyles.current.caption
    Column(Modifier.liftedItem().then(leaving).width(shape.w.dp)) {
        Box(modifier
            .zIndex(if (focused) 1f else 0f)
            .size(shape.w.dp, shape.h.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .graphicsLayer {
                val p = lift.value
                scaleX = 1f + Motion.zoom(.08f) * p
                scaleY = 1f + Motion.zoom(.08f) * p
                translationY = -8.dp.toPx() * p * Motion.moves
            }
            .drawBehind {
                val p = lift.value
                val radius = shape.radius.dp.toPx()
                if (p > .01f) {
                    val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                    drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
                }
                if (p < .99f) glass(look, radius)
                if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
            }, contentAlignment = Alignment.Center) {
            val p = lift.value
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.spark, lerp(look.accent, look.ink, p), size = 44.dp)
                BasicText(stringResource(R.string.search_ai_more), style = name.copy(color = lerp(look.text, look.ink, p)), maxLines = 1)
                BasicText(stringResource(when {
                    asking -> R.string.search_ai_more_asking
                    few -> R.string.search_ai_more_few
                    else -> R.string.search_ai_more_note
                }), style = note.copy(color = lerp(look.meta, look.ink, p), textAlign = TextAlign.Center), maxLines = 2,
                    modifier = Modifier.padding(horizontal = 18.dp))
            }
        }
        Spacer(Modifier.height(AI_REASON_GAP.dp))
        BasicText(stringResource(R.string.search_ai_more_reason), style = reason.copy(color = lerp(look.meta, look.text, lift.value)),
            maxLines = AI_REASON_LINES, overflow = TextOverflow.Ellipsis, modifier = Modifier.zIndex(2f))
    }
}

/** The field's icon: the magnifier, or the mic at 60 % when the words were said (docs/redesign: BuscarIA). */
@Composable
private fun FieldIcon(spoken: Boolean, size: Int, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    if (spoken) Icon(Icons.mic, look.text.copy(alpha = .6f), size.dp, modifier)
    else Icon(Icons.search, look.meta, size.dp, modifier)
}

/** A key (docs/redesign: .key): a letter on nothing, or glass with a word or an icon; lit as it has the focus. */
@Composable
private fun Key(width: Int, modifier: Modifier, text: String? = null, icon: ImageVector? = null, label: String? = null,
                glassy: Boolean = false, small: Boolean = false, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(modifier
        .size(width.dp, KEY.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.1f) * p
            scaleY = 1f + Motion.zoom(.1f) * p
        }
        .drawBehind {
            val p = lift.value
            val radius = 18.dp.toPx()
            if (glassy && p < .99f) glass(look, radius)
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }, contentAlignment = Alignment.Center) {
        val color = lerp(look.text, look.ink, lift.value)
        if (icon != null) {
            Image(rememberVectorPainter(icon), contentDescription = label, colorFilter = ColorFilter.tint(color),
                modifier = Modifier.size(26.dp))
        } else if (text != null) {
            val size = if (small) 21f else 26f
            BasicText(text, style = styles.button.copy(color = color, fontSize = styles.button.fontSize * size / 24f,
                fontWeight = styles.pill.fontWeight), maxLines = 1)
        }
    }
}

/** A suggestion (docs/redesign: .sug): its icon and words, lit as it has the focus. */
@Composable
private fun Suggestion(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val shown by animateFloatAsState(1f, tween(200, easing = FastOutSlowInEasing), label = "sug")
    Row(modifier
        .fillMaxWidth()
        .height(52.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            alpha = shown
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            val p = lift.value
            if (p > .01f) drawRoundRect(look.fill.copy(alpha = p), cornerRadius = CornerRadius(size.height / 2))
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = lerp(look.body, look.ink, lift.value)
        Image(rememberVectorPainter(icon), contentDescription = null, colorFilter = ColorFilter.tint(color),
            modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        BasicText(text, style = styles.body.copy(color = color, fontSize = styles.body.fontSize * 22f / 24f,
            fontWeight = styles.pill.fontWeight), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
