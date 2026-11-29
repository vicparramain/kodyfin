# Kodi client for Jellyfin: skin and add-on spec

## Goal and constraints

We are building kodyfin, a Kodi front end for a friend's Jellyfin server. It should feel like one polished app on the TV (Google TV Streamer, remote) now, and on an Android phone (touch) later. Everything runs on the client, because the server belongs to someone else and stays untouched.

- **No server changes.** No plugins, no admin settings, no requests to the owner. A normal user account is all we have.
- **One look everywhere.** No window may show Estuary's style or an add-on's default style (see Visual system).
- **Never "servidor" on screen.** It feels odd to the user: what we have is "Disponible", what we don't is "No disponible", everywhere (person pages, Buscar, dialogs, settings). Code and English comments may still say server.
- **Familiar to use, ours to look at.** The look is our own, and it must be beautiful enough to make the household want to turn the TV on. How things work follows the streaming apps they already use (Netflix first, then Prime Video, Disney+ and Max), so nothing has to be learnt and it feels premium. Where we behave differently from them, it is a decision, written down here (the user's principle, 29 November 2026).
- **Kodi 21 Omega and 22 Piers** at once. Kodi 22 is a release candidate (RC2 since 10 November 2026) and still accepts add-ons built for 21: its xbmc.gui 5.18.0 keeps abi 5.17.0 and its xbmc.python 3.1.1 keeps abi 3.0.0. So our add-ons require xbmc.gui 5.17.0 and xbmc.python 3.0.0, and the TV can move to 22 whenever we want. The Microsoft Store ships Kodi 22, which is the desktop Kodi we test on.
- **Light.** Few rows per screen, cached data, images sized by the server, no live blur.
- **English in code.** Code, comments, identifiers and source UI strings are in English. Spanish comes from `resource.language.es_es`.
- **No secrets in the repo.** The server URL, tokens and API keys are entered on the device. On the dev computer they live in a git-ignored `.env`.

The server runs Jellyfin 12.4.0 (checked November 2026) and has 13 thematic libraries: 8 of movies and 5 of series, from 5 to 6,690 items each, about 13,900 movie and 5,300 series entries in all, counting duplicates across libraries. Mockups live in [docs/mockups](mockups/README.md).

## Architecture

Four pieces run inside Kodi: our skins, our plugin, our service and an unmodified JellyCon. The friend's server and three outside services are only called.

```mermaid
flowchart TB
  skins["Our skins: TV now, touch later<br/>every screen and dialog in one visual system"]
  plugin["Our plugin<br/>rows, grids, search<br/>person pages, dedupe<br/>server index cache"]
  jellycon["JellyCon<br/>plays and streams, reports progress<br/>kept unmodified"]
  service["Our service<br/>skips intros, recaps and credits<br/>Trakt scrobble and history catch-up<br/>refreshes rows after playback"]
  tmdb["TMDb API<br/>cast, filmography, logos"]
  jellyfin["Friend's Jellyfin server<br/>normal user, read only<br/>no plugins, no admin access"]
  segdb["Segment DBs<br/>TheIntroDB, IntroDB, AniSkip"]
  trakt["Trakt<br/>one app connection"]
  skins -- "rows, search, people" --> plugin
  service -- "skip button, up next" --> skins
  plugin -- play --> jellycon
  jellycon --> service
  plugin --> tmdb
  plugin --> jellyfin
  jellycon --> jellyfin
  service --> jellyfin
  service --> segdb
  service --> trakt
  classDef outside stroke-dasharray: 5 4
  class tmdb,jellyfin,segdb,trakt outside
```

*How the pieces talk: four run on the device, four are outside services we only call (dashed).*

Our plugin fills the rows and hands play URLs to JellyCon. Our service watches what JellyCon plays and talks to the segment databases and Trakt.

Plugin and service share the code that does not need Kodi (Jellyfin and TMDb clients, server index, duplicate grouping, scoring) through a module add-on, `script.module.kodyfin`, which the tests import on the computer.

## Screens and navigation

One screen, Inicio, holds everything, as Netflix's Home does: the user dropped Pelis and Series as places on 29 November 2026, because switching between them added friction. Navigation is a bar at the top, as on Netflix and Google TV (mockups 42, 43, 46, 48 and 49, option A with Inicio added, the user's choice on 29 November 2026, replacing the left rail; built the same day): icon and label pills Buscar, Inicio, Mi lista and Ajustes at the top left, the clock at the top right. It fades out (200 ms) when the focus leaves the first row and comes back with it (Top bar below). Content starts at 96 px (5 % of the width, as Netflix) instead of 168, everywhere: Inicio, the item and person pages, the grid, Mi lista and Buscar (mockup 47). The item, person and player screens open from Inicio and Buscar. Labels below are the Spanish UI strings.

| Screen | What it shows | Data |
|---|---|---|
| Top bar | TV: Buscar, Inicio, Mi lista and Ajustes as pills at the top left, the place on show marked; it fades out below the first row. Touch: a fixed rail, always labelled | Static |
| Inicio | Hero of the focused item. Rows: Seguir viendo, Top 10 de la semana, Porque viste «…», Recomendado para ti, Novedades en pelis and en series, Explorar por género, De tus géneros sin ver, Termina la saga (see Discovery), then Bibliotecas, a row of tiles in the style of the genre tiles that opens each library's grid (mockup 27, the user's choice over a Ver todas card per row): one 352×176 tile per library in server order, movies and series together, with its newest backdrop, its name and its count (one per title, as its grid counts them, from the server index). Then one row per library in server order (Películas, Series, Miniseries, 4K, Cine clásico, Infantil, Anime, Documentales…), its 20 latest items (one card per title, 4K when any copy is), titled without the numeric prefix and without a count, as Netflix does. Estrenos cine gets neither. Novedades Películas keeps its tile, the only way into its grid, but no row: Novedades en pelis already shows its newest | Resume and next up merged; the server's "Novedades Películas" library; latest episodes grouped by series; per-library latest |
| Library grid | Every item, with sorting (Recién añadidas, Título, Año, Valoración) and filters (Sin ver, 4K, Género) as the big streaming apps offer them, and a jump by letter. Mockups 30 to 32: a bar of pills (Ordenar, Sin ver, 4K, Género, Quitar filtros) whose panels look like the player's side panels, the count shown ("412 de 5.214") and the letters on the right while sorted by title. Each library keeps its order; filters reset when the grid is left. Opened from Inicio's Bibliotecas row (the big library tile that opened each row of Pelis and Series was rejected as ugly). Built as below (Library grid) | Server index, then the posters by ids |
| Mi lista | The user's favourites (Jellyfin's IsFavorite, so every Jellyfin app shows the same list), split into Películas and Series as two rows under a hero, as on Inicio (mockup 34; mockup 36 when empty), the last added first: kodyfin keeps the date it adds each title, as Jellyfin keeps none, and titles added from another app go last. Opened with OK on the top bar's Mi lista. Added and removed with a heart button on the item pages, the same line in the item menu, and Me encanta after a film. Built as below (Mi lista) | Favourite films and series, in one request |
| Buscar | Own keyboard with a mic key. Live results in three rows: Películas, Series, Personas | Jellyfin search plus TMDb people |
| Item detail | Hero, play or resume, version (HD or 4K), seasons and episodes, Reparto and Más como esta rows | Jellyfin item plus TMDb credits |
| Person | TMDb photo and bio. Filmography in two rows: "Disponible" and "No disponible" (dimmed), with filters | TMDb person plus the server index |
| Player | Kodi's player through JellyCon. Skip button, segment marks and chapter ticks on the seek bar, up next card. One-press Audio y subtítulos, Reparto and Info buttons that open a side panel; a pause screen (Player additions) | Our service |
| Ajustes | Our settings in six sections (Cuentas, Reproducción, Inicio, Pantalla, Ajustes de Kodi and Acerca de), mockups 50 and 51, and Kodi's own settings windows in our look, mockups 52 to 55. Opened with OK on the top bar's Ajustes. Built as below (Ajustes) | The plugin's settings, Kodi's settings over JSON-RPC, Quick Connect, TMDb's key check |

- **Library grid** (built 29 November 2026, mockups 30 to 32):
  - *One card per title.* The titles come from the server index, so a film in two copies is one card under any sort and filter, the count counts cards ("412 de 5.214"), and 4K means any copy is 4K: the badge and the filter alike (Películas has 94 such films, though only one of its own copies is 4K). The server is asked only for the ids the user has watched (Sin ver) and for the posters on show, 120 at a time. Without a whole index a library grid pages the server as before, its filters applied there, with no Género panel and no letters.
  - *Sorts.* Recién añadidas is when a film arrived, and for a series when its newest episode did, so a series with a new season comes first. Título compares names without case or accents and passes over a leading article (El, La, Los, Las, Lo, Un, Una, Unos, Unas, The, A, An: the user's choice), so "El Padrino" goes under P and "The Batman" under B, and the letters follow the same rule while the title shows whole; titles that start with a digit or another script go under #. Año puts the newest first and Valoración the best rated (the server's community rating, TMDb's); ties go by title. A library's sort (and each genre grid's) is kept in the plugin's profile.
  - *Pills.* Ordenar and Género open their side panels at the row in use; OK picks and closes, Back closes. Sin ver and 4K turn on or off at once. Quitar filtros shows while a filter is on, and the focus goes on to Ordenar as it hides. The Género panel lists only the genres something is left of under the other filters, alphabetically with their counts, and says which filters those are. 4K shows only for films.
  - *Letters.* While sorted by title the letters run down the right: Right from the last column reaches them at the focused poster's letter, which is marked; letters with nothing are dimmed. OK shows the grid from that letter's first title, with the focus on it, as Jellyfin's own TV app does: listing everything before it would take seconds on the Streamer for the large libraries. Up from its first row reaches the pills, and the letters reach the rest.
  - *Navigation.* Up from the first row reaches the pills (it used to wrap to the last poster), and Up from the pills the top bar, on Inicio; Down or Back there returns to the pills. Left at the first column or the first pill does nothing. Each pill, row and letter opens its own URL, so Back from an item page returns to the same sort, filters and letter. Back on the grid or its pills leaves it, to where it was opened from; Back on the letters returns to the grid.
  - *Under the top bar.* Six columns from 96 leave 264 px for the letters (mockup 47). While the bar shows (the focus on the pills or the first row) the grid sits 52 px lower, under it; once the focus goes lower the bar fades out and the grid rises into its room, as Inicio's rows do. The letters stay where they are: lower they would not fit.
  - *Genre grids* (Explorar por género) are the same grid across every library kodyfin shows, with Películas and Series first in the bar, so series can be browsed by genre too. There, Género narrows the genre's titles to a second one.
- **Mi lista** (built 29 November 2026, mockups 34, 36 and 37):
  - *What it lists.* The favourite films and series of every library, in one request (`isFavorite`) with what their cards need; a favourite episode, which other apps allow, is left out, as Mi lista holds films and series. One card per title (the server index merges the copies, 4K when any copy is) and no title only in Estrenos cine, at most 100 a row. The page keeps what it listed for its rows, which ask the server for nothing and load again only when what they show changed (a version of it in their path).
  - *Order.* kodyfin's record (`mylist.json` in the plugin's profile, kodyfin.mylist) keeps when kodyfin added each title: those come first, the last added first, and the rest follow in the server's order, the newest on the server first. A listing that saw every favourite also tells the record which titles are favourites, so the item menu knows an episode's series without asking the server.
  - *Adding and removing.* The movie and series pages get a Mi lista button before Marcar como vista: the heart empty, or full and white once the title is in the list (any copy of a film). OK fills or empties it at once and the plugin tells the server; should the server say no, the heart goes back. The item menu has the same line, "Añadir a Mi lista" or "Quitar de Mi lista", before Marcar como vista; on an episode it saves its series, and a season tab has none. A film leaves the list in every copy. Anything else that saves a title, such as Me encanta, calls `kodyfin.mylist.add` or the plugin's `?action=mylist&id=..&on=1`, which also tells the skin.
  - *A full row.* When a page's buttons do not fit their row (a film in progress with a trailer, two versions and a long plot), the main action keeps its label and the others become round icons, the focused one named on the line under the row with its value or, for Mi lista, whether the title is in it (mockup 37).
  - *Navigation.* The bar's Mi lista is the one way in, so the bar can change without Mi lista noticing: from Inicio or Buscar the video window opens on it, and over a page of the video window it opens as the next page. It opens on the first title of its first row with titles; Up and Down move between the rows, entering each at its first title; Up from the first row reaches the bar on Mi lista, the place on show, and Down or Back there returns to the same title (OK on Mi lista too). Back on a row goes to the first title of the first row, and Back there returns to where Mi lista was opened from. Left at a first title does nothing. A poster opens its page, and Back there returns to the same title. A row with nothing folds away; the bar fades out while Series has the focus and the rows have risen.
  - *Empty* (mockup 36): the heart, "Aún no has guardado nada", how to save, and this week's Top 10 to start from. Its text already names Me encanta, which comes with the end-of-film rating.
  - *Where Kodi differs from the boards.* The board's MI LISTA · 19 over the hero went with the top bar, which marks the place, as Buscar's own label went (mockup 49); the rows keep their counts. A clear logo in the hero keeps clear of the bar, as Inicio's does: 96 px of height.
- **Ajustes** (built 29 November 2026, mockups 50 and 51):
  - *A Python window.* OK on the top bar's Ajustes opens it from any window, through the bar's one action for it (`$VAR[AjustesAction]` in SettingsIncludes.xml: `RunScript(plugin.video.kodyfin,settings)`). Its XML is the skin's `script-kodyfin-settings.xml` and the plugin's `settingswindow.py` fills it, as Buscar is built; it closes by itself once Inicio is back. While it shows, the bar marks Ajustes, as it does over Kodi's own settings windows.
  - *Layout and keys.* The sections on the left in the boards' order: Cuentas, Reproducción, Inicio, Pantalla, Ajustes de Kodi (with an arrow, as it leaves for Kodi's screens) and Acerca de. The focused section's rows show on the right, dimmed to 62 % while the sections have the focus, so moving along the sections previews each. Right or OK goes in, Left or Back comes out, Back on the sections leaves Ajustes, and Up from the sections reaches the bar on Ajustes. A row with a value opens our select dialog (mockup 55) with the value in use checked; a switch flips with OK. Should the skin reload under it (a skin setting changed in Kodi's screens), Ajustes opens again on the same section.
  - *Cuentas.* Jellyfin: the user signed in. OK on it changes the user with Quick Connect (asking first for the address on a device that has none): our yes/no dialog shows the code large, with a line that fills over the ten minutes a code lasts, until another Jellyfin app approves it; then the plugin keeps the new token and user, forgets the old one's caches and says "Hola, …". Cerrar sesión asks first, with Cancelar focused, ends the session (`/Sessions/Logout`) and forgets the token, the user and their caches. JellyCon keeps its own sign-in, which this does not change. TMDb: the key, typed hidden in Kodi's keyboard and checked with TMDb as it is saved (a notification says whether TMDb takes it); the row only says Puesta or Sin clave, and the plugin's own settings dialog hides the key too.
  - *Reproducción.* Idiomas: Audio (Original, Español, English, the other languages heard here, or the file's default: Kodi's `locale.audiolanguage`); Subtítulos: Español si el audio es otro is service.kodyfin's rule (`auto_subtitles`, Subtitles that set themselves, with Kodi keeping the forced ones), and Solo forzados, Español siempre or Ninguno turn the rule off and leave it to Kodi's `locale.subtitlelanguage` (`subtitles.hidesameaudiolanguage` off); Recordar audio y subtítulos por serie is the service's `remember_series`. Saltos: Saltar intro y resumen (Preguntar, Automático or No saltar) and Siguiente capítulo automático, stored (`skip_intro`, `next_episode_auto`) for the skips, which do not read them yet: should the skips proposal be approved, its group (mockups 66 and 67) replaces these two; and ¿Sigues ahí?, the service's `still_there`. Mockup 50's Calidad máxima waits for the cap on resolution (Duplicates).
  - *Inicio.* Filas: a switch for each row but Seguir viendo (Top 10 de la semana, Porque viste…, Recomendado para ti, Novedades en pelis, Novedades en series, Explorar por género, De tus géneros sin ver, Termina la saga and Bibliotecas, whose switch hides its tiles only), stored as the plugin's `row_<name>` and set as the skin's `kodyfin.hiderow.<name>` while off (Rows hidden in Ajustes, under Navigation). Bibliotecas en Inicio: the libraries as a multiple choice, all ticked at first; a library left out (`hidden_libraries`) loses its tile and its row, and the Bibliotecas row loads again at once (Home's `kodyfin.libraries`). Animaciones: Menos animaciones (Motion).
  - *Pantalla.* Salvapantallas (Portadas de kodyfin, Atenuar, Negro or Ninguno: Kodi's `screensaver.mode`), Empieza tras (1 to 60 minutes, `screensaver.time`; hidden with no screensaver), Reloj (24 horas, 12 horas or Oculto: Kodi's `locale.use24hourclock`, and the skin's `kodyfin.noclock` hides the clock) and Color de acento.
  - *Color de acento.* Menta (the boards' `#5EE6B8`, the skin's own colours), Azul `#6CB6FF`, Lavanda `#B49CFF` or Ámbar `#FFC15C`, each a Kodi colour theme of the skin (`colors/*.xml`, Kodi's `lookandfeel.skincolors`) that changes the accent alone, so browsing costs nothing more. The row shows a swatch of it. Kodi reloads the skin to change the theme, which leaves a Python window on show without its controls, so Ajustes closes, waits until Kodi has let it go, sets the theme, waits for it and opens again on the same row.
  - *Ajustes de Kodi* opens Kodi's settings hub (below); *Acerca de* opens its dialog (1130), whose TMDb notice the section previews.
  - *Where each value lives.* Ours in plugin.video.kodyfin's settings, in a category Kodi's dialog for the plugin does not show; the player's switches in service.kodyfin's, which the player reads; Kodi's in Kodi's own settings, read and written over JSON-RPC, so Kodi's screens change them too and Ajustes shows it; the skin's in its settings (`kodyfin.noclock`, and the mirrors `kodyfin.hiderow.<name>` and `kodyfin.lessmotion`).
- **Kodi's settings, in our look** (built 29 November 2026, mockups 52 to 55): every window the hub leads to has our ground, type and focus, Kodi's own texts in Spanish, and the top bar with Ajustes on show (Up from the first control reaches it; Down or Back returns).
  - *The hub* (Settings.xml, mockup 52): ten tiles in two rows of five, each named with Kodi's own string so it matches the heading of the section it opens (Reproductor, Contenidos, Interfaz, Sistema, Servicios, Add-ons, Perfiles, Gestor de archivos, Información del sistema, Registro de eventos), with a line of ours under it. PVR and Juegos are left out: no live TV, no games. Back returns to Ajustes.
  - *A section* (SettingsCategory.xml, mockup 53), the window of the first five tiles: its categories on the left, the one on show kept at 20 % white while its settings have the focus, and the level under them; the settings on the right as 64 px rows (a value and a chevron, a switch, a slider, a colour, group titles), and the help of the focused one under them. Kodi builds every row from the window's templates (ids 7 to 15), so one set of templates draws every setting Kodi has. A button has one text offset for its name and its value, so the rows' text sits 32 px in rather than the board's 24, which keeps a value clear of the chevron.
  - *Its dialogs:* an add-on's settings (DialogAddonSettings.xml, mockup 54), Kodi's settings dialogs (DialogSettings.xml: the player's video, audio and subtitle settings, a profile, a source's content), our select dialog for every list (DialogSelect.xml, mockup 55, the value in use checked, an add-on's icon and summary where Kodi gives them, Aceptar for a multiple choice), a numeric pad (DialogNumeric.xml: the remote has no digits), the slider (DialogSlider.xml, a slim bar near the bottom so the picture shows), the file browser, the text viewer (as Leer más), the colour picker (swatches), Kodi's context menu (the item menu's look), yes/no and progress (DialogConfirm.xml), and the power menu (DialogButtonMenu.xml).
  - *The other tiles:* the add-on browser (AddonBrowser.xml, Kodi's menu on the left and the add-ons with icon, summary and version) and an add-on's page (DialogAddonInfo.xml, its actions as buttons), Información del sistema (SettingsSystemInfo.xml, PVR and the donation page left out), Registro de eventos (EventLog.xml), Gestor de archivos (FileManager.xml, two folders side by side) with its source dialog (DialogMediaSource.xml), Perfiles (SettingsProfile.xml), the screen calibration (SettingsScreenCalibration.xml), and the skin's own settings (SkinSettings.xml), which says kodyfin keeps its own in Ajustes and opens it. Kodi's own items name default icons we do not ship (DefaultAddonsRepo.png and the like): the rows draw ours instead, in the hub's style. These windows draw the clock under their rows, as its corner scrim is meant for artwork.
  - *Checked on the PC* (Kodi 22 RC2, in Spanish): every window above but the slider, which only playback opens; on the TV, still to do.
- **Seguir viendo** lists in-progress items first, then the next episode of each series, one card per series.
- **OK on a card:** Seguir viendo plays at once, from where it was left. Any other card opens the item page: a movie with its info, cast, versions and trailer; a series with its seasons and episodes. The item pages get their mockups (13 and 14) before milestone 4. A movie in progress offers Reanudar and Desde el principio as buttons; OK on an episode in progress asks where to start (mockup 10).
- **Navigation, after Netflix's TV app** (the user's choice, November 2026):
  - *Rows.* Left and Right move along a row: the focused title stays at the left edge and the row slides under it, and at the end the focus walks to the last title, which always ends whole on screen. No row wraps, as on Netflix: Right at a row's last title and Left at its first do nothing, on every screen. Up and Down move between rows: the row in focus sits right under the hero and the next one peeks in. Empty rows fold away and are passed over.
  - *Rows hidden in Ajustes.* Ajustes › Inicio has a switch for each row but Seguir viendo, which always shows: Top 10, Porque viste, Recomendado para ti, Novedades en pelis and en series, Explorar por género, De tus géneros sin ver, Termina la saga and Bibliotecas. The settings window sets the skin's bool `kodyfin.hiderow.<top10, because, recommended, latest_movies, latest_shows, genres, unwatched, saga, libraries>` while a switch is off (unset, the row shows). A hidden row folds away as an empty one does and Up and Down pass over it; it asks for nothing (its path goes empty) and never takes the focus, whatever it still holds. Hiding Bibliotecas hides its tiles only: they still load, as they name the library rows after them.
  - *Every row starts at its first title.* A row goes back to its first title when the focus leaves it (Up, Down or Back), so no row ever shows up scrolled. The one position kept is the way back from a page: Back on an item page returns to the same title of the same row.
  - *Back.* On a row, Back goes to the first title of the first row. From there it goes to the top bar, the menu, as Netflix's Back does, and Back on the bar returns to that title: Back never leaves Inicio.
  - *Top bar* (mockups 42, 43, 46, 48 and 49). Up from the first row with something reaches the bar on its place on show, Inicio; Left and Right move along it, without wrapping; OK opens a place; Down or Back returns to the row and title the focus came from, which kept its place. Left at a row's first title does nothing.
    - *Every window draws the same bar* (TopBar in Includes.xml) and marks its place on show: Inicio on Home, Buscar in Buscar, Mi lista on its page, Ajustes in Ajustes and in Kodi's settings windows. Item pages, person pages and grids mark none, and Up from their first row (an item page's buttons, the pills of a person page or a grid) lands on Inicio, the place they hang from.
    - *The places.* OK on Inicio shows Inicio from its start, every row at its first title, from Home and from any other window (Home's 5091, named by kodyfin.homefocus); Buscar opens Buscar, or brings back the one still open; Mi lista opens it (see Mi lista); Ajustes opens Ajustes (see Ajustes), the bar's one Ajustes action.
    - *Looks.* Pills of 52 px with a 26 px icon and the label at 22 px: white with dark text while focused, a soft fill (white at 10 %) for the place on show, quiet otherwise; the focused pill and the place on show in Inter SemiBold, the others in Medium, as the boards draw them. No card keeps the focus ring while the bar has the focus.
    - *Fading.* The bar fades out (200 ms) once the focus leaves the screen's first row and comes back with it; the clock stays (mockup 46). On Inicio and Mi lista it goes as the rows rise; on an item page below its buttons; on a person page as the page rises for its second row; on a grid below its first row, the grid then rising into the bar's room. In Buscar it stays: the keyboard never moves and the rows slide under the count line.
    - *Room.* Clear logos keep clear of the bar (it ends at 94): their box starts at 104, so they get 96 px of height on Inicio, Mi lista and the series page and 108 on the movie page, where they had 140 beside the rail. The item pages add mockup 48's scrim under the bar (the ground from 60 % to clear in 150 px). The person page sits 28 px lower than mockup 06.
  - *Waking.* After the device wakes from sleep, Kodi leaves no control in focus, so the first key press would only bring it back: a second after Kodi's System.OnWake the service sends the focus back to the row left on Inicio (Home's 9900), so no press is lost.
  - *Player.* Every Left or Right press moves 10 s and presses add up (Kodi's seek steps cut to −10 and +10 s; by default Kodi grows them, 10 s, 30 s, 1 min…); the jump comes 0.75 s after the last press, the bar showing the target meanwhile. Up, Down and OK show the controls, which open on the progress bar: OK plays or pauses, Left and Right move 10 s, Down reaches the buttons. The controls hide 5 s after the last key; Back hides them, and Back in full screen stops.
- **Plots** never scroll by themselves (Kodi's autoscroll moves in steps, and the user turned it down). The plugin cuts each one to the lines of its box with an ellipsis, measured with the font's metrics (kodyfin.fit). When the movie or series plot is cut, its page adds a Leer más button: the whole text in a panel over the page, Up and Down to move it, Back to close it, with no Python in between.
- **Item pages** (mockups 13, 14 and 33) name things as Inicio does: genres in Spanish (kodyfin.genres: "Ciencia ficción", not TMDb's "Sci-Fi & Fantasy"), quality as HD or 4K HDR on the meta line and the Versión button (resolutions such as 1080p only in the list of Elegir versión), durations as "1 h 28 min" or "1 h". Cast roles are said in Spanish or not at all (kodyfin.roles, the person page's line too): a character keeps its name ("como Columbus", "como Woody (voz)"), TMDb's words for a show's own people become Presentación, Narración, Jurado, Concursante or "como él mismo", and what Spanish cannot say without the person's gender, such as "Self" or "Self - Guest", leaves the name alone.
  - Both pages end with Reparto and Más como esta (the series page's under Reparto, as mockup 33 adds it). Up and Down move between the rows, each back at its first title when left; the page rises to show them, and the hero's text, or on the series page everything above Reparto, fades as it goes, so no line is left cut at the top.
  - A stronger left scrim than Inicio's keeps the meta line and its age badge readable over a bright backdrop: mockup 33's stops, stretched from its 1000 px to 1300. At 1000 px it is lighter than Inicio's where the meta line ends (x 1290: 0.33 against 0.40), and The Twilight Zone's white sky still showed through; at 1300 it is 0.59 there, and the right of the art stays clear.
- **Item menu:** a long press of OK (the remote has no menu key; C on a keyboard) opens the item's own menu: Reanudar or Reproducir, Desde el principio, Ver tráiler, Elegir versión, Ir a la serie, Añadir a Mi lista or Quitar de Mi lista (mockup 37), Marcar como visto, then whatever Kodi adds. It is Kodi's context menu window, the same one that asks where to resume, so both share the dialog style of mockup 10. Mockup 15. The line above the heading is in capitals but for a duration ("PELÍCULA · 2024 · 1 h 58 min"); on an episode it names the series and the heading is the episode's own title.
- **Loading:** nothing pops in. Our busy indicator (three dots that light up in turn, opacity only) shows after 300 ms, and a row still loading holds placeholder cards in the surface color that fade into the real ones. Mockup 16.
- **Watched:** whatever the server has as watched (UserData.Played; a series once all its episodes are) shows a white check in a dark circle at the top left of its poster, card, grid cell, episode and season tab: one mark everywhere, replacing the marks used so far. It is the server's own state, so it matches every Jellyfin client; playback and Marcar como visto write it there. Details (mockup 29): 32 px on posters, cards and episodes, 22 px before the label of a watched season's tab (a watched season is never fresh, so the mark and the accent dot never meet); each corner holds one thing (watched top left, 4K top right, chips such as SERIE and NO DISPONIBLE bottom left, progress along the bottom). A rewatch, watched and with a resume point (the server keeps both), shows the check and the bar together, and its page and menu offer Reanudar. On a Seguir viendo card the title or clear logo moves right of the mark.
- **Card captions:** the chip and the time left go on a line under the card ("T1 · E4 · quedan 23 min"), so the art, which often carries its own logo, stays uncovered.
- Rows load as the focus comes near (the first five at once, then each four rows ahead of the furthest reached) and hold at most 20 items.
- Seguir viendo refreshes as soon as playback stops.
- The hero follows focus and shows the logo (or the name in the display font), the rating, the meta line (with up to two genres; an episode shows its series' first) and three lines of plot, cut with an ellipsis when it goes on. The rating is the server's community rating, with TMDb's vote average as fallback, written with a decimal comma (8,1).
- **A tile's hero** (a library or a genre, mockup 27) is what OK opens, never half empty: its name in the display font, the count ("5.214 películas"), "Lo último: Hielo Fino, Doce Lunas y Kilómetro 9." (its newest, as many of three as fit on one line) and the hint "OK para verlas todas, con orden y filtros", over the backdrop of its newest title (a library) or of a well-rated one (a genre). A library's count and newest come with the Bibliotecas row, one light request per library; a genre's newest with the daily rows.

## Discovery: genres and recommendations

Every row here shows only what is on the server and not yet watched, so every card plays. The service computes these rows once a day and caches them, so Inicio stays fast.

**Genres**

- Inicio has a row of genre tiles, "Explorar por género".
- A tile opens a grid of that genre across every library kodyfin shows, with duplicates merged and the library grid's bar: Películas or Series, the sorts, Sin ver, 4K and a second genre (Library grid).
- Genre names come from the server's metadata. A small map merges near-duplicates, such as "Acción" and "Acción y aventura".

**Inicio rows, top to bottom**

| Row | Source | Rule |
|---|---|---|
| Seguir viendo | Jellyfin resume and next up | Always first |
| Top 10 de la semana | TMDb trending this week (films and series), matched against the server index | Ranked with big numbers, as on Netflix |
| Porque viste «título» | Jellyfin similar items for one of your last plays | The source title rotates daily |
| Recomendado para ti | TMDb recommendations of your best-rated and recently finished plays, matched against the server | Personal |
| Novedades en pelis / series | Server | As described above |
| Explorar por género | Server genres | Shortcut tiles |
| De tus géneros, sin ver | Server index scored by your taste profile | Well rated, never watched |
| Termina la saga | Collections you started (TMDb collections: the server has none visible to the user) | The next film in order |

The user does have a Trakt account and likes it for keeping things in sync (said on 29 November 2026, correcting an earlier note). TMDb (the user's own key) still feeds Top 10 and Recomendado para ti; Trakt comes back for scrobbling, watched history and the ratings, alongside Jellyfin. A free Trakt account allows one connected app, and Nuvio holds it today, so kodyfin takes it over when the user stops using Nuvio, or with Trakt VIP.

**Scoring**

- **Taste profile:** genre weights from what you finished in the last 12 months. Recent plays count more, and titles dropped before 20 % count against their genres. Trakt ratings add to it when they exist.
- **Candidate score:** taste match plus rating plus freshness, plus a boost when Trakt or TMDb also recommends it. Watched titles and repeats from the same collection are removed.
- **Variety:** at most two rows from the same source, and a title appears in one row only.
- **Daily rotation:** seeded by the date, so Inicio changes every day but not on every visit.
- **Computed once a day** by the service after its index sync and written to `discovery.json` next to the index (TMDb answers cached in `tmdb.json`); the plugin only reads it and drops cards watched since. First day about 75 s of light requests on the PC, then about 12 s a day. Both the sync and the rows wait until Kodi is idle (two minutes without a key, nothing playing) and pause as soon as someone uses it again; only the first build goes ahead at once.
- **Library filter:** Jellyfin's own suggestions mix libraries, so children's titles can show up in adult rows. The children's libraries (`rows.DISCOVERY_SKIP`; anime came back in on 29 November 2026) feed no recommendation row unless the row would otherwise be empty; Top 10 ignores the filter.
- **Trakt limits:** some Trakt methods are VIP only. If recommendations are limited on a free account, TMDb takes over without changing the row.

## Buscar and the person page

Agreed with the user on 29 November 2026, after a feasibility study of Kodi 21 and 22's source and timings measured from the dev PC.

- **A Python window.** Buscar is an `xbmcgui.WindowXML` whose XML lives in our skin (`script-kodyfin-search.xml`; Kodi looks there first), so our includes, fonts and colours apply, and Python fills its lists. A skin-only window can't give live results. Kodi 21 starts a plugin call on every path change and can't stop the old ones (three run at once at most). Kodi 22 refreshes a list at most once a second. Skin timers count whole seconds. Kodi's own keyboard dialog is out too: its layouts come only from Kodi's system folder (Spanish has QWERTY only, and ABC has no ñ), and it serves every text input in Kodi.
  - It runs as a script of the plugin: the top bar's Buscar runs `RunScript(plugin.video.kodyfin,search)` (`default.py`, `resources/lib/searchwindow.py`). Measured on the PC (Kodi 22, from the key, three batches of 5): the window shows after 0.33–0.72 s (medians 0.37, 0.45 and 0.56 s, more while Kodi is busy), of which the window itself takes 40–70 ms once Python runs. Inside the already running `service.kodyfin` it showed after 0.10–0.17 s (median 0.13 s), but a service can't hold it: while Kodi stops a script it blocks its GUI thread (`CScriptInvocationManager::Stop` holds the lock the GUI thread takes every frame), and a window on show can only be closed by that thread. A service stops when it updates, and with Buscar on screen Kodi froze for 5 s to minutes in two tries. A script stops only when Kodi quits.
  - The script shows the window and sleeps 20 ms at a time: Kodi runs a window's callbacks (keys, clicks) in the thread that made it, while it waits. Between two sleeps it sends the search that is due and shows the rows that came in, so only that thread touches the window.
  - Not `doModal`: its `close()` always makes Kodi go back a window, whichever one is on show. Once Home is active (the history then holds Home alone) the script drops the window, which Kodi deletes without touching the screen, and ends.
- **Opening:** OK on the top bar's Buscar opens it, as Google TV's search icon does, with the focus on the key "a". Passing over Buscar opens nothing. Back from a result returns to the same result; opening Buscar again from the bar starts empty. A search window left behind closes once Home is active, and the bar brings back one still open (under a page opened from it), empty, instead of starting a second.
- **Keyboard (mockup 05):** the letters in a 7×4 grid with ñ, a 123 key, Espacio, Borrar and the mic key. The 123 page holds the digits, `. , - ' : & ! ? ¡ ¿ ( ) / + # % @` and abc, which turns the page back. The keys are static items of the skin (label: letter, label2: the 123 page), in the order of `kodyfin.search.LETTERS` and `DIGITS`; a test keeps both in step. A long query loses its start to an ellipsis, so the letters being typed stay in sight.
- **Live results:** one search 300 ms after the last key (to be tuned on the TV). Each search gets a generation number, and older answers are dropped.
  - Titles: `/Items?searchTerm` for films and for series, in parallel (30 each, for the copies merged away). Duplicates are merged through the server index (4K badge, Estrenos cine left out), at most 20 per row; before the index exists, by provider ids.
  - People: TMDb's person search from three letters on. Each of the first 10 candidates is looked up with `/Persons/{name}`, all at once, and kept only when the server has them with the same TMDb id.
  - Films and series show together as both arrive; people follow when they come, then the count line. Busy dots replace the count line when a search takes over 300 ms.
  - Measured from the PC: titles arrive 0.2–0.3 s after the pause, people up to 0.7 s. The server's own person search takes 0.75–1.6 s, too slow. In the window, on the PC: the first search of a session takes 0.6–0.8 s (new connections), later ones 0.4 s for the titles; ten person lookups can add up to a second, shown after the titles.
- **Rows:** Películas, Series and Personas.
  - Posters are 240×360, as in every other row, not the mockup's smaller ones, so the rows slide under a fixed header as on Inicio: the count line stays, the row in focus rises to the top and the one above fades. Four whole posters fit beside the keyboard.
  - Personas: a round TMDb photo (w185), the name, and the role from TMDb's department and gender (Actriz, Actor, Director, Directora, Guion; Intérprete when TMDb gives no gender). OK opens `?page=person&tmdb=<id>&name=<name>&from=BUSCAR` (the eyebrow over the name, mockup 06).
  - Watched titles carry the `watched` property (the shared layouts draw the mark); the item menu opens on a result as on any card (`menu.describe` travels with it).
  - The count line counts what is shown, with 20+ for a full row: with `searchTerm`, the server's TotalRecordCount is not a real total (12.4.0). A search that finds nothing says "Sin resultados para «…»".
- **Empty search:** the hint, and this week's Top 10 as suggestions: the cards Inicio's Top 10 row last listed (from `discovery.json`), which the plugin keeps in its page cache (`pages/top10.json`), so no request.
- **Navigation (the Netflix rules):**
  - Left from the keyboard's first column does nothing; Right from its last column reaches the first row with results; Left from a row's first title goes back to the keyboard. Up from the keys reaches the key above (the mic, Espacio or Borrar), and Down comes back to the same column. Up from those keys, or from the first row with results, reaches the top bar on Buscar, and Down there returns to the same key or title (kodyfin.search.barfrom).
  - Empty rows fold away. Rows start at their first title and go back to it when left.
  - Back on a row goes to the keyboard, Back on the keyboard to the top bar, and Back on the bar closes Buscar and returns to Inicio from its start (Home's 5091): Buscar's one way out by Back, where on the other screens Back on the bar returns to the row.
  - The bar marks Buscar as the place on show, so the window's own BUSCAR over the query went (mockup 49). The keyboard starts at 96 and the results at 688.
- **Mic:** Kodi offers Android's speech to text only inside its keyboard dialog (the VoiceRecognizer action, with no builtin or Python call).
  - So the mic key, and a long press of OK on the keyboard, open our restyled keyboard dialog (`DialogKeyboard.xml`, written by `tools/skin_keyboard.py`) in a voice mode (`Window(Home).Property(kodyfin.keyboard.voice)`): a mic in a circle that breathes while Kodi listens, Volver a escuchar, Usar el teclado and Cancelar. The dialog sends `Action(VoiceRecognizer,10103)` to itself as it opens.
  - Kodi writes what it heard into the dialog's text and leaves it open: Buscar confirms it as soon as the text changes, and searches it at once. With nothing heard and no key for 15 s, the dialog closes, as the remote's Back only deletes characters in Kodi's keyboard.
  - The mic key and the long press are Android only. It needs Kodi's microphone permission and a recognition service on the device: check them over adb when the TV is free.
- **Person page:** a `?page=person&tmdb=<id>[&name=..][&from=<eyebrow>]&t=<unique>` plugin page in the video window, opened from the Reparto rows and from Personas. The player's Reparto panel gets no link for now.
  - Data: one TMDb request, `/person/{id}` with its film and series credits and its translations appended, trimmed and kept a week in the add-on profile. Photo and bio come from TMDb: the bio in Spanish (Spain's first), else in English, cut to two lines with Leer más when it goes on, and the meta line "Actriz · 1984 · Sevilla" (role, birth year, town). Credit: "Filmografía y foto: TMDB". The name is in Inter Bold, as mockup 06 draws it.
  - The eyebrow says where the page was opened from, "REPARTO · ÁMBAR (2023)", only from a Reparto row.
  - The UI never says "servidor" (the user's rule, 29 November 2026): what the server has is "Disponible", the rest "No disponible". This supersedes mockup 06's wording.
  - Filters: Todo (the default), Disponible, Películas and Series, one at a time, applied with OK. Todo and Disponible carry their counts ("Todo · 34", "Disponible · 12"); a pill whose filter finds nothing hides. The filter on show is a white pill, focus is the 4 px ring. Each row's heading counts all its titles under the filter, though a row shows 20.
  - Two rows of 20, ordered by popularity:
    - "Disponible": server posters, 4K badge, SERIE chip, watched mark, duplicates merged.
    - "No disponible": TMDb posters, dimmed with transparency and a cool tint (Kodi draws no greyscale), with a NO DISPONIBLE chip.
    - On the right of the row in focus, a line about the focused title: "Ámbar · 2023 · como Lucía" (a role, said as Reparto says it, else the work: "Dirección, Guion"; "Serie" after a series' name).
  - One entry per title, cast and crew merged. Left out: talk, news and reality shows, appearances as themselves (Self, Himself, Herself, Él mismo…), adult titles, thanks, and titles not out yet (no date, or a later one).
  - Matching: credits are matched to the server index by TMDb id and type, through an index on those two columns that the service creates. While there is no whole index, the server's own list of the person's titles (`/Items?personIds=`, 1.4 s) stands in. A Reparto row gets its people's TMDb ids from the server in one `/Items?ids=` request; a person the server has no TMDb id for is looked for on TMDb by name when the page opens, keeping the one credited with the title. Without TMDb (no key, no answer, no match) the page shows the server's titles alone.
  - OK on a title not on the server opens a small dialog in the item-menu style (the title, its kind and year) with Ver tráiler when TMDb has a trailer (Spanish first, then English, kept a week), and otherwise the line "No disponible". A long press does the same.
  - Navigation: the page opens on the first poster of "Disponible", or of the other row when that one is empty. Up from the first row reaches the pills, and Up from the pills the top bar, on Inicio; Left at a row's first title or the first pill does nothing. The page rises while the second row has focus, the header and the bar fading. Rows start at their first title and go back to it when left; Back on a row goes to the first title of the first row, and Back there to the page before, on the same person of its Reparto row (or to Buscar). Back from an item page opened here returns to the same poster.
- **Logos:** TMDb logos are dropped: TMDb had one for only 2 % of the titles the server has none for.
- **Attribution:** TMDb's notice and logo go in an Acerca de dialog in the style of mockup 10 (with kodyfin's version), plus the credit on the person page. Ajustes opens it from its last section, Acerca de. The logo is TMDb's short blue one, rendered once from its SVG (`tools/skin_assets.py tmdb`).

## Data layer

All data comes from the Jellyfin API with a normal user token, plus TMDb. A local index of the server makes every cross-check instant.

| Need | Source | Notes |
|---|---|---|
| Libraries | Jellyfin user views | Types `movies` and `tvshows` make Inicio's Bibliotecas and library rows, in server order; others are ignored |
| Seguir viendo | Resume items + next up | Merge, in-progress first, one card per series |
| Novedades | Latest items per library | Pelis: the "Novedades Películas" library. Series: latest episodes, grouped by series |
| Grids and search | Items query | Paged with start index and limit; `ProviderIds` always requested |
| Segments | Media segments endpoint | Empty on this server (none in 134 items sampled); TheIntroDB, IntroDB, AniSkip and chapter names stand in (Skips and the next episode) |
| Images | Item images, resized by the server | Posters about 300 px wide, backdrops about 1280 px |
| Cast, people, logos | TMDb API, user's own key | Spanish first, English fallback; cache 7 days |

- **Check every endpoint against the server's own OpenAPI document before using it.** Add it to `tools/check_server.py` and run it. Jellyfin moved several user routes in 10.9, and 12.0 removed the legacy `/emby/` routes. On 12.4.0 every endpoint in this spec is documented.
- **Documented routes only:** `/UserViews`, `/UserItems/Resume`, `/Items/Latest`, `/Items` and `/Items/{itemId}`, with `userId` as a query parameter. The old `/Users/{userId}/…` routes are missing from the document but still served, and JellyCon 1.1.0 depends on them, so `check_server.py` probes them to warn us before a server update breaks JellyCon.
- **Filters that save work:** `is4K` (the index's 4K flag without reading media sources), `minDateLastSaved` (incremental index sync), `minDateLastSavedForUser` (Trakt catch-up), `groupItems` on `/Items/Latest` (latest episodes per series), `isPlayed` (the ids the user watched, for the grids' Sin ver) and `isFavorite` (Mi lista). The grids' sorts, filters, counts and letters come from the server index, so they need no `nameStartsWith`.
- **Library names:** strip the numeric prefix for display ("01.- Novedades Películas" becomes "Novedades Películas"). Keep the server's order; Ajustes can leave a library out of Inicio (Ajustes, Inicio).
- **Server index:** a SQLite file in the add-on profile. It holds the Jellyfin id, library, type, title, year, TMDb, IMDb and TVDb ids, date added (for a series its newest episode's), a 4K flag, genres and community rating. Build it on first run in pages of 500, then update it with items changed since the last sync. Rebuild it fully when it is older than 7 days.
- **Duplicates:** group items by TMDb id across libraries (fallback IMDb id, then title and year). Show one card with a 4K badge if any version is 2160p (its meta line then says 4K too), and play the highest resolution by default. "Elegir versión" in the context menu picks another one, and a setting caps resolution or bitrate if the server's upload can't keep up. A film watched in one library counts as watched in all of them: the service marks its other copies, with the date it was watched, right after playback and after each daily sync.
- **Logos:** the server's logo image, else the title in the display font. TMDb logos were dropped (see Buscar and the person page).
- **Attribution:** TMDb is free for non-commercial use as long as it is credited, so its required notice (“This product uses the TMDB API but is not endorsed or certified by TMDB”) and logo go in an Acerca de dialog, with a short credit on the person page.

## Trailers

- **Sources:** the server's remote trailers first (YouTube links in Jellyfin's metadata: 172 of the 400 newest movies in November 2026; no local trailer files), then TMDb's videos for the item, Spanish first, then English.
- **Playback:** Kodi's official YouTube add-on (`plugin.video.youtube`, 7.4.4 on Kodi 22), with `plugin://plugin.video.youtube/play/?video_id=<id>`. It plays without an API key; keys are only needed for search and browsing. On first use it asks to run its setup wizard, so our wizard turns `kodion.setup_wizard` off.
- **Where:** a Tráiler button on the item page. A muted trailer behind the item page's hero is a later option, off by default, because Light comes first.
- It installs as a dependency of our add-ons from Kodi's official repository.

## JellyCon integration

JellyCon plays, streams and reports progress, and its code stays untouched. We call its play URL, read its window properties and set a few of its settings. Checked against JellyCon 1.1.0 (22 November 2026).

| Need | How |
|---|---|
| Play | `plugin://plugin.video.jellycon/?mode=PLAY&item_id=<id>`, plus `auto_resume` in ticks (0 starts from the beginning), `media_source_id` for "Elegir versión", `audio_stream_index` and `subtitle_stream_index` |
| Resume | Our plugin asks with its own dialog (mockup 10) and always passes `auto_resume`. Without it JellyCon opens its own dialog, whose "Resume from" text is hardcoded in English |
| What is playing | Home window properties `currently_playing_id` (item id) and `now_playing` (JSON) |
| No double prompts | JellyCon has its own segment skipper (media segments, set to Ask by default) and a play-next prompt when an episode stops past 90 %. The setup wizard turns both off: the five `*_skipper_action` settings to 2 (Do nothing) and `promptPlayNextEpisodePercentage` to 100 |
| No background work | JellyCon's service feeds widgets for skins that use them: every 20 s library values and a background image, every 5 minutes random lists, bulk image caching while the screensaver runs (every item of the server and its images, as soon as our screensaver starts), and a monitor for Kodi's context menu. kodyfin uses none of it, and on the Streamer that work came back as stutters every few seconds, so the wizard sets `background_interval` and `random_movie_refresh_interval` to 0 and `cacheImagesOnScreenSaver` and `override_contextmenu` to false |
| Its dialogs | The skin ships its own ActionMenu, BitrateDialog, PictureViewer, PlayNextDialog, ResumeDialog, SafeDeleteDialog and SkipDialog, matched by file name |
| Login | Our add-ons log in with their own Quick Connect session. JellyCon keeps its own, and saves it to a file only when "save user" is on, so we never read it |

## Live TV: dropped

Dropped on 29 November 2026: the household never watches live TV. The plan to bring Samsung TV Plus and Pluto TV through SlyGuy's add-ons, IPTV Merge and IPTV Simple, its feasibility study and mockups 12 and 18 to 24 stay in git history (commit 67bf219) should it ever come back.

## Playback service

The service runs inside Kodi and does three jobs during playback: skip segments, scrobble to Trakt and refresh rows. It finds the playing item through JellyCon's `currently_playing_id` window property, so JellyCon stays untouched.

- **Skips and the next episode:** Saltar intro and Saltar resumen, the next-episode card with its countdown, and the marks on the seek bar, from five sources weighed by trust (Skips and the next episode, below).
- **Trakt scrobble:** our own Trakt API app with device-code login. Start, pause and stop are sent with progress and the ids from `ProviderIds`.
- **Trakt catch-up:** on Kodi start, send to Trakt history every item that Jellyfin marks as played since the last sync, with its played date. A local ledger stops anything being sent twice. This covers what you watch on the phone too.
- **One Trakt app only:** free Trakt accounts allow one connected third-party app, so this add-on must be it. Disconnect Nuvio and the rest.
- **Row refresh:** on stop, bump a Home window property that every row path includes, so Kodi reloads Seguir viendo. The service waits 3 s first, so JellyCon has reported the new position.
- **Back stops playback:** Back on the full-screen video stops it and returns, instead of Kodi's default of leaving the video playing behind the menus. The service installs a keymap for it (`userdata/keymaps/kodyfin.xml`); Back on the OSD still just closes the OSD.

**Audio, subtitles and cast in the player.** The OSD has one-press Audio y subtítulos, Reparto and Info buttons. Each opens a side panel built by our add-on: tracks come from Kodi's player stream API, and cast comes from the item's people or TMDb credits. Picking an actor opens their person page. The Info panel says what the item page says: the plot, rating, year and runtime, and for an episode its title, season and air date, without stopping the video. With direct play Kodi sees every embedded track; when the server transcodes, changing a track restarts the stream. What the panel holds, the delays, the pause screen and the rest: Player additions, below.

### Player additions

Built on 29 November 2026 (mockups 56 and 70 to 74). Tested on the desktop Kodi with a local video (`tools/test_video.py`: chapters, two audio and three subtitle tracks) and, for what needs a server item, with the dev bridge standing a real item in for what JellyCon plays (its `currently_playing_id` and `now_playing`), read only; nothing from the server was played, as that would change the user's watch history.

- **One Audio y subtítulos button** (mockup 73), where Audio and Subtítulos were: the user noticed that both opened the same panel, and Netflix has one button. Its name only, as Netflix's; the choices are in its panel, which opens on the audio track in use and stays open after a pick, so audio and subtitles can both change before Back.
- **The panel** (mockup 71) is one list that moves as a page (a grouplist of groups, so any number of tracks fits and what is hidden takes no room): AUDIO, SUBTÍTULOS (the household's language first, then the audio's, then the rest, 23 at most), SINCRONIZACIÓN, then for an episode Recordar para esta serie and Apagar al terminar este episodio, switches with a line of help each. Kodi centres subtitles on the whole picture, so the panel covers their right end; their left part shows when they come and go, which is what timing needs.
- **Sincronización** (mockup 56): Retraso del audio and Retraso de los subtítulos. Left and Right move them in Kodi's steps (0,025 s for the audio, 0,1 s for the subtitles, within ±10 s), the value said as "+0,2 s", "−0,075 s" or "0 s", with "OK vuelve a 0" or "sin retraso" under the name; OK returns to 0. While a delay has focus the dim lifts and the rest of the OSD fades out (200 ms), so the lips can be judged. The service sets the audio delay through JSON-RPC (`Player.SetAudioDelay`, Kodi 21 and 22) and the subtitle delay through Kodi's actions, as nothing else sets it: each opens Kodi's slider for a second, which the next built-in in the same batch closes, so it is never drawn.
- **What a series was watched with** (service.kodyfin's `remember_series`, on; Ajustes' "Recordar audio y subtítulos por serie", mockup 51): the tracks picked in the panel and both delays are kept per series (`series.json` in the service's profile, the newest 300) and come back as its next episodes start, as Kodi forgets choices per file and JellyCon's URLs change on every play. An audio track is found by language, then the same kind (audio description, original), layout, codec and title; one without a language by its place when the episode has as many tracks; subtitles by language and kind (forced or full), or off. Recordar para esta serie turned off forgets the series' choices; turned on, it keeps what plays then. The episode the last one said came next is known at once; any other waits for the service's look-up, up to 8 s, and nothing is chosen in a file's first 1.5 s, as Kodi opens the subtitles it picks (and a file's own saved choice) only after the picture.
- **Subtitles that set themselves** (`auto_subtitles`, on), when nothing was picked for the series: in Kodi's own language (Spanish) when the audio is in another one, the plain track before the one for the deaf, and the forced ones always: Spanish audio shows its forced Spanish track, found by flag or by title (many files only name it "Forzados"), else none. An audio track picked by hand brings its subtitles along. Kodi itself has no setting for "only when the audio differs", so it keeps showing forced subtitles in the audio's language (`locale.subtitlelanguage` forced_only) and the service does the rest as each file starts.
- **Our subtitle style** (mockup 72), Kodi's own settings (`kodyfin.kodisettings`), which the setup wizard applies and `tools/dev.py subtitles` meanwhile: Inter Medium at Kodi's size 42 (about 44 px on a 1080p screen), our white, one band round the whole subtitle in the ground colour at 60 % (Kodi's square box: libass leaves 6 px round the text and draws no rounded corners, and Kodi's blur blurs the letters, not the band). Kodi 21 and 22 take subtitle fonts only from `special://home/media/Fonts/`, so the font is copied there from the skin first. ASS subtitles keep their own styles.
- **The pause screen** (mockup 70), as Netflix's: 5 s into a pause with no key (as the OSD closes), the paused frame dims by half, more on the left, and says what plays: ESTÁS VIENDO, the clear logo (a dark one gives way to the name, as on the hero) or the name in the display font, the episode line, the plot in four lines (`fit.PAUSE`) and "Termina a las 18:21" (Kodi's finish time, which moves on while paused; "… y se apaga" with Apagar al terminar). It is a modal skin dialog that opens itself (`Custom_1170_Pause.xml`), so the first key is its own: any key, Back and OK included, closes it and does nothing else, and the player is back as it was, paused with its seek bar. Not over the OSD, another dialog or JellyCon's resume.
- **¿Sigues ahí?** (`still_there`, on): an episode that is the third in a row to play with no key pressed (the first, started by hand, counts; episodes chain only through the next one the service found, and any key starts the count again) asks before the next starts by itself. The question is the next-episode card's (mockup 64: Seguir viendo and Salir instead of its countdown), so the service says it (`kodyfin.np.stillthere`) and, when nobody answers, stops playback at the episode's end.
- **Apagar al terminar este episodio** (mockup 71): the panel's switch, for an episode, off again with the next file; the OSD's end time says "termina a las 18:21 y se apaga". Playback stops 1.5 s before the end, so nothing plays next, and Kodi stays idle: the TV sleeps by itself, by Google TV's own energy settings (Kodi cannot turn it off). The next-episode card shows nothing then (`kodyfin.np.sleep`).
- **Chapters**: the file's chapters (Kodi's `Player.Chapters`, which leaves the last chapter's pair out, so each end counts as the next start) are mockup 65's 2 px ticks on the seek bar, and a long press of Left or Right in full screen jumps to the previous or next chapter (Kodi's ChapterOrBigStep actions; back goes to the chapter's own start after its first 5 s), never past the last one, where Kodi would step 10 minutes instead. The keymap holds those long presses only while a file with two or more chapters plays: a long press that does something makes Kodi wait for each press's release and stops a held key from repeating, so the 10 s presses and a held Left or Right stay as they are everywhere else (on the OSD's bar they always are). No chapter images. Chapters named Intro, Recap or Credits are segments, not ticks, once the segments plan is built.
- **Direct play or converting** (mockup 74): the Info panel says under REPRODUCCIÓN how JellyCon plays (`playback_type` in its `now_playing` window property): "Reproducción directa · 4K HDR" (direct play or a direct stream) or "Convirtiendo · 1080p" with what that costs; while it converts and another version exists (another file of the item, or a copy in another library kodyfin shows), Elegir otra versión, in focus as the panel opens, offers them through the plugin's version action, which goes on from where playback is. Not tried on the PC: it plays from the server.

**When a film ends** (the user's request, 29 November 2026, after Nuvio and Netflix):

- **Recommendations over the credits.** When a film's credits start (a sure credits mark, else the last 60 s: Skips and the next episode), a panel rises over them with related titles from the server: its similar items and TMDb's recommendations that the server has, watched ones left out. OK opens its page; Back keeps the credits. It steps aside while a scene after the credits plays. Episodes keep the next-episode card instead.
- **No me gusta, Me gusta, Me encanta.** The same panel, and the end of the last episode of a series, ask for a rating with three buttons, as Netflix does. It goes to Jellyfin as the user's own data (likes, and a favourite for Me encanta), so it needs no account, and the recommendation rows read it. Trakt can take it too if the user ever opens an account. The item page gets the same three buttons (Netflix's Valorar).
- Mockups first, with the playback service milestone.

### Skips and the next episode

Proposed on 29 November 2026, for the user's approval (Open decisions), after measuring what the household watches and studying Netflix, Prime Video, Disney+, Max, Plex, Infuse, Crunchyroll and Nuvio (Arc and upstream). Mockups 60 to 67. JellyCon's own skipper and play-next stay off (JellyCon integration).

**What the sources know.** A read-only sample on 29 November 2026: 74 episodes of the 26 series in Seguir viendo, Next Up and the last watched; 92 episodes of 23 Japanese anime from Series Anime (this account has played none yet: Fribb's list tells anime from the library's western animation, 170 of its 400 series); 30 films.

| Source | Series | Anime | Films | How exact |
|---|---|---|---|---|
| Jellyfin media segments | 0 % | 0 % | 0 % | The server has none |
| Chapter names in the file | Credits 24 %, intro 9 %, recap 9 % | Intro 25 %, credits 15 % | 0 % | Exact when a release keeps the service's own marks (Intro, Skip Intro, Credits, Recap, OP, ED, NEP); some are wrong: a 2 s intro, one Intro chapter to the end, Credits two minutes before the story ends |
| IntroDB (introdb.app, by IMDb id) | Intro 38 %, credits 41 %, recap 22 % | Intro 72 %, credits 71 % | Credits 10 % | Mostly one submission each, from any release. Against service chapters: intro start within 2 s 54 %, within 5 s 67 %; recaps 10 s early where a release opens with a logo; credits 1 s to 2 min apart; junk such as an 8-minute recap or 5 s of credits |
| AniSkip (MyAnimeList id via Fribb's list) | | Mapped 95 %; opening 61 %, ending 49 % | | Several releases per episode: 45 % of answers match our file's length within 2 s, 29 % differ by over 30 s; with the length matched, 32 % have an opening. Wrong mappings give another episode's times |
| TheIntroDB (by TVDb id) | Not measured | Not measured | Not measured | Its API answered HTTP 500 to every request for the whole study (an outage). The one source that matches the release, by the file's length |

Per series, some intro mark for 13 of the 26 series and 22 of the 23 anime; a sure intro mark (below) for 8 % of the series' episodes and 53 % of the anime's.

**Trust.** A mark is *sure* when it comes from the server's segments; from chapters in a file with three or more of them; from TheIntroDB with the release matched (its group's length within 3 s of the file) and two or more submissions; from AniSkip with the episode length within 3 s; or from two sources within 2 s of each other. Any other mark is *probable*. Marks that cannot be right are dropped: an intro under 10 s or over 3 min, a recap over 4 min, credits under 10 s, anything past the file's end or another release's length beyond it, an intro in the last 40 %. Only sure marks act by themselves (a skip, a countdown); probable ones offer the button or the card.

**Saltar intro and Saltar resumen** (mockups 60 to 62):

- The button shows when the segment starts, bottom right 96 px from the edges as on Netflix, with "Intro · termina en 1:08" beside it, and takes the focus: OK jumps, Back hides it for this segment, Left and Right seek 10 s (it stays while still inside), Up and Down open the controls. It stays for 10 s of playback, as on Max (Nuvio's users found less too short), then fades; a seek into the segment shows it again. While paused it waits.
- With the controls or the seek bar on screen it rises 124 px over the bar (200 ms) and keeps the focus for as long as the segment runs, so OK, OK still skips after it faded; Down reaches the bar.
- The jump lands 1 s before a probable mark's end (Max: "the last second of the intro") and on a sure mark's end. Kodi's seek is frame-accurate, unlike Nuvio's next-keyframe seek that lands seconds late on the Streamer. No busy dots for 1.5 s after our own jump: a spinner after a skip reads as a fault.
- Defaults. Intro: *Preguntar, y sola al ver seguidos*: once Saltar intro is pressed in a series (and the jump is not undone), that series' intros skip by themselves for the next six hours, with a sure mark or one from the source just confirmed. Resumen: skipped by itself when the series' previous episode ended under 12 hours ago (the recap of what you just saw), else the button. Each can be set to Preguntar siempre, Saltar sola or No avisar. No setting per series: the binge rule gives each series its own behaviour.
- After a skip made by itself: "Intro saltada" with Ver la intro, focused, for 5 s; OK goes back to the segment's start and ends the binge rule for that series.
- Openings and endings sung over the story (AniSkip's mixed-op and mixed-ed) get no button: skipping them skips the story. A preview after the credits counts as credits; anywhere else it gets Saltar avance, like an intro.

**The next episode** (mockups 63 and 64):

- A card at the start of the credits, bottom right (800 × 208, the dialog's surface): the next episode's image, SIGUIENTE EPISODIO EN 7 S, its title, "T2 · E7 · 49 min", Ver ahora (focused) and Ver créditos. OK plays it now; Back or Ver créditos hides the card and the credits run on. It rises over the bar with the controls, which keep the keys; Up from the bar returns to it.
- The countdown is 10 s of playback (Netflix about 5 s, Max 15 s, Plex 15 s on TV): in the eyebrow, and an accent line growing along the card's foot in ten 1-second steps. A pause holds it; a seek back before the credits hides the card until they come again. It runs only on a sure credits mark and never earlier than 5 minutes before the end; otherwise the card has no countdown and the next episode starts when this one ends. With no credits mark at all the card shows for the last 20 s, without a countdown.
- A new season says EMPIEZA LA TEMPORADA 3. After three episodes in a row without a key (Netflix: three episodes and 90 minutes on TV), ¿Sigues ahí? replaces the countdown with Seguir viendo and Salir, and playback stops at the end. The series' last episode gets the rating (mockup 39); the last one available of a running series gets the rating and Más como esta, with "El 8 llega el 6 dic." from Próximamente. Apagar al terminar este episodio shows nothing and stops.
- Stopping at the credits counts as watched: the server only marks a stop past 90 %, which a long ending can miss (Nuvio has this open), so after a sure credits mark the service marks it, as Marcar como visto does.
- A scene after the credits (IntroDB's post-credits scene, TheIntroDB's credits in two pieces, or over 20 s of picture after the credits end) is never covered: the next-episode card waits for it to end, and the film panel (mockup 38) steps aside while it plays.

**Marks on the seek bar** (mockup 65). Recap, intro and credits, with the preview that follows them, are a lighter band on the track (60 % white on 22 %), the played part in the accent over them, for sure and probable marks alike. One label at the bar's start, the segment playing (brighter) or the next one ahead, as two would overlap; CRÉDITOS at the end. While seeking, the time names where the jump lands ("1:52 · Intro"). The file's chapters, an approved addition, are 2 px ticks; chapters named Intro, Recap or Credits are segments, not ticks. A film's credits mark has a gap where a scene after them plays.

**Ajustes** (mockups 66 and 67): Reproducción, group Saltos: Intro, Resumen, Siguiente episodio (En 5 s, En 10 s, En 15 s or Sin cuenta atrás), Al acabar una película (Mostrar or No mostrar) and ¿Sigues ahí?. Each value opens a side panel in the grid panels' style; OK picks and closes, Back closes. Acerca de credits the sources: TheIntroDB asks for it, IntroDB and AniSkip appreciate it.

**How it works**

- *Sources, in this order for each kind of mark:* the server's media segments; chapter names; TheIntroDB `/v4/media` by the series' TVDb id (else TMDb, else IMDb), season and episode, the episode's own TVDb id (which pins it whatever the numbering) and the file's length (`duration_ms`, which picks the release); IntroDB `/segments` by IMDb id, season and episode (`is_movie` for films); AniSkip `/v2/skip-times/{malId}/{episode}` for anime, mapped through Fribb's anime-lists (TVDb or TMDb season and episode offset to a MyAnimeList id), only where the mapping names the season or the server numbers episodes in absolute order, and with `episodeLength` matched afterwards; and for credits alone, the distance from the end that the series' other episodes agree on within 5 s (probable). The surest mark of each kind wins; two that agree make it sure.
- *Requests:* in the look-up thread the service already starts for each item, all at once, with 3 s timeouts; playback never waits for them. The next episode's marks are fetched once the current one passes its middle, so its intro is known before it starts. Answers are kept in the plugin's profile beside the server index, by item and file length: found 30 days, nothing found 3 days, failures 1 hour. Fribb's list (1.2 MB compressed) is fetched weekly in the daily idle work and kept as its 7,500 TVDb and TMDb rows. TheIntroDB's terms allow this use (client-side, non-commercial, caching for a personal library, no bulk collection); a source that fails, as TheIntroDB did, only means fewer marks.
- *No Python on the timeline:* the service publishes each item's plan once (each kind's start, end and trust, the next episode) as Window(Home) properties. Two custom skin dialogs, the skip button and the next-episode card, open and close themselves by comparing `Player.Time(secs)` with those properties every frame (`Integer.IsGreaterOrEqual` takes an infolabel on both sides). Kodi gives keys only to modal dialogs, and a custom dialog with a `<visible>` condition is modeless unless its root says `modality="modal"` (Kodi's `CGUIWindowManager::HandleAction`, `ApplicationSkinHandling.cpp`), so both say so. With the OSD open, the OSD draws its own Saltar intro over the bar and takes the focus on it while a segment runs; the card stays a dialog, and `OsdOnTop` gives the OSD back the keys as it already does for JellyCon's dialogs. Nothing on screen depends on the service's 0.5 s tick, and no window is held by the service, which froze Kodi with Buscar.
- *The service's part:* the 10 s window's start after a seek into a segment, the skip itself (`xbmc.Player().seekTime`, which Kodi runs with `accurate`: from the keyframe before, decoded to the exact frame), the timer for a skip made by itself, Back on a dialog, the binge memory, the countdown's seconds (one property a second, only while the card counts), the switch to the next episode through our play action with the ground and busy dots covering it, and the watched mark. It reacts to Kodi's seek, pause, resume, start and end events rather than polling faster, ignores a position that jumps without a seek (a frame stamped 0 flashed Nuvio's button), and keys every decision to JellyCon's playing id, so a reading from the episode that just ended cannot advance twice (another Nuvio bug).
- *Kodi 21:* if its conditions lack an infolabel on both sides or `Player.Time(secs)`, the service sets the dialogs' visibility itself on its tick, at most 0.5 s late.
- *JellyCon:* the wizard sets its five `*_skipper_action` to 2 and `promptPlayNextEpisodePercentage` to 100 (JellyCon integration); until the wizard exists, by hand on the TV and the PC, as the dev bridge refuses other add-ons' settings. SkipDialog.xml and PlayNextDialog.xml stay in our look for whenever JellyCon shows them.
- *Build steps* (milestone 8): the rules in `kodyfin.segments` (kinds, trust, plausibility, merging, landing, the windows, the countdown) with the three clients and Fribb's table, tested with pytest on sanitised answers; the service's part; the two dialogs, the OSD's own button, the rising, the bar's labels and seek target, and the busy dots held back (the chapter ticks are built: Player additions); Ajustes and Acerca de; JellyCon's switches in the wizard; then the TV checks below and the user's verdict on the defaults.

**Against Nuvio Arc**, the user's benchmark for skips (1.2.0-arc.4 and upstream NuvioTV, read 29 November 2026):

| | Nuvio Arc | kodyfin |
|---|---|---|
| Sources | Chapters, IntroDB, AniSkip (via Simkl), Anime-Skip (needs a client id), the media server's markers | Server segments, chapters, TheIntroDB, IntroDB, AniSkip (via Fribb's list) |
| The right release | Not checked: AniSkip asked with length 0, IntroDB has none | TheIntroDB by the file's length; AniSkip within 3 s; IntroDB checked against the file's end |
| Trust | The first source with a mark wins, and auto-skip trusts it | Sure or probable; only sure marks act alone |
| Button | Bottom left, 10 s with a draining strip, focused | Bottom right as Netflix, 10 s of playback, focused, time left beside it; over the bar with the controls |
| Landing | Next keyframe: seconds late on this very Streamer (issue 3902) | Frame-accurate, 1 s early on a probable mark |
| Auto-skip | Per kind, at once, silent, then a spinner (1851, open) | Per kind, plus *sola al ver seguidos* (asked in 4485, open), "Intro saltada · Ver la intro", no spinner |
| Next episode | At the outro when it ends near the end, else at 99 %; autoplay off by default; 3 s countdown once a source is found | At a sure credits mark, 10 s of playback, held by a pause; else no countdown and the next at the end |
| Early credits marks | A Credits chapter before the last scene fired the card and auto-next (4853, open) | Chapters are sure only in full chapter sets; no countdown earlier than 5 min before the end |
| Watched at the credits | Not marked when leaving at the outro (4482, open) | Marked after a sure credits mark |
| Timeline | Chapter ticks; segments asked for (2067, open) | Segments with their label, chapter ticks, the seek target named |
| Fixed there, avoided here | Auto-hide tied to Android's animation scale; the button flashing at a glitch to 0; partial results hiding complete ones; an Anime-Skip intro with no end skipping the whole episode; wrong anime seasons | Skin animations and playback time; jumps without a seek ignored; merged per kind; open-ended marks dropped; exact mappings only |

**Risks, and what the TV must confirm:**

- The two modal dialogs open and close by themselves over full-screen video, with OK, Back, Left, Right, Up and Down as designed, under and over the OSD, the seek bar and the pause screen.
- Precise seeks on the Streamer: time to resume after a jump in 1080p and 4K direct play and in a converted stream (which restarts the conversion), with the busy dots hidden.
- Episode to episode through JellyCon: no Inicio between them, no resume question, progress and the watched mark right, Seguir viendo updated.
- The button within a second of the mark, the countdown's line smooth, and the service's CPU while playing (top over adb).
- A source down for hours (TheIntroDB during this study), wrong community marks and anime numbering are the data risks: covered by the cache, trust levels, the plausibility rules, Ver la intro and exact mappings only.

## Visual system

- **Screensaver:** our own, `screensaver.kodyfin` (mockups 40 and 41): a Python screensaver whose window lives in the TV skin (`screensaver-kodyfin.xml`), in the visual system. It starts after 5 minutes without a key, only outside playback: Kodi starts none while a video plays and keeps its own dim over a paused one (`screensaver.usedimonpause`). The setup wizard sets `screensaver.mode` to `screensaver.kodyfin` and `screensaver.time` to 5; until it exists, `tools/dev.py screensaver on` does. Kodi's own screensaver sets in before Google TV's, so Kodi keeps its window while idle (to check on the TV: Android's screensaver and sleep take Kodi's window away, and the slowness after idle may come from that).
  - *What it shows:* the titles of Seguir viendo, Mi lista, Top 10 and Novedades, one from each in turn, each title once with the line of the first that has it: "SEGUIR VIENDO · T2 E5 · QUEDAN 17 MIN" (the next episode without the time), "EN TU LISTA", "N.º 2 DE LA SEMANA", "NUEVA ESTA SEMANA" ("NUEVOS EPISODIOS ESTA SEMANA" for a series with new episodes, "NOVEDADES EN PELIS" or "EN SERIES" once older than a week). Each shows its backdrop full screen (1920 px wide, sized by the server) dimmed 16 % under a scrim a little stronger than the boards' (from the text's edge .85, .50 at 30 %, clear from 55 %: with a real logo the text block is taller than the boards' name, and over bright art its line or plot fell to 2:1 contrast), its clear logo (a dark one gives way to the name, as on the hero; the line over a wide logo, or the plot under it, follows the height it is drawn at, which Kodi's texture database tells) or its name in the display font at 84, 60 or 44 px (in two lines when even 44 does not fit one), one line of plot cut with an ellipsis, and the time and date ("domingo, 29 de noviembre": Kodi's own month and day names are capitalised). Titles without a backdrop stay out, and each start begins at another title. With nothing cached, the clock alone moves.
  - *Few requests:* images, and once a day at most Mi lista. The titles come from what the plugin keeps for Inicio, its page cache (`kodyfin.screensaver`): Seguir viendo, Novedades en pelis and en series as the rows last listed them (trimmed to what a slide needs), and Top 10 (`top10.json`) ranked as `discovery.json` ranks it today. Mi lista comes from its page's cache when that listed it within a day, else the screensaver lists the favourites itself (one light request, 5 s at most, kept a day in its own `mylist.json`), so its titles show without Mi lista having been opened; titles the heart took out since stay out (kodyfin's record). Each backdrop starts loading 17 s before it shows, out of sight, and at most two are in memory.
  - *Motion: none but fades,* the one exception to Motion's durations. Each backdrop stays still for 20 s and crossfades into the next in 1.5 s; two layers take turns, the upper one fading in over the lower or out to show it, so a crossfade never dips through the ground. The text and clock fade out in 0.6 s as the crossfade starts and fade in at the other end of the screen as it ends, bottom for one title and top for the next, so nothing burns into an OLED. The window fades in over 1 s, and the first backdrop after it. The user turned down a slow drift (scale 1 to 1.08 and a 40 px pan, as mockup 40's notes had it) on 29 November 2026: it looked erratic, and on the TV slow sub-pixel pans judder and keep the GPU busy.
  - *Waking:* Kodi ends the screensaver on the first key and swallows that key, so nothing under it moves or opens; the dialog closes over the window it covered, fading out in 300 ms.
  - *Giving way:* with a screensaver set, Kodi keeps the screen on (on Android FLAG_KEEP_SCREEN_ON, through its OS screensaver inhibitor), and as Kodi has no DPMS on Android, only an empty `screensaver.mode` lets it go. So after an hour (screensaver.kodyfin's `give_way` setting, in minutes, 0 for never; Ajustes may offer it) the screensaver sets the mode aside (its profile's `away.json`), and Google TV's own screensaver and sleep take over, by its energy settings; Kodi's screensaver, and the show, stay on until a key. That key puts the mode back; should Kodi end first (stopped while the TV slept), service.kodyfin puts it back at its start. Checked on the PC (a minute instead of the hour). To check on the TV: how soon after the hour Google TV's ambient mode or sleep sets in (its Energía settings decide), that waking the TV with the remote brings Kodi back on Inicio with the mode back (`tools/dev.py screensaver` shows it), and that a Kodi stopped while the TV sleeps (`adb shell am force-stop org.xbmc.kodi`) has it back at its next start.
- **Resolution:** skins are laid out at 1920×1080, and Kodi draws them at its GUI size. A 4K interface is not possible on the Streamer: with Kodi's videoscreen.limitgui at Ilimitado and a restart, Kodi still gets a 1920×1080 surface from Google TV (measured 29 November 2026); video still plays at 4K.

One dark look, with color used only where it means something, applied to every window Kodi can open. The values come from the mockups.

| Token | Value | Use |
|---|---|---|
| Ground | `#0A0B0E` | Backgrounds |
| Surface | `#15171C` | Keys, library tiles, dialogs |
| Line | `#2E323B` | Borders, field underline |
| Text | `#F4F5F7` / `#C9CCD3` / `#A3A7B0` / `#8A8F99` | Titles / body / meta / quiet |
| Accent | `#5EE6B8` (Menta; Ajustes offers Azul `#6CB6FF`, Lavanda `#B49CFF` and Ámbar `#FFC15C`) | Progress, availability, "new" only |
| Focus (TV) | 4 px white ring, scale 1.06 | The focused card or key |
| Display font | Archivo Expanded 800 | Title fallback when there is no logo |
| UI font | Inter 400 to 700 | Everything else |
| Mono font | JetBrains Mono 500 | Year, runtime, season and episode, counts |
| Radius | 12 / 14 / 20 px | Posters / cards and buttons / dialogs |
| Card sizes (1080p) | 240×360, 352×198, 300×225 | Poster (larger than the mockups, see below) / landscape / library tile |

- **Text for the sofa.** The layout, cards and spacing follow the mockups; only the text is a little larger than they draw it, by role (Font.xml): dialog titles 36 px, row titles 32, plot 26, meta line, buttons, menu rows and episode plots 24, small meta, cast names, episode titles and season tabs 21, captions under cards 19, hints 17. The plugin measures button labels, season tabs and age badges at these sizes (kodyfin.pages). A first try that also enlarged cards and rows lost the look, so sizes beyond the text stay as drawn, with two exceptions the user asked for: posters of 240×360 and cast photos of 168 px. With those posters Inicio no longer fits both rows, so its rows scroll under a fixed hero as mockup 03 shows: the focused row sits right under the hero, the next one peeks in at the bottom and the one above fades. Rows run off the right edge, the next card cut by it, as on Netflix, but the focus always stops on a whole card. From 96 a row shows seven whole posters, the seventh ending at the edge (mockup 47); the focus stops at the sixth, as the edge would cut the seventh's zoom and ring, so at a row's end the seventh place stays empty.
- **Every window, restyled.** The skin implements every window Kodi can open. Estuary is only a reference for control ids and behaviour; none of its styling is copied.
- **Add-on windows too.** Kodi looks for an add-on's window file in the active skin first, so the skin ships its own version of any JellyCon dialog with the same file name.
- **Definition of done:** a checklist of every window (home, video library, item info, OSD, seek bar, keyboard, select, context menu, power menu, yes/no, progress, busy, notifications, all settings screens, add-on settings, file browser, add-on browser and info), each restyled and checked on the TV.
- **Fonts:** all three are under the SIL Open Font License, so the skin bundles them. Archivo goes in as its static Expanded ExtraBold file, so we do not depend on how Kodi handles variable fonts.
- **Kodi draws no SVG or CSS.** Icons are PNG rendered from the mockups' SVG paths, rounded corners come from mask textures, and the focus ring and scrims are PNG textures that stretch (9-slice). `tools/skin_assets.py` builds them, and the fonts, from the values in this section.
- **No card shadows.** Kodi clips each list item to its layout box, so a soft shadow would be cut; on the dark ground it barely shows anyway.
- **Real artwork, not text, on cards.** The mockups print titles on cards because their artwork is placeholder gradients. With the server's artwork, posters show the poster alone (the title is part of it) and landscape cards use thumbs that carry the logo, or the backdrop with the clear logo on top; the title in the display font is only the fallback.
- **No live blur.** Gradients only as scrims over artwork.
- **Missing art never shows a hole.** Each title or series gets one of twelve fallback tones from the mockups' palette, always the same; the hero falls back to the poster blurred by the server (Jellyfin's `blur` image parameter), and a card or poster with no art shows its tone with the clear logo, or the name in the display font (centred like a book cover on posters). A clear logo too dark for our ground (mean luma of its opaque pixels under 0.30, measured once per logo from a small PNG and cached) gives way to the name. A year repeated in an item's name ("Título (2026)") is dropped, and long titles step down from 84 to 60 or 44 px so they fit.

### Motion

Light does not mean static. Every move animates only position, scale and opacity, which Kodi does cheaply, and lasts 160 to 300 ms so the app feels quick and smooth.

| Moment | Effect | Timing |
|---|---|---|
| Focus on a card or key | Zoom to 1.06 while the white ring fades in | 160 ms, ease out |
| Moving along a row | Smooth scroll that settles on the card | 240 ms, ease out |
| Hero change | Backdrop crossfade; logo, meta and plot fade in rising 12 px | 300 ms, after 200 ms of steady focus |
| Section change | Content fades and slides 24 px | 200 ms |
| Dialogs | Fade in, scaling from 0.96 | 180 ms |
| Side panels | Slide in from the right | 260 ms, ease out |
| Skip button, next-episode card | Rise 16 px and fade in; with the controls or the seek bar, up 124 px over the bar. The countdown's line grows in ten 1-second linear steps, the one other exception to the durations, as it is a clock | 220 ms; 200 ms; 1 s a step |
| OSD | Fades in and out | 180 ms |
| Leer más | The whole plot fades in over the page; Back closes it | 200 ms |
| Busy indicator | Three dots, each fading up and back in turn; shown only after 300 ms | 240 ms per dot |
| Loading row | Placeholder cards fade into the real ones | 200 ms |

- The hero waits for steady focus, so fast scrolling does not flash backdrops.
- An optional slow zoom on the hero backdrop is off by default, because a constant animation keeps the GPU busy.
- Menos animaciones (Ajustes, Inicio; the skin's `kodyfin.lessmotion`) turns the moves that only decorate into plain fades: no zoom on focus (cards, keys, the cast's photos, the skip button), dialogs and Leer más without their scale, windows, Ajustes' panes and notifications without their slide. Rows and pages still scroll and rise, as that is where things go. The player's side panels still slide: they go with the player's work.
- Built with Kodi skin animations (`<animation>` with tween and easing) and the containers' `scrolltime`.

## Touch skin (phase 2)

The phone gets its own skin on top of the same plugin and service, and it ships after the TV skin.

- **Landscape only.** Kodi's Android activity is locked to landscape, so the phone layout is landscape too.
- **Fixed rail with labels** and touch targets of at least 56 px, instead of the TV's top bar.
- **No focus-driven hero.** Tapping a card opens its detail page, and the play button on Seguir viendo cards plays directly.
- **Rows scroll by swipe.** Back is the Android back gesture.
- **Wide screens:** declare a resolution close to the phone's 20:9 aspect next to 16:9, so the layout is not stretched. Verify how Kodi picks between them.
- **Little community help:** Kodi's own touch skin, Estouchy, is no longer maintained.

## Repo, build and setup

One GitHub repo builds a Kodi repository on every push. The TV installs from it once and updates itself after that.

```text
kodyfin/
  addons/
    script.module.kodyfin/    shared code without Kodi imports: Jellyfin and TMDb clients, server index, dedupe, scoring
    plugin.video.kodyfin/     rows, grids, search, person pages
    service.kodyfin/          segments, Trakt, track memory, daily rows, row refresh
    skin.kodyfin.tv/          TV skin
    skin.kodyfin.touch/       phone skin (phase 2)
    screensaver.kodyfin/      our screensaver; its window lives in the TV skin
    script.kodyfin.setup/     setup wizard
    repository.kodyfin/       points Kodi at the published repository
  tests/                      pytest with sanitised API fixtures
  tools/build_repo.py         zips + addons.xml + addons.xml.md5
  tools/check_server.py       endpoints against the server's OpenAPI, JellyCon's legacy routes, libraries
  tools/jellyfin_login.py     Quick Connect login that saves the dev token in .env
  tools/dev.py                adb loop: push, reload, capture, log, back to Estuary
  tools/devbridge/            dev-only Kodi add-on that installs what dev.py stages (never published)
  tools/test_video.py         a local video with chapters and tracks, to test the player
  .github/workflows/          tests and build, then publish to GitHub Pages
  docs/spec.md                this document
  docs/mockups/               mockup renders (PNG) and their canvas sources
  .env.example                local dev settings; the real .env is git-ignored
  CLAUDE.md
```

Kodi installs from a Kodi repository (zips plus an `addons.xml` index), not from source, and it downloads without logging in. That is why the published repository is public and why nothing personal goes into the repo.

Setting up a new device:

1. Install Kodi from the Play Store and allow unknown sources.
2. Add the GitHub Pages URL (https://vicparramain.github.io/kodyfin/) as a file source and install the repository zip.
3. Install the setup wizard from that repository and run it.
4. Installing the wizard pulls everything else in as dependencies from the sources our repository lists: our add-ons and the skin, JellyCon (Jellyfin's repository), and YouTube (Kodi's official repository).
5. It applies Kodi settings: Spanish language with the region "España (24 horas)" (the language pack defaults to "Canarias (12 horas)"), subtitles (`kodyfin.kodisettings`, with the skin's Inter Medium copied to `special://home/media/Fonts/` first: Player additions), refresh-rate matching and audio passthrough as the TV allows, and no ".." parent folder items (`filelists.showparentdiritems` off, which the service also keeps off), which would otherwise sit before an item page's buttons. For Netflix-style seeking it keeps only the 10 s seek steps (`videoplayer.seeksteps` −10 and 10), so each press adds 10 s. For a light interface on Android TV boxes it turns off navigation sounds (`audiooutput.guisoundmode` 0) and the low-volume noise (`audiooutput.streamnoise` off): with them, every key press kept the audio output busy for a minute (Android's audio service at 20 % of a core on the Streamer) and the first press after it closed had to open it again. It also turns off JellyCon's own skip and play-next prompts (see JellyCon integration).
6. It logs in to Jellyfin with Quick Connect, asks for the TMDb key and runs the Trakt device login.

- **Secrets policy:** server URL, user names, tokens, the TMDb key and the Trakt client secret are entered on the device and stored in add-on settings, never committed.
- **Dev loop:** Claude Code runs on the computer, not in the cloud, so it can reach the server, the APIs and the TV. That computer runs Windows without admin rights; Kodi 22 from the Microsoft Store installs without them and serves for quick checks (`tools/dev.py --pc`), while the TV gives the final check. The TV is also the household's, so ask before taking it over. For each change, push the add-on over adb, reload the skin, compare an `adb exec-out screencap -p` capture with the matching mockup and read `kodi.log` over adb. The published repository on GitHub Pages is for real installs and updates.
- **Dev token:** `tools/jellyfin_login.py` logs in with Quick Connect and saves the token in `.env`, so no password is typed anywhere.
- **Installing over adb:** on Android 14 adb can read Kodi's folder and rewrite files in it, but cannot create new ones. `tools/dev.py push` stages an add-on in `/sdcard/kodyfin-dev`, which Kodi can read, and a dev-only add-on, the dev bridge, copies it into place and reloads the skin. The bridge is called through Kodi's JSON-RPC, so "Allow remote control via HTTP" is on with a password, and Kodi has to be the app in front: Android freezes it in the background.
- **Way back:** before a skin under development becomes active on the TV, `tools/dev.py` must be able to switch Kodi back to Estuary, because a half-built skin can leave no menu to get out of it.
- **adb on the Streamer:** wireless debugging needs the Streamer on Wi-Fi (it can't be turned on over Ethernet) and may need pairing again after a reboot. With USB debugging on, the Streamer also takes adb on port 5555, which needs no pairing code. Android platform-tools runs from a plain folder, so it needs no admin rights.
- **Tests:** pytest with recorded, sanitised API responses for prefix stripping, duplicate grouping and the Seguir viendo merge.

## Experience additions (approved 29 November 2026)

The user approved these, each with a mockup first where it shows something new:

- **Pause screen, as Netflix's:** a few seconds into a pause, "Estás viendo…" with the title, episode, plot and the time it would end. Built (Player additions).
- **¿Sigues ahí?** after three episodes in a row without a key, and **Apagar al terminar este episodio** in the player's panel: playback stops at the end and the TV sleeps by itself. Built (Player additions); the question itself shows in the next-episode card.
- **Real surround sound:** the user has a soundbar. The wizard turns Kodi's passthrough on for the formats the soundbar decodes (Dolby Digital, Dolby Digital Plus with Atmos, DTS, TrueHD); today the Streamer decodes 5.1 itself.
- **Subtitles that set themselves:** Spanish when the audio is not Spanish, forced ones always, in a legible style of ours (our font, a good size, a soft dark band); remembered per series with the audio track and the delays. Built (Player additions).
- **Nuevo episodio and Nueva temporada labels** on series in Seguir viendo, Mi lista and the rows.
- **Próximamente** for followed series: the next air date from TMDb on Mi lista and the series page, and a quiet notice on Inicio when it arrives.
- **Inicio fresh after hours asleep:** back to the top with Seguir viendo reloaded and the focus set, as Netflix does.
- **¿No sabes qué ver?** on Inicio: a title we have, not watched, that fits the taste profile, with another on demand.
- **The saga's page:** a film of a collection gets a row with the whole saga in order, watched marks on.
- **Direct play or converting** shown in the player's Info panel, offering another version when the server has to convert. Built (Player additions).
- **A remote button for Kodi:** documented for the user (Button Mapper), no code.
- **What Kodi does best, used** (approved the same day; fluidity first, so all are settings or small pieces):
  - A larger video cache for 4K from a server reached over the internet (150–200 MB instead of 64 MB, Kodi's cache settings), for fewer stops.
  - A short wait after the TV changes refresh rate (videoscreen.delayrefreshchange 1–2 s), so the first seconds of sound are not lost on the HDMI handshake.
  - Dolby Vision and HDR10+ checked in direct play on the Streamer.
  - The phone as remote and keyboard (Kore or Yatse, over the JSON-RPC Kodi already serves): Buscar accepts text sent from the phone, and the web server gets a strong password.
  - Missing subtitles searched and downloaded from the player's subtitle panel (OpenSubtitles' Kodi add-on, a free account).
  - Chapters: thin marks on the seek bar and a jump to the next or previous chapter when the file has them, with no chapter images (they often come out black). Built (Player additions).
  - Declined: a cinema mode for smart lights (the household has none).

- **Thumbnails while seeking (trickplay)** were declined: the friend's server makes none, and generating them on the Streamer would cost fluidity, which comes first (the user, 29 November 2026).

Profiles were declined: the household shares one Jellyfin user, so there is no per-person Seguir viendo or Mi lista to keep apart.

## Build order

Each milestone ends with something running on the TV, compared with its mockup where there is one.

0. **Dev loop.** Dev token with Quick Connect, server check, adb over the network, the dev bridge that installs add-ons in Kodi's folder, JellyCon logged in, `tools/dev.py` with its way back to Estuary, and desktop Kodi 22 for quick checks.
1. **Static Inicio on the TV.** Fonts, colors, rail, clock and placeholder rows, with focus and motion. Compared with mockups 01 and 02.
2. **Inicio with real data.** Seguir viendo, Novedades en pelis and the hero, with server-resized images. First tests, and CI that runs them and builds the zips.
3. **Play.** JellyCon with `auto_resume`, Back stops playback, and Seguir viendo refreshed on stop.
4. **Pelis and Series.** Mockups 13 to 16 first (movie page, series page, item menu, loading), then the item pages (movie: info, cast, versions, trailer; series: seasons and episodes), the item menu and our resume question (one Kodi window, see Item menu), the busy indicator and loading rows, library rows, library grid, and the server index with duplicates.
5. **Player.** OSD, seek bar with segment marks, audio and subtitle panel, cast panel, info panel, and JellyCon's dialogs restyled.
6. **Buscar and TMDb.** Person page, then the Buscar window with its own keyboard, live rows and mic, and TMDb's attribution (see Buscar and the person page).
7. **One Inicio and a design pass.** Mockups 25 to 33 are done and decided. Pelis and Series fold into Inicio with the Bibliotecas row; the rail keeps Buscar, Mi lista and Ajustes (a top bar since, with Inicio); the grid gets its sort, filters and letters; the watched mark goes everywhere; and the twelve problems of the design review are fixed. Then Mi lista, our own screensaver, and Ajustes: our settings screen on the top bar with Kodi's own settings in our look, brought forward from milestone 9 because Kodi's settings were out of reach (the user's request, 29 November 2026); mockups first. Ajustes and Kodi's settings windows were built the same day (see Ajustes).
8. **Playback service.** Segment sources, skip button, up next, track memory per series, and when a film ends: recommendations over the credits and the three-button rating.
9. **Every other window.** The definition-of-done checklist in Visual system.
10. **Discovery.** Genres, the daily rows and Trakt.
11. **Distribution.** The repository on GitHub Pages with its two sources, and the setup wizard. The repository itself comes earlier, with the CI of milestone 2.
12. **Touch skin.**

Live TV was milestone 6 until the user dropped it (see Live TV: dropped).

## Open decisions

- [x] Project name and add-on ids: kodyfin.
- [x] Default version for duplicates: always the highest resolution.
- [x] Login: our own Quick Connect session; JellyCon keeps its own (see JellyCon integration).
- [x] Novedades en series: every series library but Series infantiles (Series, Miniseries, Series Anime and Documental Series), the series with the newest episode first. Series Anime came back in on 29 November 2026: the household watches anime.
- [x] Estrenos cine is never shown: its copies are poor and the user never watches them. No row in Pelis, no card for a film only there, and a film it shares with another library plays and lists the other copy (rows.HIDDEN_LIBRARIES; the server index still reads it for duplicates).
- Skips and the next episode (proposed 29 November 2026, mockups 60 to 67), each with the recommendation first:
  - Intro: *Preguntar, y sola al ver seguidos* (the series skips by itself once you skipped it), or Netflix's *Preguntar siempre*.
  - Resumen: skipped by itself right after the previous episode, else the button; or always the button.
  - Countdown to the next episode: 10 s of playback, or Netflix's 5 s, or Max's 15 s.
  - A probable credits mark: the card without a countdown, the next episode at the end; or the countdown anyway.
  - The button bottom right as on Netflix, rising over the bar with the controls; or always over the bar, as in mockup 07.
  - IntroDB as a source beside TheIntroDB and AniSkip (it covers 38 to 72 % of what was sampled); Anime-Skip left out (it needs a client id per user).
  - No setting per series (the binge rule covers it); or a Saltar intro switch per series in the item menu.
- [x] Person page default filter: Todo.

## CLAUDE.md for the repo root

The rules Claude Code follows live in [CLAUDE.md](../CLAUDE.md) at the repo root. Keep it in step with this spec.

## Sources

- [JellyCon play_utils.py](https://raw.githubusercontent.com/jellyfin/jellycon/master/resources/lib/play_utils.py): the `currently_playing_id` window property and progress reporting to Jellyfin, the play parameters (`auto_resume` in ticks) and the resume dialog with its English text.
- [JellyCon 1.1.0](https://github.com/jellyfin/jellycon) (22 November 2026): `intro_skipper_utils.py` and `playnext.py` for its own skip and play-next prompts, `utils.py` for `auth.json`, and `resources/skins/default/720p/` for the dialogs a skin can replace.
- [Kodi WindowXML.cpp](https://raw.githubusercontent.com/xbmc/xbmc/master/xbmc/interfaces/legacy/WindowXML.cpp): an add-on window is looked up in the active skin first.
- [Kodi Android manifest](https://raw.githubusercontent.com/xbmc/xbmc/master/tools/android/packaging/xbmc/AndroidManifest.xml.in): the main activity is `sensorLandscape`.
- [TheIntroDB Jellyfin plugin](https://github.com/TheIntroDB/jellyfin-plugin): intro, recap, credits and preview by TMDb id; the API key is optional.
- [TheIntroDB API document](https://theintrodb.org/openapi.yaml) (v4.0.0; api.theintrodb.org points to it): `/v4/media` keyed by TVDb (TMDb and IMDb resolved), `tvdb_episode_id` pins an episode, `duration_ms` picks the release, `details` adds confidence and submissions; 30 requests per 10 s and 5,000 a day without a key. [Terms](https://theintrodb.org/terms), section 4: client-side, non-commercial use; a media player may cache marks for its user's own library (4.3); no bulk collection; attribution requested. Its API answered HTTP 500 to every request from 13:45 to past 14:30 on 29 November 2026.
- [IntroDB API document](https://api.introdb.app/openapi.json) (1.0.0): `/segments` by IMDb id, season and episode, or `is_movie` with a post-credits scene; confidence and submissions, no release matching. [Terms](https://introdb.app/docs/terms): media players and non-commercial projects permitted, no crawling for bulk data, attribution appreciated; the data is published under the ODbL. Infuse 8.4 uses it with TheIntroDB ([Firecore](https://firecore.com/blog/infuse-84-extras-intros-and-favorites)).
- [AniSkip API document](https://api.aniskip.com/openapi.json) (2.5.1) and [code](https://github.com/aniskip/aniskip-api) (MIT): `/v2/skip-times/{malId}/{episode}` with op, ed, mixed-op, mixed-ed and recap, and the length of the release each mark was taken from. No terms or limits published.
- [Fribb's anime-lists](https://github.com/Fribb/anime-lists): `anime-list-mini.json`, MyAnimeList ids with the TVDb and TMDb season and episode offset of each entry, built from Anime-Lists and anime-offline-database and updated every few days. A plain file on GitHub with no licence stated: kept on the device for lookups only, never redistributed.
- [ARM](https://arm.haglund.dev/docs): ids across anime sites, TVDb and TMDb seasons but no episode offsets, so split seasons map wrong (Nuvio replaced it for that reason).
- [Max: playback options and controls](https://help.hbomax.com/Answer/Detail/000002510): Skip Intro and Skip Recap land on the segment's last second and disappear after 10 s; the next episode plays after 15 s; Back dismisses it to watch the credits.
- [Netflix: Are you still watching?](https://help.netflix.com/en/node/114059) (after 3 episodes and 90 minutes on TVs), [Autoplay next episode](https://help.netflix.com/en/node/121518) (per profile), [Skip Intro's origin](https://about.netflix.com/en/news/looking-back-on-the-origin-of-skip-intro-five-years-later) ("only when needed", one click), and [a study of its countdown](https://gcn.com/netflix-s-countdown-button-needs-about/22969) (about 5 s; the button still shows with autoplay off).
- [Plex Player Experience](https://forums.plex.tv/t/player-experience/857990): Skip Intro and Skip Credits Disabled, Manually (default) or Automatically; Up Next during the final credits with the video minimised; a 15 s countdown on TV.
- [Nuvio Arc](https://github.com/ysosrs123/NuvioTV-Fork) (1.2.0-arc.4) and [NuvioTV](https://github.com/NuvioMedia/NuvioTV): `SkipIntroRepository.kt`, `ChapterSkipIntervals.kt`, `SkipIntroButton.kt`, `PlayerNextEpisodeRules.kt`, the release notes, and issues 3902 (lands late), 3748 and 4563 (button flashes), 4853 (early credits card), 3481 (double advance), 4482 (not marked watched), 1367, 1851, 2029, 4485 and 2067.
- [Kodi's VideoPlayer.cpp](https://raw.githubusercontent.com/xbmc/xbmc/master/xbmc/cores/VideoPlayer/VideoPlayer.cpp) (`SeekTime` seeks with `accurate`), [ApplicationSkinHandling.cpp](https://raw.githubusercontent.com/xbmc/xbmc/master/xbmc/application/ApplicationSkinHandling.cpp) (a custom dialog with a `<visible>` condition is modeless unless `modality="modal"`), [GUIWindowManager.cpp](https://raw.githubusercontent.com/xbmc/xbmc/master/xbmc/guilib/GUIWindowManager.cpp) (keys go only to modal dialogs) and [GUIInfoManager.cpp](https://raw.githubusercontent.com/xbmc/xbmc/master/xbmc/GUIInfoManager.cpp) (`Integer.IsGreaterOrEqual` with infolabels on both sides, the `secs` time format).
- [TMDB API FAQ](https://developer.themoviedb.org/docs/faq): free for non-commercial use with attribution, and the notice text.
- [Trakt limits free users to one connected app](https://troypoint.com/trakt-limits-users-to-one-connection/) (TROYPOINT, July 2026).
- [Jellyfin 12.0 release notes](https://jellyfin.org/posts/jellyfin-release-12.0/): legacy `/emby/` routes removed, plugins rebuilt for 12.0.
- [Claude Code in the cloud](https://code.claude.com/docs/en/claude-code-on-the-web.md): cloud sessions run off your machine with limited network access; local sessions run on it.
- [Jellyfin Movies API (10.11 SDK)](https://webysther.github.io/jellyfin-sdk-python.github.io/api_10_11/docs/MoviesApi): `/Movies/Recommendations` with category and item limits.
- [Jellyfin forum: suggestions mix libraries](https://forum.jellyfin.org/printthread.php?tid=12607): the server has no option to keep a library out of suggestions.
- [Kodi 22 Piers RC2](https://androidpctv.com/?p=59066): the final release is coming to the repositories and Google Play.
- [adb on the Google TV Streamer](https://community.home-assistant.io/t/android-debug-bridge-google-tv-streamer-not-working/955714): wireless debugging works only over Wi-Fi and may not survive a reboot.
