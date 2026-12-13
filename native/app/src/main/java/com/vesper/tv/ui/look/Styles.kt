package com.vesper.tv.ui.look

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vesper.tv.R

/**
 * Manrope, Vesper Home's face (SIL Open Font License), from its variable font (weight 200 to 800): each weight a
 * style names is drawn as it is (640 for a row's title, 520 for a line of meta), clamped to the font's range.
 */
object Fonts {
    private val families = HashMap<Int, FontFamily>()

    @Synchronized
    fun family(weight: Int): FontFamily {
        val drawn = weight.coerceIn(200, 800)
        return families.getOrPut(drawn) {
            FontFamily(Font(R.font.manrope_variable, FontWeight(drawn),
                variationSettings = FontVariation.Settings(FontVariation.weight(drawn))))
        }
    }

    @Volatile
    private var sansFace: android.graphics.Typeface? = null

    /**
     * Manrope for pictures drawn with Android's canvas (the cards' mark): the variable font, its weight set on the paint
     * (Paint.fontVariationSettings).
     */
    fun sansTypeface(context: android.content.Context): android.graphics.Typeface =
        sansFace ?: context.resources.getFont(R.font.manrope_variable).also { sansFace = it }
}

internal fun manrope(size: Int, weight: Int, color: Color, line: Int? = null, tracking: Float = 0f,
                  tabular: Boolean = false) = TextStyle(
    fontFamily = Fonts.family(weight),
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line?.sp ?: TextUnit.Unspecified,
    letterSpacing = tracking.em,
    color = color,
    fontFeatureSettings = if (tabular) "tnum" else null,
    // CSS puts a line's extra height half above and half below the text
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    textMotion = MOVING,
)

/**
 * Every piece grows as it takes the focus (a graphics layer's scale), and text drawn for standing still snaps each glyph to
 * a whole pixel at each step of the zoom, so the letters jumped about one by one (the household, 13 December 2026): drawn
 * for motion (no hinting, glyphs at subpixel places, scaled linearly) they grow together, as one picture.
 */
internal val MOVING = TextMotion.Animated

/** The boards' text styles (docs/redesign/vesper.css), in a [Look]'s colours. */
class Styles(look: Look) {
    /** A row's title (.rt) and its quiet note (.rt small). */
    val rowTitle = manrope(30, 640, look.text, line = 36, tracking = -0.012f)
    val rowNote = manrope(20, 500, look.quiet, line = 36)
    /** The hero's plot (.body). */
    val body = manrope(24, 420, look.body, line = 34)
    /** The hero's line of facts (.meta) and its strong parts (.meta b, .star). */
    val meta = manrope(21, 520, look.meta, line = 28, tabular = true)
    val metaStrong = manrope(21, 600, look.text, line = 28, tabular = true)
    /**
     * A card's name where it is written under it (CardShape), nothing under the sofa's 20 px (look.md 2; the user,
     * 9 December 2026: names and lines read from the sofa as Buscar's).
     */
    val cardName = manrope(20, 600, look.text, line = 24)
    /** Why a title is in the hero ("Porque te gustó…"). */
    val reason = manrope(22, 600, look.text, line = 30)
    /** The title when it has no logo (.h-l). */
    val title = manrope(60, 720, look.text, line = 66, tracking = -0.025f)
    /** A section's heading (.h-m: Tipografia's Sección, 40/48), Ajustes' panel names. */
    val section = manrope(40, 680, look.text, line = 48, tracking = -0.015f)
    /** The clock at 36, Kodyfin's size: the boards' 28 read too small across the room (the user, 8 December 2026). */
    val clock = manrope(36, 600, look.text, line = 48, tabular = true)
    val button = manrope(24, 620, look.text)
    val pill = manrope(20, 600, look.text)
    /** A small framed label (an age rating, 4K HDR: [Badge]), at the sofa's 20 px. */
    val badge = manrope(20, 650, look.body, tracking = 0.02f)
    val notice = manrope(22, 600, look.text, line = 30)

    /** A page's kind over its logo (.eye: "Película", "Serie · 2 temporadas"), written in capitals at 20 px. */
    val eyebrow = manrope(20, 650, look.meta, line = 26, tracking = 0.12f)
    /** A page's credits line (Pelicula: 20 px .meta). */
    val credits = manrope(20, 520, look.meta, line = 28)
    /** Under an episode's still: its number and name, at a card's name's size. */
    val episodeTitle = manrope(20, 640, look.text, line = 26)
    /** A choice dialog's title and what it decides (AjustesDetalle: 700 34/42, 500 20/28). */
    val dialogTitle = manrope(34, 700, look.text, line = 42)
    val dialogSub = manrope(20, 500, look.meta, line = 28)
    /** A row of Mis servicios (.svc b). */
    val serviceName = manrope(22, 620, look.text, line = 26)

    /** On artwork with its dark shade, the same in every mode: a chip's word, a service's letter, at 20 px. */
    val chip = manrope(20, 650, Look.Dark.text, tracking = 0.06f)
    val cardTitle = manrope(26, 720, Look.Dark.text, line = 30, tracking = -0.01f)
}

/**
 * The player's text, the same in every mode as it lies on the video (docs/redesign: Reproductor, ReproductorPausa,
 * ReproductorAudio), at the sofa's sizes (native/docs/look.md §2: nothing under 20 px; a card's rows at Vesper Home's
 * settings rows' 24, their lines at 20 and their values at 21, a card's title at 32).
 */
object PlayerStyles {
    /** The top line: how it plays, and when it ends beside the clock (.ptime at 520). */
    val status = manrope(22, 600, Look.Dark.body, line = 30)
    val clock = manrope(22, 520, Look.Dark.body, line = 28, tabular = true)
    /** Under the logo: "T1 · E5 · Espectros de los difuntos". */
    val episode = manrope(26, 600, Look.Dark.text, line = 32)
    /** The name where the title has no logo. */
    val name = manrope(48, 720, Look.Dark.text, line = 56, tracking = -0.02f)
    /** Under the seek bar (.ptime): where it is, and what is left. */
    val time = manrope(22, 600, Look.Dark.text, line = 28, tabular = true)
    val timeLeft = manrope(22, 600, Look.Dark.body, line = 28, tabular = true)
    val pill = manrope(21, 600, Look.Dark.text)
    // The pause screen
    val meta = manrope(21, 520, Look.Dark.meta, line = 28, tabular = true)
    val metaStrong = manrope(21, 600, Look.Dark.text, line = 28, tabular = true)
    val plot = manrope(25, 420, Look.Dark.body, line = 37)
    val progress = manrope(21, 560, Look.Dark.text, tabular = true)
    val ends = manrope(21, 520, Look.Dark.meta, line = 28, tabular = true)
    val hint = manrope(20, 520, Look.Dark.quiet, line = 26)
    // A card over the video (Vesper Home's settings pane: its title, a row's name, its line and its value)
    val panelTitle = manrope(32, 700, Look.Dark.text, line = 40, tracking = -0.015f)
    val row = manrope(24, 500, Look.Dark.text)
    /** The choice in use: its tick says it, and its name a little bolder. */
    val rowOn = manrope(24, 650, Look.Dark.text)
    val rowNote = manrope(20, 500, Look.Dark.meta)
    /** Over a panel, top left: what plays, and that it waits. */
    val playing = manrope(24, 600, Look.Dark.text, line = 30)
    val playingNote = manrope(20, 520, Look.Dark.body, line = 26)
    /** Saltar intro's note and the bar's part names. */
    val skipNote = manrope(21, 520, Look.Dark.body, tabular = true)
    val segmentLabel = manrope(20, 650, Look.Dark.body, tracking = 0.1f)
    /** The next episode's card (ReproductorSiguiente). */
    val cardTitle = manrope(26, 640, Look.Dark.text, line = 32)
    val cardMeta = manrope(20, 520, Look.Dark.meta, line = 26)
    /** Episodios' rows (.erow b and span). */
    val episodeRow = manrope(24, 620, Look.Dark.text, line = 30)
    val episodeNote = manrope(20, 500, Look.Dark.meta, line = 26, tabular = true)
    /** Info: the plot, a row's value (.rowx .v), who directed it and the age rating. */
    val infoPlot = manrope(23, 420, Look.Dark.body, line = 33)
    val rowValue = manrope(21, 500, Look.Dark.meta, tabular = true)
    val director = manrope(22, 560, Look.Dark.text, line = 30)
    val badge = manrope(20, 650, Look.Dark.body, tracking = 0.02f)
    /** A line at a panel's foot (Reparto's: what OK on someone does to the video). */
    val panelNote = manrope(21, 500, Look.Dark.meta, line = 28)
    /** ¿Quién es este? (QuienEsEste): the line under its title, and a character's name. */
    val xraySub = manrope(20, 500, Look.Dark.meta, line = 26)
    val xrayName = manrope(25, 620, Look.Dark.text, line = 30)
    /** Ponme al día (PonmeAlDia): the line under the logo, its paragraphs and the note at its foot. */
    val recapLine = manrope(22, 560, Look.Dark.meta, line = 28)
    val recapText = manrope(26, 420, Look.Dark.recap, line = 38)
    val recapNote = manrope(20, 500, Look.Dark.quiet, line = 26)
    /**
     * The end panel (ReproductorFinal): its question, a rating's name (the focused one's bolder), the line under them and
     * the cards' lines.
     */
    val endQuestion = manrope(26, 620, Look.Dark.text, line = 32)
    val endLabel = manrope(20, 560, Look.Dark.body, line = 24)
    val endLabelOn = manrope(20, 640, Look.Dark.text, line = 24)
    val endNote = manrope(20, 500, Look.Dark.quiet, line = 26)
    val endCaption = manrope(20, 520, Look.Dark.meta, line = 26, tabular = true)
}

val LocalStyles = staticCompositionLocalOf { Styles(Look(Theme.MONO)) }
