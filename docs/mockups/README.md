# Mockups

Design references for the skins. Each PNG is a render of a board from the design canvas at its real size: 1920×1080 for the TV, and 892×412 rendered at 2x for the phone.

Live TV was dropped on 29 November 2026 (the household never watches it): boards 12 and 18 to 24 stay for reference only and are not built.

The same day Pelis and Series stopped being places: there is one Inicio, and the rail keeps Buscar, Mi lista (a heart, added the same day) and Ajustes. Boards 25 on show that; the rails of boards 01 to 17 and the library tile of board 04 are superseded.

| PNG | Screen | Source |
|---|---|---|
| 01-home.png | Inicio: hero with rating and plot, Seguir viendo, Novedades en pelis | source/Main.dc.html |
| 02-home-dock-open.png | Inicio with the rail expanded (no longer used: the TV rail stays icons only) | source/HomeDock.dc.html |
| 03-home-scrolled.png | Inicio further down: Top 10, Explorar por género, Porque viste… | source/InicioMas.dc.html |
| 04-movies.png | Pelis: one row per library, each opening with a library tile | source/Pelis.dc.html |
| 05-search.png | Buscar: own keyboard, results in Películas, Series and Personas | source/Buscar.dc.html |
| 06-person.png | Person page from TMDb: its titles in two rows, Disponible and No disponible (chip places: board 29) | source/Persona.dc.html |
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
| 18-live-guide.png | Directo: the guide by hour (Kodi's TV guide window). Guía and Canales on top, the focused programme above the grid, the categories (Kodi's channel groups), one row per channel with its logo, the now line | source/DirectoGuia.dc.html |
| 19-live-channels.png | Directo: the channel list (Kodi's TV channels window). What each channel has on now and how far it has gone; the focused channel's programme on the right | source/DirectoCanales.dc.html |
| 20-live-player.png | Live player OSD (OK in full screen): the channel's logo, the programme, when it ends, its progress from start to end, what comes next; Canales, Guía, Info, Audio and Subtítulos | source/ReproductorDirecto.dc.html |
| 21-live-zap.png | Changing channel (Up or Down in full screen): the next channel's banner while the one on screen keeps playing; it tunes when the presses stop | source/ReproductorDirectoCambio.dc.html |
| 22-live-channel-panel.png | Left in full screen: the channel list over the video, the channel on screen marked | source/ReproductorDirectoCanales.dc.html |
| 23-live-info-panel.png | Right in full screen, or Info: the programme's details and what comes next on this channel | source/ReproductorDirectoInfo.dc.html |
| 24-live-programme-info.png | Programme info (Kodi's PVR info dialog) for a programme still to come, over the guide: Avísame cuando empiece (Kodi's reminder) and Ver Clásicos ahora | source/DirectoInfo.dc.html |
| 25-inicio.png | One Inicio, as it first shows: the hero, Seguir viendo and Top 10 at the skin's real sizes and places (Rows.xml). The rail keeps Buscar at the top, level with the clock, Mi lista's heart under it (one rail step, 78 px) and Ajustes at the bottom, icons only; Left from a row's first title reaches Buscar | source/InicioUno.dc.html |
| 26-inicio-libraries.png | One Inicio further down, where the library rows begin, after Termina la saga: one row per library in server order, its 20 latest, starting with content; the library's count beside the row title; the watched mark (board 29) on the posters | source/InicioBibliotecas.dc.html (imports InicioUno) |
| 27-library-way-a-row.png | Into a library's grid, option A: a Bibliotecas row before the library rows, one 352×176 tile per library (as Disney+'s brand tiles under its hero): its newest backdrop, its name and count. The hero says what OK opens: the count, the newest three and "OK para verlas todas, con orden y filtros" | source/BibliotecasFila.dc.html (imports InicioUno) |
| 28-library-way-b-see-all.png | Option B: Ver todas, a poster-sized card at the end of each library row, its 21st item (the next four posters as a mosaic, an arrow, the count), as Prime Video ends its rows with Ver más. Same width as a poster, so the row keeps one layout; the same hero as option A | source/BibliotecasVerTodas.dc.html (imports InicioUno) |
| 29-watched.png | The watched mark, one standard for whatever the server has as watched (a series once all its episodes are): a white check in a dark circle at the top left of posters, grid cells, landscape cards, episodes (32 px) and season tabs (22 px). Each corner holds one thing: watched top left, 4K top right, SERIE and NO ESTÁ (person page) bottom left, progress along the bottom; a rewatch shows check and bar. The VISTO chip and the "· visto" caption go | source/Visto.dc.html |
| 30-grid.png | Library grid (and genre grid) with sort and filters, as the big apps offer them. A bar of pills over the grid, Kodi buttons as wide as their labels in a grouplist: Ordenar (opens a panel), Sin ver and 4K (OK toggles them at once; on, a pill is white), Género (opens a panel), and Quitar filtros while any is on. The count says what is left ("412 de 5.214"). Sorted by Título, the jump by letter shows at the right: Right from the last column, Up and Down, OK jumps; letters with nothing are dim. Up from the first row reaches the pills (today it wraps to the last poster), and no ".." cell | source/Rejilla.dc.html |
| 31-grid-sort.png | The Ordenar panel, the player's side-panel style (mockup 09): Recién añadidas (the default), Título, Año, Valoración, each with its direction; the check marks the order in use; OK picks and closes, Back closes | source/RejillaOrden.dc.html (imports Rejilla) |
| 32-grid-genre.png | The Género panel: Todos and the library's genres with what is left of each under the other filters (Sin ver here), one at a time; Up and Down scroll it | source/RejillaGenero.dc.html (imports Rejilla) |
| 33-series-revised.png | Series page with the design review's fixes (29 Nov 2026): genres named in Spanish as on Inicio ("Ciencia ficción", not TMDb's "Sci-Fi & Fantasy"), a stronger left scrim so the meta line and its age badge read over a bright backdrop, the watched mark on episodes and on a finished season's tab, captions without "· visto". Below Reparto (off screen) the page gains Más como esta, as the movie page has | source/SerieRevisada.dc.html |
| 34-my-list.png | Mi lista (Jellyfin's favourites), recommended form: Inicio's layout, the hero following the focused title, one row of Películas and one of Series with their counts, MI LISTA over the hero, the heart as the place on show in the rail. Same keys as Inicio; both kinds at once with no switching | source/MiLista.dc.html |
| 35-my-list-grid.png | Mi lista, the alternative: the library grid's look with Películas and Series as pills (one at a time), the focused title's line over the grid. Better past a few dozen titles of a kind | source/MiListaRejilla.dc.html (imports MiLista) |
| 36-my-list-empty.png | Mi lista empty: the heart, "Aún no has guardado nada", how to fill it (Mi lista on a page, a long press of OK, Me encanta after a film), and this week's Top 10 to start from, as Buscar does when empty | source/MiListaVacia.dc.html (imports MiLista) |
| 37-my-list-add.png | Adding and removing: the page's Mi lista button (heart empty, or full once added; OK toggles), the item menu's line ("Añadir a Mi lista" or "Quitar de Mi lista"; an episode adds its series), and the rail's heart focused or as the place on show. When a page has more than six actions (Valorar, Versión, Desde el principio), the secondary ones become round icons, the focused one's name on the line below, as Netflix and Prime Video do | source/MiListaAnadir.dc.html |
| 38-film-end.png | When a film's credits start: a panel rises over them (fade and 16 px rise, 220 ms), the credits still rolling above. Left, "¿Qué te ha parecido?" with No me gusta, Me gusta and Me encanta (round buttons, as Netflix's); right, Más como esta as landscape cards with their line, watched ones left out, focus on the first. OK on a card opens its page; Back closes the panel and keeps the credits. Me encanta also saves the film in Mi lista | source/FinTitulo.dc.html |
| 39-series-end.png | The end of a series' last episode: the rating only, over the credits ("Has terminado Orilla Norte"), Me encanta in focus. Other episodes keep the up-next card | source/FinSerie.dc.html (imports FinTitulo) |

Boards from 12 on extend the original set with the same visual system. They are rendered with headless Edge or Chrome: `--headless=new --window-size=1920,1080 --virtual-time-budget=10000 --screenshot=<png> <file:// URL of the board>`. A board that imports another (17 imports Reproductor with `panel="info"`; 21 to 24 import ReproductorDirecto with a `state` or DirectoGuia with a `focus`; 26 to 28 import InicioUno with a `view`; 31 and 32 import Rejilla with a `panel`; 35 and 36 import MiLista with a `view`; 39 imports FinTitulo with a `variant`) needs the http:// URL instead, with `python -m http.server` running in `source/`.

- The skin draws text, posters and cast photos larger than these boards (spec, Visual system); layout, the other cards, colours and motion follow them.
- Titles, people and artwork are invented placeholders. Real data comes from the server and TMDb.
- The UI text is Spanish because that is what the user sees (resource.language.es_es). Source strings in code stay English.
- UI text never says "servidor" (the user's rule, 29 November 2026): what the server has is "Disponible", what it lacks "No disponible".
- Exact sizes, positions and colors are in the sources. To view one live, run `python -m http.server` inside `source/` and open it in a browser. `support.js` is a small stand-in for the design canvas runtime.
- Boards 18 on use the skin's real text sizes (Font.xml roles) rather than the older boards' smaller ones.
