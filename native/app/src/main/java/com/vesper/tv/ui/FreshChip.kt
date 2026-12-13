package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rimmed
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.ui.look.LocalLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which series have something new for the household (FreshRule), heard in the background and kept a
 * while. Cards read it as they draw, so a chip comes once it is heard and never holds a row back.
 */
object Freshness {
    /** Asked again after this long, or at once after something played. */
    private const val KEEP_MS = 10 * 60_000L

    var series by mutableStateOf<Map<UUID, Fresh>>(emptyMap())
        private set

    /** The PC's shots: what is new, invented, as if heard ([KEEP_MS] long). */
    internal fun standIn(found: Map<UUID, Fresh>) {
        series = found
        heard = SystemClock.uptimeMillis()
    }
    private var heard = 0L
    private val asking = AtomicBoolean(false)

    suspend fun refresh(server: Server, force: Boolean = false) {
        if (!force && heard != 0L && SystemClock.uptimeMillis() - heard < KEEP_MS) return
        if (!asking.compareAndSet(false, true)) return
        try {
            val started = SystemClock.uptimeMillis()
            val found = withContext(Dispatchers.IO) { server.fresh() }
            series = found
            heard = SystemClock.uptimeMillis()
            Out.i("fresh: ${found.size} series with something new, in ${heard - started} ms")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("fresh: Jellyfin failed", failed)
        } finally {
            asking.set(false)
        }
    }
}

/**
 * Nuevo episodio or Nueva temporada on a series' poster: white words at 20 on dark glass with a faint rim, after a dot in
 * the accent's bright shade, so it reads on any artwork in every theme (look.md: nothing under 20).
 */
@Composable
fun FreshChip(fresh: Fresh, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Row(modifier
        .height(34.dp)
        .drawBehind { rimmed(Color(0xD60A0B0E), 10.dp.toPx(), Color(0x33FFFFFF), 1.dp.toPx()) }
        .padding(start = 10.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(8.dp).background(look.accentOnArt, CircleShape))
        Spacer(Modifier.width(8.dp))
        BasicText(stringResource(if (fresh == Fresh.SEASON) R.string.chip_new_season else R.string.chip_new_episode),
            style = manrope(20, 700, Cinema.text), maxLines = 1)
    }
}

/**
 * A word on artwork on dark glass: "Estás aquí" on the page's own film in its saga, in tracked capitals at 20 (look.md:
 * nothing under 20), as the grids' chips are.
 */
@Composable
fun ArtChip(text: String, modifier: Modifier = Modifier) {
    Box(modifier
        .height(34.dp)
        .drawBehind { rimmed(Color(0xD60A0B0E), 10.dp.toPx(), Color(0x33FFFFFF), 1.dp.toPx()) }
        .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Caps(text, 20, Cinema.text, tracking = .06f)
    }
}
