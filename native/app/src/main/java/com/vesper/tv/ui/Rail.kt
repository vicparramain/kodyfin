package com.vesper.tv.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.vesper.tv.R
import com.vesper.tv.setup.AppsOnly
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import kotlinx.coroutines.android.awaitFrame
import kotlin.math.roundToInt

/**
 * The place a page was opened from, which the rail marks over it: a title's page opened from Películas'
 * grid marks Películas, as Kodyfin's rail kept its place in every window.
 */
val LocalPlace = compositionLocalOf { Place.HOME }

/** Vesper's places, in the rail's order: two at the top, the library in the middle, Ajustes at the bottom. */
enum class Place(val icon: ImageVector, @StringRes val label: Int, val group: Int) {
    SEARCH(Icons.search, R.string.place_search, 0),
    MY_LIST(Icons.heart, R.string.place_my_list, 0),
    HOME(Icons.home, R.string.place_home, 1),
    MOVIES(Icons.film, R.string.place_movies, 1),
    SERIES(Icons.tv, R.string.place_series, 1),
    ANIME(Icons.anime, R.string.place_anime, 1),
    DOCUMENTARIES(Icons.globe, R.string.place_documentaries, 1),
    LIVE(Icons.live, R.string.place_live, 1),
    MUSIC(MusicIcons.note, R.string.place_music, 1),
    GAMES(Icons.game, R.string.place_games, 1),
    SETTINGS(Icons.gear, R.string.place_settings, 2),
}

/** The rail of the tvOS look, kept for now: off since Vesper Home's look. */
private const val RAIL_SHOWN = false
private const val ITEM = 56
private const val ITEM_OPEN = 280
private const val GAP = 8
private val MOVE = tween<Float>(240, easing = FastOutSlowInEasing)

/**
 * The rail (docs/redesign: Menú lateral), flush with the screen's left edge from top to bottom: at rest a
 * slim column of icons on the rail's glass, whole to 120 and soft by 152, so the rows go behind it, the place
 * on show tinted with the accent; open (it has the focus) the same glass to 352 that fades out by 440, the
 * places' names beside their icons and the focused one a white pill. The glass is whole: nothing passes
 * under it (Baked.railGlass). It never moves (Kodyfin's rule): only the panel and the names fade in.
 *
 * Up and Down move along the places in order, Right and Back give the focus back to the page
 * ([onLeave]), OK opens a place ([onPick]). The page opens the rail ([open]) on Left at its left edge,
 * and the rail then focuses the place on show. With the apps alone (the wizard's Ahora no: setup/AppsOnly) it lists
 * only the places that work without Jellyfin.
 */
@Composable
fun Rail(current: Place, open: Boolean, onPick: (Place) -> Unit, onLeave: () -> Unit, modifier: Modifier = Modifier) {
    // Vesper Home's look has no rail (12 December 2026): nothing is drawn, and a screen that opens it has it closed at once,
    // its focus staying where it was; Inicio's dock and round buttons take the household to the places, Back to Inicio
    if (!RAIL_SHOWN) {
        LaunchedEffect(open) { if (open) onLeave() }
        return
    }
    val look = LocalLook.current
    val scale = LocalDensity.current.density
    val alone = AppsOnly.on
    val places = remember(alone) { AppsOnly.places(Place.entries, alone) }
    val requesters = remember(places) { places.map { FocusRequester() } }
    /** The place on show, or Inicio where the place on show is not listed. */
    fun shownIndex() = places.indexOf(current).takeIf { it >= 0 } ?: places.indexOf(Place.HOME).coerceAtLeast(0)
    var focusedIndex by remember { mutableIntStateOf(shownIndex()) }
    val opened by animateFloatAsState(if (open) 1f else 0f, MOVE, label = "rail")
    val rest = remember(look, scale) { Baked.railRest(look, scale) }
    val panel = remember(look, scale) { Baked.railOpen(look, scale) }

    LaunchedEffect(open) {
        if (open) {
            focusedIndex = shownIndex()
            awaitFrame()
            runCatching { requesters[focusedIndex].requestFocus() }
        }
    }

    Box(modifier
        .fillMaxHeight()
        .width(440.dp)
        .onPreviewKeyEvent { event ->
            if (!open || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionDown -> {
                    if (focusedIndex < places.lastIndex) requesters[++focusedIndex].requestFocus()
                    true
                }
                Key.DirectionUp -> {
                    if (focusedIndex > 0) requesters[--focusedIndex].requestFocus()
                    true
                }
                Key.DirectionRight, Key.Back, Key.Escape -> {
                    onLeave()
                    true
                }
                Key.DirectionLeft -> true
                else -> false
            }
        }
    ) {
        // The column stays whole under the opening panel, so the page never shows through as it fades in
        Image(rest, contentDescription = null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.width(152.dp).fillMaxHeight())
        Image(panel, contentDescription = null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.width(440.dp).fillMaxHeight().graphicsLayer {
                alpha = opened
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
        val groups = places.groupBy { it.group }
        groups.forEach { (group, members) ->
            val placement = when (group) {
                0 -> Modifier.offset(x = 38.dp, y = 54.dp)
                1 -> Modifier.offset(x = 38.dp, y = 316.dp)
                else -> Modifier.align(Alignment.BottomStart).offset(x = 38.dp, y = (-54).dp)
            }
            Column(placement, verticalArrangement = Arrangement.spacedBy(GAP.dp)) {
                members.forEach { place ->
                    val index = places.indexOf(place)
                    RailItem(place, place == current, open, { opened }, requesters[index],
                        onFocused = { focusedIndex = index }, onClick = { onPick(place) })
                }
            }
        }
    }
}

@Composable
private fun RailItem(place: Place, on: Boolean, open: Boolean, opened: () -> Float, requester: FocusRequester,
                     onFocused: () -> Unit, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scale = LocalDensity.current.density
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val lit by animateFloatAsState(if (focused) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "item")
    val shadow = remember(look, scale) { Baked.shadow(ITEM_OPEN, ITEM, ITEM / 2, Baked.liftSmall(look), scale) }
    // The focused pill: white to a cool grey in the dark modes, near black in Claro (docs/redesign: .rail .ri.f)
    val pillTop = if (look.light) Color(0xFF2A2E37) else Color(0xFFFFFFFF)
    val pillBottom = if (look.light) Color(0xFF111318) else Color(0xFFE9EBF0)
    val pillInk = if (look.light) Color(0xFFFFFFFF) else Color(0xFF0A0B0E)
    val accent = look.accent
    val content = lerp(look.text, pillInk, lit)
    val restAlpha = if (open) .82f else .72f
    Row(Modifier
        .height(ITEM.dp)
        .width(ITEM_OPEN.dp)
        .focusRequester(requester)
        .focusProperties { canFocus = open }
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .drawBehind {
            val width = (ITEM + (ITEM_OPEN - ITEM) * opened()).dp.toPx()
            val radius = CornerRadius(size.height / 2)
            if (on && lit < .99f) {
                drawRoundRect(accent.copy(alpha = .20f), size = Size(width, size.height), cornerRadius = radius)
                drawRoundRect(accent.copy(alpha = .30f), size = Size(width, size.height), cornerRadius = radius,
                    style = Stroke(1.dp.toPx()))
            }
            if (lit > .01f) {
                val grow = 1f + .05f * lit
                val w = width * grow
                val h = size.height * grow
                val left = (width - w) / 2
                val top = (size.height - h) / 2
                // The open pill's shadow, stretched to the pill as it is now
                val pad = Baked.SHADOW_PAD * scale
                val fx = w / ITEM_OPEN.dp.toPx()
                val fy = h / ITEM.dp.toPx()
                drawImage(shadow, dstOffset = IntOffset((left - pad * fx).roundToInt(), (top - pad * fy).roundToInt()),
                    dstSize = IntSize((shadow.width * fx).roundToInt().coerceAtLeast(1), (shadow.height * fy).roundToInt()),
                    alpha = lit)
                drawRoundRect(Brush.verticalGradient(listOf(pillTop.copy(alpha = lit), pillBottom.copy(alpha = lit)), top, top + h),
                    topLeft = Offset(left, top), size = Size(w, h), cornerRadius = CornerRadius(h / 2))
            }
        }
        .graphicsLayer { alpha = if (on || focused) 1f else restAlpha; compositingStrategy = CompositingStrategy.ModulateAlpha }
        .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Icon(place.icon, content)
        Text(stringResource(place.label), style = styles.rail.copy(color = content), maxLines = 1,
            modifier = Modifier.graphicsLayer {
                val shown = opened()
                alpha = shown
                translationX = -12.dp.toPx() * (1f - shown)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            })
    }
}
