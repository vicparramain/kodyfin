package com.vesper.tv.ui.look

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** Vesper's three modes (docs/redesign: Modos), each a table of the page's colours. */
enum class Mode(
    val ground: Long, val surface: Long, val panel: Long, val text: Long, val body: Long, val meta: Long,
    val quiet: Long, val line: Long, val ink: Long, val fill: Long, val hair: Long, val on: Long,
    /** The lift under a focused card: its two shadows' colours (docs/redesign: --lift). */
    val liftFar: Long, val liftNear: Long,
) {
    OSCURO(0xFF0A0B0E, 0xFF15171C, 0xFF0F1115, 0xFFF4F5F7, 0xFFC9CCD3, 0xFFA3A7B0, 0xFF8A8F99, 0xFF2E323B,
        0xFF0A0B0E, 0xFFF4F5F7, 0x1AFFFFFF, 0x24FFFFFF, 0xC7000000, 0x80000000),
    NEGRO(0xFF000000, 0xFF131418, 0xFF0A0B0D, 0xFFF4F5F7, 0xFFC9CCD3, 0xFFA3A7B0, 0xFF8A8F99, 0xFF2B2F37,
        0xFF000000, 0xFFF4F5F7, 0x1FFFFFFF, 0x26FFFFFF, 0xE6000000, 0x99000000),
    CLARO(0xFFEDEFF3, 0xFFFFFFFF, 0xFFF7F8FA, 0xFF111318, 0xFF353B45, 0xFF4C525E, 0xFF58606C, 0xFFC8CDD5,
        0xFFFFFFFF, 0xFF111318, 0x1F111318, 0x14111318, 0x80111318, 0x2E111318),
}

/** The eight accents: the dark modes' colour and Claro's darker one, which keeps its contrast on white. */
enum class Accent(val dark: Long, val light: Long) {
    MENTA(0xFF5EE6B8, 0xFF0B9772),
    AZUL(0xFF6CB6FF, 0xFF3F89CF),
    LAVANDA(0xFFB49CFF, 0xFF8E75D4),
    AMBAR(0xFFFFC15C, 0xFFB17A04),
    CORAL(0xFFFF8A70, 0xFFD4634B),
    ROSA(0xFFFF8AC8, 0xFFCE5E9B),
    LIMA(0xFFB6E35A, 0xFF6D9100),
    NEUTRO(0xFFD8DCE3, 0xFF3B4049),
}

/**
 * One mode with one accent: every colour a screen draws comes from here, never a literal (Kodyfin's
 * rule, kept). [accent] is the page's; [accentOnArt] stays the dark modes' in every mode, as what lies
 * on artwork (a card's progress, a chip) sits on its dark shade.
 */
class Look(val mode: Mode, val accentName: Accent) {
    val ground = Color(mode.ground)
    val surface = Color(mode.surface)
    val panel = Color(mode.panel)
    val text = Color(mode.text)
    val body = Color(mode.body)
    val meta = Color(mode.meta)
    val quiet = Color(mode.quiet)
    val line = Color(mode.line)
    val ink = Color(mode.ink)
    val fill = Color(mode.fill)
    val hair = Color(mode.hair)
    val on = Color(mode.on)
    val liftFar = Color(mode.liftFar)
    val liftNear = Color(mode.liftNear)
    val light = mode == Mode.CLARO
    val accent = Color(if (light) accentName.light else accentName.dark)
    val accentOnArt = Color(accentName.dark)
    /** A streak's flame (Tu resumen's Racha): amber whatever the accent, Claro's darker one on its light ground. */
    val flame = Color(if (light) Accent.AMBAR.light else Accent.AMBAR.dark)

    /** Glass where nothing is blurred behind it: a tint with a light top edge (docs/redesign: .glass). */
    val glassTint = if (light) Color(0xD9FFFFFF) else if (mode == Mode.NEGRO) Color(0xA308090C) else Color(0x8F12141A)
    val glassSheenTop = if (light) Color(0x00FFFFFF) else Color(0x1FFFFFFF)
    val glassSheenBottom = if (light) Color(0x00FFFFFF) else Color(0x08FFFFFF)
    val glassEdge = if (light) Color(0x1C111318) else Color(0x12FFFFFF)
    val glassTopLine = if (light) Color(0xFFFFFFFF) else Color(0x3DFFFFFF)
    /**
     * The clock's capsule's tint: the glass denser, as it lies on whatever artwork a screen has under its top right (the
     * household lost the clock over bright ones, 9 December 2026): the board's top of 80 % over a bright picture
     * (Cristal: "Tinte 56–80 % según el brillo de debajo"), Claro's white at 90 % (its 74–90 %).
     */
    val glassDense = if (light) Color(0xE6FFFFFF) else if (mode == Mode.NEGRO) Color(0xCC08090C) else Color(0xC712141A)

    /**
     * Vesper's own colours (docs/redesign: Marca, "Colores de la marca (no son los acentos)"), the same in every mode:
     * the evening sky of its icon, banner and splash, Noche to Horizonte (native/tools/brand.py draws them; the splash's
     * Noche is res/values/colors.xml's brand_night); the evening star beside the name, its glow and the warm light low
     * on the horizon; and the star on Claro's light ground, a darker amber without glow (Marca's light sample).
     */
    object Brand {
        val night = Color(0xFF0C1028)
        val indigo = Color(0xFF26214F)
        val mauve = Color(0xFF6A3F78)
        val horizon = Color(0xFFE08C58)
        val star = Color(0xFFFFE3B0)
        val starGlow = Color(0xFFFFD696)
        val horizonGlow = Color(0xFFFFC478)
        val starOnLight = Color(0xFFB17A04)
    }

    /**
     * The library's mark on its titles, La V en lo tuyo (docs/redesign: .vm): dark glass (rgba(12,13,18,.58)) under a
     * sheen (.22 to .04), its light top edge (.32) and rim (.12), its shadow (.4) and the white V. The same in every
     * mode, as it lies on artwork; its star is the accent's ([Look.accentOnArt]).
     */
    object Mark {
        val ground = Color(0x940C0D12)
        val sheenTop = Color(0x38FFFFFF)
        val sheenBottom = Color(0x0AFFFFFF)
        val topLine = Color(0x52FFFFFF)
        val rim = Color(0x1FFFFFFF)
        val shadow = Color(0x66000000)
        val letter = Color(0xFFFFFFFF)
        /** A watched title's disc (.seen: rgba(10,11,14,.66) inside a rim of .18) and its white tick. */
        val seen = Color(0xA80A0B0E)
        val seenRim = Color(0x2EFFFFFF)
        val seenTick = Color(0xFFFFFFFF)
    }

    /** Text and marks over artwork with its dark scrim: dark in every mode. */
    object Dark {
        val text = Color(0xFFF4F5F7)
        val body = Color(0xFFC9CCD3)
        val meta = Color(0xFFA3A7B0)
        val shade = Color(0xC706070A)
        val chip = Color(0x9E0A0B0E)
        val chipEdge = Color(0x24FFFFFF)
        val track = Color(0x47FFFFFF)
        val quiet = Color(0xFF8A8F99)
        /** A focused control's ink on its light fill (.ppill.f, .rowx.f) and its small line (.rowx.f small). */
        val ink = Color(0xFF0A0B0E)
        val inkNote = Color(0xFF4A4F59)
        /** Ponme al día's paragraphs (PonmeAlDia: #E6E8EC). */
        val recap = Color(0xFFE6E8EC)
    }

    /**
     * The player's layers over the video, the same in every mode (docs/redesign: Reproductor's .osdt and
     * .osdb, .tint-s, .seek; ReproductorPausa's dim; ReproductorAudio's .paneldim and .side).
     */
    object Player {
        val topShade = Color(0x9E000000)
        val bottomShade = Color(0xCC000000)
        val bottomMid = Color(0x8C000000)
        val tintTop = Color(0xA82C2E36)
        val tintBottom = Color(0xB816171C)
        val tintRing = Color(0x14FFFFFF)
        val tintLight = Color(0x2EFFFFFF)
        val track = Color(0x3DFFFFFF)
        val tick = Color(0x99FFFFFF)
        val segment = Color(0x8CFFFFFF)
        val focusShadow = Color(0x99000000)
        /** A focused large button's shadow (.pbtn.f). */
        val buttonShadow = Color(0xB3000000)
        val knobShadow = Color(0x80000000)
        /** The next episode's card (.tint): its gradient, light top edge, rim and shadow. */
        val cardTop = Color(0xD624262E)
        val cardBottom = Color(0xE0101116)
        val cardLight = Color(0x29FFFFFF)
        val cardRing = Color(0x12FFFFFF)
        /** The pause screen's dim, from the left: .86, .74, .40, .30. */
        val pause = listOf(Color(0xDB050608), Color(0xBD050608), Color(0x66050608), Color(0x4D050608))
        /** Under a side panel, from the left: .30, .62, .70. */
        val panelDim = listOf(Color(0x4D050608), Color(0x9E050608), Color(0xB3050608))
        /** The side panel's own ground, clear at its edge, and its hairline. */
        val side = listOf(Color(0x00101116), Color(0xDB101116), Color(0xEB101116))
        val sideLine = Color(0x1AFFFFFF)
        /** The age rating's rim over the video (ReproductorInfo's .badge). */
        val badgeRing = Color(0xFF5A5F69)
        /** The Temporizador's end: the picture fades to this black before playback stops. */
        val night = Color(0xFF000000)
        /** The pill whose panel is open (QuienEsEste): a veil of .16 inside a ring of .55. */
        val pillActive = Color(0x29FFFFFF)
        val pillActiveRing = Color(0x8CFFFFFF)
        /** Ponme al día's dim over the paused frame or the title's backdrop, from the left: .94, .90, .72. */
        val recapDim = listOf(Color(0xF0050608), Color(0xE6050608), Color(0xB8050608))
        /** The end panel's scrim over the credits (ReproductorFinal), from its top: clear, .92 at 38 %, .96 at the foot. */
        val endScrim = listOf(Color(0x000E0F14), Color(0xEB0E0F14), Color(0xF50E0F14))
    }

    /**
     * En directo's marks, the same in every mode as they lie on art or on the video (docs/redesign: Directo, Guia,
     * DirectoReproductor): the live chip and its red dot, a card's small line and big letters, the player's list.
     */
    object Live {
        /** The chip (.live): dark glass (.62) inside a light rim (.14), the dot (#FF5A5F) glowing. */
        val chip = Color(0x9E0A0B0E)
        val chipEdge = Color(0x24FFFFFF)
        val dot = Color(0xFFFF5A5F)
        /** Over a card's name (.chn small, white .78), and the big letters of a channel with no picture (.neutral b, .10). */
        val cardNote = Color(0xC7FFFFFF)
        val letters = Color(0x1AFFFFFF)
        /** The dark under a channel's logo where it has one (ServiceMark's ground). */
        val logoGround = Color(0xFF16181D)
        /** The rim of a card's corner mark (.slogo: white .22). */
        val markRing = Color(0x38FFFFFF)
        /** The player's list: its dim from the left (.90, .88 at 700, nothing at 820), its hairline, the playing row. */
        val listDim = listOf(Color(0xE6101116), Color(0xE0101116), Color(0x00101116))
        val listLine = Color(0x1AFFFFFF)
        val playingRow = Color(0x14FFFFFF)
        /** The strip's divider (border-top .10) and its progress track (.24). */
        val divider = Color(0x1AFFFFFF)
        val track = Color(0x3DFFFFFF)
        /**
         * The channels' tones where no picture is drawn (.neutral's radial gradients, .lg's linear ones): the light, the
         * middle and the dark stop. La 1's blue, 24h's red, the world's cyan, the weather's amber, nature's green,
         * animation's violet, cooking's coral and a pink.
         */
        val tones: List<List<Color>> = listOf(
            listOf(Color(0xFF3D6BFF), Color(0xFF16307E), Color(0xFF070C22)),
            listOf(Color(0xFFFF5A4E), Color(0xFF8A1E24), Color(0xFF1A0809)),
            listOf(Color(0xFF38C6F4), Color(0xFF0F5C85), Color(0xFF06141F)),
            listOf(Color(0xFFFFC15C), Color(0xFF9A5A12), Color(0xFF1E1206)),
            listOf(Color(0xFF4FB06B), Color(0xFF16452A), Color(0xFF07160D)),
            listOf(Color(0xFFB49CFF), Color(0xFF3B2A86), Color(0xFF0E0A22)),
            listOf(Color(0xFFFF8A70), Color(0xFF8A2E1A), Color(0xFF1C0A06)),
            listOf(Color(0xFFFF8AC8), Color(0xFF7E2A5A), Color(0xFF1A0712)),
        )

        fun tone(index: Int): List<Color> = tones[Math.floorMod(index, tones.size)]
    }

    /**
     * A title's own cover where it has no picture (MadeCoverArt), on a channel's tone in every mode: the shade at its foot
     * (black .60), its kind and year (white .78) and its name.
     */
    object Cover {
        val shade = Color(0x99000000)
        val line = Color(0xC7FFFFFF)
        val name = Color(0xFFFFFFFF)
    }

    /**
     * The subtitles (Ajustes › Reproducción › Aspecto de los subtítulos), the same in every mode as they lie on the video:
     * their two colours, the outline and the light shadow under it (Kodyfin's: Kodi's 40 %), Sombra's darker shadow, which
     * holds the letters alone, and Fondo's band.
     */
    object Subtitles {
        val white = Color(0xFFFFFFFF)
        val yellow = Color(0xFFFFE14D)
        val edge = Color(0xFF000000)
        val shadow = Color(0x66000000)
        val shadowDark = Color(0xD9000000)
        val band = Color(0xB3000000)
    }

    /** Aspecto de los subtítulos' still frame: a bright sky down to a low sun, and its glint on a dark sea. */
    object SubtitleScene {
        val skyTop = Color(0xFF6F98BF)
        val skyLow = Color(0xFFF1D2A0)
        val sun = Color(0xFFFFF7E3)
        val glow = Color(0x99FFD8A0)
        val clear = Color(0x00FFD8A0)
        val glint = Color(0x8CF7D9A8)
        val seaTop = Color(0xFF29475F)
        val seaLow = Color(0xFF0B1520)
    }
}

val LocalLook = staticCompositionLocalOf { Look(Mode.OSCURO, Accent.MENTA) }

/** The household's look, kept on the device (Ajustes › Pantalla y aspecto): Oscuro with Menta until chosen. */
object Looks {
    private const val FILE = "look"

    fun load(context: Context): Look {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val mode = prefs.getString("mode", null)?.let { name -> Mode.entries.firstOrNull { it.name == name } } ?: Mode.OSCURO
        val accent = prefs.getString("accent", null)?.let { name -> Accent.entries.firstOrNull { it.name == name } } ?: Accent.MENTA
        return Look(mode, accent)
    }

    fun save(context: Context, look: Look) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("mode", look.mode.name).putString("accent", look.accentName.name).apply()
    }
}

/**
 * A screen drawn in the boards' pixels: docs/redesign draws every screen at 1920x1080, and inside a
 * Board one dp is one of those pixels, so a measure is copied from a board as it is (1.dp at 1080p
 * is a pixel of the TV's picture, whatever density the device reports).
 */
@Composable
fun Board(look: Look = LocalLook.current, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val widthDp = LocalConfiguration.current.screenWidthDp
    val board = remember(density.density, widthDp) { Density(density.density * widthDp / BOARD_WIDTH, fontScale = 1f) }
    val styles = remember(look) { Styles(look) }
    CompositionLocalProvider(LocalDensity provides board, LocalLook provides look, LocalStyles provides styles) {
        content()
    }
}

const val BOARD_WIDTH = 1920f
const val BOARD_HEIGHT = 1080f
