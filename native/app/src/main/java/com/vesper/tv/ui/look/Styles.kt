package com.vesper.tv.ui.look

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vesper.tv.R

/**
 * Inter, the boards' face, from its variable font (weight 100 to 900, optical size 14 to 32): each weight
 * the boards name is drawn as it is (640 for a row's title, 520 for a line of meta), and the optical
 * size follows the text's size as a browser's font-optical-sizing does, in four steps so the TV keeps
 * few typefaces.
 */
object Inter {
    private val families = HashMap<Pair<Int, Float>, FontFamily>()

    @Synchronized
    fun family(weight: Int, size: Float): FontFamily {
        val optical = when {
            size <= 17f -> 16f
            size <= 21f -> 20f
            size <= 26f -> 24f
            else -> 32f
        }
        return families.getOrPut(weight to optical) {
            FontFamily(Font(R.font.inter_variable, FontWeight(weight),
                variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("opsz", optical))))
        }
    }

    /** The library's mark, a V in Instrument Serif (docs/redesign: .vm). */
    val serif = FontFamily(Font(R.font.instrument_serif))

    @Volatile
    private var serifFace: android.graphics.Typeface? = null

    /** Instrument Serif for pictures drawn with Android's canvas (the cards' mark). */
    fun serifTypeface(context: android.content.Context): android.graphics.Typeface =
        serifFace ?: context.resources.getFont(R.font.instrument_serif).also { serifFace = it }
}

private fun inter(size: Int, weight: Int, color: Color, line: Int? = null, tracking: Float = 0f,
                  tabular: Boolean = false) = TextStyle(
    fontFamily = Inter.family(weight, size.toFloat()),
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line?.sp ?: TextUnit.Unspecified,
    letterSpacing = tracking.em,
    color = color,
    fontFeatureSettings = if (tabular) "tnum" else null,
    // CSS puts a line's extra height half above and half below the text
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** The boards' text styles (docs/redesign/vesper.css), in a [Look]'s colours. */
class Styles(look: Look) {
    /** A row's title (.rt) and its quiet note (.rt small). */
    val rowTitle = inter(30, 640, look.text, line = 36, tracking = -0.012f)
    val rowNote = inter(20, 500, look.quiet, line = 36)
    /** A row of less weight on its page (docs/redesign: Persona's También en su carrera, 26 px). */
    val rowTitleSmall = inter(26, 640, look.text, line = 36, tracking = -0.012f)
    /** A sheet's title (docs/redesign: PersonaFicha, 44/52). */
    val sheetTitle = inter(44, 720, look.text, line = 52, tracking = -0.02f)
    /** What a sheet's button does, under it (PersonaFicha: 19/27). */
    val sheetNote = inter(19, 500, look.meta, line = 27)
    /** Whose data a sheet shows ("Datos de TMDb", 18/24). */
    val source = inter(18, 500, look.quiet, line = 24)
    /** The hero's plot (.body). */
    val body = inter(24, 420, look.body, line = 34)
    /** The hero's line of facts (.meta) and its strong parts (.meta b, .star). */
    val meta = inter(21, 520, look.meta, line = 28, tabular = true)
    val metaStrong = inter(21, 600, look.text, line = 28, tabular = true)
    /** Under a card (.cap) and its bold part. */
    val caption = inter(19, 520, look.meta, line = 24, tabular = true)
    val captionStrong = inter(19, 600, look.text, line = 24, tabular = true)
    /** Why a title is in the hero ("Porque te gustó…"). */
    val reason = inter(22, 600, look.text, line = 30)
    /** The title when it has no logo (.h-l). */
    val title = inter(60, 720, look.text, line = 66, tracking = -0.025f)
    val clock = inter(28, 600, look.text, line = 40, tabular = true)
    val button = inter(24, 620, look.text)
    val pill = inter(20, 600, look.text)
    val rail = inter(24, 600, look.text)
    val badge = inter(16, 650, look.body, tracking = 0.02f)
    val notice = inter(22, 600, look.text, line = 30)
    /** Top 10's place over the hero's logo (.rankline) and its figure in a disc (.rankline b). */
    val rankLine = inter(18, 650, look.text, tracking = 0.04f)
    val rankFigure = inter(14, 800, look.ink)

    /** A page's kind over its logo (.eye: "Película", "Serie · 2 temporadas"), written in capitals. */
    val eyebrow = inter(17, 650, look.meta, line = 22, tracking = 0.12f)
    /** A page's credits line (Pelicula: 20 px .meta) and its names (.meta b). */
    val credits = inter(20, 520, look.meta, line = 28)
    val creditsStrong = inter(20, 520, look.body, line = 28)
    /** Under a person's photo: the name and the part. */
    val castName = inter(20, 600, look.text, line = 24)
    val castRole = inter(18, 500, look.meta, line = 24)
    /** Under an episode's still: its number and name, brighter with the focus. */
    val episodeTitle = inter(21, 640, look.text, line = 26)
    val episodeTitleQuiet = inter(21, 600, look.body, line = 26)
    // A person's page (docs/redesign: Persona)
    val bio = inter(22, 420, look.body, line = 31)
    val metaBody = inter(21, 520, look.body, line = 28, tabular = true)
    val knownFor = inter(21, 620, look.text, line = 28)
    /** A row of Mis servicios (.svc b, .svc small). */
    val serviceName = inter(22, 620, look.text, line = 26)
    val serviceNote = inter(18, 500, look.meta, line = 22)

    /** On artwork with its dark shade: the same in every mode. */
    val chip = inter(15, 650, Look.Dark.text, tracking = 0.06f)
    /** A chip on a small poster (Persona's Próximamente, 12 px). */
    val chipSmall = inter(12, 650, Look.Dark.text, tracking = 0.06f)
    val cardTitle = inter(26, 720, Look.Dark.text, line = 30, tracking = -0.01f)
    val markV = TextStyle(fontFamily = Inter.serif, fontSize = 27.sp, color = Look.Dark.text)
}

val LocalStyles = staticCompositionLocalOf { Styles(Look(Mode.OSCURO, Accent.MENTA)) }
