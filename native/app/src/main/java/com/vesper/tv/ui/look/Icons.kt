package com.vesper.tv.ui.look

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The boards' stroke icons (docs/redesign, Iconos): a 24 grid drawn with a 2 stroke, round ends and
 * joins, in Lucide's style (ISC licence: assets/licenses/Lucide-ISC.txt, credited in Ajustes' Acerca de);
 * the few solid ones (the spark, the star, play, pause) filled. Every one of the board's sixty is here, with
 * its own path; circles and rounded rectangles are written as paths. 28 px in the interface, 22 in footers
 * and pills (the board's rule); never emoji. Drawn white and tinted where they show.
 */
object Icons {
    val search = stroke("M3.5,11a7.5,7.5 0 1,0 15,0a7.5,7.5 0 1,0 -15,0", "M20.5,20.5l-4.2,-4.2")
    /** Ajustes › Trakt: what is watched, both ways (Lucide's refresh-cw). */
    val sync = stroke("M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5",
        "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5")
    val heart = stroke("M19 14c1.5-1.5 3-3.2 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.8 0-3 .5-4.5 2-1.5-1.5-2.7-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4 3 5.5l7 7Z")
    /** The heart of a title kept in Mi lista. */
    val heartFull = solid("M19 14c1.5-1.5 3-3.2 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.8 0-3 .5-4.5 2-1.5-1.5-2.7-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4 3 5.5l7 7Z")
    /** Ver tráiler (docs/redesign: PersonaFicha's clapperboard). */
    val clap = stroke("M20.2 6 3 11l-.9-2.4c-.3-1.1.3-2.2 1.3-2.5l13.5-4c1.1-.3 2.2.3 2.5 1.3Z",
        "m6.2 5.3 3.1 3.9M12.4 3.4l3.1 4M3 11h18v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2Z")
    val home = stroke("M3 10.5 12 3l9 7.5V20a1.5 1.5 0 0 1-1.5 1.5H15V15H9v6.5H4.5A1.5 1.5 0 0 1 3 20Z")
    val live = stroke("M10,12a2,2 0 1,0 4,0a2,2 0 1,0 -4,0",
        "M16.2 7.8a6 6 0 0 1 0 8.4M7.8 16.2a6 6 0 0 1 0-8.4M19.1 4.9a10 10 0 0 1 0 14.2M4.9 19.1a10 10 0 0 1 0-14.2")
    /** En directo's Guía (docs/redesign: Directo's i-guide). */
    val guide = stroke("M5.5,4H18.5A2.5,2.5 0 0 1 21,6.5V17.5A2.5,2.5 0 0 1 18.5,20H5.5A2.5,2.5 0 0 1 3,17.5V6.5A2.5,2.5 0 0 1 5.5,4Z",
        "M3 9h18M9 9v11M15 9v11")
    val film = stroke("M5.5,3H18.5A2.5,2.5 0 0 1 21,5.5V18.5A2.5,2.5 0 0 1 18.5,21H5.5A2.5,2.5 0 0 1 3,18.5V5.5A2.5,2.5 0 0 1 5.5,3Z",
        "M7.5 3v18M16.5 3v18M3 8h4.5M3 16h4.5M16.5 8H21M16.5 16H21M3 12h18")
    val tv = stroke("M4.5,4H19.5A2.5,2.5 0 0 1 22,6.5V15A2.5,2.5 0 0 1 19.5,17.5H4.5A2.5,2.5 0 0 1 2,15V6.5A2.5,2.5 0 0 1 4.5,4Z",
        "M8 21h8")
    val anime = stroke("M2.5 4.5c5 1.6 14 1.6 19 0M4.5 9h15M7 5.6V21M17 5.6V21M10.5 9v3.5h3V9")
    val globe = stroke("M2.5,12a9.5,9.5 0 1,0 19,0a9.5,9.5 0 1,0 -19,0",
        "M2.5 12h19M12 2.5c2.6 2.6 3.8 5.8 3.8 9.5s-1.2 6.9-3.8 9.5c-2.6-2.6-3.8-5.8-3.8-9.5s1.2-6.9 3.8-9.5Z")
    val game = stroke("M6 11h4M8 9v4M15 12h.01M18 10h.01",
        "M17.3 5H6.7a4 4 0 0 0-4 3.6l-.6 6.1A3 3 0 0 0 5.1 18c1 0 1.8-.5 2.2-1.4L8 15h8l.7 1.6c.4.9 1.3 1.4 2.2 1.4a3 3 0 0 0 3-3.3l-.6-6.1a4 4 0 0 0-4-3.6Z")
    val gear = stroke("M9,12a3,3 0 1,0 6,0a3,3 0 1,0 -6,0",
        "M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1Z")
    val info = stroke("M2.5,12a9.5,9.5 0 1,0 19,0a9.5,9.5 0 1,0 -19,0", "M12 16.5v-5M12 7.8h.01")
    val cloud = stroke("M17.5 19H9a7 7 0 1 1 6.7-9h1.8a4.5 4.5 0 1 1 0 9Z")
    val spark = solid("M12 2.5c.6 4.6 2.9 6.9 7.5 7.5-4.6.6-6.9 2.9-7.5 7.5-.6-4.6-2.9-6.9-7.5-7.5 4.6-.6 6.9-2.9 7.5-7.5Z",
        "M19 15.5c.2 1.6 1 2.4 2.5 2.5-1.5.2-2.3 1-2.5 2.5-.2-1.5-1-2.3-2.5-2.5 1.5-.1 2.3-.9 2.5-2.5Z")
    val star = solid("m12 2.5 2.9 6 6.6.9-4.8 4.6 1.2 6.5L12 17.4l-5.9 3.1 1.2-6.5-4.8-4.6 6.6-.9Z")
    val restart = stroke("M3 12a9 9 0 1 0 2.6-6.4L3 8", "M3 3v5h5")
    val sliders = stroke("M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6")
    /** Visto's tick (i-check), and its path for the cards' watched mark, drawn rather than composed (Ficha's seenMark). */
    const val CHECK = "M20 6 9 17l-5-5"
    val check = stroke(CHECK)
    /** The tick on a watched title's disc (docs/redesign: .seen .ic, 18 px with a 3 stroke). */
    val seen = stroke(CHECK, width = 3f)
    val chevron = stroke("m9 18 6-6-6-6")
    /** Mover: an arrow up beside one down (Ajustes › Inicio's rows). */
    val reorder = stroke("M8 20V4M4 8l4-4 4 4", "M16 4v16M12 16l4 4 4-4")
    val layers = stroke("m12 2 10 5-10 5L2 7Z", "m2 12 10 5 10-5M2 17l10 5 10-5")
    val eye = stroke("M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z", "M9,12a3,3 0 1,0 6,0a3,3 0 1,0 -6,0")
    val palette = stroke("M12.5,6.5a1,1 0 1,0 2,0a1,1 0 1,0 -2,0", "M16.5,10.5a1,1 0 1,0 2,0a1,1 0 1,0 -2,0",
        "M7.5,7.5a1,1 0 1,0 2,0a1,1 0 1,0 -2,0", "M5.5,12.5a1,1 0 1,0 2,0a1,1 0 1,0 -2,0",
        "M12 2a10 10 0 0 0 0 20c.9 0 1.7-.8 1.7-1.7 0-.4-.2-.8-.4-1.1-.3-.3-.4-.7-.4-1.1a1.6 1.6 0 0 1 1.6-1.7h2A5.6 5.6 0 0 0 22 11c0-5-4.5-9-10-9Z")
    val mic = stroke("M12,2.5A3,3 0 0 1 15,5.5V11.5A3,3 0 0 1 9,11.5V5.5A3,3 0 0 1 12,2.5Z", "M19 10.5a7 7 0 0 1-14 0M12 17.5v4")
    val erase = stroke("M21 4H8l-7 8 7 8h13a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2Z", "m18 9-6 6M12 9l6 6")
    val user = stroke("M7.5,8a4.5,4.5 0 1,0 9,0a4.5,4.5 0 1,0 -9,0", "M4 21a8 8 0 0 1 16 0")
    val play = solid("M8 5.5v13a1 1 0 0 0 1.5.9l10.4-6.5a1 1 0 0 0 0-1.8L9.5 4.6A1 1 0 0 0 8 5.5Z")

    // The player (docs/redesign: Reproductor's pills and ReproductorAudio's rows)
    val pause = solid("M7.2,4.5h1.6a1.2,1.2 0 0 1 1.2,1.2v12.6a1.2,1.2 0 0 1 -1.2,1.2h-1.6a1.2,1.2 0 0 1 -1.2,-1.2v-12.6a1.2,1.2 0 0 1 1.2,-1.2Z",
        "M15.2,4.5h1.6a1.2,1.2 0 0 1 1.2,1.2v12.6a1.2,1.2 0 0 1 -1.2,1.2h-1.6a1.2,1.2 0 0 1 -1.2,-1.2v-12.6a1.2,1.2 0 0 1 1.2,-1.2Z")
    val subs = stroke("M5,5H19A2.5,2.5 0 0 1 21.5,7.5V16.5A2.5,2.5 0 0 1 19,19H5A2.5,2.5 0 0 1 2.5,16.5V7.5A2.5,2.5 0 0 1 5,5Z",
        "M7 15h4M14 15h3M7 11h2M12 11h5")
    val list = stroke("M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01")
    /** Capítulos, beside Episodios' list: the parts of what plays, lines beside a play mark (Lucide's list-video). */
    val chapters = stroke("M12 12H3M16 6H3M12 18H3", "m16 12 5 3-5 3v-6Z")
    val users = stroke("M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M5,7a4,4 0 1,0 8,0a4,4 0 1,0 -8,0",
        "M22 21v-2a4 4 0 0 0-3-3.9M16 3.1a4 4 0 0 1 0 7.8")
    val skip = stroke("M5 4.5v15l10-7.5Z", "M19 5v14")
    // Episodios' season pill and Info's rows (docs/redesign: i-chev, i-audio, i-clock)
    val chevronDown = stroke("m6 9 6 6 6-6")
    val audio = stroke("M2 10v3M6 6v11M10 3v18M14 8v7M18 5v13M22 10v3")
    val clock = stroke("M2.5,12a9.5,9.5 0 1,0 19,0a9.5,9.5 0 1,0 -19,0", "M12 7v5l3.5 2")
    /** Próximamente's day (docs/redesign: InicioProximamente, i-cal). */
    val calendar = stroke("M5.5,4.5H18.5A2.5,2.5 0 0 1 21,7V19A2.5,2.5 0 0 1 18.5,21.5H5.5A2.5,2.5 0 0 1 3,19V7A2.5,2.5 0 0 1 5.5,4.5Z",
        "M16 2.5v4M8 2.5v4M3 10h18")
    /** Te avisamos (docs/redesign: InicioProximamente, i-bell). */
    val bell = stroke("M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9M10.3 21a1.9 1.9 0 0 0 3.4 0")
    /** Partidas and Guardar partida (docs/redesign: Juegos, i-save). */
    val save = stroke("M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2Z", "M17 21v-8H7v8M7 3v5h8")
    /** Salir del juego: a door left (Lucide's log-out). */
    val exit = stroke("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4", "m16 17 5-5-5-5M21 12H9")
    /** Eliminar a game from the TV (Lucide's trash-2). */
    val trash = stroke("M3 6h18", "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6", "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2",
        "M10 11v6M14 11v6")

    // The rest of the board (Iconos), each named by what it means there
    /** Me gusta, No me gusta and Me encanta (ReproductorFinal's ratings, a page's Valorar). */
    val thumb = stroke("M7 10v11M15 5.9 14 10h5.8a2 2 0 0 1 1.9 2.6l-2.3 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.8a2 2 0 0 0 1.8-1.1L12 2a3.1 3.1 0 0 1 3 3.9Z")
    val thumbDown = stroke("M17 14V3M9 18.1 10 14H4.2a2 2 0 0 1-1.9-2.6l2.3-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.8a2 2 0 0 0-1.8 1.1L12 22a3.1 3.1 0 0 1-3-3.9Z")
    val love = stroke("M5 11.5v9M10.6 7.3 10 10h3.6a1.6 1.6 0 0 1 1.5 2l-1.7 6a1.6 1.6 0 0 1-1.5 1.2H3.5A1.5 1.5 0 0 1 2 17.7V13a1.5 1.5 0 0 1 1.5-1.5h1.6a1.5 1.5 0 0 0 1.3-.8L9 5.5a2.2 2.2 0 0 1 1.6 1.8Z",
        "M15.6 4.3 15 7h3.6a1.6 1.6 0 0 1 1.5 2l-1.5 5.3")
    /** Añadir and Cerrar. */
    val plus = stroke("M12 5v14M5 12h14")
    val close = stroke("M18 6 6 18M6 6l12 12")
    /** ¿Quién es este?: someone, and a lens on someone else. */
    val who = stroke("M5.5,8a4.5,4.5 0 1,0 9,0a4.5,4.5 0 1,0 -9,0", "M2.5 21a7.5 7.5 0 0 1 9.5-7.2",
        "M13.5,17a3.5,3.5 0 1,0 7,0a3.5,3.5 0 1,0 -7,0", "m21.5 21.5-2-2")
    /** The TV's own: Red, Bluetooth, Entrada, Volumen, Barra de sonido (PanelRapido, Ajustes' Sonido). */
    val wifi = stroke("M12 20h.01M2 8.8a15 15 0 0 1 20 0M5 12.9a10 10 0 0 1 14 0M8.5 16.4a5 5 0 0 1 7 0")
    val bluetooth = stroke("m7 7 10 10-5 5V2l5 5L7 17")
    val input = stroke("M4.5,3.5H19.5A2.5,2.5 0 0 1 22,6V15A2.5,2.5 0 0 1 19.5,17.5H4.5A2.5,2.5 0 0 1 2,15V6A2.5,2.5 0 0 1 4.5,3.5Z",
        "M8 21h8M12 17.5V21M12 7v6M9 10l3 3 3-3")
    val volume = stroke("M11 4.7a.7.7 0 0 0-1.2-.5L6.4 7.6A1.4 1.4 0 0 1 5.4 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.4a1.4 1.4 0 0 1 1 .4l3.4 3.4a.7.7 0 0 0 1.2-.5Z",
        "M16 9a5 5 0 0 1 0 6M19.4 18.4a9 9 0 0 0 0-12.8")
    val soundbar = stroke("M5.5,8.5H18.5A3.5,3.5 0 0 1 22,12A3.5,3.5 0 0 1 18.5,15.5H5.5A3.5,3.5 0 0 1 2,12A3.5,3.5 0 0 1 5.5,8.5Z",
        "M6.5 12h.01M10 12h.01M14 12h.01M17.5 12h.01")
    /** Móvil, Aplicaciones, Filtros, Ordenar, Teclado. */
    val phone = stroke("M8.5,2H15.5A2.5,2.5 0 0 1 18,4.5V19.5A2.5,2.5 0 0 1 15.5,22H8.5A2.5,2.5 0 0 1 6,19.5V4.5A2.5,2.5 0 0 1 8.5,2Z",
        "M11 18h2")
    val grid = stroke("M4.5,3H8.5A1.5,1.5 0 0 1 10,4.5V8.5A1.5,1.5 0 0 1 8.5,10H4.5A1.5,1.5 0 0 1 3,8.5V4.5A1.5,1.5 0 0 1 4.5,3Z",
        "M15.5,3H19.5A1.5,1.5 0 0 1 21,4.5V8.5A1.5,1.5 0 0 1 19.5,10H15.5A1.5,1.5 0 0 1 14,8.5V4.5A1.5,1.5 0 0 1 15.5,3Z",
        "M4.5,14H8.5A1.5,1.5 0 0 1 10,15.5V19.5A1.5,1.5 0 0 1 8.5,21H4.5A1.5,1.5 0 0 1 3,19.5V15.5A1.5,1.5 0 0 1 4.5,14Z",
        "M15.5,14H19.5A1.5,1.5 0 0 1 21,15.5V19.5A1.5,1.5 0 0 1 19.5,21H15.5A1.5,1.5 0 0 1 14,19.5V15.5A1.5,1.5 0 0 1 15.5,14Z")
    val filter = stroke("M22 3H2l8 9.5V19l4 2v-8.5Z")
    val sort = stroke("M3 6h18M6 12h12M10 18h4")
    val keyboard = stroke("M4.5,5H19.5A2.5,2.5 0 0 1 22,7.5V16.5A2.5,2.5 0 0 1 19.5,19H4.5A2.5,2.5 0 0 1 2,16.5V7.5A2.5,2.5 0 0 1 4.5,5Z",
        "M6 9h.01M10 9h.01M14 9h.01M18 9h.01M6 13h.01M18 13h.01M8 16h8")
    /** Racha (Tu resumen's days in a row) and Apagar; Partidas is Juegos' save, above. */
    val flame = stroke("M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.4-.5-2-1-3-1.1-2.1-.2-4 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.2.4-2.3 1-3.3.2 1.6 1.2 2.8 2.5 2.8Z")
    val power = stroke("M12 2v10M18.4 6.6a9 9 0 1 1-12.8 0")
    /** Privado, Privacidad, Lugar, Compartir. */
    val lock = stroke("M6.5,11H17.5A2.5,2.5 0 0 1 20,13.5V18.5A2.5,2.5 0 0 1 17.5,21H6.5A2.5,2.5 0 0 1 4,18.5V13.5A2.5,2.5 0 0 1 6.5,11Z",
        "M8 11V7a4 4 0 0 1 8 0v4")
    val shield = stroke("M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10Z")
    val pin = stroke("M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0Z", "M9,10a3,3 0 1,0 6,0a3,3 0 1,0 -6,0")
    val share = stroke("M4 12v7a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7M16 6l-4-4-4 4M12 2v13")

    // The sky beside the clock (docs/redesign: .clock .wx, the cloud above), one per kind of sky
    private const val RAIN_CLOUD = "M4 14.9A7 7 0 1 1 15.7 8h1.8a4.5 4.5 0 0 1 2.5 8.2"
    val sun = stroke("M8,12a4,4 0 1,0 8,0a4,4 0 1,0 -8,0",
        "M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M6.3 17.7l-1.4 1.4M19.1 4.9l-1.4 1.4")
    val moon = stroke("M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z")
    val cloudSun = stroke("M12 2v2M4.9 4.9l1.4 1.4M20 12h2M19.1 4.9l-1.4 1.4", "M15.9 12.7a4 4 0 0 0-5.9-4.1",
        "M13 22H7a5 5 0 1 1 4.9-6H13a3 3 0 0 1 0 6Z")
    val cloudMoon = stroke("M13 16a3 3 0 1 1 0 6H7a5 5 0 1 1 4.9-6Z", "M10.1 9A6 6 0 0 1 16 4a4.2 4.2 0 0 0 6 6 6 6 0 0 1-3 5.2")
    val fog = stroke(RAIN_CLOUD, "M16 17H7M17 21H9")
    val drizzle = stroke(RAIN_CLOUD, "M8 14v1M8 19v1M12 16v1M12 21v1M16 14v1M16 19v1")
    val rain = stroke(RAIN_CLOUD, "M16 14v6M8 14v6M12 16v6")
    val heavyRain = stroke(RAIN_CLOUD, "m9.2 22 3-7M9 13l-3 7M17 13l-3 7")
    val snow = stroke(RAIN_CLOUD, "M8 15h.01M8 19h.01M12 17h.01M12 21h.01M16 15h.01M16 19h.01")
    val storm = stroke("M6 16.3A7 7 0 1 1 15.7 8h1.8a4.5 4.5 0 0 1 .5 9", "m13 12-3 5h4l-3 5")

    private fun stroke(vararg paths: String, width: Float = 2f) = vector(paths, filled = false, width = width)
    private fun solid(vararg paths: String) = vector(paths, filled = true)

    private fun vector(paths: Array<out String>, filled: Boolean, width: Float = 2f): ImageVector {
        val builder = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (data in paths) {
            val nodes = PathParser().parsePathString(data).toNodes()
            if (filled) {
                builder.addPath(nodes, fill = SolidColor(Color.White))
            } else {
                builder.addPath(nodes, stroke = SolidColor(Color.White), strokeLineWidth = width, strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round)
            }
        }
        return builder.build()
    }
}

@Composable
fun Icon(icon: ImageVector, color: Color, size: Dp = 28.dp, modifier: Modifier = Modifier) {
    Image(rememberVectorPainter(icon), contentDescription = null, colorFilter = ColorFilter.tint(color),
        modifier = modifier.size(size))
}
