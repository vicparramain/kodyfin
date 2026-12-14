package com.vesper.tv.ui.look

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A row of pills (look.md, rule 5: an icon and a word each), laid out where it stands as a plain row, that scrolls with the
 * focus when the pills do not fit and fades at its edges ([fadingEdges]). Its window reaches [bleed] past each side (the
 * screen's margin, so it runs to the screen's edges) and [PILL_ROOM] over and under it, so a pill's zoom, ring and bump
 * ([bumps]) are never cut by the fade's layer; [under] more under it for what a focused pill shows there (its note,
 * [PillNote]). The focused pill keeps the margin and a little more on its sides.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PillsRow(bleed: Dp, gap: Dp, modifier: Modifier = Modifier, under: Dp = 0.dp, content: @Composable RowScope.() -> Unit) {
    val scroll = rememberScrollState()
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(bleed + KEEP_BEFORE.dp, bleed + KEEP_AFTER.dp,
        scroll = scroll)) {
        Row(modifier
            .layout { measurable, constraints ->
                val side = bleed.roundToPx()
                val over = PILL_ROOM.dp.roundToPx()
                val below = (PILL_ROOM.dp + under).roundToPx()
                val wide = Constraints(
                    maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * side else Constraints.Infinity,
                    maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + over + below else Constraints.Infinity)
                val placeable = measurable.measure(wide)
                layout((placeable.width - 2 * side).coerceAtLeast(0), (placeable.height - over - below).coerceAtLeast(0)) {
                    placeable.place(-side, -over)
                }
            }
            .fadingEdges(scroll, across = true)
            .horizontalScroll(scroll)
            .padding(start = bleed, end = bleed, top = PILL_ROOM.dp, bottom = PILL_ROOM.dp + under),
            horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/** Over and under the pills, inside the fade's layer: a pill's zoom (4 % of 68) and its bump (6 dp). */
private const val PILL_ROOM = 10
/** Past the margin, the room the focused pill keeps: before it, and after it, where the next one shows it goes on. */
private const val KEEP_BEFORE = 24
private const val KEEP_AFTER = 160
