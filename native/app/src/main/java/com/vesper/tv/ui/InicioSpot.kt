package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Scale
import com.vesper.tv.R
import com.vesper.tv.Tuning
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.LiveMark
import com.vesper.tv.jellyfin.ShelfMark
import com.vesper.tv.jellyfin.SpanishPlots
import com.vesper.tv.jellyfin.TileMark
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.VideoMark
import com.vesper.tv.jellyfin.spokenMinutes
import com.vesper.tv.jellyfin.spokenRating
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Reminders
import com.vesper.tv.live.Schedule
import com.vesper.tv.live.episodeId
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

/**
 * What Inicio's spotlight says (Vesper Home's hero: HomeActivity.setHero's label, title, logo, line, progress and
 * remaining): [eyebrow] in the accent's capitals over the title (why it is here, its place in Top 10, what comes, where
 * it is), with its service's logo ([service]) or the live dot ([live]) before it; the title's logo, else its [name]; one
 * line of facts ([line], the rating with its star after it); its [plot]; a quieter [note] (what OK does, where that is
 * not plain); how far along ([progress], [remaining]). [key] tells one title from the next, for the glide between them.
 */
internal data class SpotText(val key: Any, val name: String, val logo: String? = null, val eyebrow: String? = null,
                             val line: String? = null, val rating: String? = null, val note: String? = null,
                             val progress: Float? = null, val remaining: String? = null,
                             val service: Pair<String?, String>? = null, val live: Boolean = false,
                             val plot: String? = null)

/**
 * The carousel's pick: Para esta noche or its reason over it, else that it is new on Jellyfin; its facts; with [withPlot]
 * its plot (Inicio's; the screensaver, Inicio en reposo, leaves it out: nothing there is to be read from the sofa).
 */
@Composable
internal fun pickSpot(title: Title, tonight: Boolean, withPlot: Boolean = false): SpotText = SpotText(
    key = title.id, name = title.name, logo = title.logo,
    eyebrow = when {
        tonight -> stringResource(R.string.tonight_line) + (title.reason?.let { " · $it" } ?: "")
        else -> title.reason ?: stringResource(R.string.spot_new)
    },
    line = factsOf(title), rating = title.rating?.let { spokenRating(it) }, plot = if (withPlot) plotOf(title) else null)

/**
 * The plot the ficha shows, here too (the household, 13 December 2026, after the spotlight had lost it in the redo: «he
 * perdido las sinopsis, ahora necesito un paso más de entrar a la ficha»): TMDb's Spanish where Jellyfin's reads as English,
 * from the moment it is found ([SpanishPlots.of], a state), else the title's own: an episode's its own, a title of the
 * household's services TMDb's premise. Null where there is none: the spotlight then says what it said before.
 */
internal fun plotOf(title: Title): String? = (SpanishPlots.of(title.id) ?: title.overview)?.takeIf { it.isNotBlank() }

/**
 * The focused card in the spotlight, as Vesper Home's showItem tells it: its title, its line (an episode's numbers and
 * name, else its facts), its plot (an episode's own), how far along and when it would end ([now], seconds since 1970),
 * over the eyebrow of what the row does not say: its place in Top 10 ([rank]), what comes of a followed series, the
 * service it is on, why it is suggested. A tile, a channel on now, another part's item, a service's card and a video tell
 * their own, with no plot.
 */
@Composable
internal fun cardSpot(title: Title, rank: Int?, live: LiveNow?, now: Long): SpotText {
    when (val special = title.special) {
        is TileMark -> return SpotText(title.id, title.name, line = tileCount(special),
            note = latestLine(special.latest, Home.TEXT_W, NOTE_STYLE))
        is LiveMark -> {
            val channel = live?.channel(special.channel)
            val on = if (live == null || channel == null) null else Schedule.now(live.guide[channel.key], now)
            val line = when {
                on != null -> listOfNotNull(timesOf(on), on.genre?.let { stringResource(it.label) }).joinToString("  ·  ")
                channel != null && channel.origin == Origin.APP -> inAppLine(channel, live.apps)
                else -> null
            }
            return SpotText(title.id, on?.let { fullTitle(it) } ?: special.channelName,
                eyebrow = stringResource(R.string.place_live) + " · " + special.channelName, live = true, line = line,
                progress = on?.let { Schedule.progress(it, now) },
                remaining = on?.let { stringResource(R.string.left, spokenMinutes(Schedule.minutesLeft(it, now))) })
        }
        is ShelfMark -> return SpotText(title.id, title.name, logo = null, line = special.subtitle, progress = title.progress)
        is AppCard -> return SpotText(title.id, title.name, eyebrow = stringResource(R.string.app_card_eyebrow, special.serviceName),
            service = special.logo to special.serviceName, line = appEpisode(title),
            note = stringResource(R.string.app_card_ok, special.serviceName), progress = title.progress,
            remaining = title.remainingMinutes?.let { remainingLine(it, now) })
        is VideoMark -> return SpotText(title.id, title.name, eyebrow = stringResource(R.string.row_youtube),
            service = special.logo to "YouTube", line = videoFacts(special), note = stringResource(R.string.video_card_ok))
        null -> Unit
    }
    val mark = title.elsewhere
    val coming = title.coming
    val eyebrow = when {
        rank != null -> stringResource(R.string.top10_rank, rank)
        coming != null -> comingWords(coming) +
            if (mark == null && Reminders.has(episodeId(title.id.toString(), coming.season, coming.episode)))
                " · " + stringResource(R.string.reminder_episode_line) else ""
        mark != null -> stringResource(R.string.on_service, mark.serviceName)
        // Why it is suggested, else what is new in a series the household watches (its poster's chip, before)
        else -> title.reason ?: Freshness.series[title.id]?.let {
            stringResource(if (it == Fresh.SEASON) R.string.chip_new_season else R.string.chip_new_episode)
        }
    }
    val episode = if (title.kind == Kind.EPISODE) episodeLine(title) else null
    return SpotText(title.id, title.name, logo = title.logo, eyebrow = eyebrow,
        service = mark?.let { it.logo to it.serviceName },
        line = episode ?: factsOf(title), rating = if (episode == null) title.rating?.let { spokenRating(it) } else null,
        plot = plotOf(title),
        note = mark?.let { stringResource(if (it.noted) R.string.elsewhere_ok_noted else R.string.elsewhere_ok, it.serviceName) },
        progress = title.progress?.takeIf { Marked.played(title.id) == null },
        remaining = title.remainingMinutes?.let { remainingLine(it, now) })
}

/**
 * "Quedan 1 h 12 min · termina a las 22:40" (Vesper Home's "1h 12m left · done by 22:40"); its plural is the hour's, for
 * "a la 1:10".
 */
@Composable
private fun remainingLine(minutes: Int, now: Long): String {
    val end = now + minutes * 60L
    val hour = Instant.ofEpochSecond(end).atZone(ZoneId.systemDefault()).hour
    return pluralStringResource(R.plurals.left_ends, hour, spokenMinutes(minutes), clockOf(end))
}

/** A title's facts on one line, Vesper Home's order: its year, genres, length or seasons, age rating and picture. */
@Composable
internal fun factsOf(title: Title): String? {
    val parts = buildList {
        title.year?.let { add(it.toString()) }
        if (title.genres.isNotEmpty()) add(title.genres.take(2).joinToString(", "))
        if (title.kind == Kind.SERIES) title.seasons?.let { add(pluralSeasons(it)) }
        else title.minutes?.let { add(spokenMinutes(it)) }
        title.ageRating?.let { add(it) }
        addAll(title.badges)
    }
    return parts.joinToString("  ·  ").ifEmpty { null }
}

/** An episode's numbers and name: "T1 · E4 · La saeta"; the next one, "Siguiente · T3 · E1". */
@Composable
private fun episodeLine(title: Title): String? {
    val numbers = if (title.season != null && title.episode != null) stringResource(R.string.season_episode, title.season,
        title.episode) else null
    if (title.nextUp && numbers != null) return stringResource(R.string.next_episode, numbers)
    return listOfNotNull(numbers, title.episodeName).joinToString("  ·  ").ifEmpty { null }
}

/** A service's card's episode as its app names it, else whose it is. */
@Composable
private fun appEpisode(title: Title): String? {
    val numbers = if (title.season != null && title.episode != null) stringResource(R.string.season_episode, title.season,
        title.episode) else null
    if (numbers == null && title.episodeName == null) return null
    val lead = if (title.nextUp && numbers != null) stringResource(R.string.next_episode, numbers) else numbers
    return listOfNotNull(lead, title.episodeName).joinToString("  ·  ")
}

/** A video's channel and length: «Canal de alguien · 12 min». */
private fun videoFacts(mark: VideoMark): String {
    val minutes = ((mark.durationMs + 30_000L) / 60_000L).toInt()
    return listOfNotNull(mark.author ?: "YouTube", minutes.takeIf { it > 0 }?.let(::spokenMinutes)).joinToString("  ·  ")
}

/** Vesper Home's glide (DecelerateInterpolator(1.6)). */
private val Glide = Easing { 1f - Math.pow((1f - it).toDouble(), 3.2).toFloat() }

/**
 * Inicio's spotlight (HomeActivity.buildHero): from the foot of its room up, Vesper Home's eyebrow, logo or name, line
 * and progress, and Inicio's plot under the line, [compact] over the open shelves (a smaller logo and name, fewer lines of
 * plot). A new title, or the same at its other size, changes with a short fade: the last fades out as it was ([OUT_MS]),
 * the next fades in rising [RISE] px ([IN_MS]) once its logo is there (at most [LOGO_WAIT_MS]), so neither jumps in size
 * as it shows; Menos animaciones keeps the fades.
 * Until 13 December 2026 the words on show took their smaller size at once as the shelves opened, then faded out over 140
 * ms, and the next came 60 ms later over 420 ms rising 24 px, their name giving way to their logo as it came: «torpe».
 */
@Composable
internal fun Spotlight(text: SpotText?, compact: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.padding(start = Cinema.EDGE.dp), verticalArrangement = Arrangement.Bottom) {
        val context = LocalPlatformContext.current
        // The words on show, by their title's key and their size: they follow what it says now (its progress read again)
        // with no glide, and stay as they were, at their size, while they fade out for the next
        val nextKey = text?.let { it.key to compact }
        var shownKey by remember { mutableStateOf(nextKey) }
        val last = remember { arrayOfNulls<SpotText>(1) }
        val lastCompact = remember { booleanArrayOf(compact) }
        if (nextKey == shownKey) {
            last[0] = text
            lastCompact[0] = compact
        }
        val fade = remember { Animatable(1f) }
        val rise = remember { Animatable(0f) }
        LaunchedEffect(nextKey) {
            if (nextKey == shownKey) {
                // Back to the words on show before they had gone: they come back where they are
                if (fade.value < 1f) {
                    launch { rise.animateTo(0f, tween(IN_MS, easing = Glide)) }
                    fade.animateTo(1f, tween(IN_MS, easing = Glide))
                }
                return@LaunchedEffect
            }
            if (shownKey != null && fade.value > 0f) fade.animateTo(0f, tween((fade.value * OUT_MS).toInt()))
            fade.snapTo(0f)
            rise.snapTo(1f)
            // The next title's logo first (the preload's, or a moment's wait): its name stood in and then gave way to it
            val logo = text?.logo?.takeIf { Tuning.on("pictures") }
            if (logo != null) withTimeoutOrNull(LOGO_WAIT_MS) { SingletonImageLoader.get(context).execute(spotLogoRequest(context, logo)) }
            shownKey = nextKey
            launch { rise.animateTo(0f, tween(IN_MS, easing = Glide)) }
            fade.animateTo(1f, tween(IN_MS, easing = Glide))
        }
        Box(Modifier.graphicsLayer {
            alpha = fade.value
            translationY = RISE.dp.toPx() * rise.value * Motion.moves
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }) {
            last[0]?.let { SpotWords(it, lastCompact[0]) }
        }
    }
}

/** The spotlight's words: the last fade out, the next fade in rising so far, and how long the next waits for its logo. */
private const val OUT_MS = 110
private const val IN_MS = 240
private const val RISE = 12
private const val LOGO_WAIT_MS = 300L

/** Text over artwork keeps Vesper Home's soft shadow (8 dp, 1.5 dp down, 70 % black). */
private val WORDS_SHADOW = Shadow(Color(0xB3000000), Offset(0f, 3f), 16f)
private val NOTE_STYLE = manrope(22, 500, Cinema.text.copy(alpha = .7f)).copy(shadow = WORDS_SHADOW)
private val TITLE_SHADOW = Shadow(Color(0xBF000000), Offset(0f, 5f), 24f)

/**
 * The plot: body text (look.md 2), a little quieter than the facts over it, on as many lines as [PLOT_LINES] at rest and
 * [PLOT_LINES_COMPACT] over the open shelves, ending in an ellipsis (nothing scrolls by itself), at most [PLOT_W] wide so
 * the lines stay short enough to read from the sofa and the artwork's subject stays clear.
 */
private val PLOT_STYLE = manrope(24, 400, Cinema.text.copy(alpha = .86f), line = 34).copy(shadow = WORDS_SHADOW)
private const val PLOT_W = 1000
private const val PLOT_TOP = 14
private const val PLOT_LINES = 3
private const val PLOT_LINES_COMPACT = 2

/**
 * How tall the compact words may grow with a plot: from their foot, where Inicio's open shelves start, up to [BAR_CLEAR]
 * under the top bar, so the logo never reaches it; a title that would need more gives up lines of its plot first.
 */
private const val BAR_CLEAR = 24
private const val COMPACT_ROOM = Home.HERO_COMPACT_TOP + Home.HERO_COMPACT_H - (Home.BAR_TOP + Home.BAR_H + BAR_CLEAR)

@Composable
private fun SpotWords(text: SpotText, compact: Boolean) {
    val accent = LocalLook.current.accent
    // The plot is measured last (its weight), with the room the rest leaves: whole lines and an ellipsis, never over the top
    // bar. Without a plot (the other places' spotlights) the words are as they were
    val room = if (compact && text.plot != null) Modifier.heightIn(max = COMPACT_ROOM.dp) else Modifier
    Column(Modifier.widthIn(max = Home.TEXT_W.dp).then(room)) {
        text.eyebrow?.let { eyebrow ->
            Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (text.live) {
                    LiveDot()
                    Spacer(Modifier.width(12.dp))
                }
                text.service?.let { (logo, name) ->
                    ServiceMark(logo, name)
                    Spacer(Modifier.width(14.dp))
                }
                Caps(eyebrow, 20, accent, shadow = true)
            }
        }
        SpotTitle(text, compact)
        text.line?.let { line ->
            val words = buildAnnotatedString {
                append(line)
                text.rating?.let {
                    append("  ·  ")
                    appendInlineContent(STAR, "*")
                    append(" $it")
                }
            }
            BasicText(words, Modifier.padding(top = 14.dp), style = manrope(27, 400, Cinema.text.copy(alpha = .85f))
                .copy(shadow = WORDS_SHADOW), maxLines = 1, overflow = TextOverflow.Ellipsis,
                inlineContent = mapOf(STAR to InlineTextContent(Placeholder(24.sp, 24.sp, PlaceholderVerticalAlign.Center)) {
                    Icon(Icons.star, accent, 22.dp)
                }))
        } ?: text.rating?.let {
            BasicText(it, Modifier.padding(top = 14.dp), style = manrope(27, 400, Cinema.text.copy(alpha = .85f)).copy(shadow = WORDS_SHADOW))
        }
        text.plot?.let { plot ->
            BasicText(plot, Modifier.padding(top = PLOT_TOP.dp).widthIn(max = PLOT_W.dp).weight(1f, fill = false),
                style = PLOT_STYLE, maxLines = if (compact) PLOT_LINES_COMPACT else PLOT_LINES, overflow = TextOverflow.Ellipsis)
        }
        text.note?.let {
            BasicText(it, Modifier.padding(top = 8.dp), style = NOTE_STYLE, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val progress = text.progress
        if (progress != null || text.remaining != null) {
            Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (progress != null) {
                    Spacer(Modifier.size(240.dp, 5.dp).drawBehind {
                        val corner = CornerRadius(size.height / 2)
                        drawRoundRect(Color(0x40FFFFFF), cornerRadius = corner)
                        drawRoundRect(accent, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = corner)
                    })
                    Spacer(Modifier.width(18.dp))
                }
                text.remaining?.let {
                    BasicText(it, style = manrope(22, 400, Cinema.text.copy(alpha = .8f)).copy(shadow = WORDS_SHADOW), maxLines = 1)
                }
            }
        }
    }
}

private const val STAR = "star"

/**
 * The title's logo as Vesper Home shows it, as large as its room lets it be (440 x 86 dp, 50 high compact) and at its
 * own shape, on the line's left; until it comes, or where there is none, its name in large type (42 sp; smaller for a
 * long one, 28 or 22 compact).
 */
@Composable
private fun SpotTitle(text: SpotText, compact: Boolean) {
    val logo = text.logo?.takeIf { Tuning.on("pictures") }
    val maxH = if (compact) Home.LOGO_COMPACT_H else Home.LOGO_H
    if (logo != null) {
        val context = LocalPlatformContext.current
        val request = remember(logo) { spotLogoRequest(context, logo) }
        val painter = rememberAsyncImagePainter(request)
        val state by painter.state.collectAsState()
        val known = painter.intrinsicSize
        if (state is AsyncImagePainter.State.Success && known.width > 0f && known.height > 0f) {
            val density = LocalDensity.current
            val fit = minOf(with(density) { Home.LOGO_W.dp.toPx() } / known.width, with(density) { maxH.dp.toPx() } / known.height)
            val (w, h) = with(density) { (known.width * fit).toDp() to (known.height * fit).toDp() }
            Image(painter, contentDescription = text.name, contentScale = ContentScale.Fit, modifier = Modifier.size(w, h))
            return
        }
    }
    val size = when {
        compact -> if (text.name.length > 24) 44 else 56
        text.name.length > 30 -> 64
        text.name.length > 22 -> 72
        else -> 84
    }
    BasicText(text.name, style = manrope(size, 800, Cinema.text, line = (size * .98f).toInt(), tracking = -.03f).copy(shadow = TITLE_SHADOW),
        maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
}

/**
 * The spotlight's logo as it is asked for (the preload's too, so it is found in memory): Jellyfin's at the spotlight's
 * own size (its listing asks for a smaller one, which drawn as large as Vesper Home's would blur), whole within it.
 */
internal fun spotLogoRequest(context: coil3.PlatformContext, url: String): ImageRequest =
    ImageRequest.Builder(context).data(spotLogo(url)).size(Home.LOGO_W, Home.LOGO_H).scale(Scale.FIT).build()

private fun spotLogo(url: String): String = if (!url.contains("maxWidth=")) url
    else url.replace(MAX_WIDTH, "maxWidth=${Home.LOGO_W}").replace(MAX_HEIGHT, "maxHeight=${Home.LOGO_H}")

private val MAX_WIDTH = Regex("maxWidth=\\d+")
private val MAX_HEIGHT = Regex("maxHeight=\\d+")

/** "Nueva temporada · llega el 16 de enero": what comes of a followed series, as its hero said it. */
@Composable
private fun comingWords(coming: com.vesper.tv.jellyfin.Coming): String = comingLine(coming)
