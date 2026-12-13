package com.vesper.tv.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import com.vesper.tv.ui.look.Motion

/**
 * A list or a row to [index] at its start in the app's one glide (Motion.glide) from where it shows, else Compose's own
 * way there: Back's way to a row's first card, Todas las apps' to its top. At once with Menos animaciones (look.md, rule 9).
 */
internal suspend fun LazyListState.glideTo(index: Int) {
    if (Motion.less) {
        scrollToItem(index)
        return
    }
    val seen = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (seen != null) animateScrollBy(seen.offset.toFloat(), Motion.glide()) else animateScrollToItem(index)
}
