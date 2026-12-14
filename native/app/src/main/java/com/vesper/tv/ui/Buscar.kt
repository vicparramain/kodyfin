package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.SearchResults
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.services.OnServiceTitle
import com.vesper.tv.services.OutsideResults
import com.vesper.tv.services.OutsideSearch
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.ui.look.Appear
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.EmptyState
import com.vesper.tv.ui.look.FieldVoice
import com.vesper.tv.ui.look.FrostUnder
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LiftCard
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PersonPhoto
import com.vesper.tv.ui.look.ROW_HEADING_H
import com.vesper.tv.ui.look.RowHeading
import com.vesper.tv.ui.look.SELECT_H
import com.vesper.tv.ui.look.SearchPad
import com.vesper.tv.ui.look.Type
import com.vesper.tv.ui.look.appear
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaGlass
import com.vesper.tv.ui.look.focusGlass
import com.vesper.tv.ui.look.manrope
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
import java.util.UUID
import kotlin.math.roundToInt
import com.vesper.tv.ui.look.bumps

// Buscar, in board pixels: Vesper Home's search (SearchSheet.java) made for the sofa, the whole screen, the field and its keys
// at its left ([SearchPad], Música's too) and the results at its right (the household's keys since Kodyfin: Netflix's)
/** The field 84 under the screen's top, its keys under it. */
private const val FIELD_TOP = 84
/** Sugerencias 40 under the keys, its chips under its heading. */
private const val SUGGESTIONS_TOP = FIELD_TOP + SearchPad.HEIGHT + 40
private const val CHIP_GAP = 12
/** The results' column: 72 right of the keys, from the field's top to the screen's foot. */
private const val RESULTS_X = GUTTER + SearchPad.WIDTH + 72
private const val RESULTS_TOP = FIELD_TOP
private const val RESULTS_H = 1080 - RESULTS_TOP
/** A row's heading and its first card start 24 into the column, which begins before them for the focused card's zoom. */
private const val ROW_START = 24
/** Where a row's last card stops at its end: the gutter, as on every page (look.md, rule 4); the rows run to the screen's edge. */
private const val ROW_END = GUTTER
/** A pause in the typing before Jellyfin is asked. */
private const val TYPING_PAUSE = 300L
/** And a pause more, once Jellyfin's titles show, before TMDb is asked for the services' (as the typing rests). */
private const val OUTSIDE_PAUSE = 600L
/** How long a request waits for Jellyfin's titles for its words (a title of the library is no request). */
private const val LIBRARY_WAIT = 3_000L
/** The key the focus starts on: the first letter. */
private const val FIRST_KEY = "key:0.0"

// The results' rows, read from the sofa (the user on the TV, 9 December 2026: «Los resultados de la búsqueda son muy
// pequeños y cuesta verlos»): Inicio's posters and round photos (CardShape: 288x432, the one poster size, and someone's 180),
// three whole posters beside the keys and the fourth cut at the screen's edge, under every screen's row heading (RowHeading)
/** From a row's top to its cards: its heading, then room for the focused card's zoom and ring. */
private const val CARDS_TOP = ROW_HEADING_H + 28
private val CARD_GAP = CardShape.POSTER.gap
/** A card's words 20 under it (clear of the focused one's ring): a line of Type.cardLine, a name of Type.cardName; 44 to the next row. */
private const val LINE_GAP = 20
private const val CARD_LINE_H = 26
private const val NAME_LINE_H = 28
private const val ROW_GAP = 44
/** A row of titles from its top to the next one's; Top 10's, its places in its figures, has no line under its posters. */
private val TITLES_ROW = CARDS_TOP + CardShape.POSTER.h + LINE_GAP + CARD_LINE_H + ROW_GAP
private val TOP_ROW = CARDS_TOP + CardShape.POSTER.h + LINE_GAP + ROW_GAP
/** Para lo que pides' reasons under its cards, in three lines at most; the note of what goes to Gemini under them. */
private const val AI_REASON_LINES = 3
private val AI_ROW = CARDS_TOP + CardShape.POSTER.h + LINE_GAP + AI_REASON_LINES * CARD_LINE_H + ROW_GAP
/**
 * The picks' places while Gemini answers: those whole between the row's start and the gutter, the mark over them, and one
 * more cut at the edge as a row's last card.
 */
private val AI_PLACES_WHOLE = (1920 - GUTTER - RESULTS_X - ROW_START + CARD_GAP) / (CardShape.POSTER.w + CARD_GAP)
private val AI_PLACES = AI_PLACES_WHOLE + 1
/** Someone's photo under the heading (CardShape.PERSON), their name under it in two lines at most. */
private const val PEOPLE_TOP = ROW_HEADING_H + 20
private val PEOPLE_GAP = CardShape.PERSON.gap
private val PEOPLE_ROW = PEOPLE_TOP + CardShape.PERSON.h + LINE_GAP + 2 * NAME_LINE_H + ROW_GAP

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
 * on the right, a few suggestions under the keys. OK on a title opens its page; on someone, theirs; OK held on a title,
 * its menu ([onPlay] for its Reproducir; without it, its page).
 * Words that read as a request ("una serie como … pero más adulta") also ask Gemini once the keys rest
 * (Buscar con IA, docs/redesign: BuscarIA, ai/Ask.kt): its picks show over the results, Para lo que pides,
 * each with its reason, and Más ideas asks again without them. Jellyfin's titles never wait for it. With nothing
 * typed, this week's Top 10 stands where the results come ([SearchTop]). Opened from Inicio's ¿Qué vemos? ([listen]), it
 * listens at once: what is heard is the request, and nothing said takes it away again. Opened by a phone's Escribir
 * ([initial]), it starts with those words typed.
 */
@Composable
fun BuscarScreen(onOpen: (Title) -> Unit, onPerson: (Person) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit,
                 listen: Boolean = false, initial: String = "", onPlay: ((UUID, Int) -> Unit)? = null) {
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
        topHeard = topHeard, onPlay = onPlay)
}

/** Whether a place of Buscar is among the results on the right (a title, someone, the AI row's cards). */
private fun inResults(place: String): Boolean =
    place.startsWith("title:") || place.startsWith("out:") || place.startsWith("person:") || place.startsWith("ai:") ||
        place.startsWith("top:")

/** Vesper's own listening as a search's field shows it ([SearchPad]), read through as it changes. */
internal fun Ear.fieldVoice(): FieldVoice {
    val ear = this
    return object : FieldVoice {
        override val on: Boolean get() = ear.on
        override val words: String get() = ear.words
        override val prompt: String? get() = ear.prompt
        override val level: Float get() = ear.level
        override val still: Boolean get() = VoiceInput.standIn != null
    }
}

/**
 * Buscar's screen (Vesper Home's search, SearchSheet.java, made for the sofa): the whole screen, the glass's frost over what
 * lay under it; at its left the field and its keys ([SearchPad]) and Sugerencias as chips; at its right the results' rows
 * under every screen's row headings, each row starting at its first title and going back to it as the focus leaves it
 * (RowFocus). [searching] while Jellyfin is asked for the words (the loading mark until the first results); [top] where
 * the results come while nothing is typed, [topHeard] once it is known whether there is one (a sentence on glass stands
 * there when there is none); [listen]: Voz at once, asking ¿Qué te apetece ver?, and [onBack] when nothing was said
 * (¿Qué vemos?). Back from the results goes to the keys, the rows back at their first titles; from the keys, out.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BuscarContent(query: String, onQuery: (String) -> Unit, onSpoken: (String) -> Unit = onQuery,
                           spoken: Boolean = false, results: SearchResults?, outside: OutsideResults?, ai: AiRow? = null,
                           aiNote: Boolean = false, aiPending: String? = null, moreAsking: Boolean = false, searching: Boolean = false,
                           onOpen: (Title) -> Unit, onPerson: (Person) -> Unit, @Suppress("UNUSED_PARAMETER") onPlace: (Place) -> Boolean,
                           onBack: () -> Unit, onOutside: (OnServiceTitle) -> Unit, onElsewhere: (Title) -> Unit = {},
                           onMore: (AskRow) -> Unit = {}, onKey: () -> Unit = {}, onResultsFocus: (Boolean) -> Unit = {},
                           top: SearchTop? = null, listen: Boolean = false, topHeard: Boolean = true,
                           onPlay: ((UUID, Int) -> Unit)? = null) {
    val look = LocalLook.current
    val covered = LocalCovered.current
    val context = LocalContext.current
    val menus = LocalCardMenus.current
    val scope = rememberCoroutineScope()
    // Every place the focus can be, by a name of its own, so it comes back there over a closed page
    val requesters = remember { HashMap<String, FocusRequester>() }
    var last by remember { mutableStateOf(FIRST_KEY) }
    // The key (or suggestion) the focus left for the results: Back from them goes there
    var lastKey by remember { mutableStateOf(FIRST_KEY) }
    fun requester(name: String) = requesters.getOrPut(name) { FocusRequester() }
    fun place(name: String): Modifier = Modifier
        .focusRequester(requester(name))
        .onFocusChanged {
            if (!it.isFocused) return@onFocusChanged
            last = name
            if (!inResults(name)) lastKey = name
        }
    fun focusOn(name: String): Boolean = runCatching { requesters[name]?.requestFocus() == true }.getOrDefault(false)
    // Where the AI row's focus goes after Más ideas: the first title it added, else its last card
    fun aiAfterMore(row: AskRow): String? =
        (row.fresh?.takeIf { row.rounds > 0 } ?: row.cards.lastOrNull()?.title?.id)?.let { "ai:$it" }
    fun focusBack() {
        if (focusOn(last)) return
        // A place gone with its row (Más ideas once it has no more to ask): the AI row's card it leads to
        if (last.startsWith("ai:")) {
            val card = ai?.row?.let(::aiAfterMore)
            if (card != null && focusOn(card)) return
        }
        if (!focusOn(lastKey)) focusOn(FIRST_KEY)
    }
    LaunchedEffect(last) { onResultsFocus(inResults(last)) }
    // After Más ideas brought titles, the focus goes from it to the first of them
    LaunchedEffect(ai?.row) {
        val row = ai?.row ?: return@LaunchedEffect
        if (last != "ai:more" || row.rounds == 0 || row.fresh == null) return@LaunchedEffect
        awaitFrame()
        aiAfterMore(row)?.let(::focusOn)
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
    val voice = remember(ear) { ear.fieldVoice() }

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
    // A suggestion taken goes away with what it was: the focus it had comes back to the keys. A card's menu holds the
    // focus while it shows, and gives it back to its card itself
    val menuShown = menus.shown != null
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(holding, covered, menuShown) {
        if (holding || covered || menuShown) return@LaunchedEffect
        awaitFrame()
        if (!holding && menus.shown == null) focusBack()
    }
    fun type(text: String) {
        quiet()
        onQuery((query + text).take(60))
    }
    fun erase() {
        quiet()
        onQuery(query.dropLast(1))
    }
    fun clear() {
        quiet()
        onQuery("")
    }

    /** OK held on a title's card: its menu, as on Inicio; the focus back on the card as it closes. */
    fun menuOf(title: Title) {
        val actions = CardActions(open = onOpen, play = onPlay ?: { _, _ -> onOpen(title) },
            outside = { mark, name -> onElsewhere(Title(elsewhereId(mark.ref), mark.ref.kind, name, elsewhere = mark)) })
        menus.title(context, title, MenuAt.ROW, actions, focusBack = { focusBack() })
    }

    // Each row of results keeps its focus and its list by its name across the words typed, so a result already shown stays
    // where it is as the next letter's come, and the new ones fade in where they stand
    val rows = remember { HashMap<String, RowFocus>() }
    val lists = remember { HashMap<String, LazyListState>() }
    fun rowOf(name: String) = rows.getOrPut(name) { RowFocus() }
    fun listFor(name: String) = lists.getOrPut(name) { LazyListState() }

    // What Gemini picked for a request (Para lo que pides), then what Jellyfin has, then what the household's services
    // have ("1 en tus servicios"); with nothing typed, this week's Top 10. The column moves only as the focus goes to
    // another row: that row's heading to the column's top, in one glide ([Landing]); a row that comes or goes above the
    // focused one never moves it ([ResultsColumn]). A new set of results starts at the column's top
    val blank = query.isBlank()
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

    /** Back from the results: every row to its first title, the column to its first row, the focus to the keys. */
    fun toKeys(): Boolean {
        rows.forEach { (name, row) ->
            row.moved(0)
            lists[name]?.let { state -> scope.launch { if (Motion.less) state.scrollToItem(0) else state.animateScrollToItem(0) } }
        }
        places.first?.let(::land)
        return focusOn(lastKey) || focusOn(FIRST_KEY)
    }

    val moviesName = stringResource(R.string.place_movies)
    val seriesName = stringResource(R.string.place_series)
    val extra = outside?.takeIf { results != null && it.query == results.query }
    val blocks = buildList {
        if (blank) {
            when {
                top != null -> add(ResultBlock("top") { TopBlock(top, rowOf("top"), listFor("top"), ::place, onOpen, ::menuOf) })
                topHeard -> add(ResultBlock("start") {
                    EmptyState(stringResource(R.string.search_start_title), Modifier.padding(start = ROW_START.dp, end = ROW_END.dp),
                        line = stringResource(if (aiNote) R.string.search_start_ai else R.string.search_start), icon = Icons.search)
                })
            }
        } else {
            ai?.let { shown ->
                add(ResultBlock("ai") {
                    AiBlock(shown, moreAsking, aiNote, rowOf("ai"), listFor("ai"), ::place, onOpen, onElsewhere, onMore, ::menuOf)
                })
            }
            results?.let { found ->
                val outsideMovies = extra?.titles.orEmpty().filter { it.found.ref.kind == Kind.MOVIE }
                val outsideSeries = extra?.titles.orEmpty().filter { it.found.ref.kind == Kind.SERIES }
                if (found.empty && outsideMovies.isEmpty() && outsideSeries.isEmpty() && ai == null && aiPending != found.query) {
                    add(ResultBlock("none") {
                        EmptyState(stringResource(R.string.search_none, found.query), Modifier.padding(start = ROW_START.dp, end = ROW_END.dp),
                            line = stringResource(R.string.search_none_line), icon = Icons.search)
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
                        }, titles, others, extra?.logos.orEmpty(), rowOf(rowKey), listFor(rowKey), ::place, onOpen, onOutside, ::menuOf)
                    })
                }
                if (found.people.isNotEmpty()) {
                    add(ResultBlock("people") { PeopleBlock(found.people, rowOf("people"), listFor("people"), ::place, onPerson) })
                }
            }
        }
    }
    places.first = blocks.firstOrNull()?.key
    val anchorAt = blocks.indexOfFirst { it.key == places.anchor }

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
                // Back while Vesper listens ends the listening (¿Qué vemos?'s, Buscar with it); from the results it goes
                // back to the keys, and from the keys out of Buscar (a page of rows' Back, look.md rule 8)
                event.key == Key.Back -> {
                    if (ear.on) ear.cancel() else backOnRows(atStart = !inResults(last), toStart = ::toKeys, out = onBack)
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
        // Buscar the whole screen (the household, 13 December 2026: a sheet in the middle «se come espacio útil»): what lay
        // under it, and over all of it the glass's frost and tint as two plain layers, so the keys and the rows read over any
        // picture. It comes in as every page does (PageHost's fade)
        ArtUnder(0f)
        FrostUnder()

        // The field and its keys; a long request shows its end (the keys never move under the focus as it grows)
        SearchPad(query, stringResource(R.string.search_hint), voice, onType = ::type, onErase = ::erase, onClear = ::clear,
            onVoice = { if (ear.on) ear.stop() else hear() }, modifier = Modifier.offset(GUTTER.dp, FIELD_TOP.dp), spoken = spoken,
            key = ::place)

        // Sugerencias: the titles and people found, to take whole, as Vesper Home's chips (its recent searches); a new one
        // fades in where it stands, those already there stay
        val suggestions = results?.let { found ->
            val words = found.query.lowercase(Locale.getDefault())
            ((found.movies + found.series).map { it.name } + extra?.titles.orEmpty().map { it.found.name })
                .filter { it.lowercase(Locale.getDefault()) != words }.distinct().take(3)
                .map { it to false } + found.people.take(1).map { it.name to true }
        }.orEmpty()
        if (suggestions.isNotEmpty()) {
            Column(Modifier.offset(GUTTER.dp, SUGGESTIONS_TOP.dp).width(SearchPad.WIDTH.dp)) {
                RowHeading(stringResource(R.string.search_suggestions), Modifier.appear())
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(CHIP_GAP.dp)) {
                    suggestions.forEachIndexed { index, (text, person) ->
                        key(text, person) {
                            Suggestion(text, if (person) Icons.user else Icons.search, place("sug:$index").appear()) { onQuery(text) }
                        }
                    }
                }
            }
        }

        // Before Jellyfin's first results: the loading mark where they come (Para lo que pides has its own)
        LoadingMark(searching && results == null && ai == null,
            Modifier.offset(RESULTS_X.dp, RESULTS_TOP.dp).size((1920 - RESULTS_X - ROW_END).dp, RESULTS_H.dp))
        // Up and Down go from row to row of the results, never to the chips at their left: with posters of 288 x 432,
        // Sugerencias lay nearer to a card's foot than the next row's heading. Down at the last row stays
        ResultsColumn(places, landing, Modifier
            .offset(x = (RESULTS_X - ROW_START).dp, y = RESULTS_TOP.dp)
            .width((1920 - RESULTS_X + ROW_START).dp)
            .height(RESULTS_H.dp)
            .graphicsLayer { alpha = landing.fade.value }
            .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }
            .focusGroup()) {
            blocks.forEachIndexed { index, block ->
                key(block.key) { Block(block.key, above = index < anchorAt, ::land, block.body) }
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
    /** The column's first row, as last composed: Back from the results brings it back to the top. */
    var first: String? = null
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
 * One of the results' rows: it fades in where it stands as it first comes (look.md, rule 9); [above] the one the focus is
 * in, it fades away as it goes up out of the column (as Inicio's shelves above the focused one).
 */
@Composable
private fun Block(key: String, above: Boolean, onFocused: (String) -> Unit, content: @Composable () -> Unit) {
    val shown by animateFloatAsState(if (above) 0f else 1f, Motion.fade(), label = "row")
    Box(Modifier
        .layoutId(key)
        .fillMaxWidth()
        .appear()
        .graphicsLayer {
            alpha = shown
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .onFocusChanged { if (it.hasFocus) onFocused(key) }) {
        content()
    }
}

/** A row's heading at the row's start: its name, its [note], and where the focus stands in it while it holds it ("2 de 5"). */
@Composable
private fun Heading(name: String, note: String?, focus: RowFocus, focused: Boolean, count: Int, spark: Boolean = false) {
    RowHeading(name, Modifier.padding(start = ROW_START.dp), note = note, at = focus.current.takeIf { focused }, of = count, spark = spark)
}

/**
 * A row's cards [cardsTop] under its top (the zoom's room above them), cut at the screen's edge, starting at [lead] (a
 * ranked card's frame before its figures); the focused card comes to the row's start as on Inicio's shelves ([ShelfPivot]).
 * New words' first result shows first: the list would keep in view the result it had first, now after a better one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardsRow(focus: RowFocus, state: LazyListState, height: Int, cardsTop: Int, gap: Int, first: Any?, lead: Int = ROW_START,
                     content: LazyListScope.() -> Unit) {
    remember(first) {
        if (focus.atHome) state.requestScrollToItem(0)
        first
    }
    val density = LocalDensity.current
    val pivot = remember(lead, density) { ShelfPivot(with(density) { lead.dp.toPx() }) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
        LazyRow(Modifier
            .fillMaxWidth()
            .height(height.dp)
            .offset(y = (cardsTop - ROW_HEADING_H - LIFT_ROOM_TOP).dp)
            .then(focus.row(list = state)),
            state = state,
            contentPadding = PaddingValues(start = lead.dp, end = ROW_END.dp, top = LIFT_ROOM_TOP.dp),
            horizontalArrangement = Arrangement.spacedBy(gap.dp), content = content)
    }
}

/** A result that comes or goes with the words: in or out in a fade where it stands, those already there gliding aside. */
private fun LazyItemScope.arriving(): Modifier =
    Modifier.animateItem(fadeInSpec = Motion.fade(), placementSpec = Motion.glide(), fadeOutSpec = Motion.fade())

/**
 * A suggestion, one of Vesper Home's chips: its icon and words, as wide as they are, at a chip's height ([SELECT_H]); lit
 * with the focus as a key is.
 */
@Composable
private fun Suggestion(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Row(modifier
        .widthIn(max = SearchPad.WIDTH.dp)
        .height(SELECT_H.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val grow = 1f + Motion.zoom(Motion.ZOOM_PILL) * p
            scaleX = grow
            scaleY = grow
        }
        .drawBehind { focusGlass(look, size.height / 2, p) }
        .padding(start = 20.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        val ink = lerp(Look.Dark.body, Look.Dark.text, p)
        Icon(icon, ink, 22.dp)
        Spacer(Modifier.width(12.dp))
        BasicText(text, style = Type.chip.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A card's line under it (its year, its service, a pick's reason): the cards' line, lit as the card takes the focus. */
@Composable
private fun CardLine(text: String, lit: Float, modifier: Modifier = Modifier, lines: Int = 1) {
    BasicText(text, modifier.width(CardShape.POSTER.w.dp).zIndex(2f), style = Type.cardLine.copy(color = lerp(Look.Dark.meta, Look.Dark.text, lit)),
        maxLines = lines, overflow = TextOverflow.Ellipsis)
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

/**
 * This week's Top 10 with nothing typed ([SearchTop]): Inicio's row, its heading and note over its posters, each one's
 * place in large figures of glass before it ([RankedShelfCard], Inicio's). A letter typed takes it away for the results.
 */
@Composable
private fun TopBlock(top: SearchTop, focus: RowFocus, state: LazyListState, place: (String) -> Modifier, onOpen: (Title) -> Unit,
                     onHeld: (Title) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val count = top.titles.size
    // The cards' frames hold their pad round the poster: the figures start at the row's start, the posters at the others'
    val gap = CARD_GAP - 2 * Cinema.PAD
    Column(Modifier.height(TOP_ROW.dp).onFocusChanged { focused = it.hasFocus }) {
        Heading(stringResource(R.string.row_top10), stringResource(R.string.row_top10_note), focus, focused, count)
        CardsRow(focus, state, TOP_ROW - ROW_HEADING_H, CARDS_TOP - Cinema.PAD, gap, first = top.titles.firstOrNull()?.id,
            lead = ROW_START - Cinema.PAD) {
            itemsIndexed(top.titles, key = { _, title -> "top:${title.id}" }) { index, title ->
                RankedShelfCard(index + 1, title, arriving().leavingFade(state, index, gap.dp)
                    .then(place("top:${title.id}")).then(focus.card(index, count)), onLongClick = { onHeld(title) },
                    onFocused = {}) { onOpen(title) }
            }
        }
    }
}

/**
 * Películas or Series: Jellyfin's titles first, each with its year under it, then the household's services' ("2017 ·
 * Filmin", TMDb's poster with the service's logo in its corner). OK held on any of them, its menu.
 */
@Composable
private fun TitlesBlock(name: String, note: String, titles: List<Title>, others: List<OnServiceTitle>, logos: Map<Int, String>,
                        focus: RowFocus, state: LazyListState, place: (String) -> Modifier, onOpen: (Title) -> Unit,
                        onOutside: (OnServiceTitle) -> Unit, onHeld: (Title) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val count = titles.size + others.size
    Column(Modifier.height(TITLES_ROW.dp).onFocusChanged { focused = it.hasFocus }) {
        Heading(name, note, focus, focused, count)
        CardsRow(focus, state, TITLES_ROW - ROW_HEADING_H, CARDS_TOP, CARD_GAP,
            first = titles.firstOrNull()?.id ?: others.firstOrNull()?.let(::outKey)) {
            itemsIndexed(titles, key = { _, title -> title.id }) { index, title ->
                PosterItem(title.year?.toString(), arriving().leavingFade(state, index, CARD_GAP.dp)) {
                    LiftCard(CardShape.POSTER, onClick = { onOpen(title) }, modifier = place("title:${title.id}").then(focus.card(index, count)),
                        onLongClick = { onHeld(title) },
                        art = { Picture(title.art, Server.POSTER_W, Server.POSTER_H, it, coverOf(title)) },
                        overlay = { Corner(title) })
                }
            }
            itemsIndexed(others, key = { _, on -> outKey(on) }) { i, on ->
                PosterItem(listOfNotNull(on.found.year?.toString(), on.service.name).joinToString(" · "),
                    arriving().leavingFade(state, titles.size + i, CARD_GAP.dp)) {
                    LiftCard(CardShape.POSTER, onClick = { onOutside(on) },
                        modifier = place(outKey(on)).then(focus.card(titles.size + i, count)),
                        onLongClick = { onHeld(serviceTitle(on, logos)) },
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

/** A service's title's place among the results, by its TMDb id. */
private fun outKey(on: OnServiceTitle) = "out:${on.found.ref.kind}:${on.found.ref.id}"

/**
 * A title on a service of the household's as a card's menu takes it (someone's page's, Mi lista's): TMDb's poster, and
 * where it is, so Mi lista keeps it as Mi lista para todo does.
 */
private fun serviceTitle(on: OnServiceTitle, logos: Map<Int, String>) = Title(
    id = elsewhereId(on.found.ref), kind = on.found.ref.kind, name = on.found.name, year = on.found.year,
    art = on.found.poster?.let { Tmdb.picture(it, 342) },
    elsewhere = ElsewhereMark(on.found.ref, on.service.key, on.service.name, Services.logoOf(on.service, logos)))

/** Personas: round photos, each name under its photo in two lines at most, a little wider than it. */
@Composable
private fun PeopleBlock(people: List<Person>, focus: RowFocus, state: LazyListState, place: (String) -> Modifier,
                        onPerson: (Person) -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.height(PEOPLE_ROW.dp).onFocusChanged { focused = it.hasFocus }) {
        Heading(stringResource(R.string.search_people), null, focus, focused, people.size)
        CardsRow(focus, state, PEOPLE_ROW - ROW_HEADING_H, PEOPLE_TOP, PEOPLE_GAP, first = people.firstOrNull()?.id) {
            itemsIndexed(people, key = { _, person -> person.id }) { index, person ->
                var lit by remember { mutableStateOf(false) }
                val p by cinemaFocus(lit)
                Column(arriving().liftedItem().leavingFade(state, index, PEOPLE_GAP.dp).onFocusChanged { lit = it.hasFocus }
                    .width(CardShape.PERSON.w.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LiftCard(CardShape.PERSON, onClick = { onPerson(person) }, modifier = place("person:${person.id}").then(focus.card(index, people.size)),
                        art = { modifier -> PersonPhoto(person.photo, Server.PHOTO, Server.PHOTO, look.surface, look.meta, modifier) })
                    Spacer(Modifier.height(LINE_GAP.dp))
                    BasicText(person.name, style = Type.cardName.copy(color = lerp(Look.Dark.body, Look.Dark.text, p), textAlign = TextAlign.Center),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.requiredWidth((CardShape.PERSON.w + 24).dp).zIndex(2f))
                }
            }
        }
    }
}

/**
 * Para lo que pides: the spark and the row's heading with its count, then Gemini's picks as Inicio's posters with each
 * one's reason under it, the library's first and the household's services' after them, and Más ideas last; while Gemini
 * answers, the cards' places, faint glass of a card's size, the loading mark over them, the picks fading in where they
 * stood. Under the row, what goes to Gemini ([note]).
 */
@Composable
private fun AiBlock(ai: AiRow, moreAsking: Boolean, note: Boolean, focus: RowFocus, state: LazyListState, place: (String) -> Modifier,
                    onOpen: (Title) -> Unit, onElsewhere: (Title) -> Unit, onMore: (AskRow) -> Unit, onHeld: (Title) -> Unit) {
    val look = LocalLook.current
    val row = ai.row
    var focused by remember { mutableStateOf(false) }
    val count = row?.let { it.cards.size + if (it.more) 1 else 0 } ?: 0
    Column(Modifier.onFocusChanged { focused = it.hasFocus }) {
        Heading(stringResource(R.string.search_ai_title), row?.let {
            if (it.services.isEmpty()) stringResource(R.string.in_vesper, it.library.size)
            else stringResource(R.string.in_vesper_and_services, it.library.size, it.services.size)
        }, focus, focused, count, spark = true)
        if (row == null) {
            Box(Modifier.fillMaxWidth().height((AI_ROW - ROW_HEADING_H - ROW_GAP).dp)) {
                // Laid out whole, the last cut at the screen's edge as a row's last card
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                    .padding(start = ROW_START.dp, top = (CARDS_TOP - ROW_HEADING_H).dp), horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp)) {
                    repeat(AI_PLACES) {
                        Spacer(Modifier.size(CardShape.POSTER.w.dp, CardShape.POSTER.h.dp).drawBehind {
                            focusGlass(look, CardShape.POSTER.radius.dp.toPx(), 0f)
                        })
                    }
                }
                // Gemini takes seconds: the loading mark over the whole places, gone with them as the picks take them
                LoadingMark(true, Modifier.padding(start = ROW_START.dp, top = (CARDS_TOP - ROW_HEADING_H).dp)
                    .size((AI_PLACES_WHOLE * CardShape.POSTER.w + (AI_PLACES_WHOLE - 1) * CARD_GAP).dp, CardShape.POSTER.h.dp))
            }
        } else {
            Appear {
                CardsRow(focus, state, AI_ROW - ROW_GAP - ROW_HEADING_H, CARDS_TOP, CARD_GAP, first = row.cards.firstOrNull()?.title?.id) {
                    itemsIndexed(row.cards, key = { _, card -> "ai:${card.title.id}" }) { index, card ->
                        AiCard(card, place("ai:${card.title.id}").then(focus.card(index, count)),
                            arriving().leavingFade(state, index, CARD_GAP.dp), onHeld = { onHeld(card.title) }) {
                            if (card.title.elsewhere != null) onElsewhere(card.title) else onOpen(card.title)
                        }
                    }
                    if (row.more) {
                        item(key = "ai:more") {
                            MoreIdeas(row.few, moreAsking, place("ai:more").then(focus.card(row.cards.size, count)),
                                arriving().leavingFade(state, row.cards.size, CARD_GAP.dp)) { onMore(row) }
                        }
                    }
                }
            }
        }
        if (note) {
            BasicText(stringResource(R.string.search_ai_note), style = AI_NOTE, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = ROW_START.dp, end = ROW_END.dp, top = 16.dp))
        }
        Spacer(Modifier.height(ROW_GAP.dp))
    }
}

/** What goes to Gemini, under the row: a note in the quiet tone, apart from the reasons over it. */
private val AI_NOTE = Type.note.copy(color = Look.Dark.quiet)

/** One of Gemini's picks: its poster with its service's logo where it has one, its reason under it, lit with the focus. */
@Composable
private fun AiCard(card: AskCard, modifier: Modifier, item: Modifier, onHeld: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val lit by cinemaFocus(focused)
    Column(item.liftedItem().width(CardShape.POSTER.w.dp).onFocusChanged { focused = it.hasFocus }) {
        LiftCard(CardShape.POSTER, onClick = onClick, modifier = modifier, onLongClick = onHeld,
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
private fun MoreIdeas(few: Boolean, asking: Boolean, modifier: Modifier, item: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val shape = CardShape.POSTER
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    Column(item.liftedItem().width(shape.w.dp)) {
        Box(modifier
            .zIndex(if (focused) 1f else 0f)
            .size(shape.w.dp, shape.h.dp)
            .bumps()
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .graphicsLayer {
                // Vesper Home's card: a zoom and the ring, no rise, no shadow, never a white fill
                scaleX = 1f + Motion.zoom(Motion.ZOOM_CARD) * p
                scaleY = 1f + Motion.zoom(Motion.ZOOM_CARD) * p
            }
            .drawBehind {
                val radius = shape.radius.dp.toPx()
                focusGlass(look, radius, 0f)
                cinemaGlass(radius, p)
            }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.spark, lerp(look.accent, Look.Dark.text, p), size = 44.dp)
                BasicText(stringResource(R.string.search_ai_more), style = MORE_TITLE, maxLines = 1)
                BasicText(stringResource(when {
                    asking -> R.string.search_ai_more_asking
                    few -> R.string.search_ai_more_few
                    else -> R.string.search_ai_more_note
                }), style = Type.cardLine.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p), textAlign = TextAlign.Center),
                    maxLines = 2, modifier = Modifier.padding(horizontal = 18.dp))
            }
        }
        Spacer(Modifier.height(LINE_GAP.dp))
        CardLine(stringResource(R.string.search_ai_more_reason), p, lines = AI_REASON_LINES)
    }
}

/** Más ideas' name on its card, larger than a card's under it. */
private val MORE_TITLE = manrope(24, 700, Look.Dark.text, line = 30)
