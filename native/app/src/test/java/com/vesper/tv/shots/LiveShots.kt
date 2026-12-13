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
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import com.vesper.tv.R
import com.vesper.tv.live.Channel
import com.vesper.tv.live.EpisodeReminder
import com.vesper.tv.live.LibraryKeeper
import com.vesper.tv.live.LibraryPool
import com.vesper.tv.live.LibraryPools
import com.vesper.tv.live.LibrarySeries
import com.vesper.tv.live.PlayedEpisode
import com.vesper.tv.live.PlayedFilm
import com.vesper.tv.live.ProgrammeReminder
import com.vesper.tv.live.Reminder
import com.vesper.tv.live.programmeId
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
import com.vesper.tv.ui.LocalCardMenus
import com.vesper.tv.ui.LiveApps
import com.vesper.tv.ui.ReminderCard
import com.vesper.tv.ui.clockOf
import java.time.LocalDate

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

    private fun rakuten(id: String, name: String, group: Group, seed: Int) = Channel("rakuten:$id", name, group, Origin.RAKUTEN,
        logo = Pictures.url(Art.LOGO, seed, name), tone = LiveCatalog.toneOf("rakuten:$id"))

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

    /** Rakuten TV's, as its listing names them (invented): its own channels lose their "- Rakuten TV". */
    private val RAKUTEN = listOf(
        rakuten("shots-pelis-top", "Pelis Top", Group.FILM, 101),
        rakuten("shots-accion", "Películas de Acción", Group.FILM, 102),
        rakuten("shots-comedia-rt", "Comedia", Group.FILM, 103),
        rakuten("shots-crimen", "Crimen", Group.SERIES, 104),
        rakuten("shots-animevision", "AnimeVisión", Group.ANIME, 105),
        rakuten("shots-pocoyo", "Peques TV", Group.KIDS, 106),
        rakuten("shots-viajes", "Viajeros", Group.ENTERTAINMENT, 107),
    )

    /** What the keeper would have made: every broadcaster TDTChannels lists, then Samsung's, Pluto's and Rakuten's. */
    val lineup: Lineup = Lineup.of(now, LiveCatalog.BROADCASTERS.associate { it.key to "$STREAMS${it.key.substringAfter(':')}.m3u8" },
        SAMSUNG, PLUTO, RAKUTEN)

    /** The apps on the device (package to name): Atresmedia's and YouTube's by their packages, Mediaset's by its name. */
    private val APPS = listOf("com.antena3.atresplayer.tv" to "atresplayer", "com.shots.mediaset" to "Mediaset Infinity",
        LiveCatalog.YOUTUBE to "YouTube", "com.plexapp.android" to "Plex")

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
        val pictures = channel.origin == Origin.PLUTO || channel.origin == Origin.SAMSUNG || channel.origin == Origin.RAKUTEN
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

    /** The channels offered, as Directo lists them: the lineup's, the library's (Tu biblioteca) and the apps'. */
    fun channels(context: Context, apps: LiveApps): List<Channel> =
        LiveChannels.offered(Lineup(now, lineup.channels + library(context).first), apps.labels)

    /**
     * The guide of every offered channel but 3Cat Anime, which none of the guides lists (its row says so), and Plex's door,
     * which has none; the library's channels as their own timeline made them.
     */
    fun guide(context: Context, apps: LiveApps): Guide {
        val made = library(context).second
        return Guide(now, channels(context, apps).withIndex()
            .filter { it.value.key != "tdt:3catanime" && it.value.key != "app:plex" }
            .associate { (index, channel) -> channel.key to (made.channels[channel.key] ?: day(channel, index)) })
    }

    /** The keeper, the apps and the favourites as the player's list reads them (they live in objects there). */
    fun standIn(context: Context) {
        val apps = apps(context)
        library(context)
        LiveKeeper.standIn(lineup, guide(context, apps))
        LiveApps::class.java.getDeclaredField("last").apply { isAccessible = true }.set(null, apps)
        LiveFavourites.standIn(favourites)
    }

    private var made: Pair<List<Channel>, Guide>? = null

    /** Vesper's own channels as the keeper makes them from the shots' library (LibraryShots), set in it once. */
    fun library(context: Context): Pair<List<Channel>, Guide> = made ?: run {
        LibraryKeeper.standIn(context, LibraryShots.pool(now), now)
        (LibraryKeeper.channels to LibraryKeeper.guide).also { made = it }
    }
}

/**
 * The shots' library for Vesper's own channels (live/Library.kt), invented: the comedies, anime and documentaries the
 * household saw episodes of, a few series never started (their first episodes), and Fakes' films, most liked. Made into
 * channels by the app's own rules (LibraryPools.build), so the shots show what those rules make.
 */
internal object LibraryShots {
    private val NAMES = listOf("La boda", "El ascensor", "Vacaciones", "La herencia", "Noche de reyes", "El huésped", "La mudanza",
        "El concurso", "Una cena tranquila", "El apagón", "La reforma", "Cumpleaños")

    private fun series(id: String, name: String, genres: List<String>, seed: Int, rating: Float = 7.5f, anime: Boolean = false) =
        LibrarySeries(id, name, genres, anime, Pictures.url(Art.BACKDROP, seed), rating)

    private fun seen(series: String, count: Int, minutes: Long, seasons: Int = 1) = (1..count).map { n ->
        val season = 1 + (n - 1) * seasons / count
        PlayedEpisode("shots-$series-$n", series, season, n, NAMES[n % NAMES.size],
            "Lo que pasa cuando nadie en casa se pone de acuerdo, otra vez.", minutes * 60)
    }

    private fun first(series: String, minutes: Long) =
        PlayedEpisode("shots-$series-1", series, 1, 1, "Piloto", "Todo empieza aquí.", minutes * 60)

    fun pool(now: Long): LibraryPool {
        val series = listOf(
            series("mendieta", Fakes.mendieta.name, listOf("Comedia"), 146),
            series("aurora", Fakes.aurora.name, listOf("Comedy", "Drama"), 142),
            series("portal", "Portal 7", listOf("Comedia"), 150),
            series("taller", "El taller de Remedios", listOf("Comedia"), 151),
            series("vecinos", "Vecinos de arriba", listOf("Comedia"), 152, rating = 7.9f),
            series("hoshikaze", Fakes.hoshikaze.name, listOf("Animación", "Acción"), 147, anime = true),
            series("kaito", "Kaito y el dragón de papel", listOf("Anime"), 153),
            series("linterna", "La linterna roja", listOf("Animation"), 154, anime = true),
            series("sora", "Sora no michi", listOf("Animación"), 155, rating = 8.1f, anime = true),
            series("planeta", "Planeta azul", listOf("Documental"), 156),
            series("volcanes", "Volcanes", listOf("Documentary"), 157),
            series("hielo", "La vida en el hielo", listOf("Documental"), 158),
            series("mercados", "Mercados de siempre", listOf("Documental"), 159),
            series("bosques", "Bosques del norte", listOf("Documental"), 160, rating = 7.7f),
        )
        val played = seen("mendieta", 60, 24, seasons = 4) + seen("aurora", 20, 50, seasons = 2) + seen("portal", 30, 22) +
            seen("taller", 40, 25, seasons = 2) + seen("hoshikaze", 26, 24, seasons = 2) + seen("kaito", 26, 24) +
            seen("linterna", 26, 24) + seen("planeta", 10, 50) + seen("volcanes", 10, 50) + seen("hielo", 12, 50) +
            seen("mercados", 8, 45)
        val firsts = listOf(first("vecinos", 23), first("sora", 24), first("bosques", 52))
        val films = Fakes.films.mapIndexed { index, film ->
            PlayedFilm(film.id.toString(), film.name, film.genres, plot = film.overview, seconds = (film.minutes ?: 100) * 60L,
                art = film.backdrop, liked = if (index % 3 == 2) null else true, rating = film.rating)
        }
        return LibraryPools.build(now, LocalDate.now().toEpochDay(), series, played, films, firsts)
    }
}

/**
 * Directo as DirectoScreen draws it once the keeper's lineup and the apps are read; the heart marks here, unsaved. [empty]:
 * no channel yet, the first lineup on its way ([preparing]) or none to offer.
 */
@Composable
internal fun DirectoShot(empty: Boolean = false, preparing: Boolean = false) {
    val context = LocalContext.current
    val apps = remember { LiveFakes.apps(context) }
    val channels = remember(apps) { if (empty) emptyList() else LiveFakes.channels(context, apps) }
    val guide = remember(apps) { if (empty) Guide(LiveFakes.now, emptyMap()) else LiveFakes.guide(context, apps) }
    var favourites by remember { mutableStateOf(LiveFakes.favourites) }
    DirectoContent(channels, guide, favourites, LiveFakes.now, settled = !preparing, preparing = preparing, apps = apps,
        onWatch = {}, onGuide = {}, onFavourite = { favourites = favourites.toggled(it.key) },
        onPlace = { false }, onBack = {})
}

/**
 * Guía as GuiaScreen draws it, opened from Directo's buttons: the favourites first, on the first of them; a reminder set
 * on the first favourite's fourth programme (its bell), and OK on another one to come sets one here (unsaved).
 */
@Composable
internal fun GuiaShot(now: Long = LiveFakes.now) {
    val context = LocalContext.current
    val apps = remember { LiveFakes.apps(context) }
    val channels = remember(apps) { LiveChannels.favouritesFirst(LiveFakes.channels(context, apps), LiveFakes.favourites) }
    val guide = remember(apps) { LiveFakes.guide(context, apps) }
    var favourites by remember { mutableStateOf(LiveFakes.favourites) }
    val menus = LocalCardMenus.current
    var reminders by remember {
        val first = channels.first()
        val fourth = guide[first.key].filter { it.stop > now }.getOrNull(3)
        mutableStateOf(setOfNotNull(fourth?.let { programmeId(first.key, it.start) }))
    }
    GuiaContent(channels, guide, favourites, now, start = null, apps = apps,
        onWatch = {}, onFavourite = { favourites = favourites.toggled(it.key) },
        onPlace = { false }, onBack = {}, reminders = reminders,
        onRemind = { channel, programme ->
            val id = programmeId(channel.key, programme.start)
            val on = id !in reminders
            reminders = if (on) reminders + id else reminders - id
            // As GuiaScreen says it: the pill at the foot (the stage's menus draw it)
            menus.say(if (on) context.getString(R.string.live_reminder_set, clockOf(programme.start))
                else context.getString(R.string.live_reminder_off))
        })
}

/**
 * A reminder told in Vesper (ui/Reminder.kt's card, drawn here in the screen rather than in a window of its own): a
 * programme starting, over Directo; or an episode that reached Vesper, over the player's painted frame ([video]).
 */
@Composable
internal fun NoticeShot(video: Boolean) {
    val context = LocalContext.current
    val reminder: Reminder = remember {
        if (video) EpisodeReminder(Fakes.bruma.id.toString(), Fakes.bruma.name, 3, 2, null, LiveFakes.now, art = Fakes.bruma.backdrop)
        else ProgrammeReminder("tdt:la2", "La 2", LiveFakes.now / 1800 * 1800, LiveFakes.now / 1800 * 1800 + 90 * 60, "Planeta azul",
            "Arrecifes", Pictures.url(Art.BACKDROP, 120))
    }
    val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 37), 1920, 1080).asImageBitmap() }
    Box(Modifier.fillMaxSize()) {
        if (video) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        } else DirectoShot()
        ReminderCard(reminder, onVideo = video, onWatch = {}, onLater = {})
    }
}

/**
 * A channel playing as PlayerScreen layers it in live mode, over a painted frame: a Playback never started, its channel
 * set by hand, and ExoPlayer's stand-in (PlayerShot) with a broadcaster's tracks ([liveTracks]). OK on another channel
 * would tune it, and on a track of Audio y subtítulos keep it for the channel: the plans never press it there.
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
    Playback::class.java.getDeclaredField("exo").apply { isAccessible = true }.set(playback, standInPlayer(tracks = liveTracks()))
    return playback
}

/**
 * A broadcaster's HLS stream as Media3 lists it: two sounds in Spanish (the one playing, and the description for the
 * blind), and the closed captions Media3 supposes in a stream of MPEG-TS pieces that declares none, off.
 */
private fun liveTracks(): Tracks {
    fun one(format: Format, selected: Boolean) =
        Tracks.Group(TrackGroup(format.id ?: "", format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))
    fun audio(id: String, label: String?) = Format.Builder().setId(id).setSampleMimeType(MimeTypes.AUDIO_AAC)
        .setLanguage("spa").setChannelCount(2).setLabel(label).build()
    return Tracks(listOf(
        one(audio("audio:0", null), selected = true),
        one(audio("audio:1", "Audiodescripción"), selected = false),
        one(Format.Builder().setId("cc:0").setSampleMimeType(MimeTypes.APPLICATION_CEA608).build(), selected = false),
    ))
}
