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
  segdb["Segment DBs<br/>TheIntroDB, AniSkip"]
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

One screen, Inicio, holds everything, as Netflix's Home does: the user dropped Pelis and Series as places on 29 November 2026, because switching between them added friction. Navigation is a bar at the top, as on Netflix and Google TV (mockups 42, 46, 48 and 49, option A, the user's choice on 29 November 2026, replacing the left rail): icon and label pills Buscar, Inicio, Mi lista and Ajustes at the top left, the clock at the top right. It fades out (200 ms) when the focus leaves the first row and comes back with it. Content starts at 96 px (5 % of the width, as Netflix) instead of 168. Up from the first row (or the buttons of a page, or Buscar's keyboard) reaches the bar; Down or Back returns; Left at a row's first title does nothing. The item, person and player screens open from Inicio and Buscar. Labels below are the Spanish UI strings.

| Screen | What it shows | Data |
|---|---|---|
| Rail | TV: icons only; it never expands. Touch: fixed, always labelled | Static |
| Inicio | Hero of the focused item. Rows: Seguir viendo, Top 10 de la semana, Porque viste «…», Recomendado para ti, Novedades en pelis and en series, Explorar por género, De tus géneros sin ver, Termina la saga (see Discovery), then Bibliotecas, a row of tiles in the style of the genre tiles that opens each library's grid (mockup 27, the user's choice over a Ver todas card per row): one 352×176 tile per library in server order, movies and series together, with its newest backdrop, its name and its count (one per title, as its grid counts them, from the server index). Then one row per library in server order (Películas, Series, Miniseries, 4K, Cine clásico, Infantil, Anime, Documentales…), its 20 latest items (one card per title, 4K when any copy is), titled without the numeric prefix and without a count, as Netflix does. Estrenos cine gets neither. Novedades Películas keeps its tile, the only way into its grid, but no row: Novedades en pelis already shows its newest | Resume and next up merged; the server's "Novedades Películas" library; latest episodes grouped by series; per-library latest |
| Library grid | Every item, with sorting (Recién añadidas, Título, Año, Valoración) and filters (Sin ver, 4K, Género) as the big streaming apps offer them, and a jump by letter. Mockups 30 to 32: a bar of pills (Ordenar, Sin ver, 4K, Género, Quitar filtros) whose panels look like the player's side panels, the count shown ("412 de 5.214") and the letters on the right while sorted by title. Each library keeps its order; filters reset when the grid is left. Opened from Inicio's Bibliotecas row (the big library tile that opened each row of Pelis and Series was rejected as ugly). Built as below (Library grid) | Server index, then the posters by ids |
| Mi lista | The user's favourites (Jellyfin's IsFavorite, so every Jellyfin app shows the same list), split into Películas and Series as two rows under a hero, as on Inicio (mockup 34; mockup 36 when empty), the last added first: kodyfin keeps the date it adds each title, as Jellyfin keeps none, and titles added from another app go last. Opened with OK on the rail's heart. Added and removed with a heart button on the item pages, the same line in the item menu, and Me encanta after a film. Built as below (Mi lista) | Favourite films and series, in one request |
| Buscar | Own keyboard with a mic key. Live results in three rows: Películas, Series, Personas | Jellyfin search plus TMDb people |
| Item detail | Hero, play or resume, version (HD or 4K), seasons and episodes, Reparto and Más como esta rows | Jellyfin item plus TMDb credits |
| Person | TMDb photo and bio. Filmography in two rows: "Disponible" and "No disponible" (dimmed), with filters | TMDb person plus the server index |
| Player | Kodi's player through JellyCon. Skip button, segment marks on the seek bar, up next card. One-press Audio, Subtítulos, Reparto and Info buttons that show the current choice and open a side panel | Our service |

- **Library grid** (built 29 November 2026, mockups 30 to 32):
  - *One card per title.* The titles come from the server index, so a film in two copies is one card under any sort and filter, the count counts cards ("412 de 5.214"), and 4K means any copy is 4K: the badge and the filter alike (Películas has 94 such films, though only one of its own copies is 4K). The server is asked only for the ids the user has watched (Sin ver) and for the posters on show, 120 at a time. Without a whole index a library grid pages the server as before, its filters applied there, with no Género panel and no letters.
  - *Sorts.* Recién añadidas is when a film arrived, and for a series when its newest episode did, so a series with a new season comes first. Título compares names without case or accents and passes over a leading article (El, La, Los, Las, Lo, Un, Una, Unos, Unas, The, A, An: the user's choice), so "El Padrino" goes under P and "The Batman" under B, and the letters follow the same rule while the title shows whole; titles that start with a digit or another script go under #. Año puts the newest first and Valoración the best rated (the server's community rating, TMDb's); ties go by title. A library's sort (and each genre grid's) is kept in the plugin's profile.
  - *Pills.* Ordenar and Género open their side panels at the row in use; OK picks and closes, Back closes. Sin ver and 4K turn on or off at once. Quitar filtros shows while a filter is on, and the focus goes on to Ordenar as it hides. The Género panel lists only the genres something is left of under the other filters, alphabetically with their counts, and says which filters those are. 4K shows only for films.
  - *Letters.* While sorted by title the letters run down the right: Right from the last column reaches them at the focused poster's letter, which is marked; letters with nothing are dimmed. OK shows the grid from that letter's first title, with the focus on it, as Jellyfin's own TV app does: listing everything before it would take seconds on the Streamer for the large libraries. Up from its first row reaches the pills, and the letters reach the rest.
  - *Navigation.* Up from the first row reaches the pills (it used to wrap to the last poster). Each pill, row and letter opens its own URL, so Back from an item page returns to the same sort, filters and letter. Back on the grid or its pills leaves it, to where it was opened from; Back on the letters returns to the grid.
  - *Genre grids* (Explorar por género) are the same grid across every library kodyfin shows, with Películas and Series first in the bar, so series can be browsed by genre too. There, Género narrows the genre's titles to a second one.
- **Mi lista** (built 29 November 2026, mockups 34, 36 and 37):
  - *What it lists.* The favourite films and series of every library, in one request (`isFavorite`) with what their cards need; a favourite episode, which other apps allow, is left out, as Mi lista holds films and series. One card per title (the server index merges the copies, 4K when any copy is) and no title only in Estrenos cine, at most 100 a row. The page keeps what it listed for its rows, which ask the server for nothing and load again only when what they show changed (a version of it in their path).
  - *Order.* kodyfin's record (`mylist.json` in the plugin's profile, kodyfin.mylist) keeps when kodyfin added each title: those come first, the last added first, and the rest follow in the server's order, the newest on the server first. A listing that saw every favourite also tells the record which titles are favourites, so the item menu knows an episode's series without asking the server.
  - *Adding and removing.* The movie and series pages get a Mi lista button before Marcar como vista: the heart empty, or full and white once the title is in the list (any copy of a film). OK fills or empties it at once and the plugin tells the server; should the server say no, the heart goes back. The item menu has the same line, "Añadir a Mi lista" or "Quitar de Mi lista", before Marcar como vista; on an episode it saves its series, and a season tab has none. A film leaves the list in every copy. Anything else that saves a title, such as Me encanta, calls `kodyfin.mylist.add` or the plugin's `?action=mylist&id=..&on=1`, which also tells the skin.
  - *A full row.* When a page's buttons do not fit their row (a film in progress with a trailer, two versions and a long plot), the main action keeps its label and the others become round icons, the focused one named on the line under the row with its value or, for Mi lista, whether the title is in it (mockup 37).
  - *Navigation.* The rail's heart is the one way in, so the rail can move without Mi lista noticing: from Inicio or Buscar the video window opens on it, and over a page of the video window it opens as the next page. It opens on the first title of its first row with titles; Up and Down move between the rows, entering each at its first title; Back on a row goes to the first title of the first row, and Back there returns to where Mi lista was opened from. Left reaches the rail as on every page, where the heart marks Mi lista as the place on show. A poster opens its page, and Back there returns to the same title. A row with nothing folds away. When the top bar replaces the rail, its Mi lista pill takes the heart's actions (RailHeart in Includes.xml) and its mark of the place on show (the Rail's mylist_if), and Mi lista's rows follow the bar's keys as every page does: Up from the first row to the bar, Left at a first title nothing.
  - *Empty* (mockup 36): the heart, "Aún no has guardado nada", how to save, and this week's Top 10 to start from. Its text already names Me encanta, which comes with the end-of-film rating.
  - *Where Kodi differs from the boards.* MI LISTA is set in the eyebrow's mono at 19 px without the board's letter spacing, which Kodi has no way to draw. A clear logo in the hero keeps clear of MI LISTA, so it gets 96 px of height where Inicio's has 140.
- **Seguir viendo** lists in-progress items first, then the next episode of each series, one card per series.
- **OK on a card:** Seguir viendo plays at once, from where it was left. Any other card opens the item page: a movie with its info, cast, versions and trailer; a series with its seasons and episodes. The item pages get their mockups (13 and 14) before milestone 4. A movie in progress offers Reanudar and Desde el principio as buttons; OK on an episode in progress asks where to start (mockup 10).
- **Navigation, after Netflix's TV app** (the user's choice, November 2026):
  - *Rows.* Left and Right move along a row: the focused title stays at the left edge and the row slides under it, and at the end the focus walks to the last title, which always ends whole on screen. Up and Down move between rows: the row in focus sits right under the hero and the next one peeks in. Empty rows fold away and are passed over.
  - *Every row starts at its first title.* A row goes back to its first title when the focus leaves it (Up, Down or Back), so no row ever shows up scrolled. The one position kept is the way back from a page: Back on an item page returns to the same title of the same row.
  - *Back.* On a row, Back goes to the first title of the first row. From there it goes to the rail, the menu, as Netflix's Back does.
  - *Rail.* Left from a row's first title reaches its Buscar. It holds Buscar at the top, level with the clock, which opens with OK (as Google TV's search icon), the heart of Mi lista one step under it (OK opens Mi lista) and Ajustes at the bottom; Right or Back returns to the row left. Every window draws the same rail (the Rail include); Buscar's marks itself as the place on show, and item pages, grids and person pages reach it with Left too.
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
  - It runs as a script of the plugin: the rail's Buscar runs `RunScript(plugin.video.kodyfin,search)` (`default.py`, `resources/lib/searchwindow.py`). Measured on the PC (Kodi 22, from the key, three batches of 5): the window shows after 0.33–0.72 s (medians 0.37, 0.45 and 0.56 s, more while Kodi is busy), of which the window itself takes 40–70 ms once Python runs. Inside the already running `service.kodyfin` it showed after 0.10–0.17 s (median 0.13 s), but a service can't hold it: while Kodi stops a script it blocks its GUI thread (`CScriptInvocationManager::Stop` holds the lock the GUI thread takes every frame), and a window on show can only be closed by that thread. A service stops when it updates, and with Buscar on screen Kodi froze for 5 s to minutes in two tries. A script stops only when Kodi quits.
  - The script shows the window and sleeps 20 ms at a time: Kodi runs a window's callbacks (keys, clicks) in the thread that made it, while it waits. Between two sleeps it sends the search that is due and shows the rows that came in, so only that thread touches the window.
  - Not `doModal`: its `close()` always makes Kodi go back a window, whichever one is on show. Once Home is active (the history then holds Home alone) the script drops the window, which Kodi deletes without touching the screen, and ends.
- **Opening:** OK on the rail's Buscar opens it, as Google TV's search icon does, with the focus on the key "a". Passing over Buscar opens nothing. Back from a result returns to the same result; opening Buscar again from the rail starts empty. A search window left behind closes once Home is active, and the rail brings back one still open (under a page opened from it), empty, instead of starting a second.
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
  - Left from the keyboard's first column reaches the rail; Right from its last column reaches the first row with results; Left from a row's first title goes back to the keyboard. Up from the keys reaches the key above (the mic, Espacio or Borrar), and Down comes back to the same column.
  - Empty rows fold away. Rows start at their first title and go back to it when left.
  - Back on a row goes to the keyboard, Back on the keyboard to the rail, Back on the rail closes Buscar and returns to Inicio from its start (Home's 5091).
  - The rail shows Buscar as the current place, the heart of Mi lista under it and Ajustes.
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
  - Navigation: the page opens on the first poster of "Disponible", or of the other row when that one is empty. Up from the first row reaches the pills; Left from a row's first title or the first pill reaches the rail's Buscar. The page rises while the second row has focus, the header fading. Rows start at their first title and go back to it when left; Back on a row goes to the first title of the first row, and Back there to the page before, on the same person of its Reparto row (or to Buscar). Back from an item page opened here returns to the same poster.
- **Logos:** TMDb logos are dropped: TMDb had one for only 2 % of the titles the server has none for.
- **Attribution:** TMDb's notice and logo go in an Acerca de dialog in the style of mockup 10 (with kodyfin's version), plus the credit on the person page. Until Ajustes exists, OK on the rail's Ajustes opens it. The logo is TMDb's short blue one, rendered once from its SVG (`tools/skin_assets.py tmdb`).

## Data layer

All data comes from the Jellyfin API with a normal user token, plus TMDb. A local index of the server makes every cross-check instant.

| Need | Source | Notes |
|---|---|---|
| Libraries | Jellyfin user views | Types `movies` and `tvshows` make Inicio's Bibliotecas and library rows, in server order; others are ignored |
| Seguir viendo | Resume items + next up | Merge, in-progress first, one card per series |
| Novedades | Latest items per library | Pelis: the "Novedades Películas" library. Series: latest episodes, grouped by series |
| Grids and search | Items query | Paged with start index and limit; `ProviderIds` always requested |
| Segments | Media segments endpoint | Usually empty on this server; see the playback service |
| Images | Item images, resized by the server | Posters about 300 px wide, backdrops about 1280 px |
| Cast, people, logos | TMDb API, user's own key | Spanish first, English fallback; cache 7 days |

- **Check every endpoint against the server's own OpenAPI document before using it.** Add it to `tools/check_server.py` and run it. Jellyfin moved several user routes in 10.9, and 12.0 removed the legacy `/emby/` routes. On 12.4.0 every endpoint in this spec is documented.
- **Documented routes only:** `/UserViews`, `/UserItems/Resume`, `/Items/Latest`, `/Items` and `/Items/{itemId}`, with `userId` as a query parameter. The old `/Users/{userId}/…` routes are missing from the document but still served, and JellyCon 1.1.0 depends on them, so `check_server.py` probes them to warn us before a server update breaks JellyCon.
- **Filters that save work:** `is4K` (the index's 4K flag without reading media sources), `minDateLastSaved` (incremental index sync), `minDateLastSavedForUser` (Trakt catch-up), `groupItems` on `/Items/Latest` (latest episodes per series), `isPlayed` (the ids the user watched, for the grids' Sin ver) and `isFavorite` (Mi lista). The grids' sorts, filters, counts and letters come from the server index, so they need no `nameStartsWith`.
- **Library names:** strip the numeric prefix for display ("01.- Novedades Películas" becomes "Novedades Películas"). Keep the server's order and allow hiding a library in settings.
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

Segment sources, tried in this order and cached per item:

| Order | Source | Looked up by | Covers |
|---|---|---|---|
| 1 | Jellyfin media segments | Item id | Whatever the server has, likely nothing today |
| 2 | TheIntroDB API | TMDb id, season and episode, runtime | Intro, recap, credits, preview |
| 3 | AniSkip API | MyAnimeList id and episode, mapped from TMDb or TVDb | Anime opening and ending |
| 4 | Chapter names in the file | Chapter titles | Intro, Opening, Recap, Credits |

- **Skip UI:** a skinned dialog with one button ("Saltar intro", "Saltar resumen", "Saltar créditos"). It appears at the segment start and hides after 8 s or at the segment end. Each type has a setting: button, auto-skip or ignore.
- **Up next:** when the credits start on an episode that has a next one, show a "Siguiente episodio" card with a countdown instead of the credits button.
- **Trakt scrobble:** our own Trakt API app with device-code login. Start, pause and stop are sent with progress and the ids from `ProviderIds`.
- **Trakt catch-up:** on Kodi start, send to Trakt history every item that Jellyfin marks as played since the last sync, with its played date. A local ledger stops anything being sent twice. This covers what you watch on the phone too.
- **One Trakt app only:** free Trakt accounts allow one connected third-party app, so this add-on must be it. Disconnect Nuvio and the rest.
- **Row refresh:** on stop, bump a Home window property that every row path includes, so Kodi reloads Seguir viendo. The service waits 3 s first, so JellyCon has reported the new position.
- **Back stops playback:** Back on the full-screen video stops it and returns, instead of Kodi's default of leaving the video playing behind the menus. The service installs a keymap for it (`userdata/keymaps/kodyfin.xml`); Back on the OSD still just closes the OSD.

**One Audio y subtítulos button** (the user noticed the two pills opened the same panel; Netflix has one button): it opens the panel, whose Sincronización section holds the delays (mockup 56). **Audio, subtitles and cast in the player.** The OSD has one-press Audio, Subtítulos and Reparto buttons that show the current choice. Each opens a side panel built by our add-on: tracks come from Kodi's player stream API, and cast comes from the item's people or TMDb credits. Picking an actor opens their person page. An Info button opens the same kind of panel with what the item page says: the plot, rating, year and runtime, and for an episode its title, season and air date, without stopping the video. Audio and subtitle choices are remembered per series and applied when the next episode starts. The same panel adjusts sync (the user's request, 29 November 2026): Retraso del audio and Retraso de los subtítulos, moved with Left and Right in Kodi's steps and shown in seconds ("+0,2 s"), with a way back to 0; they are remembered per series too, as Kodi forgets them for streams whose URL changes each time. Mockup first. With direct play Kodi sees every embedded track; when the server transcodes, changing a track restarts the stream.

**When a film ends** (the user's request, 29 November 2026, after Nuvio and Netflix):

- **Recommendations over the credits.** When a film's credits start (the server's Outro segment or TheIntroDB's credits, else the last minutes), a panel rises over them with related titles from the server: its similar items and TMDb's recommendations that the server has, watched ones left out. OK opens its page; Back keeps the credits. Episodes keep the up-next card instead.
- **No me gusta, Me gusta, Me encanta.** The same panel, and the end of the last episode of a series, ask for a rating with three buttons, as Netflix does. It goes to Jellyfin as the user's own data (likes, and a favourite for Me encanta), so it needs no account, and the recommendation rows read it. Trakt can take it too if the user ever opens an account. The item page gets the same three buttons (Netflix's Valorar).
- Mockups first, with the playback service milestone.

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
| Accent | `#5EE6B8` | Progress, availability, "new" only |
| Focus (TV) | 4 px white ring, scale 1.06 | The focused card or key |
| Display font | Archivo Expanded 800 | Title fallback when there is no logo |
| UI font | Inter 400 to 700 | Everything else |
| Mono font | JetBrains Mono 500 | Year, runtime, season and episode, counts |
| Radius | 12 / 14 / 20 px | Posters / cards and buttons / dialogs |
| Card sizes (1080p) | 240×360, 352×198, 300×225 | Poster (larger than the mockups, see below) / landscape / library tile |

- **Text for the sofa.** The layout, cards and spacing follow the mockups; only the text is a little larger than they draw it, by role (Font.xml): dialog titles 36 px, row titles 32, plot 26, meta line, buttons, menu rows and episode plots 24, small meta, cast names, episode titles and season tabs 21, captions under cards 19, hints 17. The plugin measures button labels, season tabs and age badges at these sizes (kodyfin.pages). A first try that also enlarged cards and rows lost the look, so sizes beyond the text stay as drawn, with two exceptions the user asked for: posters of 240×360 and cast photos of 168 px. With those posters Inicio no longer fits both rows, so its rows scroll under a fixed hero as mockup 03 shows: the focused row sits right under the hero, the next one peeks in at the bottom and the one above fades. Rows run off the right edge, the next card cut by it, as on Netflix, but the focus always stops on a whole card. The rail never expands.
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
| Skip button, up next | Rise 16 px and fade in, countdown on the button | 220 ms |
| OSD | Fades in and out | 180 ms |
| Leer más | The whole plot fades in over the page; Back closes it | 200 ms |
| Busy indicator | Three dots, each fading up and back in turn; shown only after 300 ms | 240 ms per dot |
| Loading row | Placeholder cards fade into the real ones | 200 ms |

- The hero waits for steady focus, so fast scrolling does not flash backdrops.
- An optional slow zoom on the hero backdrop is off by default, because a constant animation keeps the GPU busy.
- A "Menos animaciones" setting turns every move into a plain fade.
- Built with Kodi skin animations (`<animation>` with tween and easing) and the containers' `scrolltime`.

## Touch skin (phase 2)

The phone gets its own skin on top of the same plugin and service, and it ships after the TV skin.

- **Landscape only.** Kodi's Android activity is locked to landscape, so the phone layout is landscape too.
- **Fixed rail with labels** and touch targets of at least 56 px, instead of the TV's icons-only rail.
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
5. It applies Kodi settings: Spanish language with the region "España (24 horas)" (the language pack defaults to "Canarias (12 horas)"), subtitles, refresh-rate matching and audio passthrough as the TV allows, and no ".." parent folder items (`filelists.showparentdiritems` off, which the service also keeps off), which would otherwise sit before an item page's buttons. For Netflix-style seeking it keeps only the 10 s seek steps (`videoplayer.seeksteps` −10 and 10), so each press adds 10 s. For a light interface on Android TV boxes it turns off navigation sounds (`audiooutput.guisoundmode` 0) and the low-volume noise (`audiooutput.streamnoise` off): with them, every key press kept the audio output busy for a minute (Android's audio service at 20 % of a core on the Streamer) and the first press after it closed had to open it again. It also turns off JellyCon's own skip and play-next prompts (see JellyCon integration).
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

- **Pause screen, as Netflix's:** a few seconds into a pause, "Estás viendo…" with the title, episode, plot and the time it would end.
- **¿Sigues ahí?** after three episodes in a row without a key, and **Apagar al terminar este episodio** in the player's panel: playback stops at the end and the TV sleeps by itself.
- **Real surround sound:** the user has a soundbar. The wizard turns Kodi's passthrough on for the formats the soundbar decodes (Dolby Digital, Dolby Digital Plus with Atmos, DTS, TrueHD); today the Streamer decodes 5.1 itself.
- **Subtitles that set themselves:** Spanish when the audio is not Spanish, forced ones always, in a legible style of ours (our font, a good size, a soft dark band); remembered per series with the audio track and the delays.
- **Nuevo episodio and Nueva temporada labels** on series in Seguir viendo, Mi lista and the rows.
- **Próximamente** for followed series: the next air date from TMDb on Mi lista and the series page, and a quiet notice on Inicio when it arrives.
- **Inicio fresh after hours asleep:** back to the top with Seguir viendo reloaded and the focus set, as Netflix does.
- **¿No sabes qué ver?** on Inicio: a title we have, not watched, that fits the taste profile, with another on demand.
- **The saga's page:** a film of a collection gets a row with the whole saga in order, watched marks on.
- **Direct play or converting** shown in the player's Info panel, offering another version when the server has to convert.
- **A remote button for Kodi:** documented for the user (Button Mapper), no code.
- **What Kodi does best, used** (approved the same day; fluidity first, so all are settings or small pieces):
  - A larger video cache for 4K from a server reached over the internet (150–200 MB instead of 64 MB, Kodi's cache settings), for fewer stops.
  - A short wait after the TV changes refresh rate (videoscreen.delayrefreshchange 1–2 s), so the first seconds of sound are not lost on the HDMI handshake.
  - Dolby Vision and HDR10+ checked in direct play on the Streamer.
  - The phone as remote and keyboard (Kore or Yatse, over the JSON-RPC Kodi already serves): Buscar accepts text sent from the phone, and the web server gets a strong password.
  - Missing subtitles searched and downloaded from the player's subtitle panel (OpenSubtitles' Kodi add-on, a free account).
  - Chapters: thin marks on the seek bar and a jump to the next or previous chapter when the file has them, with no chapter images (they often come out black).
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
7. **One Inicio and a design pass.** Mockups 25 to 33 are done and decided. Pelis and Series fold into Inicio with the Bibliotecas row; the rail keeps Buscar, Mi lista and Ajustes; the grid gets its sort, filters and letters; the watched mark goes everywhere; and the twelve problems of the design review are fixed. Then Mi lista, our own screensaver, and Ajustes: our settings screen on the rail with Kodi's own settings in our look, brought forward from milestone 9 because Kodi's settings were out of reach (the user's request, 29 November 2026); mockups first.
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
- Default behaviour per segment type: button or auto-skip for intro, recap and credits.
- [x] Person page default filter: Todo.

## CLAUDE.md for the repo root

The rules Claude Code follows live in [CLAUDE.md](../CLAUDE.md) at the repo root. Keep it in step with this spec.

## Sources

- [JellyCon play_utils.py](https://raw.githubusercontent.com/jellyfin/jellycon/master/resources/lib/play_utils.py): the `currently_playing_id` window property and progress reporting to Jellyfin, the play parameters (`auto_resume` in ticks) and the resume dialog with its English text.
- [JellyCon 1.1.0](https://github.com/jellyfin/jellycon) (22 November 2026): `intro_skipper_utils.py` and `playnext.py` for its own skip and play-next prompts, `utils.py` for `auth.json`, and `resources/skins/default/720p/` for the dialogs a skin can replace.
- [Kodi WindowXML.cpp](https://raw.githubusercontent.com/xbmc/xbmc/master/xbmc/interfaces/legacy/WindowXML.cpp): an add-on window is looked up in the active skin first.
- [Kodi Android manifest](https://raw.githubusercontent.com/xbmc/xbmc/master/tools/android/packaging/xbmc/AndroidManifest.xml.in): the main activity is `sensorLandscape`.
- [TheIntroDB Jellyfin plugin](https://github.com/TheIntroDB/jellyfin-plugin): intro, recap, credits and preview by TMDb id; the API key is optional.
- [TMDB API FAQ](https://developer.themoviedb.org/docs/faq): free for non-commercial use with attribution, and the notice text.
- [Trakt limits free users to one connected app](https://troypoint.com/trakt-limits-users-to-one-connection/) (TROYPOINT, July 2026).
- [Jellyfin 12.0 release notes](https://jellyfin.org/posts/jellyfin-release-12.0/): legacy `/emby/` routes removed, plugins rebuilt for 12.0.
- [Claude Code in the cloud](https://code.claude.com/docs/en/claude-code-on-the-web.md): cloud sessions run off your machine with limited network access; local sessions run on it.
- [Jellyfin Movies API (10.11 SDK)](https://webysther.github.io/jellyfin-sdk-python.github.io/api_10_11/docs/MoviesApi): `/Movies/Recommendations` with category and item limits.
- [Jellyfin forum: suggestions mix libraries](https://forum.jellyfin.org/printthread.php?tid=12607): the server has no option to keep a library out of suggestions.
- [Kodi 22 Piers RC2](https://androidpctv.com/?p=59066): the final release is coming to the repositories and Google Play.
- [adb on the Google TV Streamer](https://community.home-assistant.io/t/android-debug-bridge-google-tv-streamer-not-working/955714): wireless debugging works only over Wi-Fi and may not survive a reboot.
