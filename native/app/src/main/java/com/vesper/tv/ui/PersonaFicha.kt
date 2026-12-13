package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.SavedTitle
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.TitleDetails
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.trailer.TrailerAsk
import com.vesper.tv.ui.look.ActionPill
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LoadingMark
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.DetailsPage
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.MarkSize
import com.vesper.tv.ui.look.ScreenLayer
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.pageShade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// The page, the whole screen (the household, 13 December 2026: a small card «se come espacio útil»), in board pixels
/** Its poster: the one poster size (look.md: CardShape.POSTER) at the gutter, its top as a title's page's words'. */
private const val POSTER_X = 128
private const val POSTER_Y = 160
/** Its words, 56 right of the poster, ending where a title's page's do (within its shade). */
private val SHEET_TEXT_X = POSTER_X + CardShape.POSTER.w + 56
private val SHEET_TEXT_W = DetailsPage.WORDS_END - SHEET_TEXT_X

/**
 * A title of someone's career that neither the library nor the household's services have (docs/redesign:
 * PersonaFicha), over their page, the whole screen as a title's page (13 December 2026): its own artwork as TMDb
 * gives it under a page's shade (the theme's ground until it comes), its poster, its year (its date, still to come),
 * genres and the part they play, its plot, Añadir a Mi lista (kept on the device, unseen in Mi lista until Vesper or
 * a service of theirs has it) and Ver tráiler on YouTube when TMDb has one, and whose data it is. It fades in 220 ms
 * and goes in 160; Back closes it, and the focus stays in it meanwhile.
 */
@Composable
internal fun CareerSheet(credit: CareerCredit, person: String, part: Part?, today: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val shade by produceState<ImageBitmap?>(null, look) { value = withContext(Dispatchers.Default) { pageShade(look) } }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val shown = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    var details by remember { mutableStateOf<TitleDetails?>(null) }
    // A trailer over the page: the focus leaves the sheet for it, and comes back to its button as it closes
    val trailerButton = remember { FocusRequester() }
    var toTrailer by remember { mutableStateOf(false) }
    val covered = LocalCovered.current
    LaunchedEffect(covered) {
        if (covered || !toTrailer) return@LaunchedEffect
        awaitFrame()
        toTrailer = false
        if (!runCatching { trailerButton.requestFocus() }.getOrDefault(false)) runCatching { first.requestFocus() }
    }
    // TMDb asked for its details: the small loading mark where Ver tráiler comes, until they do
    var asking by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }

    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            shown.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
            onClose()
        }
    }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { first.requestFocus() }
        shown.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(credit.ref) {
        saved = withContext(Dispatchers.IO) { SavedTitles.has(context, credit.ref) }
        val app = VesperApp.of(context)
        val key = app.server()?.config?.tmdbKey ?: return@LaunchedEffect
        asking = true
        details = CareerKeeper.details(Tmdb(app.http, key), credit.ref)
        asking = false
    }

    Box(Modifier
        .fillMaxSize()
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Back -> {
                    close()
                    true
                }
                Key.DirectionLeft -> {
                    focusManager.moveFocus(FocusDirection.Left)
                    true
                }
                Key.DirectionRight -> {
                    focusManager.moveFocus(FocusDirection.Right)
                    true
                }
                Key.DirectionUp, Key.DirectionDown -> true
                else -> false
            }
        }
    ) {
        Box(Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = shown.value }
            // The theme's ground over the person's page, whole: no word of it shows through
            .background(look.ground)
            // The focus stays in the sheet, but for a trailer opened from it, which takes it over the page
            .focusProperties { onExit = { if (!toTrailer) cancelFocusChange() } }
            .focusGroup()
        ) {
            // The title's own artwork full screen under a page's shade, as a title's page; the glass's frost stays the
            // person's page's (none here), so the picture under their page is theirs again as this closes
            CompositionLocalProvider(LocalFrost provides null) {
                HeroBackdrop(details?.backdrop?.let { Tmdb.picture(it, 1280) })
            }
            shade?.let { ScreenLayer(it) }
            SheetPoster(credit.poster, Modifier.offset(POSTER_X.dp, POSTER_Y.dp))
            Column(Modifier.offset(SHEET_TEXT_X.dp, POSTER_Y.dp).width(SHEET_TEXT_W.dp)) {
                Caps(stringResource(R.string.also_career), 20, look.accent)
                Spacer(Modifier.height(10.dp))
                BasicText(credit.name, style = manrope(56, 800, Cinema.text, line = 64, tracking = -.02f), maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                SheetFacts(credit, details, person, part, today)
                val overview = PlotText.shown(details?.overview) ?: PlotText.shown(credit.overview)
                if (overview != null) {
                    Spacer(Modifier.height(18.dp))
                    BasicText(overview, style = manrope(23, 400, Cinema.text.copy(alpha = .78f), line = 35), maxLines = 6,
                        overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(30.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ActionPill(stringResource(if (saved) R.string.remove_from_my_list else R.string.add_to_my_list),
                        if (saved) Icons.heartFull else Icons.heart,
                        onClick = {
                            val keep = !saved
                            saved = keep
                            scope.launch(Dispatchers.IO) {
                                if (keep) SavedTitles.add(context, SavedTitle(credit.ref, credit.name, credit.poster, credit.date,
                                    System.currentTimeMillis()))
                                else SavedTitles.remove(context, credit.ref)
                                val saved = SavedTitles.all(context).map { it.ref }.toSet()
                                if (keep) Elsewhere.savedNowhere(context, credit.ref, LocalDate.now().toEpochDay(), details, saved)
                                else Elsewhere.change(context, saved, emptyMap())
                                Out.i("persona: a title of no one's ${if (keep) "saved in" else "taken from"} Mi lista")
                            }
                        },
                        modifier = Modifier.focusRequester(first), primary = true)
                    // Its trailer in Vesper (TMDb's videos, Spanish first), where TMDb has one
                    if (details?.trailer != null) {
                        TrailerPill(TrailerAsk(credit.name, backdrop = details?.backdrop?.let { Tmdb.picture(it, 1280) },
                            kind = credit.ref.kind, tmdb = credit.ref), Modifier.focusRequester(trailerButton),
                            onOpen = { toTrailer = true })
                    } else {
                        LoadingMark(asking, Modifier.size(68.dp), MarkSize.SMALL)
                    }
                }
                Spacer(Modifier.height(24.dp))
                BasicText(stringResource(if (saved) R.string.saved_elsewhere_kept else R.string.saved_elsewhere_note),
                    style = manrope(20, 500, Cinema.text.copy(alpha = .6f), line = 28))
            }
            BasicText(stringResource(R.string.tmdb_source), style = manrope(20, 500, Cinema.text.copy(alpha = .5f)), maxLines = 1,
                modifier = Modifier.offset(POSTER_X.dp, (POSTER_Y + CardShape.POSTER.h + 30).dp).width(CardShape.POSTER.w.dp))
        }
    }
}

/** The sheet's poster, the one poster size (288x432), rounded as the posters everywhere, inside a thin rim. */
@Composable
private fun SheetPoster(poster: String?, modifier: Modifier) {
    val shape = CardShape.POSTER
    Box(modifier
        .size(shape.w.dp, shape.h.dp)
        .clip(RoundedCornerShape(shape.radius.dp))
        .background(Color(0x1EFFFFFF))
        .drawWithContent {
            drawContent()
            innerRing(Color(0x33FFFFFF), shape.radius.dp.toPx(), 1.6.dp.toPx())
        }) {
        Picture(poster?.let { Tmdb.picture(it, 342) }, Server.POSTER_W, Server.POSTER_H, Modifier.fillMaxSize())
    }
}

/** "2017 · Drama · Romance · Timothée Chalamet es Elio": its year or date to come, genres, their part. */
@Composable
private fun SheetFacts(credit: CareerCredit, details: TitleDetails?, person: String, part: Part?, today: String) {
    val meta = manrope(21, 500, Cinema.text.copy(alpha = .66f))
    val strong = manrope(21, 600, Cinema.text.copy(alpha = .92f))
    val locale = LocalContext.current.resources.configuration.locales[0]
    val pattern = stringResource(R.string.short_date_pattern)
    val upcoming = credit.date > today
    val date = if (!upcoming) null else runCatching {
        LocalDate.parse(credit.date).format(DateTimeFormatter.ofPattern(pattern, locale)).replace(".", "")
    }.getOrNull()
    val role = credit.role
    val work = when (part) {
        Part.DIRECTING -> stringResource(R.string.career_directed, person)
        Part.WRITING -> stringResource(R.string.career_written, person)
        Part.MUSIC -> stringResource(R.string.career_music, person)
        Part.PRODUCTION -> stringResource(R.string.career_produced, person)
        else -> role?.let { stringResource(R.string.career_plays, person, it) }
    }
    val parts = buildList<@Composable () -> Unit> {
        if (date != null) add { BasicText(date, style = strong, maxLines = 1) }
        else credit.date.take(4).takeIf { it.isNotEmpty() }?.let { add { BasicText(it, style = meta, maxLines = 1) } }
        details?.genres?.take(2)?.takeIf { it.isNotEmpty() }?.let { genres ->
            add { BasicText(genres.joinToString(" · "), style = meta, maxLines = 1) }
        }
        work?.let { text ->
            add {
                // The part they play stands out (.meta b), as the board writes it
                val at = if (role != null && part !in setOf(Part.DIRECTING, Part.WRITING, Part.MUSIC, Part.PRODUCTION))
                    text.lastIndexOf(role).takeIf { it >= 0 } else null
                val line = buildAnnotatedString {
                    if (at == null) append(text) else {
                        append(text.substring(0, at))
                        withStyle(SpanStyle(color = strong.color)) { append(role) }
                        append(text.substring(at + role!!.length))
                    }
                }
                BasicText(line, style = meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    // Its facts in a line, as a title's page writes them
    Row(verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { index, each ->
            if (index > 0) BasicText("  ·  ", style = meta, maxLines = 1)
            each()
        }
    }
}
