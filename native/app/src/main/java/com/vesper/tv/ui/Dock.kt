package com.vesper.tv.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppTile
import com.vesper.tv.ui.look.AppsTileArt
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.DockCaption
import com.vesper.tv.ui.look.DockRule
import com.vesper.tv.ui.look.DockTile
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PlaceTileArt
import com.vesper.tv.ui.look.TopButton
import com.vesper.tv.ui.look.homeGlass
import com.vesper.tv.ui.look.innerRing
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.nudge
import com.vesper.tv.ui.look.snowRim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The dock's widest: the screen between Vesper Home's margins; more apps scroll inside it. */
private const val DOCK_MAX_W = 1920 - 2 * Cinema.EDGE

/**
 * Inicio's dock, Vesper Home's Cinema Dock (HomeActivity.buildCinemaDock and fillDock, 12 December 2026: no rail): a pill
 * of nearly clear glass in the middle, under the spotlight, holding Vesper's [places] as tiles (their glyphs on glass, TV's
 * as Vesper Home's Live TV tile), a thin rule, the household's [apps] (their icons, in their own order) and Apps ([onApps]:
 * Todas las apps, Vesper Home's All apps, where they are ordered, pinned and hidden). Each tile rises, clears and takes the ring with the focus.
 * Under the pill the line of what is below ([below]: Down opens it, [onDown]) or the focused tile's name; while an app is
 * carried along ([moving], Mover from its menu) the line says so ([movingLine]) in the accent and the app wears its ring.
 * Up goes to the spotlight ([onUp]); the ends of the pill keep the focus with a nudge. OK on a place opens it
 * ([onPlace]), on an app its app; OK held on an app opens its menu ([onLongClick]: Mover, Quitar, Ordenar en Ajustes).
 * [first] the first app, else the first place; [focus] keeps where the dock was left; [home] brings it back to its start;
 * [shown] false while the shelves are open, when nothing in it takes the focus (read where the focus asks: the shelves
 * opening compose no tile again).
 */
@Composable
internal fun Dock(places: List<Place>, apps: List<AppTile>, below: List<String>, first: FocusRequester, focus: RowFocus,
                  moving: String?, movingLine: String?, home: Int, shown: () -> Boolean, onFocused: () -> Unit, onPlace: (Place) -> Unit,
                  onApps: () -> Unit, onLongClick: (Int, AppTile) -> Unit, onUp: () -> Boolean, onDown: () -> Boolean,
                  modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val accent = LocalLook.current.accent
    val rowState = rememberLazyListState()
    HomeReset(home, rowState)
    val count = places.size + apps.size + 1
    /** The focused tile's name, said under the pill: a place's glyph alone may not say which it is. */
    var named by remember { mutableStateOf<String?>(null) }
    val width = 2 * Home.DOCK_PAD_X + count * Home.TILE + count * Home.TILE_GAP + (2 + 12)
    val keys = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp -> onUp()
            Key.DirectionDown -> onDown()
            else -> false
        }
    }
    Column(modifier.fillMaxWidth().onFocusChanged { if (!it.hasFocus) named = null }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.width(minOf(width, DOCK_MAX_W).dp).height(Home.DOCK_PILL_H.dp)
            .homeGlass(Home.DOCK_R.dp, Home.dockTint, Home.DOCK_BLUR)
            // While Inicio's atmosphere snows, Vesper Home's frost on the pill's top (ui/look/AtmosphereLayer.kt)
            .snowRim(Home.DOCK_R.dp)) {
            // Scrolling on for Compose's beyond-bounds layout: an app past the pill's edge can take the focus (with it off,
            // Right at the last app on show went nowhere); the dock still scrolls only to bring the focused tile into view
            LazyRow(state = rowState, userScrollEnabled = true,
                modifier = Modifier.fillMaxSize().then(focus.row(list = rowState)).then(keys),
                contentPadding = PaddingValues(horizontal = Home.DOCK_PAD_X.dp), horizontalArrangement = Arrangement.spacedBy(Home.TILE_GAP.dp),
                verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(places, key = { _, place -> place.name }) { index, place ->
                    val label = stringResource(place.label)
                    DockTile(label, onClick = { onPlace(place) }, modifier = focus.card(index, count)
                        .focusProperties { canFocus = shown() }
                        .nudge(first = index == 0, last = false)
                        .then(if (apps.isEmpty() && index == 0) Modifier.focusRequester(first) else Modifier),
                        onFocused = { if (it) { named = label; onFocused() } }) {
                        // Every place the same: its glyph alone on the glass, TV's too (the user, 13 December 2026: Vesper
                        // Home's red Live TV tile stood out, "horrible"; monochrome like the rest)
                        PlaceTileArt(place.icon)
                    }
                }
                item(key = "rule") { DockRule() }
                itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                    val lifted = moving == app.packageName
                    val into = remember { BringIntoViewRequester() }
                    // Carried past the pill's edge, the app scrolls into view
                    if (lifted) LaunchedEffect(index) { runCatching { into.bringIntoView() } }
                    DockTile(app.label, onClick = { AppCatalog.launch(context, app.packageName) },
                        modifier = focus.card(places.size + index, count)
                            .focusProperties { canFocus = shown() }
                            .bringIntoViewRequester(into)
                            .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                            // The app Mover carries: Vesper Home's ring in the accent, round its frame
                            .drawWithContent {
                                drawContent()
                                if (lifted) innerRing(accent, 26.dp.toPx(), 4.dp.toPx())
                            },
                        onLongClick = { onLongClick(index, app) },
                        onFocused = { if (it) { named = app.label; onFocused() } }) {
                        AppIcon(app)
                    }
                }
                item(key = "apps") {
                    val label = stringResource(R.string.row_apps)
                    DockTile(label, onClick = onApps, modifier = focus.card(count - 1, count)
                        .focusProperties { canFocus = shown() }
                        .nudge(first = false, last = true),
                        onFocused = { if (it) { named = label; onFocused() } }) {
                        AppsTileArt()
                    }
                }
            }
        }
        val line = when {
            movingLine != null -> null
            named != null -> named + (below.firstOrNull()?.let { "  ·  ↓ $it" } ?: "")
            below.isNotEmpty() -> "↓  " + below.joinToString(" · ")
            else -> null
        }
        Box(Modifier.padding(top = Home.CAPTION_TOP.dp).height(Home.CAPTION_H.dp), contentAlignment = Alignment.Center) {
            if (movingLine != null) {
                BasicText(movingLine, style = manrope(21, 600, accent).copy(shadow = Shadow(Color(0xB3000000), Offset(0f, 3f), 16f),
                    textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else if (line != null) {
                DockCaption(line, strong = named != null)
            }
        }
    }
}

/**
 * An app's tile: its launcher icon filling the square, as Vesper Home's dock shows them (an adaptive icon's layers whole,
 * so the tile's corners shape it), on light glass; an app with no icon of its own shows its TV banner whole on its own
 * colour, else its name. An icon still being made leaves the tile's glass alone, then fades in (Motion's fade): until
 * 13 December 2026 a tile showed its banner first and its icon popped over it as Inicio came up.
 */
@Composable
private fun BoxScope.AppIcon(app: AppTile) {
    val context = LocalContext.current
    val side = with(LocalDensity.current) { 76.dp.roundToPx() }
    val made by produceState(if (DockIcons.has(app.packageName)) Made(DockIcons.known(app.packageName)) else null,
        app.packageName, side) {
        if (value == null) value = Made(withContext(Dispatchers.IO) { DockIcons.of(context, app.packageName, side) })
    }
    val shown = remember(app.packageName) { Animatable(if (made != null) 1f else 0f) }
    LaunchedEffect(made != null) { if (made != null && shown.value < 1f) shown.animateTo(1f, Motion.fade()) }
    val icon = (made ?: return).icon
    val banner = app.banner
    val fade = Modifier.graphicsLayer { alpha = shown.value }
    when {
        icon != null -> Image(icon, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().then(fade).background(Color(0x22FFFFFF)))
        banner != null -> {
            val edge = remember(banner) { edgeOf(banner) }
            Image(banner, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.matchParentSize().then(fade).background(edge))
        }
        else -> Box(Modifier.matchParentSize().then(fade).background(Color(0x22FFFFFF)), contentAlignment = Alignment.Center) {
            BasicText(app.label, Modifier.padding(horizontal = 4.dp), style = manrope(20, 700, Cinema.text, line = 22)
                .copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** An app's icon as made: [icon] null where the app has none of its own. */
private class Made(val icon: ImageBitmap?)

/** A banner's own colour at its left edge, for the room above and below it in a square tile. */
private fun edgeOf(banner: ImageBitmap): Color = runCatching {
    val bitmap = banner.asAndroidBitmap()
    if (bitmap.config == Bitmap.Config.HARDWARE) return@runCatching Color(0xFF1A1D24)
    Color(bitmap.getPixel(0, bitmap.height / 2)).copy(alpha = 1f)
}.getOrDefault(Color(0xFF1A1D24))

/** The apps' icons as the dock draws them, made once each (none for an app with only Android's default icon). */
private object DockIcons {
    private val made = HashMap<String, ImageBitmap?>()

    @Synchronized
    fun has(name: String): Boolean = name in made

    @Synchronized
    fun known(name: String): ImageBitmap? = made[name]

    fun of(context: Context, name: String, side: Int): ImageBitmap? {
        val icon = runCatching { draw(context, name, side) }.getOrNull()
        synchronized(this) { made[name] = icon }
        return icon
    }

    private fun draw(context: Context, name: String, side: Int): ImageBitmap? =
        AppCatalog.squareIcon(context, name, side)?.asImageBitmap()
}

/**
 * Inicio's round glass buttons at the top bar's right (HomeActivity.buildTopBar): Buscar, Mi lista and Ajustes
 * ([onPlace]), 8 dp apart, each with its [requesters]' own. They take the focus only at the top ([canFocus]); Left from
 * the first goes back along the bar ([onLeft]: the moon chip, or the capsule's time), Down to the spotlight ([onDown]);
 * the last keeps the focus with a nudge. [onFocused] hears which took it.
 */
@Composable
internal fun TopButtons(modifier: Modifier, requesters: List<FocusRequester>, canFocus: Boolean, onPlace: (Place) -> Unit,
                        onFocused: (Int) -> Unit, onLeft: () -> Boolean, onDown: () -> Boolean) {
    val places = listOf(Place.SEARCH, Place.MY_LIST, Place.SETTINGS)
    // Ajustes is composed ahead while the focus rests on its button (AjustesOpening.near), until it leaves it or the
    // button goes with its screen
    val gear = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (gear[0]) AjustesOpening.near = false }
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Home.BAR_GAP.dp)) {
        places.forEachIndexed { index, place ->
            TopButton(place.icon, stringResource(place.label), onClick = { onPlace(place) },
                modifier = Modifier
                    .focusRequester(requesters[index])
                    .focusProperties { this.canFocus = canFocus }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> index == 0 && (onLeft() || true)
                            Key.DirectionDown -> onDown()
                            Key.DirectionUp -> true
                            else -> false
                        }
                    }
                    .nudge(first = false, last = index == places.lastIndex),
                onFocused = {
                    if (place == Place.SETTINGS) {
                        gear[0] = it
                        AjustesOpening.near = it
                    }
                    if (it) onFocused(index)
                })
        }
    }
}
