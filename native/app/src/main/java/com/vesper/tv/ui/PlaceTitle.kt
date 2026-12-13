package com.vesper.tv.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.Home
import com.vesper.tv.ui.look.Type

/** A place's name over its page, under the top bar: the grids', and Mi lista's and Juegos' while they have nothing to show. */
internal const val PLACE_TITLE_TOP = 140

/** Where a place's content starts under its name: the grids' pills, and the sentence or the loading mark of a place with none. */
internal const val PLACE_CONTENT_TOP = 214

/**
 * A place's name at its page's top (Películas, Mi lista, Juegos), at the gutter under the top bar, as every grid has it:
 * loading, empty or without Jellyfin, a place reads as itself from its top, its sentence where its content comes
 * ([PLACE_CONTENT_TOP]), never its name alone in the middle of the screen. [after] follows it on its line (a grid's count).
 */
@Composable
internal fun PlaceTitle(name: String, modifier: Modifier = Modifier, after: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.offset(GUTTER.dp, PLACE_TITLE_TOP.dp).widthIn(max = ROW_SPAN.dp)) {
        BasicText(name, Modifier.alignByBaseline(), style = Type.placeTitle.copy(shadow = Cinema.shadow), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        after?.invoke(this)
    }
}

/**
 * A row's heading (RowHeading) on the line these pages' rows keep for theirs ([Home.HEADING_H]): its 52 px held to it, so
 * its words stay where the old headings' were and a row's cards where the row's height puts them.
 */
internal fun Modifier.headingLine(): Modifier = height(Home.HEADING_H.dp)
