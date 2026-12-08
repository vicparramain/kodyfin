package com.vesper.tv.shots

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.dream.Agenda
import com.vesper.tv.dream.AgendaContent
import com.vesper.tv.dream.AgendaLine
import com.vesper.tv.dream.ArtShow
import com.vesper.tv.dream.DreamOrder
import com.vesper.tv.dream.DreamRows
import com.vesper.tv.dream.LibraryContent
import com.vesper.tv.dream.LocalDreamNow
import com.vesper.tv.dream.MosaicGrid
import com.vesper.tv.dream.MosaicWall
import com.vesper.tv.dream.NowPlayingContent
import com.vesper.tv.dream.Painting
import com.vesper.tv.dream.PhotoShow
import com.vesper.tv.dream.Playing
import com.vesper.tv.dream.ShownPainting
import com.vesper.tv.dream.ShownPhoto
import com.vesper.tv.dream.SkyContent
import com.vesper.tv.dream.VideoWords
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Spot
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The screensaver's scenes for the shots (docs/pc-shots.md), each through the content function its scene draws, with
 * invented data and painted pictures: a moment of the day for Cielo Vesper (Madrid's centre, a public place), painted
 * frames where a video would play, painted photos and paintings, an invented agenda and song. The screensaver is dark in
 * every mode.
 */
internal object DreamShots {
    /** Madrid's centre, a public place: where the shots' sky is worked out. */
    private val place = Spot(40.42, -3.7)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Cielo Vesper at [epochMs], its clouds by [weather]. */
    @Composable
    fun Sky(epochMs: Long, weather: SkyKind?) {
        CompositionLocalProvider(LocalDreamNow provides { epochMs }) {
            SkyContent(place, weather, onReady = {})
        }
    }

    val dusk = at(2026, 12, 8, 17, 58)
    val night = at(2026, 12, 21, 23, 30)
    val midday = at(2026, 12, 8, 13, 5)
    val dawn = at(2026, 12, 8, 8, 20)

    @Composable
    fun Library() {
        val context = LocalContext.current
        val slides = remember {
            val rows = Fakes.inicio(context).rows
            fun row(key: String) = rows.firstOrNull { it.key == key }?.titles.orEmpty()
            DreamOrder.slides(DreamRows(resume = row("continue"), top10 = row("top10"), movies = row("movies"), series = row("series")))
        }
        LibraryContent(slides, from = 0, onReady = {}, onShown = {})
    }

    /** A video scene's words over a painted frame where its clip would play. */
    @Composable
    fun Video(seed: Int, caption: String?, eyebrow: String?) {
        val context = LocalContext.current
        val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, seed), 1920, 1080).asImageBitmap() }
        Box(Modifier.fillMaxSize()) {
            Image(frame, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            VideoWords(caption, eyebrow)
        }
    }

    @Composable
    fun Photos() {
        val context = LocalContext.current
        val words = listOf("Valencia · agosto de 2024" to 1, "Ronda · marzo de 2023" to null, "Lisboa · julio de 2022" to null)
        PhotoShow(words.size, from = 0, onReady = {}, onShown = {}) { index, w, h ->
            val (line, years) = words[index]
            ShownPhoto(Pictures.paint(context, Pictures.url(Art.BACKDROP, 40 + index), w, h).asImageBitmap(), null, years, line, index.toLong())
        }
    }

    @Composable
    fun Mosaic() {
        val context = LocalContext.current
        val posters = remember {
            Fakes.inicio(context).rows.filter { it.shape == RowShape.POSTER }.flatMap { it.titles }.mapNotNull { it.art }.distinct()
        }
        val pool = (posters + (0 until 30).map { Pictures.url(Art.POSTER, 200 + it, "Título $it") }).take(40)
        MosaicWall(MosaicGrid.POSTERS, pool.size, seed = 3, onReady = {}) { index, w, h ->
            Pictures.paint(context, pool[index], w, h).asImageBitmap()
        }
    }

    @Composable
    fun Paintings() {
        val context = LocalContext.current
        val painting = Painting("aic-0", com.vesper.tv.dream.Art.AIC, "Mañana en el estanque", "Clara Ribera", "1889",
            "https://shots.invalid/painting", "https://shots.invalid/page")
        ArtShow(1, onReady = {}) {
            ShownPainting(painting, Pictures.paint(context, Pictures.url(Art.BACKDROP, 12), 1500, 1000).asImageBitmap())
        }
    }

    @Composable
    fun Agenda() {
        val today = LocalDate.now().toEpochDay()
        val tonight = LocalDate.now().atTime(21, 45).atZone(ZoneId.systemDefault()).toEpochSecond()
        AgendaContent(Agenda(
            reminders = listOf(AgendaLine.Live("Canal Tres", "Documental: Las grullas de Gallocanta", tonight - 3600)),
            today = listOf(AgendaLine.Series("Faro del Norte", 2, 6, today)),
            soon = listOf(AgendaLine.Series("Bruma", 3, 1, today + 1), AgendaLine.Series("Marea alta", 1, 4, today + 3)),
            tonight = listOf(AgendaLine.Live("Canal Uno", "Cine de noche: El último verano", tonight),
                AgendaLine.Live("Canal Dos", "Concierto de Año Nuevo", tonight + 900)),
        ))
    }

    @Composable
    fun NowPlaying() {
        val context = LocalContext.current
        val cover = remember { Pictures.paint(context, Pictures.url(Art.POSTER, 77, "Luz de tarde"), 560, 560).asImageBitmap() }
        NowPlayingContent(Playing("Luz de tarde", "Los Faros", cover, "Y la tarde se queda\ncon nosotros un poco más", playing = true))
    }
}
