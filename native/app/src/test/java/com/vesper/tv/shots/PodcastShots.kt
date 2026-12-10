package com.vesper.tv.shots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.vesper.tv.R
import com.vesper.tv.music.Episode
import com.vesper.tv.music.Heard
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.Podcast
import com.vesper.tv.music.PodcastEpisode
import com.vesper.tv.music.PodcastFeed
import com.vesper.tv.music.PodcastKept
import com.vesper.tv.music.PodcastStore
import com.vesper.tv.music.Podcasts
import com.vesper.tv.music.RadioStations
import com.vesper.tv.music.Shelf
import com.vesper.tv.ui.MusicCache
import com.vesper.tv.ui.MusicTab
import com.vesper.tv.ui.MusicView
import com.vesper.tv.ui.MusicaScreen

/**
 * Pódcasts as the shots show them: invented podcasts with painted artwork (their ids, names, makers and feeds made up,
 * the feeds at addresses that lead nowhere), one followed, and its feed's episodes, some heard in part or whole. Their
 * days are counted back from the shots' own today, so they read Hoy, Ayer, a day of this year and one of the last.
 */
internal object PodcastFakes {
    private fun art(seed: Int, words: String) = Pictures.url(Art.POSTER, seed, words)
    private fun podcast(n: Int, name: String, author: String, genre: String) =
        Podcast("90000000$n", name, author, art(400 + n, name), "https://feeds.invalid/podcast-$n.xml", genre)

    val podcasts = listOf(
        podcast(1, "La sobremesa inventada", "Radio Faro Inventada", "Comedia"),
        podcast(2, "Historias del puerto", "Marea Estudio", "Historia"),
        podcast(3, "Ciencia de bolsillo", "Laboratorio Inventado", "Ciencia"),
        podcast(4, "El vestuario", "Gol Radio Inventada", "Deportes"),
        podcast(5, "Crimen en la costa", "Estudio Bruma", "True crime"),
        podcast(6, "Economía para todos", "Onda Inventada Sur", "Negocios"),
        podcast(7, "Cuentos para dormir", "Cuentacuentos Inventados", "Niños y familia"),
        podcast(8, "Cine de barrio inventado", "Coral Media", "Cine y TV"),
    )

    private const val DAY = 24 * 3600_000L
    private fun episode(n: Int, title: String, daysAgo: Int, minutes: Int?, summary: String) = Episode("sobremesa-$n", title,
        System.currentTimeMillis() - daysAgo * DAY - 2 * 3600_000L, minutes?.let { it * 60 + 15 }, summary, null,
        "https://audio.invalid/sobremesa-$n.mp3", "audio/mpeg")

    val episodes = listOf(
        episode(12, "La sobremesa de los viernes: el faro que nadie apagaba", 0, 58,
            "Hoy hablamos del faro de un pueblo inventado que lleva cien años encendido sin que nadie sepa quién lo cuida. " +
                "Con las voces de siempre y una llamada que no esperábamos.\nAdemás, la sección de cartas."),
        episode(11, "Mareas, recetas y una canción para el camino", 1, 53,
            "Una receta de la abuela, la marea más alta del año y la canción que nos mandó una oyente desde la costa."),
        episode(10, "Especial: el verano que llovió", 4, 71, "Repasamos el verano más raro que recordamos."),
        episode(9, "El concurso imposible", 9, 49, "Tres preguntas que nadie ha acertado nunca."),
        episode(8, "Una tarde en el mercado", 16, 55, "Paseamos por un mercado que solo abre los jueves."),
        episode(7, "Los inventos que no triunfaron", 30, 62, ""),
        episode(6, "Cartas desde la isla", 47, null, "Las cartas de una isla sin cobertura."),
        episode(5, "El primer programa, otra vez", 400, 44, "Volvemos a escuchar cómo empezó todo."),
    )

    val feed = PodcastFeed("La sobremesa inventada", "Radio Faro Inventada",
        "Una sobremesa larga con humor, cartas de los oyentes y canciones para el camino. Cada viernes, un programa nuevo.",
        null, episodes)

    /** Where the household left them: the second halfway, two heard. */
    val heard = mapOf(
        PodcastKept.key(podcasts[0].id, episodes[1].id) to Heard((23 * 60 + 10) * 1000L, (53 * 60 + 15) * 1000L, false, 2L),
        PodcastKept.key(podcasts[0].id, episodes[3].id) to Heard((49 * 60 + 15) * 1000L, (49 * 60 + 15) * 1000L, true, 1L),
        PodcastKept.key(podcasts[0].id, episodes[4].id) to Heard((54 * 60 + 40) * 1000L, (55 * 60 + 15) * 1000L, true, 0L),
    )

    // YouTube's (TubePodcasts): shows by an invented playlist, their episodes by an invented video, each with its wide
    // picture; some watched in part or whole on YouTube
    private fun tubeShow(n: Int, name: String, author: String) =
        Podcast("yt:PLinventado$n", name, author, art(500 + n, name), "", playlist = "PLinventado$n")

    val tubeShows = listOf(
        tubeShow(1, "La tertulia inventada", "Estudio Inventado"),
        tubeShow(2, "Ciencia sin bata", "Laboratorio Inventado"),
        tubeShow(3, "Roma en diez minutos", "Historia Inventada"),
        tubeShow(4, "El café de los lunes", "Coral Media"),
        tubeShow(5, "Charlas de garaje", "Motor Inventado"),
        tubeShow(6, "La hora del juego", "Píxel Inventado"),
    )

    private fun tubeEpisode(show: Podcast, n: Int, title: String, hoursAgo: Int, minutes: Int, watched: Float? = null) =
        PodcastEpisode(show, Episode("vidInventado$n", title, System.currentTimeMillis() - hoursAgo * 3600_000L, minutes * 60 + 20,
            "Notas inventadas del episodio: $title.", Pictures.url(Art.STILL, 600 + n, title), "ytm://vidInventado$n",
            video = "vidInventado$n", watched = watched))

    val tubeNewest = listOf(
        tubeEpisode(tubeShows[0], 1, "¿Por qué nadie lee las instrucciones?", 5, 74),
        tubeEpisode(tubeShows[1], 2, "El volcán que se quedó dormido", 20, 41, .35f),
        tubeEpisode(tubeShows[2], 3, "Las calzadas, explicadas", 30, 12),
        tubeEpisode(tubeShows[3], 4, "Lunes de lluvia y buenas noticias", 52, 63, 1f),
        tubeEpisode(tubeShows[4], 5, "Restauramos un coche de 1974", 80, 95),
    )
    private val tubePopular = listOf(
        tubeEpisode(tubeShows[5], 6, "Los juegos que nos hicieron", 100, 88),
        tubeEpisode(tubeShows[1], 7, "Cómo se mide una montaña", 150, 37),
        tubeEpisode(tubeShows[2], 8, "Un día en el foro", 200, 15),
        tubeEpisode(tubeShows[0], 9, "Especial de invierno inventado", 400, 102),
    )

    /** Pódcasts' tab as the account fills it: the household's shows, Episodios nuevos, then YouTube's own rows. */
    fun tubeTab(yours: String, newest: String) = listOf(
        Shelf(yours, listOf(podcasts[0]) + tubeShows.take(3)),
        Shelf(newest, tubeNewest),
        Shelf("Episodios populares", tubePopular),
        Shelf("Ciencia y tecnología", tubeShows.drop(1)),
    )
}

/**
 * Música with Pódcasts ([view] null: Para ti, under Radio en directo), a podcast's page or an episode in Sonando ahora
 * ([MusicView.Playing], halfway through, [playing] or paused). Nothing is asked and nothing plays.
 */
@Composable
internal fun PodcastShot(view: MusicView? = null, playing: Boolean = true) {
    remember {
        MusicFakes.preset(playing)
        RadioStations.preset(RadioFakes.stations)
        Podcasts.preset(PodcastFakes.podcasts.drop(1), mapOf(PodcastFakes.podcasts[0] to PodcastFakes.feed))
        PodcastStore.preset(listOf(PodcastFakes.podcasts[0]), PodcastFakes.heard)
        if (view != null) {
            MusicHub.presetEpisode(PodcastFakes.podcasts[0], PodcastFakes.episodes[1], (23 * 60 + 10) * 1000L, playing)
        }
    }
    MusicaScreen(nowPlaying = false, onPlace = { false }, onBack = {}, opening = view)
}

/**
 * YouTube's pódcasts as the account brings them: Música's Pódcasts tab, or ([sonando]) one of its episodes in Sonando
 * ahora with Ver vídeo, halfway through, [playing] or paused. Nothing is asked and nothing plays.
 */
@Composable
internal fun TubePodcastShot(sonando: Boolean = false, playing: Boolean = true) {
    val yours = stringResource(R.string.podcast_yours)
    val newest = stringResource(R.string.podcast_new_episodes)
    remember {
        MusicFakes.preset(playing)
        RadioStations.preset(RadioFakes.stations)
        Podcasts.preset(PodcastFakes.podcasts.drop(1), mapOf(PodcastFakes.podcasts[0] to PodcastFakes.feed))
        PodcastStore.preset(listOf(PodcastFakes.podcasts[0]), PodcastFakes.heard)
        MusicCache.podcasts = System.currentTimeMillis() to PodcastFakes.tubeTab(yours, newest)
        if (sonando) {
            val shown = PodcastFakes.tubeNewest[0]
            MusicHub.presetEpisode(shown.podcast, shown.episode, (31 * 60 + 5) * 1000L, playing)
        }
    }
    MusicaScreen(nowPlaying = false, onPlace = { false }, onBack = {}, opening = MusicView.Playing.takeIf { sonando },
        startTab = MusicTab.PODCASTS)
}
