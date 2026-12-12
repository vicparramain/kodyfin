package com.vesper.tv.ui.look

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Vesper Home's sheet: one pane of glass over the artwork that holds a whole screen (Ajustes, a title's page, a person's),
 * 96 from the screen's sides and 48 from its top and foot, corners of 36, on the 1920x1080 board.
 */
object Sheet {
    const val LEFT = 96
    const val TOP = 48
    const val WIDTH = 1728
    const val HEIGHT = 984
    const val RADIUS = 36

    /**
     * The sheet's shape over a whole screen, for what scrolls inside it: what lies outside the sheet is cut, so a row moving
     * along or a page rising goes under its edges.
     */
    val shape: Shape = GenericShape { size, _ ->
        val x = size.width / BOARD_WIDTH
        val y = size.height / BOARD_HEIGHT
        addRoundRect(RoundRect(LEFT * x, TOP * y, (LEFT + WIDTH) * x, (TOP + HEIGHT) * y, CornerRadius(RADIUS * x)))
    }
}

/** The sheet's glass, drawn under a screen's content ([Sheet]). */
@Composable
fun SheetGlass() {
    Spacer(Modifier.offset(Sheet.LEFT.dp, Sheet.TOP.dp).size(Sheet.WIDTH.dp, Sheet.HEIGHT.dp).glass(Sheet.RADIUS.dp))
}
