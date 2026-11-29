# Mockups

Design references for the skins. Each PNG is a render of a board from the design canvas at its real size: 1920×1080 for the TV, and 892×412 rendered at 2x for the phone.

| PNG | Screen | Source |
|---|---|---|
| 01-home.png | Inicio: hero with rating and plot, Seguir viendo, Novedades en pelis | source/Main.dc.html |
| 02-home-dock-open.png | Inicio with the rail expanded (no longer used: the TV rail stays icons only) | source/HomeDock.dc.html |
| 03-home-scrolled.png | Inicio further down: Top 10, Explorar por género, Porque viste… | source/InicioMas.dc.html |
| 04-movies.png | Pelis: one row per library, each opening with a library tile | source/Pelis.dc.html |
| 05-search.png | Buscar: own keyboard, results in Películas, Series and Personas | source/Buscar.dc.html |
| 06-person.png | Person page from TMDb: on the server and not on the server | source/Persona.dc.html |
| 07-player-skip-intro.png | Player OSD: Saltar intro, segment marks, Audio, Subtítulos, Reparto | source/Reproductor.dc.html |
| 08-player-cast.png | Player with the Reparto panel | source/ReproductorReparto.dc.html |
| 09-player-audio-subtitles.png | Player with the audio and subtitles panel | source/ReproductorAudio.dc.html |
| 10-resume-dialog.png | Kodi's resume dialog, restyled | source/Reanudar.dc.html |
| 11-phone-home.png | Phone skin (touch), Inicio in landscape | source/Movil.dc.html |
| 12-home-live.png | Inicio with the En directo row and the Directo place in the rail | source/InicioDirecto.dc.html |
| 13-movie.png | Movie page: rating, plot, credits and progress; Reanudar, Desde el principio, Tráiler and Versión; Reparto; Más como esta below | source/Pelicula.dc.html |
| 14-series.png | Series page: Seguir con the next episode, seasons as tabs, episodes with captions under the cards, the focused episode's plot, Reparto below | source/Serie.dc.html |
| 15-item-menu.png | Item menu (long press of OK) over Inicio, in the resume dialog's style: the item's actions, then Kodi's | source/MenuTitulo.dc.html |
| 16-loading.png | Inicio while loading: one frame of the busy indicator where the hero goes, placeholder cards in the rows | source/Cargando.dc.html |
| 17-player-info.png | Player with the Info panel: the episode's title, rating, year, runtime, genre and age, air date and director, and its plot, without stopping the video. The OSD gains an Info pill between Reparto and Siguiente episodio (hidden here by the panel). For a film the eyebrow says PELÍCULA, the heading is its title and the line under the meta gives its direction and writing | source/ReproductorInfo.dc.html |

Boards from 12 on extend the original set with the same visual system. They are rendered with headless Edge or Chrome: `--headless=new --window-size=1920,1080 --virtual-time-budget=10000 --screenshot=<png> <file:// URL of the board>`. A board that imports another (17 imports Reproductor with `panel="info"`) needs the http:// URL instead, with `python -m http.server` running in `source/`.

- The skin draws text, posters and cast photos larger than these boards (spec, Visual system); layout, the other cards, colours and motion follow them.
- Titles, people and artwork are invented placeholders. Real data comes from the server and TMDb.
- The UI text is Spanish because that is what the user sees (resource.language.es_es). Source strings in code stay English.
- Exact sizes, positions and colors are in the sources. To view one live, run `python -m http.server` inside `source/` and open it in a browser. `support.js` is a small stand-in for the design canvas runtime.
