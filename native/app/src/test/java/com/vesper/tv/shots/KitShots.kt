package com.vesper.tv.shots

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.vesper.tv.ui.look.ActionPillFace
import com.vesper.tv.ui.look.AppsTileArt
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.CardShape
import com.vesper.tv.ui.look.ChoiceValue
import com.vesper.tv.ui.look.ContinueCardFace
import com.vesper.tv.ui.look.CreditPillFace
import com.vesper.tv.ui.look.DockCaption
import com.vesper.tv.ui.look.DockRule
import com.vesper.tv.ui.look.DockTileFace
import com.vesper.tv.ui.look.FilterChipFace
import com.vesper.tv.ui.look.Hairline
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.KeyHint
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.OptionChipFace
import com.vesper.tv.ui.look.POSTER_CARD_H
import com.vesper.tv.ui.look.PosterCardFace
import com.vesper.tv.ui.look.RowHeading
import com.vesper.tv.ui.look.ScoreBox
import com.vesper.tv.ui.look.SectionHeading
import com.vesper.tv.ui.look.SettingRowFace
import com.vesper.tv.ui.look.SpotButtonFace
import com.vesper.tv.ui.look.SpotDots
import com.vesper.tv.ui.look.Theme
import com.vesper.tv.ui.look.ThemeSwatchFace
import com.vesper.tv.ui.look.TitleCardFace
import com.vesper.tv.ui.look.Toggle
import com.vesper.tv.ui.look.glass

/**
 * Vesper Home's pieces (ui/look/Cinema.kt) on one board, over an invented title's artwork: each at rest and focused side
 * by side, to set beside Vesper Home's own screenshots before the screens take them.
 */
@Composable
internal fun KitBoard() {
    UnderArt()
    ArtUnder(.30f)
    val accent = LocalLook.current.accent
    Row(Modifier.fillMaxSize().padding(start = 64.dp, top = 56.dp, end = 64.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Column(Modifier.width(1040.dp), verticalArrangement = Arrangement.spacedBy(34.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Caps("Nuevo en tu Jellyfin", 20, accent, shadow = true)
                SpotButtonFace("Más info", Icons.info, 0f)
                SpotButtonFace("Más info", Icons.info, 1f)
                SpotDots(5, 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                ActionPillFace("Reproducir", Icons.play, primary = true, p = 0f)
                ActionPillFace("Reproducir", Icons.play, primary = true, p = 1f)
                ActionPillFace("Tráiler", null, primary = false, p = 0f)
                CreditPillFace("Dirige Lucía Prado", 0f)
                CreditPillFace("Dirige Lucía Prado", 1f)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                FilterChipFace("Todo (24)", active = true, p = 0f)
                FilterChipFace("Películas (12)", active = false, p = 0f)
                FilterChipFace("Series (8)", active = false, p = 1f)
                ScoreBox("7.8", "1.204 votos")
                KeyHint("→ Editar · Atrás Cerrar")
            }
            RowHeading("Seguir viendo", "2 de 5", Modifier.padding(start = 0.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                ContinueCardFace("La casa del faro", "T2:E5 · Cuarto oscuro", .4f, 0f) { Art(Art.CARD, 3) }
                ContinueCardFace("Bruma", "Quedan 1 h 12 min", .7f, 1f) { Art(Art.CARD, 5) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TitleCardFace("Altamar · 2024", 0f, 0f) { Art(Art.CARD, 8) }
                TitleCardFace("Altamar · 2024", .35f, 1f) { Art(Art.CARD, 9) }
                // The poster at half its size: with its words it is 506 high, and the dock comes under this row
                Half(CardShape.POSTER.w, POSTER_CARD_H) { PosterCardFace("Bruma", "2023 · ★ 7,4", 0f) { Art(Art.POSTER, 2) } }
                Half(CardShape.POSTER.w, POSTER_CARD_H) { PosterCardFace("Altamar", "2024 · ★ 8,1", 1f) { Art(Art.POSTER, 4) } }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.glass(40.dp).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DockTileFace(0f) { Art(Art.SERVICE, 1) }
                    DockTileFace(1f) { Art(Art.SERVICE, 2) }
                    DockTileFace(0f) { Art(Art.SERVICE, 3) }
                    DockRule()
                    DockTileFace(0f) { AppsTileArt() }
                }
                DockCaption("Netflix  ·  ↓ Seguir viendo", strong = true, modifier = Modifier.padding(top = 16.dp))
            }
        }
        Column(Modifier.fillMaxWidth().glass(36.dp).padding(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeading("Tema", "Mono")
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ThemeSwatchFace(Theme.MONO, selected = true, p = 0f, modifier = Modifier.weight(1f))
                ThemeSwatchFace(Theme.EMBER, selected = false, p = 1f, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ThemeSwatchFace(Theme.AURORA, selected = false, p = 0f, modifier = Modifier.weight(1f))
                ThemeSwatchFace(Theme.GILDED, selected = true, p = 1f, modifier = Modifier.weight(1f))
            }
            SectionHeading("Tamaño de los subtítulos", "Grande", Modifier.padding(top = 18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                OptionChipFace("Pequeño", selected = false, p = 0f, modifier = Modifier.weight(1f))
                OptionChipFace("Grande", selected = true, p = 0f, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                OptionChipFace("Enorme", selected = false, p = 1f, modifier = Modifier.weight(1f))
                OptionChipFace("Grande", selected = true, p = 1f, modifier = Modifier.weight(1f))
            }
            SectionHeading("Inicio", null, Modifier.padding(top = 18.dp))
            SettingRowFace("Menos animaciones", 1f) { Toggle(true) }
            SettingRowFace("Tono de noche", 0f) { Toggle(false) }
            SettingRowFace("Cambiar de título cada", 1f) { p -> ChoiceValue("12 s", p) }
            SettingRowFace("Idioma del audio", 0f) { p -> ChoiceValue("Original", p) }
            Hairline(Modifier.padding(vertical = 8.dp))
            KeyHint("‹ › Cambiar · Atrás Categorías")
        }
    }
}

/** A piece drawn at half its size (its focus's ring too), taking half its room. */
@Composable
private fun Half(w: Int, h: Int, content: @Composable () -> Unit) {
    Box(Modifier.layout { measurable, _ ->
        val piece = measurable.measure(Constraints.fixed(w.dp.roundToPx(), h.dp.roundToPx()))
        layout(piece.width / 2, piece.height / 2) {
            piece.placeWithLayer(0, 0) {
                scaleX = .5f
                scaleY = .5f
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }) { content() }
}

/** An invented picture filling its card, as Coil would draw it. */
@Composable
private fun BoxScope.Art(art: Art, seed: Int) {
    val context = LocalContext.current
    val bitmap = remember(art, seed) { Pictures.paint(context, Pictures.url(art, seed), art.w, art.h).asImageBitmap() }
    Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
}

