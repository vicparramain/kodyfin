package com.vesper.tv.shots

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Genre
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.Lineup
import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.LiveFavourites
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Programme
import com.vesper.tv.player.LiveControls
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.Playback
import com.vesper.tv.ui.DirectoContent
import com.vesper.tv.ui.GuiaContent
import com.vesper.tv.ui.LiveApps

/**
 * En directo's household for the shots: the broadcasters Vesper plays (the catalog's own, their streams invented
 * addresses that nothing asks for), invented channels of Samsung TV Plus and Pluto TV with painted logos, the apps of
 * Atresmedia, Mediaset and YouTube on the device with painted icons, and an invented guide round the PC's time,
 * pictures only where Pluto and Samsung give them. Nothing here reaches a network.
 */
internal object LiveFakes {
    /** When the household was made: the guide lies round it, three hours back and twelve ahead. */
    val now: Long = System.currentTimeMillis() / 1000

    private const val STREAMS = "https://shots.invalid/live/"

    private fun samsung(id: String, name: String, group: Group, seed: Int) = Channel("samsung:$id", name, group, Origin.SAMSUNG,
        stream = "$STREAMS$id.m3u8", logo = Pictures.url(Art.LOGO, seed, name), tone = LiveCatalog.toneOf("samsung:$id"))

    private fun pluto(id: String, name: String, group: Group, seed: Int) = Channel("pluto:$id", name, group, Origin.PLUTO,
        logo = Pictures.url(Art.LOGO, seed, name), tone = LiveCatalog.toneOf("pluto:$id"))

    private val SAMSUNG = listOf(
        samsung("shots-medianoche", "Cine de Medianoche", Group.FILM, 81),
        samsung("shots-salvaje", "Planeta Salvaje", Group.NATURE, 82),
        samsung("shots-mundo", "Noticias del Mundo", Group.NEWS, 83),
        samsung("shots-risas", "Risas sin Fin", Group.ENTERTAINMENT, 84),
    )

    private val PLUTO = listOf(
        pluto("shots-anime", "Anime Estelar", Group.ANIME, 91),
        pluto("shots-detectives", "Detectives", Group.SERIES, 92),
        pluto("shots-oeste", "Clásicos del Oeste", Group.FILM, 93),
        pluto("shots-cocina", "Cocina en Casa", Group.ENTERTAINMENT, 94),
        pluto("shots-indie", "Música Indie", Group.MUSIC, 95),
    )

    /** What the keeper would have made: every broadcaster TDTChannels lists, then Samsung's and Pluto's. */
    val lineup: Lineup = Lineup.of(now, LiveCatalog.BROADCASTERS.associate { it.key to "$STREAMS${it.key.substringAfter(':')}.m3u8" },
        SAMSUNG, PLUTO)

    /** The apps on the device (package to name): Atresmedia's and YouTube's by their packages, Mediaset's by its name. */
    private val APPS = listOf("com.antena3.atresplayer.tv" to "atresplayer", "com.shots.mediaset" to "Mediaset Infinity",
        LiveCatalog.YOUTUBE to "YouTube")

    fun apps(context: Context): LiveApps = LiveApps(APPS.toMap(), APPS.mapIndexed { index, (pkg, label) ->
        pkg to Pictures.paint(context, Pictures.url(Art.SERVICE, 64 + index, label), 112, 112).asImageBitmap()
    }.toMap())

    /** Marked by the household: two broadcasters, an app's channel and Pluto's and Samsung's (Favoritos, first). */
    val favourites = Favourites(listOf("tdt:la2", "app:antena3", "tdt:24h", "pluto:shots-anime", "samsung:shots-salvaje"))

    /** The channel playing in the player's shot: not a favourite, so its list opens on all the channels. */
    const val PLAYING = "tdt:la1"

    private class Show(val title: String, val genre: Genre, val subtitle: String? = null, val plot: String? = null)

    private val NEWS = listOf(
        Show("Edición de la mañana", Genre.NEWS, plot = "Lo que ha pasado esta noche y lo que trae el día."),
        Show("El mundo hoy", Genre.NEWS, plot = "Corresponsales en cinco continentes cuentan su jornada."),
        Show("Debate abierto", Genre.DEBATE, plot = "Cuatro voces y una pregunta: ¿qué ciudad queremos?"),
        Show("El tiempo", Genre.WEATHER),
        Show("Economía al día", Genre.NEWS),
        Show("Reportaje: el último farero", Genre.REPORTS, plot = "Un año en el faro más aislado de la costa."),
    )

    private val SHOWS: Map<Group, List<Show>> = mapOf(
        Group.GENERAL to listOf(
            Show("Crónica de la tarde", Genre.NEWS, plot = "Lo que ha pasado hoy, contado con calma."),
            Show(Fakes.valdecuervo.name, Genre.FILM, plot = Fakes.valdecuervo.overview),
            Show("La gran pregunta", Genre.CONTEST, plot = "Seis concursantes y una sola pregunta final."),
            Show(Fakes.aurora.name, Genre.SERIES, "La suite 112", Fakes.aurora.overview),
            Show("El tiempo", Genre.WEATHER),
            Show(Fakes.cometa.name, Genre.FILM, plot = Fakes.cometa.overview),
            Show("Tardes de sobremesa", Genre.TALK, plot = "Charla, invitados y música en directo."),
        ),
        Group.NEWS to NEWS,
        Group.REGIONAL to listOf(
            Show("Informativo regional", Genre.NEWS),
            Show(Fakes.albufera.name, Genre.FILM, plot = Fakes.albufera.overview),
            Show(Fakes.mendieta.name, Genre.COMEDY, "La boda", Fakes.mendieta.overview),
            Show("Mercados y huertas", Genre.DOCUMENTARY, plot = "De la huerta a la mesa, en los mercados de siempre."),
            Show("Plaza mayor", Genre.TALK),
            Show("Concierto de la banda municipal", Genre.MUSIC),
        ),
        Group.FILM to Fakes.films.take(8).map { Show(it.name, Genre.FILM, plot = it.overview) },
        Group.SERIES to listOf(
            Show(Fakes.bruma.name, Genre.CRIME, "Lluvia en el puerto", Fakes.bruma.overview),
            Show(Fakes.cronistas.name, Genre.DRAMA, "El invierno largo", Fakes.cronistas.overview),
            Show(Fakes.ciudad.name, Genre.SCIFI, "Apagón", Fakes.ciudad.overview),
            Show(Fakes.mendieta.name, Genre.COMEDY, "Vacaciones", Fakes.mendieta.overview),
        ),
        Group.ANIME to listOf(
            Show(Fakes.hoshikaze.name, Genre.ANIME, "El cometa rojo", Fakes.hoshikaze.overview),
            Show(Fakes.hoshikaze.name, Genre.ANIME, "Órbita baja", Fakes.hoshikaze.overview),
            Show("Kaito y el dragón de papel", Genre.ANIME, plot = "Un niño dibuja un dragón que despierta cada noche."),
        ),
        Group.NATURE to listOf(
            Show("Planeta azul", Genre.DOCUMENTARY, "Arrecifes", "La vida que crece bajo las olas, de cerca."),
            Show("Volcanes", Genre.DOCUMENTARY, plot = "Las montañas que aún respiran."),
            Show("La vida en el hielo", Genre.DOCUMENTARY),
            Show("Bosques del norte", Genre.DOCUMENTARY),
        ),
        Group.KIDS to listOf(
            Show(Fakes.irati.name, Genre.CARTOONS, plot = Fakes.irati.overview),
            Show("Cuentos de la granja", Genre.CARTOONS),
            Show("Pequeños inventores", Genre.KIDS, plot = "Cada tarde, un invento con lo que hay en casa."),
            Show("La patrulla del parque", Genre.CARTOONS),
        ),
        Group.SPORT to listOf(
            Show("Fútbol sala: semifinal", Genre.SPORT),
            Show("Resumen de la jornada", Genre.SPORT),
            Show("Ciclismo: la etapa reina", Genre.SPORT, plot = "Tres puertos y una meta en alto."),
            Show("Baloncesto en directo", Genre.SPORT),
        ),
        Group.MUSIC to listOf(
            Show("Sesiones acústicas", Genre.MUSIC),
            Show("Lo más escuchado", Genre.MUSIC),
            Show(Fakes.sinfonia.name, Genre.MUSIC, plot = Fakes.sinfonia.overview),
        ),
        Group.ENTERTAINMENT to listOf(
            Show("Cocina fácil", Genre.COOKING, plot = "Tres platos de cuchara en media hora."),
            Show("Risas en el plató", Genre.COMEDY),
            Show("Casas con encanto", Genre.LEISURE),
            Show("La gran pregunta", Genre.CONTEST),
        ),
    )

    private val LENGTHS = listOf(30, 60, 45, 90, 25, 120, 55, 35, 75, 50)

    /** A channel's day: from three hours back to twelve ahead, its starts on the half hour or a quarter past. */
    private fun day(channel: Channel, index: Int): List<Programme> {
        val shows = SHOWS[channel.group] ?: NEWS
        val pictures = channel.origin == Origin.PLUTO || channel.origin == Origin.SAMSUNG
        var start = (now - 3 * 3600) / 1800 * 1800 + (index % 3) * 900
        var n = index
        val out = ArrayList<Programme>()
        while (start < now + 12 * 3600) {
            val show = shows[n % shows.size]
            val stop = start + LENGTHS[n % LENGTHS.size] * 60L
            out += Programme(start, stop, show.title, show.subtitle, show.plot, show.genre,
                art = if (pictures) Pictures.url(Art.BACKDROP, 100 + n) else null)
            start = stop
            n++
        }
        return out
    }

    /** The channels offered, as Directo lists them, the apps' among them. */
    fun channels(apps: LiveApps): List<Channel> = LiveChannels.offered(lineup, apps.labels)

    /** The guide of every offered channel but 3Cat Anime, which none of the guides lists (its row says so). */
    fun guide(apps: LiveApps): Guide = Guide(now, channels(apps).withIndex()
        .filter { it.value.key != "tdt:3catanime" }
        .associate { (index, channel) -> channel.key to day(channel, index) })

    /** The keeper, the apps and the favourites as the player's list reads them (they live in objects there). */
    fun standIn(context: Context) {
        val apps = apps(context)
        keeper("lineup").value = lineup
        keeper("guide").value = guide(apps)
        LiveApps::class.java.getDeclaredField("last").apply { isAccessible = true }.set(null, apps)
        LiveFavourites.standIn(favourites)
    }

    @Suppress("UNCHECKED_CAST")
    private fun keeper(name: String): MutableState<Any?> =
        LiveKeeper::class.java.getDeclaredField("$name\$delegate").apply { isAccessible = true }.get(null) as MutableState<Any?>
}

/** Directo as DirectoScreen draws it once the keeper's lineup and the apps are read; the heart marks here, unsaved. */
@Composable
internal fun DirectoShot() {
    val context = LocalContext.current
    val apps = remember { LiveFakes.apps(context) }
    val channels = remember(apps) { LiveFakes.channels(apps) }
    val guide = remember(apps) { LiveFakes.guide(apps) }
    var favourites by remember { mutableStateOf(LiveFakes.favourites) }
    DirectoContent(channels, guide, favourites, LiveFakes.now, settled = true, preparing = false, apps = apps, notice = null,
        onNoticeGone = {}, onWatch = {}, onGuide = {}, onFavourite = { favourites = favourites.toggled(it.key) },
        onPlace = { false }, onBack = {})
}

/** Guía as GuiaScreen draws it, opened from Directo's buttons: the favourites first, on the first of them. */
@Composable
internal fun GuiaShot() {
    val context = LocalContext.current
    val apps = remember { LiveFakes.apps(context) }
    val channels = remember(apps) { LiveChannels.favouritesFirst(LiveFakes.channels(apps), LiveFakes.favourites) }
    val guide = remember(apps) { LiveFakes.guide(apps) }
    var favourites by remember { mutableStateOf(LiveFakes.favourites) }
    GuiaContent(channels, guide, favourites, LiveFakes.now, start = null, apps = apps, notice = null, onNoticeGone = {},
        onWatch = {}, onFavourite = { favourites = favourites.toggled(it.key) }, onPlace = { false }, onBack = {})
}

/**
 * A channel playing as PlayerScreen layers it in live mode, over a painted frame: a Playback never started, its channel
 * set by hand, and ExoPlayer's stand-in (PlayerShot). OK on another channel would tune it: the plans never press it there.
 */
@Composable
internal fun LivePlayerShot() {
    val context = LocalContext.current
    val playback = remember {
        LiveFakes.standIn(context)
        liveStandIn(context.activity(), LiveFakes.lineup.find(LiveFakes.PLAYING) ?: error("No ${LiveFakes.PLAYING}"))
    }
    val rest = remember { FocusRequester() }
    val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 37), 1920, 1080).asImageBitmap() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        LiveControls(playback, rest)
    }
    LaunchedEffect(playback) {
        withFrameNanos { }
        runCatching { rest.requestFocus() }
    }
}

private fun liveStandIn(activity: ComponentActivity, channel: Channel): Playback {
    val playback = Playback(activity, PlayerArgs.live(channel.key))
    state(playback, "channel").value = channel
    state(playback, "started").value = true
    Playback::class.java.getDeclaredField("exo").apply { isAccessible = true }.set(playback, standInPlayer())
    return playback
}
