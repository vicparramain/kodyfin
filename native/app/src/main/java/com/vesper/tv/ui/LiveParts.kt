package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Scale
import coil3.toBitmap
import com.vesper.tv.R
import com.vesper.tv.Tuning
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.live.Channel
import com.vesper.tv.live.LibraryArt
import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.Origin
import com.vesper.tv.live.PlutoGuide
import com.vesper.tv.live.Programme
import com.vesper.tv.live.Rakuten
import com.vesper.tv.live.Samsung
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Frost
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalFrost
import com.vesper.tv.ui.look.Fonts
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The apps on the TV as En directo needs them: every TV app's name by package (an app channel shows only while its
 * broadcaster's app is there, LiveCatalog.appOnTv), and the icons of the apps its channels open, their own mark.
 */
class LiveApps(val labels: Map<String, String>, val icons: Map<String, ImageBitmap>) {
    companion object {
        val NONE = LiveApps(emptyMap(), emptyMap())

        /** The icons' size in pixels: the marks are drawn at 56 board pixels, twice that for a 4K picture. */
        private const val ICON_PX = 112

        /** What was read last: Directo, the guide and the player's list show it at once while they read again. */
        @Volatile
        var last: LiveApps? = null
            private set

        /** Read off the main thread: the package manager's answers and the icons drawn. */
        fun read(context: Context): LiveApps {
            val labels = AppCatalog.installed(context).mapValues { it.value.label }
            val packages = LiveCatalog.APPS.mapNotNull { LiveCatalog.appOnTv(it, labels) }.toSet()
            val icons = packages.mapNotNull { pkg -> AppCatalog.icon(context, pkg, ICON_PX)?.let { pkg to it } }.toMap()
            return LiveApps(labels, icons).also { last = it }
        }
    }
}

/** The time as En directo reads it, in seconds since the epoch: again at every half minute, for "quedan" and the bars. */
@Composable
internal fun rememberLiveNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L - System.currentTimeMillis() % 30_000L + 50L)
            now = System.currentTimeMillis() / 1000
        }
    }
    return now
}

/**
 * A channel's name where the room is short (the guide's column): a library channel's without the brand its mark already
 * shows ("Vesper Documentales" is "Documentales"), any other's as it is.
 */
internal fun shortName(channel: Channel): String =
    if (channel.origin == Origin.LIBRARY) channel.name.substringAfter(' ').ifEmpty { channel.name } else channel.name

/** "21:30": a moment on the TV's clock. */
internal fun clockOf(epoch: Long): String {
    val time = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault())
    return "%d:%02d".format(time.hour, time.minute)
}

/** "21:30 – 22:30": when a programme is on. */
internal fun timesOf(programme: Programme): String = clockOf(programme.start) + " – " + clockOf(programme.stop)

/** What a programme is called where the guide gives its episode's name too: "Planeta Tierra II · Islas". */
internal fun fullTitle(programme: Programme): String =
    programme.subtitle?.let { "${programme.title} · $it" } ?: programme.title

/** Where a channel comes from, said under its name: its group (a broadcaster's), its service, or the app it opens in. */
@Composable
internal fun sourceOf(channel: Channel, apps: LiveApps): String = when (channel.origin) {
    Origin.PLUTO -> PlutoGuide.NAME
    Origin.SAMSUNG -> Samsung.NAME
    Origin.RAKUTEN -> Rakuten.NAME
    Origin.YOUTUBE -> "YouTube"
    Origin.APP -> channel.app?.let { apps.labels[it] } ?: stringResource(channel.group.label)
    Origin.BROADCASTER, Origin.LIBRARY -> stringResource(channel.group.label)
}

/**
 * A programme's picture asked for at the size it is drawn: Pluto's image service makes it so, and Jellyfin's for a
 * library channel's (its fill size in the address); Samsung's come as they are.
 */
internal fun artAt(url: String, width: Int, height: Int): String =
    if (url.contains("fillWidth=")) LibraryArt.sized(url, width, height) else PlutoGuide.sized(url, width, height)

/** The live chip (docs/redesign: .live): the red dot glowing, then "En directo", on dark glass. */
@Composable
internal fun LiveChip(label: String, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.density
    val dot = remember(scale) { Baked.liveDot(scale) }
    Row(modifier
        .height(28.dp)
        .drawBehind {
            val corner = CornerRadius(8.dp.toPx())
            drawRoundRect(Look.Live.chip, cornerRadius = corner)
            val line = 1.dp.toPx()
            drawRoundRect(Look.Live.chipEdge, topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
                cornerRadius = CornerRadius(8.dp.toPx() - line / 2), style = Stroke(line))
        }
        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveDot(dot)
        Spacer(Modifier.width(7.dp))
        BasicText(label, style = CHIP, maxLines = 1)
    }
}

/** The red dot with its glow, 8 board pixels; the glow spills round it without taking room. */
@Composable
internal fun LiveDot(dot: ImageBitmap = Baked.liveDot(LocalDensity.current.density)) {
    val scale = LocalDensity.current.density
    Spacer(Modifier.size(8.dp).drawBehind {
        val pad = (Baked.LIVE_DOT_PAD * scale).roundToInt()
        drawImage(dot, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(dot.width, dot.height))
    })
}

private val CHIP = manrope(14, 700, Look.Dark.text, tracking = 0.08f)

/**
 * A channel's mark (docs/redesign: Guia's and DirectoReproductor's .lg): its app's icon, else its own logo on the
 * dark, else its letters on its tone; Vesper's own channels (Tu biblioteca), their word in Vesper's type on their tone,
 * a V where the mark is too small for a word.
 */
@Composable
internal fun ChannelMark(channel: Channel, apps: LiveApps, side: Int, radius: Int, letters: Int, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.density
    val shape = remember(radius) { RoundedCornerShape(radius.dp) }
    // An app's channel takes its app's icon; La Séptima, played in Vesper, its letters (YouTube's app only its fallback)
    val icon = channel.app?.takeIf { channel.origin == Origin.APP }?.let { apps.icons[it] }
    Box(modifier.size(side.dp).clip(shape), contentAlignment = Alignment.Center) {
        when {
            icon != null -> Image(icon, contentDescription = channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            channel.origin == Origin.LIBRARY -> {
                val tone = remember(channel.tone, side, radius, scale) { Baked.liveMark(channel.tone, side, radius, scale) }
                Image(tone, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                // Vesper's V as large as the library's own mark draws it (VMark: 27 on 34), set a little low as its serif asks
                if (side < LIBRARY_WORD_FROM) LibraryWord("V", max = (side * .8f).roundToInt(), modifier = Modifier.padding(top = 3.dp))
                else LibraryWord(channel.short, max = (letters * 1.35f).roundToInt(), modifier = Modifier.padding(horizontal = (side / 10).dp))
            }
            channel.logo != null && Tuning.on("pictures") -> {
                Spacer(Modifier.fillMaxSize().drawBehind { drawRect(Look.Live.logoGround) })
                val context = LocalPlatformContext.current
                val px = ((side - 12) * scale).roundToInt().coerceAtLeast(8)
                val request = remember(channel.logo, px) {
                    ImageRequest.Builder(context).data(channel.logo).size(px, px).scale(Scale.FIT).build()
                }
                AsyncImage(model = request, contentDescription = channel.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.padding(6.dp).fillMaxSize())
            }
            else -> {
                val tone = remember(channel.tone, side, radius, scale) { Baked.liveMark(channel.tone, side, radius, scale) }
                Image(tone, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                val style = remember(letters) { manrope(letters, 800, Look.Dark.text, tracking = -0.02f) }
                BasicText(channel.short, style = style, maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * What a channel's card shows (docs/redesign: Directo's .card.land): what is on, where the guide has its picture
 * (Pluto's, Samsung's, Rakuten's), else the channel's tone with its letters large in its corner (.neutral).
 */
@Composable
internal fun ChannelArt(channel: Channel, programme: Programme?, width: Int, height: Int, modifier: Modifier) {
    val scale = LocalDensity.current.density
    val art = programme?.art
    Box(modifier) {
        if (art != null && Tuning.on("pictures")) {
            Picture(artAt(art, width, height), width, height, Modifier.fillMaxSize())
        } else {
            val tone = remember(channel.tone, width, height, scale) { Baked.liveTone(channel.tone, width, height, scale) }
            Image(tone, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            // Vesper's own channels write their word in Vesper's type, as large; the others their letters
            BasicText(channel.short, style = if (channel.origin == Origin.LIBRARY) LIBRARY_LETTERS else LETTERS, maxLines = 1,
                softWrap = false,
                modifier = Modifier.align(Alignment.TopEnd).wrapContentSize(unbounded = true).offset(x = 6.dp, y = (-30).dp))
        }
    }
}

private val LETTERS = manrope(170, 800, Look.Live.letters, line = 170, tracking = -0.06f)
private val LIBRARY_LETTERS = manrope(170, 700, Look.Live.letters, line = 170, tracking = -0.02f)

/** A mark this wide or wider shows a library channel's word; smaller, Vesper's V. */
private const val LIBRARY_WORD_FROM = 44

/** A library channel's word in Vesper's name's type (Manrope 700), as large as its mark lets it be, up to [max] px. */
@Composable
private fun LibraryWord(word: String, max: Int, modifier: Modifier = Modifier) {
    val style = remember {
        TextStyle(fontFamily = Fonts.family(700), fontWeight = FontWeight(700), letterSpacing = (-0.02f).em,
            color = Look.Dark.text, textAlign = TextAlign.Center)
    }
    BasicText(word, style = style, maxLines = 1, softWrap = false, modifier = modifier,
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = max.sp, stepSize = .5.sp))
}

/**
 * The canvas of En directo, its guide and Inicio's Ahora en directo: what is on, faded in over the last one once it has
 * loaded, else the channel's tone, 1920 x [height]. Each layer's alpha goes to its own draw (ModulateAlpha), as Inicio's
 * HeroBackdrop; and as it, the page's glass takes its frost from the same picture ([LocalFrost]), the tone's own where
 * there is none.
 */
@Composable
internal fun LiveBackdrop(art: String?, tone: Int, height: Int) {
    val context = LocalPlatformContext.current
    val scale = LocalDensity.current.density
    val frost = LocalFrost.current
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    var over by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(art, tone) {
        val url = art?.takeIf { Tuning.on("pictures") }?.let { artAt(it, 1920, 1080) }
        val loaded = url?.let {
            val request = ImageRequest.Builder(context).data(it).size(1920, 1080).build()
            (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()?.let { bitmap ->
                bitmap.prepareToDraw()
                bitmap.asImageBitmap()
            }
        }
        val next = loaded ?: withContext(Dispatchers.Default) { Baked.liveTone(tone, 1920, height, scale) }
        if (next === over) return@LaunchedEffect
        // The glass's frost follows the canvas: a small copy of the same picture from Coil's cache, else the tone's
        if (frost != null) launch {
            val frosted = if (loaded != null) Frost.of(context, url) else Frost.of(next)
            frost.show(frosted, loaded)
        }
        if (fade.value < 1f) fade.snapTo(1f)
        fade.snapTo(0f)
        under = over
        over = next
        fade.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        under = null
    }
    Box(Modifier.fillMaxSize()) {
        under?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        over?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = fade.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                })
        }
    }
}

/**
 * Where En directo or its guide has nothing to show (the channels still being made, or none yet): a sentence on glass
 * where the channels come, as Mi lista's (look.md, rule 11), [note] under it.
 */
@Composable
internal fun LiveSentence(text: String, note: String? = null, modifier: Modifier = Modifier) {
    Row(modifier
        .widthIn(max = 1100.dp)
        .drawBehind { rimmed(Color(0x14FFFFFF), 32.dp.toPx(), Color(0x24FFFFFF), 1.6.dp.toPx()) }
        .padding(horizontal = 40.dp, vertical = 34.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.live, Cinema.text.copy(alpha = .8f), 32.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(24.dp))
        Column {
            BasicText(text, style = manrope(30, 700, Cinema.text, line = 38))
            note?.let {
                Spacer(Modifier.height(12.dp))
                BasicText(it, style = manrope(24, 500, Cinema.text.copy(alpha = .78f), line = 34))
            }
        }
    }
}

/** A thin bar of how much of what is on has gone by (docs/redesign: Directo's hero line, 300 x 6 on the line's colour). */
@Composable
internal fun LiveProgress(progress: Float, width: Int, height: Int, track: Color, fill: Color, modifier: Modifier = Modifier) {
    Spacer(modifier.size(width.dp, height.dp).drawBehind {
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = corner)
        val done = size.width * progress.coerceIn(0f, 1f)
        if (done >= size.height) drawRoundRect(fill, size = Size(done, size.height), cornerRadius = corner)
        else if (done > 0f) drawRect(fill, size = Size(done, size.height))
    })
}

/**
 * OK on a channel of a broadcaster's app (the user's rule: what Vesper cannot play openly opens in its official app): the
 * app on the channel where its link is known (LiveCatalog's link), else at its TV entry. False when it did not open.
 */
internal fun openApp(context: Context, channel: Channel): Boolean {
    val app = channel.app ?: return channel.storeLink?.let { openStore(context, it) } ?: false
    return AppCatalog.open(context, app, channel.link)
}

/** The Play Store on an app's page, for a channel whose app is not on the TV. */
private fun openStore(context: Context, link: String): Boolean = runCatching {
    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link))
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)

/** An app channel's line: where it opens, or what to install while its app is not on the TV. */
@Composable
internal fun inAppLine(channel: Channel, apps: LiveApps): String = channel.storeName?.takeIf { channel.app == null }
    ?.let { stringResource(R.string.live_install_app, it) } ?: stringResource(R.string.live_in_app, sourceOf(channel, apps))
