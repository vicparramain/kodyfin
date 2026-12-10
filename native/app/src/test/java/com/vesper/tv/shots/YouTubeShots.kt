package com.vesper.tv.shots

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.music.AccountName
import com.vesper.tv.music.Artist
import com.vesper.tv.music.ArtistPage
import com.vesper.tv.music.ArtistRef
import com.vesper.tv.music.AlbumRef
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.CollectionPage
import com.vesper.tv.music.LyricLine
import com.vesper.tv.music.Lyrics
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.MusicLikes
import com.vesper.tv.music.MusicSearch
import com.vesper.tv.music.MusicTube
import com.vesper.tv.music.Shelf
import com.vesper.tv.music.Song
import com.vesper.tv.music.Start
import com.vesper.tv.trailer.From
import com.vesper.tv.trailer.TrailerAsk
import com.vesper.tv.trailer.TrailerControls
import com.vesper.tv.trailer.TrailerCover
import com.vesper.tv.trailer.TrailerRef
import com.vesper.tv.ui.MusicCache
import com.vesper.tv.ui.MusicSearchState
import com.vesper.tv.ui.MusicView
import com.vesper.tv.ui.MusicaScreen
import com.vesper.tv.ui.look.Look
import kotlinx.coroutines.android.awaitFrame

/** A trailer's screen over a painted frame: as it loads (its backdrop, logo and line), then its controls 1.5 s on. */
@Composable
internal fun TrailerShot() {
    val context = LocalContext.current
    val title = Fakes.altamar2
    val ask = remember { TrailerAsk(title.name, title.logo, title.backdrop, titleId = title.id) }
    // The cover while it loads, the controls once OK says it plays (a wait in the shot's clock would pass as it settles)
    var loaded by remember { mutableStateOf(false) }
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        awaitFrame()
        runCatching { keys.requestFocus() }
    }
    val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 77), 1920, 1080).asImageBitmap() }
    Box(Modifier.fillMaxSize().background(Look.Player.night).focusRequester(keys).focusable().onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionCenter) {
            loaded = true
            true
        } else false
    }) {
        Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (!loaded) TrailerCover(ask, null, Modifier.fillMaxSize())
        else TrailerControls(ask, TrailerRef.YouTube("altamarDos1", "es", "Tráiler oficial", From.TMDB), paused = false,
            position = 47_000L, duration = 142_000L, now = 1_765_220_400_000L, modifier = Modifier.fillMaxSize())
    }
}

/** The shots' music: invented songs, albums, lists and artists, their covers painted (never a real one). */
internal object MusicFakes {
    private fun cover(seed: Int, words: String) = Pictures.url(Art.POSTER, seed, words)
    private val laria = ArtistRef("UCshotsLaria", "Laria")
    private val coral = ArtistRef("UCshotsCoral", "Coral")
    private val faro = AlbumRef("MPREb_shotsFaro", "El faro")

    val songs = listOf(
        Song("shotsSong01", "Mareas", listOf(laria), faro, 231, cover(61, "Mareas")),
        Song("shotsSong02", "Brisa de agosto", listOf(laria, coral), faro, 196, cover(62, "Brisa")),
        Song("shotsSong03", "Puerto viejo", listOf(coral), null, 245, cover(63, "Puerto")),
        Song("shotsSong04", "Luz de cobalto", listOf(laria), faro, 203, cover(64, "Cobalto")),
        Song("shotsSong05", "Noche clara", listOf(coral), null, 188, cover(65, "Noche")),
        Song("shotsSong06", "El último ferry", listOf(laria), faro, 274, cover(66, "Ferry")),
    )
    val album = Collection("MPREb_shotsFaro", "OLAK5uy_shots01", "El faro", "Álbum • Laria • 2025", cover(70, "El faro"), CollectionKind.ALBUM)
    /** The shots' signed-in account, an invented name: YouTube Music writes it under rows and lists, Música leaves it out. */
    const val ACCOUNT = "Ana Ejemplo Ruiz"
    val lists = listOf(
        album,
        Collection("VLRDTMAKshots01", "RDTMAKshots01", "Mi mix 1", "Laria, Coral y más", cover(71, "Mix 1"), CollectionKind.MIX),
        Collection("VLRDTMAKshots02", "RDTMAKshots02", "Mi mix 2", "Brisa, Puerto y más", cover(72, "Mix 2"), CollectionKind.MIX),
        Collection("VLPLshots03", "PLshots03", "Noches de agosto", "$ACCOUNT • 40 canciones", cover(73, "Noches"), CollectionKind.PLAYLIST),
        Collection("MPREb_shotsBruma", "OLAK5uy_shots02", "Bruma", "Single • Coral • 2026", cover(74, "Bruma"), CollectionKind.SINGLE),
        Collection("VLPLshots04", "PLshots04", "Tu resumen de 2026", "Creado para $ACCOUNT", cover(75, "Resumen"), CollectionKind.PLAYLIST),
    )
    /** Mixes para ti, long enough to walk along (YouTube Music's own: Mi mix, Mix de descubrimiento, Mix de novedades...). */
    private val mixes = listOf("Mi mix 1", "Mi mix 2", "Mi mix 3", "Mix de descubrimiento", "Mix de novedades", "Mix de relax",
        "Mix de energía", "Mix de los 90", "Mix de verano", "Mix de concentración").mapIndexed { index, name ->
        Collection("VLRDTMAKshotsMix$index", "RDTMAKshotsMix$index", name, "Laria, Coral, Brisa y más", cover(90 + index, name),
            CollectionKind.MIX)
    }
    val artists = listOf(
        Artist("UCshotsLaria", "Laria", "Artista • 1,2 M usuarios mensuales", Pictures.url(Art.PERSON, 80, "Laria")),
        Artist("UCshotsCoral", "Coral", "Artista • 830 K usuarios mensuales", Pictures.url(Art.PERSON, 81, "Coral")),
        Artist("UCshotsBrisa", "Brisa", "Artista • 95 K usuarios mensuales", Pictures.url(Art.PERSON, 82, "Brisa")),
    )
    val home = listOf(
        Shelf("Selección rápida", songs),
        // Over it YouTube Music writes the account's name (in capitals): Música leaves it out
        Shelf("Vuelve a escucharlo", lists, ACCOUNT.uppercase()),
        Shelf("Tus artistas", artists),
        Shelf("Mixes para ti", mixes),
        Shelf("Álbumes para ti", lists.take(1) + lists.drop(4).take(1) + mixes.take(3)),
    )
    /** A search for "mar": a kind a row, as YouTube Music's four filters answer. */
    val search = MusicSearch("mar", songs, listOf(album, lists[4]), artists, lists.drop(3) + mixes.take(2))
    val albumPage = CollectionPage("MPREb_shotsFaro", "El faro", "Álbum • 2025", "6 canciones • 22 minutos", laria,
        cover(70, "El faro"), "OLAK5uy_shots01", songs.map { it.copy(cover = cover(70, "El faro"), album = faro) }, null)
    val lariaPage = ArtistPage("UCshotsLaria", "Laria", Pictures.url(Art.BACKDROP, 83), "1,2 M usuarios mensuales",
        listOf(Shelf("Canciones", songs), Shelf("Álbumes", lists.take(1) + lists.drop(4).take(1))),
        Start("shotsSong01", "RDAOshots", null), Start("shotsSong02", "RDEMshots", "wAEB"))
    // The line that plays as the shots hold the song at its start, long enough to wrap (one ran past the TV's right edge)
    val lyrics = Lyrics(listOf(LyricLine(0, "Y si no supe entender lo que el mar me decía entre las rocas del puerto, déjame volver a escucharlo"),
        LyricLine(18_000, "Por la orilla del faro"), LyricLine(23_700, "camina la marea"),
        LyricLine(27_400, "y en cada ola vuelve"), LyricLine(31_900, "lo que el puerto se llevó"), LyricLine(36_200, ""),
        LyricLine(40_800, "Brisa de agosto"), LyricLine(45_100, "en la luz de cobalto")), synced = true, source = "Fuente: Inventada")

    /**
     * Música's caches and the player's queue as the shots show them: no request, nothing played; [playing] or paused.
     * [liked] signs Sonando ahora's Me gusta in, the song that plays liked or not; null leaves it signed out (no thumb).
     */
    fun preset(playing: Boolean = true, liked: Boolean? = null) {
        MusicCache.preset(home, listOf(albumPage), listOf(lariaPage))
        synchronized(MusicCache) { MusicCache.searches[search.query] = search }
        MusicSearchState.query = search.query
        MusicSearchState.results = search
        MusicHub.preset(songs, 1, playing)
        MusicTube.presetLyrics(songs[1].id, lyrics)
        AccountName.preset(ACCOUNT)
        MusicLikes.preset(signedIn = liked != null, liked = if (liked == true) setOf(songs[1].id) else emptySet())
        // Radio en directo's row left out, its list not asked for (RadioShots.kt shows it); Pódcasts' too (PodcastShots.kt)
        com.vesper.tv.music.RadioStations.preset(emptyList())
        com.vesper.tv.music.Podcasts.preset(emptyList())
        com.vesper.tv.music.PodcastStore.preset(emptyList(), emptyMap())
        // Nothing in Mi lista: a page's heart empty
        com.vesper.tv.music.MusicSaved.preset(emptyList())
    }
}

/**
 * Música as it opens ([view]: over its tabs, a page or Sonando ahora), its data the shots' own; the song [playing] or paused,
 * and with Me gusta, signed in, [liked] or not (null: signed out).
 */
@Composable
internal fun MusicShot(view: MusicView? = null, playing: Boolean = true, liked: Boolean? = null) {
    remember { MusicFakes.preset(playing, liked) }
    MusicaScreen(nowPlaying = false, onPlace = { false }, onBack = {}, opening = view)
}
