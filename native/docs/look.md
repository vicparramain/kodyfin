# Vesper's look: the rules every screen follows

Vesper Home's visual language (github.com/KC900/vesper-home): glass, Manrope, capital eyebrows and the white ring.
It is adapted to a household that watches from the sofa, three metres from a 1080p screen.

On 13 December 2026 the household found the literal port uncomfortable and unfinished: «mezclando filosofías
antiguas y nuevas». These rules are what they corrected that day. A screen is done when it follows every rule, and
when nothing of the tvOS look is left in it.

The pieces live in `ui/look/`: Kit.kt (the text's roles and the pieces every screen shares), Motion.kt (the one set of
motions), Appear.kt, Cinema.kt, Parts.kt, Frost.kt, SheetParts.kt, SettingsParts.kt and HomeParts.kt. On 13 December
2026, in the evening, the household asked for it all to be one («componentiza y estandariza y haz que la app sea
perfecta y coherente»): a screen uses these pieces and their tokens, never a copy of its own.

## 1. One language, nothing old

Every screen uses only the pieces in ui/look.

These tvOS pieces must not remain:
- a white or light fill with dark ink on focus (`look.fill`, `look.ink`);
- a card that rises with a shadow on focus (`Baked.lift`, `translationY`);
- an opaque side sheet;
- the old glass and the old buttons.

A piece that clashes is deleted, not restyled.

## 2. Sizes for the sofa

Vesper Home's own sizes are too small at that distance. Scale them up.

| What | Size |
|---|---|
| Any text | 20 px at least |
| A secondary line (a card's line, a note, a hint) | 20 to 22 |
| Body text (a plot, a description) | 23 to 24 |
| Names on cards and rows | 22 to 25 |
| Row and section headings: tracked capitals (`Caps`) | 21 to 24 |
| A sheet's title | 29 to 40 |
| A page's title | 40 and up |
| Icons in buttons | 24 to 28 |

Each kind of words has one role (`Type`, Kit.kt), the same on every screen, so a title's facts or a card's name never
change size or grey from one screen to the next:

| Role | Size, weight, tone |
|---|---|
| A title's name where its logo would be (the spotlight, a title's page; `Type.hero`) | 84/800 down to 64 by its length; 56 or 44 over the open shelves |
| A place's title (Películas, Mi lista, la Guía) | 48/700, text |
| A sheet's or a dialog's title | 34/700, text |
| A title's facts | 26/500, body |
| A plot | 24/400, body, lines of 34 |
| Reading at length (Leer más) | 26/400, body |
| A row's heading | caps 24, text; its note 24/500, body (`RowHeading`) |
| A card's name and line | 22/600 text, 21/500 meta, lit with the focus (`CardWords`) |
| A choice (`SelectChip`) | 22/600 |
| A note, a secondary line | 20/500, meta |
| The keys (`KeyHint`) | 20/500, body |
| Nothing here (`EmptyState`) | 30/700 text, its line 24/500 body |

Text takes Look's four tones only (text F4F5F7, body C9CCD3, meta A3A7B0, quiet 8A8F99), never an alpha of white of its own.

## 3. Cards

Pictures stay whole:
- a poster is 2:3, never cut into another shape;
- a still is 16:9;
- a cover is square.

Card sizes:

| Where | Size |
|---|---|
| Every poster: Inicio, Buscar, Mi lista, the grids, Persona, the ficha's Más como esta | 288x432 (`CardShape.POSTER`), the same inside a sheet |
| A grid of posters (Rejilla) | five across |
| Someone in a row: the ficha's Reparto, Buscar's people | 180 round (`CardShape.PERSON`), the same inside a sheet |
| Inicio's landscape cards | 313x176, five to a row |
| Seguir viendo | three to a row |
| A sheet's episode and saga tiles | 347x195 |

One poster size, the household's choice on 13 December: they had found smaller ones «muy pequeños» (9 December), and
after the redo still found Buscar's 240x360 and the ficha's 132x198 «bastante pequeños». The ficha's Reparto, faces of
96, looked small to them too that day, and someone in a row went to 240 round; that evening, on the pages the whole
screen, 240 looked «enormes» («ni súper pequeñas ni gigantes»): someone in a row is 180 round. Their name under them at
22 in two lines rather than cut, their part at 21 (`CastFace`).

A focused card:
- grows 6 % (`Cinema.ZOOM`);
- takes a 3 px light ring 6 px outside its edge;
- never rises and never darkens its neighbours.

A card's name is readable whether it is focused or not. Where a poster has its words under it (Persona's rows, the
ficha's Más como esta), they are its name at 22 and its line at 21, at its left, one line each, 20 under it
(`PosterCard`, `CardWords`).

Every card's picture sits on the theme's surface (`look.surface`) while it loads, never a colour of its own, and a
title begun shows one bar along its picture's foot, kept off the corners and rounded (`CardBar`); on the spotlight and a
title's page, under its facts, the begun bar (`BegunBar`, 260 x 6).

## 4. Rows

- One row to a line, full width. Two rows are never side by side, so no row has to be crossed to reach another.
- Up and Down move between rows.
- A row starts at its first title, and goes back to it, scrolling back, when a key takes the focus out of it; only
  what opens over it (a title's page, a card's menu) leaves it on the exact title, so Back lands there (`RowFocus`,
  the household's rule of 29 November 2026, again on 13 December). A row whose start is another card starts there: a
  series' next episode, the season shown, the dock's first app.
- Every row's heading is Inicio's (`RowHeading`): its name in tracked capitals at 24, its note after it, and «3 de 12»
  while the row has the focus.
- A title's page, a person's and Buscar are the whole screen (the household, 13 December 2026: the card in the middle «se come espacio útil»). No card and no sheet: their words at the gutter over the artwork and a page's shade (`pageShade`: Inicio's with its left deeper, so the words read over a bright sky; they end at `DetailsPage.WORDS_END`, 1248), their rows from edge to edge (`DetailsPage`, `DetailsPageFrame`; Buscar over the frost full screen, `FrostUnder`). Once the page has moved down, what went up fades out at the screen's top (`pageTop`). Only Ajustes stays a sheet, and the panels over the player, Panel rápido and Juegos' Partidas stay floating cards.
- Wherever rows lie over the artwork (Inicio's open shelves, Directo, Mi lista, the grids, Música, Juegos, the guide), the shelves' scrim dims the whole picture, .48 at the top to .82 at the foot (`shelvesScrim`), so a plot, the chips and the rows read over any picture and the artwork stays a quiet ground (the household, 13 December 2026: Vesper Home's, clear over the top half, left them «muy difícil de leer»). A title's page and a person's keep their own shade.
- On a series' page its seasons and episodes come right under the pills, then Reparto («es lo lógico», 13 December 2026); on a film's, Reparto, then its saga. Más como esta comes last.
- Top 10 shows its places as Netflix does: large figures of glass before each poster, the poster over their right side (`RankedShelfCard`); the row comes right after Seguir viendo by day and in the evening.
- A row's first card lines up with the words above it: 128 px from the screen's edge on a page (`GUTTER`), the sheet's padding inside a sheet.
- A row runs to the edge of what holds it (the screen, or the sheet) and is cut there. It never ends early inside a sheet, and never runs past the sheet's edge.
- Every page keeps 128 px on both sides.
- On a title's page and a person's the rows follow the words at the section's gap, never pushed down to the screen's
  foot (the household, 13 December: «mucho espacio muerto hasta que sale el reparto»). What lies under the first view
  follows them at the same gap (`CardPage`): its top shows at the screen's foot when 120 px of it at least would show
  there (`PEEK_LEAST`); a thinner sliver hides while the focus is above it, and «↓ …» names it at the foot where there
  is room for it (`CAPTION_ROOM`).
- The page moves only as the focus goes to a part the screen cuts, and stops with that part whole: by the page's top
  margin alone where that is enough, else the part before it whole above it where both fit, else the part's own top at
  the page's top. As it moves down, the theme's ground deepens over the artwork (62 % at most), so the rows read over
  any picture.

## 5. Actions

- Actions show as buttons in the row whenever they fit. A «Más» button with room to spare is not allowed.
- Every button is a pill of 68 with its icon and its word (`ActionPill` on a page, `GlassButton` over the video):
  Reproducir, Mi lista, Ver tráiler, Desde el principio, Valorar, Audio y subtítulos, Pausa, Reparto… The one that
  plays is `primary`; one whose mark is given (Vista, a rating) is `on`, lighter. The household, 14 December 2026:
  round icons beside pills with words read as two apps («veo botones con solo iconos y otros con icono y texto»).
- Round, with no word, are only:
  - the top bar's three buttons (Buscar, Mi lista, Ajustes), every screen's same three;
  - the music's controls (`RoundAction`: previous, play, next, stop, Me gusta), whose name shows under them on focus,
    as a player's controls are everywhere;
  - the end panel's three ratings, each with its word under it, always shown.
- A row of pills that may not fit scrolls along with the focus and fades at its edges (the player's, `fadingEdges`).
- A menu is only for:
  - choices that belong together (Valorar's three, a series' watched marks);
  - a card's menu, which OK held opens (`CardMenu`, Vesper Home's GlassMenu).
- Every choice in a menu carries its icon before its word (`DialogChoice.icon`; a card's from `Choice.icon()`):
  Valorar's 👎 👍 ❤, Reproducir's play, Mi lista's heart, Marcar como vista's tick…
- A button never covers its neighbour when it grows. Buttons in one row are the same height.
- A choice among a few (a season, a filter, a group of channels, a tab, an order) is a chip of 52 (`SelectChip`): the
  chosen one lighter, never ringed in the accent (a second ring read as a second focus in Mono); the focus is the
  focus glass and ring. A chip that opens a list rather than choosing (Ordenar, Género) ends in a chevron, and may
  carry an icon before its words.
- Words on a picture («Estás aquí», Próximamente, 4K) are one chip (`ArtChip`).

## 6. Glass

- Sheets and panels over a still picture: frosted with the real blur (a 192x108 copy, `Frost`).
- The top bar:
  - The clock and weather capsule and each round button are clear, frosted glass.
  - Each focusable part is its own capsule, 16 px from the next. No ring is ever drawn inside another capsule.
- A page's rating (`ScoreBox`) wears the top bar's glass: it stands over the bare artwork, often its brightest part, where a clear tint left it faint.
- The dock is nearly clear.
- Over playing video, the Streamer cannot blur, so glass is a translucent dark tint, never opaque.
- Focused glass is Vesper Home's focus glass: a light gradient and a 3 px ring (`cinemaGlass`, `focusGlass`).
- The frost changes with the picture under it, in the same fade, frame for frame (`Frost.follow`): the canvas that changes its picture (Inicio's `HeroBackdrop`, a channel's `LiveBackdrop`, Música's `MusicLight`) makes the new frost first and the glass rides its fade. Faded apart, the glass took the new colour a moment after the picture, as if drawn again (the household, 13 December 2026).

## 7. Panels over the player and Panel rápido

- A floating glass card with round corners, away from the screen's edges. Never a full-height opaque side sheet.
- Settings' rows (`SettingsParts`), 66 high with words at 24.
- Sections under capital eyebrows; the chosen one carries a check in the accent.
- The focus is the focus glass and ring, never a white fill.
- A list keeps room round the focused row (`KeepRoom`) and, near one of its ends, rests at that end: going back up to the first row brings its section's heading back whole, and the last row shows the words under it. Give `rememberKeepRoom` the list's state (`scroll =` or `list =`). Only just brought into view, the first row left «AUDIO» cut at the panel's top after a trip down and back (the household, 13 December 2026).

## 8. Dialogs and messages

- Dialogs are GlassMenu: centred, with Vesper Home's rows. A destructive choice is red, and Cancel takes the first focus.
- A confirmation is a pill at the foot (`MenuNote`).
- The keys a screen takes are one pill (`KeyHint`, 52 high, the top bar's glass; a tint over the video), in one
  grammar: the key, then what it does, «OK Abrir · Atrás Volver», three clauses at most. The remote's arrows are
  written ← → ↑ ↓; its Back key is Atrás. Titles, labels and hints end without a stop; full sentences end with one.
- Back on a page of rows goes from anywhere in its rows to the first title of its first row, the page back at its
  top; from there it leaves the page (`backOnRows`). A page opened from another page goes over it, so Back retraces
  the last step.

## 9. Motion

One set of motions (`Motion`), the same kind of change feeling the same on every screen:

| What | Value |
|---|---|
| Focus | 160 ms, decelerating (`cinemaFocus`) |
| A fade | 240 ms, decelerating (`Motion.fade`) |
| A move of the screen (row to row, a page to its next part, a row back to its start) | 260 ms, fast then settling (`Motion.glide`); at once with Menos animaciones |
| Zoom: cards and round pills | .06 |
| Zoom: text pills and chips | .04 |
| Zoom: rows | .025 |
| An edge (`bumps`, `edgeBumps`) | the focused piece 6 dp toward the key in 70 ms and back in 140 ms; none with Menos animaciones |
| A page opening (`PageHost`, MainActivity) | a fade of 320 ms over the page under it, which goes on drawing until the new one is whole |
| A page closing (Back) | a fade of 240 ms over the page under it, which draws again at once and takes the focus back where it was |
| A sheet opening (Ajustes) | the page's fade, as it grows from .94 |
| A part that comes late (`appear`) | a fade of 240 ms where it stands |
| The artwork changing (`HeroBackdrop`) | a crossfade of 300 ms (`Motion.ART_MS`), the glass's tint following it frame for frame |

A page never opens over the bare ground: its artwork fades in over the picture that was on the screen (`HeroBackdrop`'s start), and what comes after the page has shown (a row, the director's pill, Próximamente's line, a pill) fades in where it stands, never moving what is already there. Before the page shows, OK picks nothing on it.

Text is drawn for motion everywhere (`TextMotion.Animated`, in `manrope` and the few styles made apart): every piece grows as it takes the focus, and text drawn for standing still snapped each glyph to a whole pixel at each step of the zoom, so the letters jumped about one by one (the household, 13 December 2026).

An arrow that finds nothing that way bumps the focused piece toward it, on every screen and in every direction, as Inicio's rows do at their ends (the household, 13 December 2026: «el efecto de rebote en los bordes de las cosas que hay en Inicio no está en el resto de la aplicación»). The app's root asks the focus to move (`edgeBumps`, ui/look/Bump.kt); where it cannot, the focused piece bumps. Each of the kit's pieces takes part through its shared press (`press`, `pressed`), and a piece made apart adds `.bumps()` before its focus target. A row's ends that keep the focus in the row bump themselves (`nudge`); a screen's own stop bumps with `EdgeBump.bump` (Left on Ajustes' rail).

Menos animaciones keeps the ring and drops the zooms and rises. Nothing moves or scrolls by itself, except:
- Inicio's carousel. Its active dot fills as its time runs, and each pick has its own dot.
- The mark of what plays (`PlayingBars`): its three bars move as a sound's levels while it plays, about 15 steps a second, every mark on the same beats; paused, or with Menos animaciones, they settle to the still mark (the household's wish, 13 December 2026: «como si fuera un gráfico de sonido real»).
- Vesper listening (`VoiceBars`, ui/VoiceInput.kt): in place of Google's window, the field itself listens. Three bars stand from their middle as the voice's level where the magnifier was, breathing slowly before a word; the field says what it asks (Te escucho…, ¿Qué te apetece ver?) until the words come, then the words as they are said; Voz says Parar. With Menos animaciones the bars follow the voice alone.
- Inicio en reposo, the dim (Vesper Home's Ambient). Its picture changes every minute with a 2.5 s fade. Its clock moves a few px every minute (six places, 1.8 s), so nothing stays lit in one place on the panel.

Inicio's atmosphere (Ajustes › Pantalla y aspecto › Ambiente, `AtmosphereLayer`) is the one other thing that moves by itself:
- over the artwork and its fades, under every word, the dock and the shelves; never over text or a page;
- light: plain shapes, no blur, no layer of pixels; about 30 frames a second, fewer while the screen moves;
- it fades out under a menu or a sheet and stops under a page or the player, never frozen mid-air;
- Menos animaciones turns it off.

## 10. Functions are never lost

A redesign keeps every function a screen had: every row of Inicio, every action, panel, mark and AI feature. Before a screen is called done, list its functions and show each one in a shot.

A title's plot is one of them. Inicio's spotlight tells the plot of the pick and of the focused film, series or episode, as the ficha does: body text under the facts, three lines at rest and two over the open shelves, ending in an ellipsis. The redo of 13 December 2026 had lost it, and the household had to open the ficha to know what a title was about.

## 11. States

Empty, loading, first-run and error states look intended:
- the loading mark where content will come;
- a sentence on glass where nothing is (`EmptyState`), never a blank: what is so, and a line on what to do or what
  comes, in the household's words, never a computer's command;
- where the content would start (at the gutter, under the place's title), never at mid-screen;
- a part that fails (a season's episodes, a page) says so where it would be, never leaves a hole;
- a place with nothing to show keeps its name at the top (`PlaceTitle`, as the grids), its sentence where its content
  would start;
- an empty state's title has no stop, its line is a sentence with one; one pair of words wherever Jellyfin is missing
  (`no_jellyfin`, where to connect it) and one «Prueba otra vez dentro de un momento» wherever something failed.

A list its panel cuts (the player's panels, Música's, Ajustes' rail, Episodios' chips) fades into the cut edge
(`fadingEdges`): a row or a group's name the edge cuts reads as more to come, never as something broken.

## 12. Themes

All eight themes. Check at least:
- Mono, the household's;
- Ember, warm;
- Glacier, cold.

Subtitles stay in Inter Medium.

## 13. What a frame costs

The Streamer's GPU (a PowerVR GE9215) has 16.7 ms a frame at 60 Hz, and a fade or a move draws the screen under it too.
On the TV (14 December 2026), Inicio at rest cost about 10 ms a frame, a page opening 20 to 40 and Ajustes opening 55
to 80: 12 to 30 frames a second, which the household felt as heavy. So:
- Nothing is drawn where something opaque covers it: no window ground under Compose's, no ground under the artwork
  (`ArtCover`: Inicio's ground only where no picture covers it).
- A fade is on its pieces' own draws (`pageFade`, `ModulateAlpha`), never a full-screen buffer a page is drawn into
  each frame of its fade.
- A gradient over a large area is baked into a picture (`Baked`), drawn stretched (`StretchBrush`): the glass's sheen
  is a column of pixels, never five stops of a live gradient over a sheet.
- A dim over a picture is the picture's own colour filter (`ArtUnder`), never a black layer over it.
- Nothing draws the screen again at rest more often than what it shows changes: the carousel's dot fills a pixel a
  step.
- A layer of its own for what stays still while something on it moves (Ajustes' glass, Inicio's dots): drawn once,
  then only laid down.
- What grows or shrinks with words on it is a layer of its own while it does (Ajustes' sheet, a dialog's card): drawn
  live at a size that changes each frame, its words were drawn again at each size, the TV's glyph cache overflowing and
  sent to the GPU anew in every frame of the rise (17 December 2026). A screen a page fades in or out over is a layer
  too while it does (Inicio), drawn once rather than whole in every frame of the fade.
- Never a piece faded through a buffer of its own in every frame (Android's "alpha caused saveLayer"): a piece with
  an alpha takes it on its own draws (`ModulateAlpha`) or is a layer kept from frame to frame (`Offscreen`), as the
  dock's tiles are.
- Composing costs too, on the main thread: the Streamer composes about 33 times slower than this PC (Ajustes' panes took
  100 to 450 ms, 14 December 2026). A key composes again only what it changes (a rail's two rows, never the rail and its
  sheet: a piece reads the state it shows itself). What is too large for a frame is composed ahead, a piece at a time, in
  what the frames leave free (`AheadHost`), and shown whole when it is; nothing that waits on the device (Android's
  package manager, files) is read while composing. A piece it can pause between is a composable of its own: a list's
  rows each one. A page whose opening is too large for a frame is composed ahead too, before it is asked for, where
  the focus says it soon will be (Ajustes, while the focus rests on its button: `PageOpening`), and comes in whole.
- To tell what a frame costs, the bench's switches (`Tuning`) leave a part out or bring the old way back, and the TV
  measures it (`dumpsys gfxinfo framestats`); what composing costs, `shots.py --cost` on the PC, piece by piece.
