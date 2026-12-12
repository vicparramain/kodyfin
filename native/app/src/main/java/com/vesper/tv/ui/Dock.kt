package com.vesper.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.AppTile
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass

/** Where Inicio's spotlight, its capsule and its round buttons stand from the screen's sides (Vesper Home's 96). */
internal const val SPOT_X = 96

/** The dock's item in Inicio's column: room for the focused item's lift over the capsule, the capsule, the line under it. */
internal const val DOCK_H = 236
private const val DOCK_TOP = 18
private const val ITEM_H = 72
private const val PLACE_W = 72
private const val APP_W = 128
private const val GAP = 14
private const val PAD = 20
/** The widest the capsule grows: the screen less Vesper Home's margins; more apps scroll inside it. */
private const val MAX_W = 1728
private const val ITEM_RADIUS = 18

/**
 * Inicio's dock (Vesper Home's, 12 December 2026: no rail): under the spotlight, one capsule of glass holding Vesper's
 * [places], a thin rule, the household's [apps] (their banners, in their own order) and Apps ([onApps]: Ajustes ›
 * Aplicaciones, where they are ordered and added). Each takes the focus as Vesper Home's do, lifted and ringed; more apps
 * than fit scroll along under the focus. OK on a place opens it ([onPlace]), on an app its app; OK held on an app, its menu
 * ([onLongClick]: Mover, Quitar, Ordenar en Ajustes), the app Mover carries ([moving]) ringed in the theme's colour. Under
 * the capsule, where Down goes: the first rows' names ([below]). [first] the first app, else the first place; [focus]
 * keeps where the dock was left (its places first, then its apps, then Apps); [home] brings it back to its start.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Dock(places: List<Place>, apps: List<AppTile>, below: List<String>, first: FocusRequester, focus: RowFocus,
                  moving: String?, home: Int, onFocused: () -> Unit, onPlace: (Place) -> Unit, onApps: () -> Unit,
                  onLongClick: (Int, AppTile) -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val rowState = rememberLazyListState()
    HomeReset(home, rowState)
    val count = places.size + apps.size + 1
    /** The focused place's name (or Apps'), said under the capsule: a place's icon alone may not say which it is. */
    var named by remember { mutableStateOf<String?>(null) }
    val content = 2 * PAD + places.size * (PLACE_W + GAP) + (1 + GAP) + apps.size * (APP_W + GAP) + PLACE_W
    Column(Modifier.fillMaxWidth().height(DOCK_H.dp).onFocusChanged { if (!it.hasFocus) named = null },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.padding(top = DOCK_TOP.dp).width(minOf(content, MAX_W).dp).height((ITEM_H + 2 * PAD).dp).glass(32.dp)) {
            LazyRow(state = rowState, modifier = Modifier.fillMaxSize().then(focus.row()),
                contentPadding = PaddingValues(horizontal = PAD.dp), horizontalArrangement = Arrangement.spacedBy(GAP.dp),
                verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(places, key = { _, place -> place.name }) { index, place ->
                    val label = stringResource(place.label)
                    DockItem(PLACE_W, label, focus.card(index, count)
                        .then(if (apps.isEmpty() && index == 0) Modifier.focusRequester(first) else Modifier),
                        onFocused = {
                            named = label
                            onFocused()
                        }, onClick = { onPlace(place) }) {
                        Icon(place.icon, look.text, size = 30.dp)
                    }
                }
                item(key = "rule") { Spacer(Modifier.width(1.dp).height(44.dp).background(look.hair)) }
                itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                    val lifted = moving == app.packageName
                    val into = remember { BringIntoViewRequester() }
                    // Carried past the capsule's edge, the app scrolls into view
                    if (lifted) LaunchedEffect(index) { runCatching { into.bringIntoView() } }
                    DockItem(APP_W, app.label, focus.card(places.size + index, count).bringIntoViewRequester(into)
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                        lifted = lifted, onFocused = {
                            named = null
                            onFocused()
                        }, onClick = { AppCatalog.launch(context, app.packageName) },
                        onLongClick = { onLongClick(index, app) }) {
                        val banner = app.banner
                        if (banner != null) {
                            Image(banner, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            // An app with no TV banner keeps its name, on the tile itself
                            BasicText(app.label, style = styles.badge.copy(color = look.text, textAlign = TextAlign.Center),
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
                        }
                    }
                }
                item(key = "apps") {
                    val label = stringResource(com.vesper.tv.R.string.row_apps)
                    DockItem(PLACE_W, label, focus.card(count - 1, count),
                        onFocused = {
                            named = label
                            onFocused()
                        }, onClick = onApps) {
                        Icon(Icons.grid, look.text, size = 30.dp)
                    }
                }
            }
        }
        val name = named
        if (name != null) {
            BasicText(name, style = styles.caption.copy(color = look.text), maxLines = 1, modifier = Modifier.padding(top = 16.dp))
        } else if (below.isNotEmpty()) {
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.chevron, look.meta, size = 18.dp, modifier = Modifier.rotate(90f))
                Spacer(Modifier.width(8.dp))
                BasicText(below.joinToString(" · "), style = styles.caption.copy(color = look.meta), maxLines = 1)
            }
        }
    }
}

/** One of the dock's items: glass under a place's icon or an app's banner; focused, lifted 12 % and ringed. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockItem(width: Int, label: String, modifier: Modifier, lifted: Boolean = false, onFocused: () -> Unit,
                     onClick: () -> Unit, onLongClick: (() -> Unit)? = null, content: @Composable BoxScope.() -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val presses = remember { MutableInteractionSource() }
    Box(modifier
        .size(width.dp, ITEM_H.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .then(if (onLongClick == null) Modifier.clickable(interactionSource = presses, indication = null, onClick = onClick)
            else Modifier.combinedClickable(interactionSource = presses, indication = null, onLongClick = onLongClick, onClick = onClick))
        .semantics { contentDescription = label }
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.12f) * p
            scaleY = 1f + Motion.zoom(.12f) * p
            translationY = -4.dp.toPx() * p * Motion.moves
        }
        .glass(ITEM_RADIUS.dp)
        .clip(RoundedCornerShape(ITEM_RADIUS.dp)),
        contentAlignment = Alignment.Center) {
        content()
        Spacer(Modifier.matchParentSize().drawBehind {
            val corner = CornerRadius(ITEM_RADIUS.dp.toPx())
            if (lifted) drawRoundRect(look.accent, cornerRadius = corner, style = Stroke(3.dp.toPx()))
            else if (lift.value > .01f) drawRoundRect(look.text.copy(alpha = lift.value), cornerRadius = corner, style = Stroke(2.5.dp.toPx()))
        })
    }
}

/**
 * Vesper Home's round glass buttons at Inicio's top right: Buscar, Mi lista and Ajustes ([onPlace]). They take the focus
 * only while the top is on show ([canFocus]): Up from the spotlight's buttons reaches them.
 */
@Composable
internal fun TopButtons(modifier: Modifier, canFocus: Boolean, onPlace: (Place) -> Unit, onFocused: () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        for (place in listOf(Place.SEARCH, Place.MY_LIST, Place.SETTINGS)) {
            RoundButton(place.icon, stringResource(place.label), canFocus, onFocused) { onPlace(place) }
        }
    }
}

/** A round button of glass (Vesper Home's): its icon; focused, a light fill, a bright ring and 10 % larger. */
@Composable
internal fun RoundButton(icon: ImageVector, label: String, canFocus: Boolean, onFocused: () -> Unit, onClick: () -> Unit) {
    val look = LocalLook.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Box(Modifier
        .size(56.dp)
        .focusProperties { this.canFocus = canFocus }
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .semantics { contentDescription = label }
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.1f) * p
            scaleY = 1f + Motion.zoom(.1f) * p
        }
        .glass()
        .drawBehind {
            val p = lift.value
            if (p <= .01f) return@drawBehind
            drawCircle(look.on.copy(alpha = look.on.alpha * p))
            drawCircle(look.text.copy(alpha = p), radius = size.minDimension / 2 - 1.25.dp.toPx(), style = Stroke(2.5.dp.toPx()))
        },
        contentAlignment = Alignment.Center) {
        Icon(icon, look.text, size = 24.dp)
    }
}
