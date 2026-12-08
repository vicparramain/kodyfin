package com.vesper.tv.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Fresh
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Mode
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
 * Nuevo episodio or Nueva temporada on a series' poster (docs/redesign: .chip.new). It lies on the art,
 * so it takes the dark modes' accent and their ink in every mode.
 */
@Composable
fun FreshChip(fresh: Fresh, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    Box(modifier.height(28.dp).clip(RoundedCornerShape(8.dp)).background(look.accentOnArt).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center) {
        BasicText(stringResource(if (fresh == Fresh.SEASON) R.string.chip_new_season else R.string.chip_new_episode).uppercase(),
            style = styles.chip.copy(color = Color(Mode.OSCURO.ink)), maxLines = 1)
    }
}

/**
 * A word on artwork on dark glass (docs/redesign: .chip): "Estás aquí" on the page's own film in its saga;
 * [small] on a small poster (Persona's Próximamente: 24 tall, 12 px).
 */
@Composable
fun ArtChip(text: String, modifier: Modifier = Modifier, small: Boolean = false) {
    val styles = LocalStyles.current
    Box(modifier.height(if (small) 24.dp else 28.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x9E0A0B0E))
        .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(8.dp)).padding(horizontal = if (small) 7.dp else 10.dp),
        contentAlignment = Alignment.Center) {
        BasicText(text.uppercase(), style = if (small) styles.chipSmall else styles.chip, maxLines = 1)
    }
}
