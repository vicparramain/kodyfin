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

    /** Instrument Serif: Vesper's name alone (docs/redesign: Marca's rule), and the library's V (.vm). */
    val serif = FontFamily(Font(R.font.instrument_serif))

    @Volatile
    private var serifFace: android.graphics.Typeface? = null

    /** Instrument Serif for pictures drawn with Android's canvas (the cards' mark). */
    fun serifTypeface(context: android.content.Context): android.graphics.Typeface =
        serifFace ?: context.resources.getFont(R.font.instrument_serif).also { serifFace = it }
}

internal fun inter(size: Int, weight: Int, color: Color, line: Int? = null, tracking: Float = 0f,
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
    /**
     * What is written under any card (CardShape): its name at 20 and its lines at 19, the type scale's, nothing under 17
     * (the user, 9 December 2026: names and lines read from the sofa as Buscar's).
     */
    val cardName = inter(20, 600, look.text, line = 24)
    val cardLine = inter(19, 520, look.meta, line = 24, tabular = true)
    /** Why a title is in the hero ("Porque te gustó…"). */
    val reason = inter(22, 600, look.text, line = 30)
    /** The title when it has no logo (.h-l). */
    val title = inter(60, 720, look.text, line = 66, tracking = -0.025f)
    /** A section's heading (.h-m: Tipografia's Sección, 40/48), Ajustes' panel names. */
    val section = inter(40, 680, look.text, line = 48, tracking = -0.015f)
    /** The clock at 36, Kodyfin's size: the boards' 28 read too small across the room (the user, 8 December 2026). */
    val clock = inter(36, 600, look.text, line = 48, tabular = true)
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
    /** Under a person's photo: the name and the part, a card's name and line. */
    val castName = cardName
    val castRole = inter(19, 500, look.meta, line = 24)
    /** Under an episode's still: its number and name, brighter with the focus, at a card's name's size. */
    val episodeTitle = inter(20, 640, look.text, line = 26)
    val episodeTitleQuiet = inter(20, 600, look.body, line = 26)
    // A person's page (docs/redesign: Persona)
    val bio = inter(22, 420, look.body, line = 31)
    val metaBody = inter(21, 520, look.body, line = 28, tabular = true)
    val knownFor = inter(21, 620, look.text, line = 28)
    /** A row of a settings list (.srow, 600 23 px) and the value at its right (500, meta). */
    val settingsRow = inter(23, 600, look.text)
    val settingsValue = inter(23, 500, look.meta)
    /** A choice dialog's title and what it decides (AjustesDetalle: 700 34/42, 500 20/28). */
    val dialogTitle = inter(34, 700, look.text, line = 42)
    val dialogSub = inter(20, 500, look.meta, line = 28)
    /** A row of Mis servicios (.svc b, .svc small). */
    val serviceName = inter(22, 620, look.text, line = 26)
    val serviceNote = inter(18, 500, look.meta, line = 22)

    /** On artwork with its dark shade: the same in every mode. */
    val chip = inter(15, 650, Look.Dark.text, tracking = 0.06f)
    /** A chip on a small poster (Persona's Próximamente, 12 px). */
    val chipSmall = inter(12, 650, Look.Dark.text, tracking = 0.06f)
    val cardTitle = inter(26, 720, Look.Dark.text, line = 30, tracking = -0.01f)
    /** How many titles a tile holds, under its name (Bibliotecas, Explorar por género). */
    val tileNote = inter(19, 560, Look.Dark.body, line = 24, tabular = true)
}

/**
 * The player's text, the same in every mode as it lies on the video (docs/redesign: Reproductor,
 * ReproductorPausa, ReproductorAudio).
 */
object PlayerStyles {
    /** The top line: how it plays, and when it ends beside the clock (.ptime at 520). */
    val status = inter(22, 600, Look.Dark.body, line = 30)
    val clock = inter(22, 520, Look.Dark.body, line = 28, tabular = true)
    /** Under the logo: "T1 · E5 · Espectros de los difuntos". */
    val episode = inter(26, 600, Look.Dark.text, line = 32)
    /** The name where the title has no logo. */
    val name = inter(48, 720, Look.Dark.text, line = 56, tracking = -0.02f)
    /** Under the seek bar (.ptime): where it is, and what is left. */
    val time = inter(22, 600, Look.Dark.text, line = 28, tabular = true)
    val timeLeft = inter(22, 600, Look.Dark.body, line = 28, tabular = true)
    val pill = inter(21, 600, Look.Dark.text)
    // The pause screen
    val eyebrow = inter(17, 650, Look.Dark.body, line = 22, tracking = 0.12f)
    val meta = inter(21, 520, Look.Dark.meta, line = 28, tabular = true)
    val metaStrong = inter(21, 600, Look.Dark.text, line = 28, tabular = true)
    val plot = inter(25, 420, Look.Dark.body, line = 37)
    val progress = inter(21, 560, Look.Dark.text, tabular = true)
    val ends = inter(21, 520, Look.Dark.meta, line = 28, tabular = true)
    val hint = inter(19, 520, Look.Dark.quiet, line = 24)
    // A side panel (.side h2, .phead, .rowx and its small line and value)
    val panelTitle = inter(38, 700, Look.Dark.text, line = 46, tracking = -0.015f)
    val head = inter(16, 650, Look.Dark.meta, line = 20, tracking = 0.12f)
    val row = inter(22, 560, Look.Dark.text)
    /** The choice in use: its tick says it, and its name a little bolder. */
    val rowOn = inter(22, 660, Look.Dark.text)
    val rowNote = inter(17, 500, Look.Dark.meta)
    /** Over a panel, top left: what plays, and that it waits. */
    val playing = inter(24, 600, Look.Dark.text, line = 30)
    val playingNote = inter(20, 520, Look.Dark.body, line = 26)
    /** Saltar intro's note, the large buttons (.pbtn, the card's at 22 px) and the bar's part names. */
    val skipNote = inter(21, 520, Look.Dark.body, tabular = true)
    val button24 = inter(24, 640, Look.Dark.text)
    val button22 = inter(22, 640, Look.Dark.text)
    val segmentLabel = inter(15, 650, Look.Dark.body, tracking = 0.1f)
    /** The next episode's card (ReproductorSiguiente), and the credits' line over the video (.eye). */
    val cardEyebrow = inter(16, 650, Look.Dark.body, line = 20, tracking = 0.12f, tabular = true)
    val cardTitle = inter(26, 640, Look.Dark.text, line = 32)
    val cardMeta = inter(20, 520, Look.Dark.meta, line = 26)
    val creditsEyebrow = inter(17, 650, Look.Dark.quiet, line = 22, tracking = 0.12f)
    /** Episodios' rows (.erow b and span). */
    val episodeRow = inter(22, 620, Look.Dark.text, line = 28)
    val episodeNote = inter(18, 500, Look.Dark.meta, line = 24, tabular = true)
    /** Info: the plot, a row's value (.rowx .v), who directed it and the age rating. */
    val infoPlot = inter(23, 420, Look.Dark.body, line = 33)
    val rowValue = inter(19, 500, Look.Dark.meta, tabular = true)
    val director = inter(22, 560, Look.Dark.text, line = 30)
    val badge = inter(16, 650, Look.Dark.body, tracking = 0.02f)
    /** A line at a panel's foot (Reparto's: what OK on someone does to the video). */
    val panelNote = inter(19, 500, Look.Dark.meta, line = 26)
    /** Ponme al día (PonmeAlDia): its eyebrow, the line under the logo, its paragraphs and the note at its foot. */
    /** ¿Quién es este? (QuienEsEste): the line under its title, and a character's name. */
    val xraySub = inter(20, 500, Look.Dark.meta, line = 26)
    val xrayName = inter(25, 620, Look.Dark.text, line = 30)
    val recapEyebrow = inter(17, 650, Look.Dark.body, line = 22, tracking = 0.12f)
    val recapLine = inter(22, 560, Look.Dark.meta, line = 28)
    val recapText = inter(26, 420, Look.Dark.recap, line = 38)
    val recapNote = inter(18, 500, Look.Dark.quiet, line = 26)
    /**
     * The end panel (ReproductorFinal): its eyebrow, its question, a rating's name (the focused one's as .pbtn.f's),
     * the line under them and the hint, Más como esta and the cards' lines.
     */
    val endEyebrow = inter(17, 650, Look.Dark.meta, line = 22, tracking = 0.12f)
    val endQuestion = inter(26, 620, Look.Dark.text, line = 32)
    val endLabel = inter(19, 560, Look.Dark.body, line = 19)
    val endLabelOn = inter(19, 640, Look.Dark.text, line = 19)
    val endNote = inter(18, 500, Look.Dark.quiet, line = 24)
    val endRow = inter(28, 640, Look.Dark.text, line = 34)
    val endCaption = inter(19, 520, Look.Dark.meta, line = 24, tabular = true)
}

val LocalStyles = staticCompositionLocalOf { Styles(Look(Mode.OSCURO, Accent.MENTA)) }
