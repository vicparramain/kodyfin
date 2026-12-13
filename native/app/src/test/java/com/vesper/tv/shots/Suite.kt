package com.vesper.tv.shots

import org.junit.Test

/**
 * The screens every change is looked at with (python native/tools/shots.py; docs/pc-shots.md): each one at
 * rest and after the keys that show its other parts, in Oscuro, Negro and Claro.
 */
class Suite : ShotTest() {
    /**
     * Inicio as it opens (the focus on the dock's first app, the caption naming it), the dock's next tile, Up to Más info and
     * on to the clock's capsule; then the shelves opening (frame by frame) and going down in the household's approved order:
     * Elegidas para ti and a themed row with their reasons, Ahora en directo (filled as the focus nears it), Recomendado para
     * ti, Explorar por género's tiles, De tus géneros, Próximamente, Seguir jugando, Bibliotecas and the libraries' rows
     * (Inicio fills them itself, as on the TV); Back to the dock, and the carousel's next pick after its 12 s.
     */
    @Test
    fun inicio() = play(Screens.named("inicio"), "shot:dock right shot:dock-segunda up shot:mas-info up shot:capsula " +
        "down down down@0,60,120,200,300,500 shot:seguir-viendo right@0,60,120,200,300 shot:seguir-viendo-derecha " +
        "down shot:top10 down shot:elegidas down right*3 shot:porque-viste-derecha down shot:tematica " +
        "down shot:directo right shot:directo-derecha down shot:recomendado down*2 shot:series down shot:generos " +
        "right shot:generos-derecha down shot:de-tus-generos down shot:proximamente down shot:jugando down shot:saga down shot:bibliotecas " +
        "right shot:bibliotecas-derecha down shot:biblioteca down*3 shot:biblioteca-ultima " +
        "back shot:dock-vuelta frames:carrusel@11600,11800,12000,12300")

    /**
     * Every row of Inicio, Down held from the dock as Inicio shows (a key every 100 ms), as the household walks the shelves:
     * the focus runs past Ahora en directo before it fills, and the rows of Inicio's own under it (Seguir jugando, the
     * libraries' rows) fill all the same, so the walk goes on to the last library's row; Back to the dock, the row it ran
     * past fills, and a slow walk down shows every row (the TV, 13 December 2026: rows missing after the redesign).
     */
    @Test
    fun inicioFilas() = play(Screens.named("inicio"), "settle:100 down*30 settle:900 wait:3s down*6 shot:filas-ultima " +
        "back wait:4s down*6 shot:filas-directo down*30 shot:filas-final")

    /**
     * The carousel's dots: one for each of the eight picks, the pick's own filling over its 12 s (at a third, two thirds and
     * its end), the next pick's from empty again; a pick stepped to by hand (Right on Más info) starts its fill again.
     */
    @Test
    fun inicioPuntos() = play(Screens.named("inicio"), "frames:puntos@0,4000,8000,11900,12100,16000 up right " +
        "frames:puntos-paso@0,3000")

    /**
     * Inicio's moves frame by frame (look.md, rule 9; the household, 13 December 2026: «los estantes del inicio se sienten
     * torpes»): Down from the dock, the shelves rising, the dock going and the spotlight going up, smaller, as one move, its
     * words changing once; row to row, each row's heading coming to the same line; Right along a row, the row sliding under
     * the card; Down and Right held (a key every 50 ms), the shelves and the row keeping up with the focus; Back, the reverse
     * of the opening.
     */
    @Test
    fun inicioMovimiento() = play(Screens.named("inicio"), "wait:2s down@0,60,120,180,260,340,420,600 " +
        "down@0,60,120,180,260,400 down@0,60,120,180,260,400 right@0,60,120,180,260,400 " +
        "settle:50 down*4@0,100,200,300,400,600 settle:50 right*5@0,100,200,300,400,600 settle:900 " +
        "back@0,60,120,180,260,340,420,600")

    /**
     * Inicio while music plays: Seguir escuchando first of the rows, its covers square and whole with their names and lines
     * (the account's own name left out), along it, and its hero.
     */
    @Test
    fun inicioEscuchando() = play(Screens.named("inicio-escuchando"), "wait:3s down shot:escuchando right@0,60,120,200,300 " +
        "right shot:escuchando-derecha down shot:debajo up*2 shot:dock up shot:mas-info up shot:capsula-sonando right " +
        "shot:capsula-pausa left back shot:capsula-vuelta")

    /**
     * ¿Qué vemos? on the clock's capsule while music plays: Up from the dock to Más info and on to the pill, Right to the
     * music's mark, Left back to the pill, Down to Más info.
     */
    @Test
    fun inicioIa() = play(Screens.named("inicio-ia"), "wait:3s up shot:mas-info up shot:pildora right shot:pildora-sonando " +
        "left shot:pildora-vuelta down shot:abajo")

    /** ¿Qué vemos? beside the time alone (no music): Up from Más info reaches it, Down goes back. */
    @Test
    fun inicioIaReloj() = play(Screens.named("inicio-ia-reloj"), "wait:3s up up shot:pildora down shot:abajo")

    /**
     * Titles Jellyfin keeps no picture of: a poster's own cover with its name, kind and year, focused and not; a landscape
     * card's tone under its logo or name.
     */
    @Test
    fun inicioSinCaratula() = play(Screens.named("inicio-sin-caratula"), "wait:2s down shot:seguir-viendo down shot:top10 " +
        "down shot:elegidas right shot:elegidas-derecha down shot:siguiente")

    /**
     * The plots on Inicio (the household, 13 December 2026: «he perdido las sinopsis»): the first pick's at rest, longer than
     * its three lines; Right on Más info to a series' and to a short one; the shelves open on Seguir viendo, each episode
     * with its own plot and its progress, a film in progress, Mudanza with none, Filmin's card as before; Top 10's first,
     * the same long plot in two lines over the shelves; a title of Filmin's with TMDb's premise and where OK goes; the new
     * episodes' first series, its short plot under what comes of it.
     */
    @Test
    fun inicioSinopsis() = play(Screens.named("inicio-sinopsis"), "shot:reposo up right shot:pick-serie right*2 shot:pick-corta " +
        "down down shot:episodio right shot:c2 right shot:c3 right shot:c4 right shot:c5 right shot:c6 right shot:c7 " +
        "down shot:top10 down shot:elegidas down*4 right*6 shot:servicio down*2 shot:serie-corta")

    /**
     * The TV's apps on Inicio: Seguir viendo with Netflix's next episode second, Filmin's series among Jellyfin's and Prime
     * Video's film last (each with its service's logo, the hero saying where OK goes on), the menu of a service's card;
     * then Recomendado en YouTube under it, its hero and along it.
     */
    @Test
    fun inicioServicios() = play(Screens.named("inicio-servicios"), "wait:2s down shot:seguir-viendo right shot:netflix " +
        "right*4 shot:filmin hold shot:menu back right*3 shot:prime down shot:youtube right shot:youtube-derecha up shot:vuelta")

    /**
     * Menos animaciones: the carousel's dot whole and still as the carousel waits; no zoom or rise on the focused card, a
     * ring in the text's colour instead; the shelves go to their place at once, from row to row and along a row.
     */
    @Test
    fun inicioMenosAnimaciones() = play(Screens.named("inicio-menos-animaciones"), "wait:5s shot:puntos down shot:seguir-viendo " +
        "down shot:top10 right shot:top10-derecha")

    /** A Plan de maratón running: the day's share said as Inicio shows, its series' card first in Seguir viendo. */
    @Test
    fun inicioMaraton() = play(Screens.named("inicio-maraton"), "wait:2s shot:aviso down shot:seguir-viendo")

    /** The clock's capsule over a white sky, a busy picture and the dark: the time alone, with the music and with a pad. */
    @Test
    fun capsula() = play(Screens.named("capsula"), "shot:fondos")

    /**
     * Inicio's atmospheres (Ajustes › Pantalla y aspecto's Ambiente), a still frame of each over the spotlight and the dock:
     * rain, snow (the dock's frosted top), a storm, the fireside's embers, the cinema's specks, autumn's leaves, New Year's
     * sparks and cherry blossom; the blossom over the open shelves; gone under a card's menu, back as it closes.
     */
    @Test
    fun inicioAmbiente() = play(Screens.named("inicio-ambiente"), "shot:lluvia menu shot:nieve menu shot:tormenta " +
        "menu shot:chimenea menu shot:cine menu shot:otono menu shot:ano-nuevo menu shot:cerezo down shot:estantes " +
        "hold shot:menu back shot:menu-vuelta")

    /**
     * Ajustes › Pantalla y aspecto down to Ambiente: Según el tiempo chosen (the household's default), what it draws now said
     * in the bar (rain), then Días especiales (what today draws); OK on Navidad chooses it, the bar confirming; down to Otoño.
     * The way there is the same in every theme: up to the themes' first line, along to its end, down to Ambiente's.
     */
    @Test
    fun ajustesAmbiente() = play(Screens.named("ajustes-ambiente"), "down*5 right up right*3 down*2 left*2 shot:tiempo " +
        "right shot:especiales right ok shot:navidad down shot:otono")

    /** Inicio's time and weather, Panel rápido's way in: alone on the capsule, Up from Más info reaches them, Down goes back. */
    @Test
    fun inicioPanel() = play(Screens.named("inicio"), "wait:3s up up shot:reloj down shot:abajo")

    /**
     * A sleep timer running: the moon chip beside the clock's capsule (Right from the time), its menu (+15 minutos, +30
     * minutos, Cancelar el temporizador) and Back from it.
     */
    @Test
    fun inicioLuna() = play(Screens.named("inicio-luna"), "wait:2s up up right shot:luna ok shot:menu back shot:vuelta")

    /** Inicio with the apps alone (a fresh install's Ahora no): Vesper's welcome over the wizard's sky, the dock; Up to the time. */
    @Test
    fun inicioSolo() = play(Screens.named("inicio-solo"), "wait:2s shot:solo up shot:arriba")

    /** Inicio before Vesper has a Jellyfin: the top bar, the sentence on glass where the rows start, the focus on Ajustes. */
    @Test
    fun inicioSinJellyfin() = play(Screens.named("inicio-sin-jellyfin"), "shot:sin-jellyfin")

    /**
     * Todas las apps (the dock's Apps): the focus on Ver's first card, along it, Up to Tus apps en Inicio's chips, one carried
     * a place to the right and left there; down the sections to an app's menu (OK held) and Back; the hidden one, last.
     */
    @Test
    fun todasLasApps() = play(Screens.named("todas-las-apps"), "wait:2s shot:ver right shot:ver-derecha up shot:orden ok " +
        "shot:moviendo right shot:movida ok shot:dejada down down shot:jugar hold shot:menu back down*4 shot:ocultas")

    /** With ¿Qué vemos? and the music on the capsule: Right from the pill, the mark and the pause to the time, Left back. */
    @Test
    fun inicioIaPanel() = play(Screens.named("inicio-ia"), "wait:3s up up right*3 shot:reloj left shot:marca")

    /**
     * Panel rápido over a painted frame: the focus on Sonido as it opens, down to Red and along to Bluetooth, its list (OK)
     * down to Emparejar, Back to its tile, then Ajustes.
     */
    @Test
    fun panel() = play(Screens.named("panel"), "shot:sonido down shot:red right shot:bluetooth ok shot:lista down*2 " +
        "shot:lista-emparejar back shot:vuelta down shot:ajustes")

    /** Over a film: the TV's volume, the Temporizador at the end and OK moving it on, then Bluetooth's list with a pad. */
    @Test
    fun panelPelicula() = play(Screens.named("panel-pelicula"), "shot:sonido down down right shot:temporizador ok " +
        "shot:quince up ok shot:lista")

    @Test
    fun panelSinRed() = play(Screens.named("panel-sin-red"), "shot:apagado")

    /** Nothing paired: the tile says so, and its list holds the pairing alone. */
    @Test
    fun panelSinEmparejar() = play(Screens.named("panel-sin-emparejar"), "shot:nada down right ok shot:lista")

    @Test
    fun panelPermiso() = play(Screens.named("panel-permiso"), "shot:permiso")

    /**
     * The spotlight following the focus along the shelves, frame by frame: from a title with its backdrop to one Jellyfin has
     * none for (its white poster washed in, never the last picture), on to the next and back; each settles, after its rest
     * and fade, on its own name or logo and facts.
     */
    @Test
    fun inicioHeroe() = play(Screens.named("inicio"), "down*3 shot:primera right@0,120,240,360,480,600,800,1100 " +
        "right@0,360,600,1100 left@0,360,600,1100 right*3 shot:tras-paseo")

    /**
     * Inicio's Próximamente: Jellyfin's series first, then the household's services' cards (DailyKeeper.upcomingTheirs): a
     * series of the Trakt account's on Netflix, its logo before its line, and a film of Mi lista coming to Prime Video by its
     * release's note, its day alone on its chip and TMDb credited.
     */
    @Test
    fun inicioProximamente() = play(Screens.named("inicio-proximamente"), "down*12 wait:1s shot:fila right*4 wait:1s " +
        "shot:servicio right wait:1s shot:estreno")

    /**
     * Inicio según la hora in the evening: Para esta noche first in the carousel, then Top 10, Elegidas para ti (without
     * it) and Recomendado right after Seguir viendo.
     */
    @Test
    fun inicioTarde() = play(Screens.named("inicio-tarde"), "wait:1s shot:noche down shot:seguir-viendo down shot:top10 " +
        "down shot:elegidas down shot:recomendado")

    /**
     * Ajustes › Inicio: its rows in Inicio's order (the new ones with their switches; Recomendado en YouTube off, as Android
     * has not let Vesper read the TV's listings here), Inicio según la hora's switch, Tus servicios en Seguir viendo's,
     * Bibliotecas de Jellyfin (Estrenos cine switched off) and each place's libraries (Películas Infantil out of Películas);
     * at its foot Carrusel and Menos animaciones (Salvapantallas went to Ajustes › Reposo). OK is pressed on nothing: the
     * switches are the device's alone.
     */
    @Test
    fun ajustesInicio() = play(Screens.named("ajustes-inicio"), "down shot:inicio right shot:filas down*9 shot:filas-medio " +
        "down*10 shot:hora down shot:servicios down shot:bibliotecas down*5 shot:bibliotecas-abajo down shot:lugares down*4 shot:lugares-series " +
        "down*6 shot:lugares-anime down*4 shot:lugares-abajo down*2 shot:animaciones")

    /**
     * A followed series' page whose next episode comes in three days: the line in the plot's first place, with its
     * numbers quieter, the plot on the line after; Up lifts the plot (Leer más), Down goes back; the round pills to
     * Avísame, the last.
     */
    @Test
    fun serieProximamente() = play(Screens.named("serie-proximamente"), "wait:1s shot:cabecera up shot:sinopsis down shot:vuelta " +
        "right*2 shot:acciones right*4 shot:avisame")

    /**
     * A film at rest (in Mi lista, rated Me encanta): the round pills after Mi lista, the watched mark and Valorar with
     * their names under them, Valorar's three (Back to its pill); Reparto alone at the card's foot, along it; Down to the
     * saga under the card's first view, Down again to Más como esta under it, and Up back to the card's foot.
     */
    @Test
    fun ficha() = play(Screens.named("ficha"), "shot:cabecera right*2 shot:vista right shot:valorar-boton ok shot:valorar back " +
        "shot:valorar-vuelta down shot:reparto right*10 shot:reparto-final down shot:saga down shot:similares up up shot:vuelta")

    /**
     * A film with the longest of everything: its name in two lines, the director's long name, its facts cut at the genres,
     * the pills (Reanudar, Ponme al día's note, Mi lista, the round ones, Ver tráiler) inside the card, Reparto's long
     * names, the saga's long name under the card, and Más como esta under it.
     */
    @Test
    fun fichaDesborde() = play(Screens.named("ficha-desborde"), "wait:1s shot:cabecera right shot:ponme right*2 shot:redondo " +
        "right*6 shot:trailer down shot:filas down shot:saga down shot:similares")

    /**
     * A series with the longest of everything: Seguir con's long episode under it, its pills and round pills (the watched
     * marks' two in their menu, Valorar, Plan de maratón, Avísame), fourteen seasons and the specials as chips under the
     * pills, a long episode's tile, then what lies under the page's first view.
     */
    @Test
    fun serieDesborde() = play(Screens.named("serie-desborde"), "wait:1s shot:cabecera right*3 shot:vista ok shot:vistas back " +
        "right*6 shot:ultima down shot:temporadas right*2 shot:temporadas-derecha left*2 down shot:episodios down shot:filas " +
        "down shot:similares")

    /** Leer más on a film: the plot cut with it, Up from Reproducir lifts it, OK shows the whole text, Back comes back. */
    @Test
    fun fichaLarga() = play(Screens.named("ficha-larga"), "shot:cabecera up shot:sinopsis ok shot:leer back shot:vuelta " +
        "down shot:boton")

    /** A series' plot cut at two lines: its text taller than the room, Down moves it, Back to the plot. */
    @Test
    fun serieLarga() = play(Screens.named("serie-larga"), "up shot:sinopsis ok shot:leer down shot:abajo down*3 " +
        "shot:final back shot:vuelta")

    /**
     * Elegir versión on a film in three libraries, begun: its round pill after Desde el principio, the watched mark and
     * Valorar; its copies (the longer cut «desde el principio»), Reanudar or Desde el principio under the HD's name, Back to
     * the versions on it, Back to its pill.
     */
    @Test
    fun fichaVersion() = play(Screens.named("ficha-version"), "shot:cabecera right*5 shot:boton ok shot:versiones " +
        "down*2 shot:otro-montaje up ok shot:desde-donde back shot:vuelta back shot:cerrada")

    /**
     * Reparto's faces frame by frame: Down into the row (the first face lifts), Right along it (the picture moves inside
     * its circle, never uncovering its edge), on to someone with no photo, Iconos' Persona in its place.
     */
    @Test
    fun fichaReparto() = play(Screens.named("ficha"), "down@0,60,120,220 right@0,60,120,220 right*3 shot:sin-foto")

    /**
     * A series at rest: the watched marks' round pill (its menu: the series or the season on show), Valorar; then its
     * seasons and episodes under the pills (the household, 13 December 2026: before Reparto), Reparto under the page's
     * first view, Más como esta under it, and Up back to the pills.
     */
    @Test
    fun serie() = play(Screens.named("serie"), "shot:cabecera right*2 shot:vista ok shot:vistas back right shot:valorar left*3 " +
        "down shot:temporadas down shot:episodios right*2 shot:episodios-derecha down shot:reparto down shot:similares " +
        "up*4 shot:vuelta")

    /**
     * Plan de maratón on a series' page, its round pill after Valorar: the goals with their pace (the premiere's eve, three
     * days, a week, two), Otra fecha moved three days on, the plan made (its line at the top), then Tu maratón from it again.
     */
    @Test
    fun serieMaraton() = play(Screens.named("serie-maraton"), "right*4 shot:boton ok shot:metas down*4 ok shot:otra-fecha " +
        "right*3 shot:otra-fecha-mas ok shot:hecho ok shot:tu-maraton")

    /** Tu maratón while the series' plan runs: where it stands, Cambiar la fecha's goals, Back to its pill. */
    @Test
    fun serieTuMaraton() = play(Screens.named("serie-tu-maraton"), "right*4 shot:boton ok shot:estado ok shot:cambiar " +
        "back shot:vuelta")

    @Test
    fun milista() = play(Screens.named("milista"), "shot:peliculas right*2 shot:peliculas-derecha down@0,60,120,220 shot:series " +
        "up shot:vuelta up shot:barra right*2 shot:ajustes down shot:de-la-barra")

    /** Mi lista with nothing in it: its sentence on glass where the rows come, over Inicio's light. */
    @Test
    fun milistaVacia() = play(Screens.named("milista-vacia"), "shot:vacia up shot:barra")

    /** Mi lista while Jellyfin is silent: the same sentence as a grid's, the reason left to the log. */
    @Test
    fun milistaSinJellyfin() = play(Screens.named("milista-sin-jellyfin"), "shot:sin-jellyfin")

    /** Mi lista with titles that have no picture: their own covers, the first focused, Right to one with its picture. */
    @Test
    fun milistaSinCaratula() = play(Screens.named("milista-sin-caratula"), "shot:peliculas right shot:derecha down shot:series")

    /**
     * Mi lista's music after Películas and Series: down to Emisoras (the hero telling the station over its light), Álbumes,
     * Listas, Artistas and Pódcasts, each row settling at its own top; OK held on a podcast: Abrir and Quitar de Mi lista,
     * which takes it out at once, the focus on the card now in its place.
     */
    @Test
    fun milistaMusica() = play(Screens.named("milista-musica"), "shot:peliculas down*2 shot:emisoras down shot:albumes " +
        "down shot:listas down shot:artistas down shot:podcasts hold shot:menu down ok shot:quitado")

    /** Vesper Home's pieces on one board, each at rest and focused (ui/look/Cinema.kt). */
    @Test
    fun kit() = play(Screens.named("kit"), "shot:kit")

    /** Buscar before typing: the keys, and this week's Top 10 where the results come, Right from the keys into it. */
    @Test
    fun buscar() = play(Screens.named("buscar"), "shot:teclado right*7 shot:top10")

    /** Buscar's keys: down to Voz, Espacio, Borrar and Borrar todo, each lit in turn and never over the key beside it. */
    @Test
    fun buscarTeclas() = play(Screens.named("buscar"), "down*4 shot:voz right shot:espacio right shot:borrar right shot:borrar-todo")

    /** Buscar listening, Vesper's own (no Google window): Voz turned Parar, the bars and Te escucho, then the words. */
    @Test
    fun buscarEscuchando() = play(Screens.named("buscar-escuchando"), "down*4 ok shot:escuchando wait:1s shot:palabras")

    /** Buscar on a fresh install, before any Top 10: its sentence on glass where the results come. */
    @Test
    fun buscarVacio() = play(Screens.named("buscar-vacio"), "shot:inicio")

    @Test
    fun buscarFaro() = play(Screens.named("buscar-faro"), "shot:resultados down*4 right*2 shot:borrar right shot:borrar-todo " +
        "down shot:sugerencia")

    /**
     * Buscar's results read from the sofa: Para lo que pides, Películas with a service's film, Series and Personas, the
     * focus going from the keys into them, along Para lo que pides to Más ideas and down the rows (each move frame by
     * frame), then up again to a row whose name must show.
     */
    @Test
    fun buscarTodo() = play(Screens.named("buscar-todo"), "shot:teclas right*7 shot:pides right*4 shot:mas-ideas left*4 " +
        "down@0,60,120,220 shot:peliculas down@0,60,120,220 shot:series down@0,60,120,220 shot:personas up up " +
        "shot:peliculas-arriba")

    /**
     * Someone's page on its first title, along Para ver, down to the rest of the career, OK on one of its titles (the sheet
     * of a title no one has), Back, and up to the filters.
     */
    @Test
    fun persona() = play(Screens.named("persona"), "shot:para-ver right*2 shot:para-ver-derecha down shot:carrera " +
        "ok shot:hoja back up up shot:filtros")

    /** Someone with the longest of everything: their name in two lines, a long place, a long life (Leer más), long parts. */
    @Test
    fun personaDesborde() = play(Screens.named("persona-desborde"), "shot:para-ver right*2 shot:para-ver-derecha up up " +
        "shot:volver")

    /**
     * Películas' grid: its first title, down a row (the glide, frame by frame) and on to the last row, a card's menu (OK
     * held), up to the pills and the top bar, Ordenar's menu and Título's order with its letters, down them and back in.
     */
    @Test
    fun rejilla() = play(Screens.named("rejilla"), "shot:rejilla right*2 down@0,80,160,250 shot:segunda-fila down " +
        "shot:tercera-fila down shot:ultima-fila hold shot:menu back up*4 shot:pildoras up shot:botones down ok shot:ordenar " +
        "down ok shot:titulo down right*5 right shot:letras down*3 shot:letra left shot:letra-vuelta")

    /**
     * Películas with the free titles of the household's services after Jellyfin's: the count at the top, down to the
     * block's heading and its first row (each card its service's logo), further down, and up to the pills (Solo en Vesper),
     * then Género's menu and a genre picked (Quitar filtros comes).
     */
    @Test
    fun rejillaGratis() = play(Screens.named("rejilla-gratis"), "shot:cuenta down*4 shot:gratis down shot:gratis-abajo " +
        "up*6 right*4 shot:solo-vesper ok shot:solo-vesper-on left ok shot:generos down ok shot:genero-elegido right*2 " +
        "shot:quitar-filtros")

    /** Anime's grid of both kinds: what is new on a series' poster, the kinds' pills, Películas alone. */
    @Test
    fun rejillaSeries() = play(Screens.named("rejilla-series"), "shot:series up shot:clases right ok shot:solo-peliculas")

    @Test
    fun rejillaVacia() = play(Screens.named("rejilla-vacia"), "shot:vacia")

    @Test
    fun rejillaSinJellyfin() = play(Screens.named("rejilla-sin-jellyfin"), "shot:sin-jellyfin")

    /**
     * Directo's new channels: down to Cine (RTVE Play's Somos Cine, Rakuten TV's), along it, and down to Entretenimiento
     * (Mediaset Infinity's own channels, Plex's door), along it.
     */
    @Test
    fun directoGratis() = play(Screens.named("directo-gratis"), "down*5 shot:cine right*4 shot:cine-derecha down*7 " +
        "shot:entretenimiento right*8 shot:entretenimiento-derecha right*6 shot:entretenimiento-final")

    /** Each section of Ajustes with its panel, on a device with invented apps and Android's pages (Device), and Acerca de. */
    @Test
    fun ajustes() = play(Screens.named("ajustes"), "shot:reproduccion down shot:inicio down shot:servicios down shot:trakt " +
        "down shot:aplicaciones down shot:aspecto down shot:reposo down shot:sonido down shot:juegos down shot:movil " +
        "down shot:android down shot:configuracion down shot:acerca-de")

    /**
     * Ajustes › Trakt with an invented account: the section, its rows (the account's name, Sincronizar lo visto con Trakt
     * on, Desconectar), Desconectar's question (Cancelar focused; Back closes it, nothing answered), then up to the account
     * and OK: Conectar Trakt's dialog with an invented code. Nothing reaches Trakt.
     */
    @Test
    fun ajustesTrakt() = play(Screens.named("ajustes-trakt"), "down*3 shot:seccion right shot:cuenta down shot:sincronizar " +
        "down shot:desconectar ok shot:desconectar-pregunta back shot:vuelta up*2 ok shot:codigo")

    /** Ajustes › Trakt with no account: Conectar Trakt, and its dialog with an invented code. */
    @Test
    fun ajustesTraktConectar() = play(Screens.named("ajustes-trakt-conectar"), "down*3 right shot:conectar ok shot:codigo")

    /**
     * Ajustes › Sonido with an invented soundbar: the section, its first row (the speaker, En tu red), Modo noche and a flip
     * of it (the stand-in answers nothing, the switch moves), Por la noche's switches, and Horario de noche's choices.
     */
    @Test
    fun ajustesSonido() = play(Screens.named("ajustes-sonido"), "down*7 shot:seccion right shot:barra down shot:modo-noche " +
        "ok shot:modo-noche-apagado down*2 shot:automatico down*2 ok shot:horario")

    /** Ajustes › Sonido with none on the network: the first row says so, the switches wait for a soundbar. */
    @Test
    fun ajustesSonidoNinguna() = play(Screens.named("ajustes-sonido-ninguna"), "down*7 right shot:ninguna down shot:por-la-noche")

    /** Ajustes › Sonido while a search runs. */
    @Test
    fun ajustesSonidoBuscando() = play(Screens.named("ajustes-sonido-buscando"), "down*7 right shot:buscando")

    /** Ajustes › Sonido as the soundbar stopped answering a flip of Modo noche: its row says so. */
    @Test
    fun ajustesSonidoRechazo() = play(Screens.named("ajustes-sonido-rechazo"), "down*7 right shot:no-responde down shot:rechazo")

    /** Audio y subtítulos with an invented soundbar: Barra de sonido under the audio, its rows lit as the focus reaches them. */
    @Test
    fun osdBarra() = play(Screens.named("osd-barra"), "down down right ok shot:audio-subtitulos down*3 shot:modo-noche " +
        "down shot:dialogos ok shot:dialogos-encendida")

    /**
     * Ajustes › Vesper en el móvil with an invented address and code: its section, entered (Usar Vesper desde el móvil
     * focused), off with OK (the QR code gives way to the note) and on again, then down to its last rows.
     */
    @Test
    fun ajustesMovil() = play(Screens.named("ajustes-movil"), "down*9 shot:seccion right shot:entra ok shot:apagado ok " +
        "shot:encendido down shot:vinculados down shot:olvidar")


    /**
     * Ajustes with the longest values, all invented: Ciudad del tiempo's city (whole in the bar), two libraries with long
     * names at the foot of Bibliotecas de Jellyfin, the Trakt account's name, the soundbar's model with both switches on, and
     * Configuración; nothing runs out of its row.
     */
    @Test
    fun ajustesLargo() = play(Screens.named("ajustes-largo"), "down right shot:ciudad down*28 shot:bibliotecas back down*2 right " +
        "shot:trakt back down*4 right shot:sonido back down*4 right shot:configuracion")

    /**
     * Inicio en reposo, the dim: the pick under a third of Inicio's shade and the theme's ground, its name and year in quiet
     * capitals, the clock with the weather and the date; a minute on, the next pick faded in and the clock moved a little.
     */
    @Test
    fun reposo() = play(Screens.named("reposo"), "wait:2s shot:reposo wait:64s shot:siguiente")

    /** Inicio en reposo while music plays: the song under the date. */
    @Test
    fun reposoMusica() = play(Screens.named("reposo-musica"), "wait:2s shot:reposo")

    /** Inicio en reposo on a fresh install, before Inicio first listed: Inicio's sky and the clock, nothing blank. */
    @Test
    fun reposoVacio() = play(Screens.named("reposo-vacio"), "wait:2s shot:reposo")

    /**
     * Ajustes › Reposo over the TV's invented times (10 minutes, 30 minutes, the question at 4 hours): the section; Ver ahora
     * and Back; Atenuar tras on its 10 minutes, 15 chosen; Apagar la tele tras on its 30, Nunca chosen (the bar says Android
     * still asks at 4 hours), then 15 minutes, as long as the dim's: the card says the TV turns off before it dims.
     */
    @Test
    fun ajustesReposo() = play(Screens.named("ajustes-reposo"), "down*6 shot:seccion right shot:fila ok wait:2s " +
        "shot:ver-ahora back shot:vuelta down shot:atenuar right shot:atenuar-15 ok shot:atenuar-elegido down shot:apagar " +
        "right*4 shot:apagar-nunca ok shot:apagar-nunca-elegido left*5 ok shot:antes-de-atenuar")

    /** Ajustes › Reposo where Vesper may not change the TV's settings: the card says so, and OK on a chip only says why. */
    @Test
    fun ajustesReposoSinPermiso() = play(Screens.named("ajustes-reposo-sin-permiso"), "down*6 right down shot:sin-permiso " +
        "right ok shot:rechazo")

    /**
     * Ajustes' sections walked down frame by frame: at each Down the right side comes whole in the key's first frame, its
     * heading, note and panel together (Mis servicios' logos and Aplicaciones' banners with them, read as Ajustes opens).
     */
    @Test
    fun ajustesPaso() = play(Screens.named("ajustes"), "shot:reproduccion " + "down@0,16,50,100,160,240 ".repeat(8).trim())

    /** Reproducción's rows, the focus coming in and moving down a row frame by frame, then down to the last. */
    @Test
    fun ajustesFilas() = play(Screens.named("ajustes-filas"), "right down@0,60,120,220 down*9 shot:ultima")

    /**
     * Reproducción's rows down to Aspecto de los subtítulos, and its page: Kodyfin's look, then each row's other choices
     * tried in the sample as the focus reaches them (Grande, Muy grande, Amarillo, Sombra, Fondo, Contorno grueso, Más
     * alta), and Back to the row. OK is pressed on none, so every mode starts from Kodyfin's look.
     */
    @Test
    fun ajustesSubtitulos() = play(Screens.named("ajustes-subtitulos"), "right down down shot:fila ok shot:kodyfin " +
        "right shot:grande right shot:muy-grande down right shot:amarillo down right shot:sombra right shot:fondo " +
        "right shot:grueso down right shot:alta back shot:vuelta")

    /**
     * The player at rest over its frame with two lines of dialogue, its controls (Down: the seek bar; the lines rise over it),
     * the pills (Down lands on the first, play and pause), Audio y subtítulos (the lines left of it) down to the
     * translation's row, its Sincronización and Temporizador, Información (past Capítulos) with Versión's copies, and
     * Reparto, its round button naming itself under it with the focus. OK here only opens panels and pages: the stand-in
     * plays nothing and reaches no server.
     */
    @Test
    fun osd() = play(Screens.named("osd"), "shot:reposo down@0,90,180 shot:controles down shot:pildoras " +
        "right ok shot:audio-subtitulos down*8 shot:audio-subtitulos-abajo down ok shot:sincronizacion back " +
        "down ok shot:temporizador back back right right ok shot:informacion down*3 ok shot:version back back " +
        "right shot:reparto-pildora ok shot:reparto")

    /**
     * A focus move inside each side panel, frame by frame: Audio y subtítulos from the audio playing down a row and to the
     * foot of its list, Capítulos, Información and Reparto down a row; the rows light up and grow as Ajustes' do, over
     * nothing.
     */
    @Test
    fun osdPaneles() = play(Screens.named("osd"), "down down right ok shot:audio down@0,60,120,220 down*7 " +
        "down@0,60,120,220 shot:audio-pie back right ok down@0,60,120,220 shot:capitulos-paso back right ok " +
        "down@0,60,120,220 shot:info back right ok down@0,60,120,220 shot:reparto")

    /**
     * Ponme al día's offer at playback: bottom left, focused as it comes; OK pauses the film and opens the recap the offer
     * made; Back plays it again, with nothing on screen.
     */
    @Test
    fun osdPonme() = play(Screens.named("osd-ponme"), "wait:1s shot:oferta ok wait:1s shot:resumen back wait:1s shot:vuelta")

    /**
     * Detalles técnicos from Información's foot: the stand-in's 4K Dolby Vision copy, its Atmos track passed to the
     * soundbar, the buffer ahead; Back to its row.
     */
    @Test
    fun osdDetalles() = play(Screens.named("osd"), "down down right right right ok down*12 shot:info-pie ok " +
        "shot:detalles back shot:detalles-vuelta")

    /**
     * Capítulos over a film whose chapters have names and Jellyfin's pictures: its pill beside Audio y subtítulos, the
     * panel on the chapter playing (ticked, second from the top), Down a row, Back to the pill, and a chapter picked: the
     * panel goes and the controls show the bar focused, the chapter's name beside the time. The stand-in seeks nowhere.
     */
    @Test
    fun osdCapitulos() = play(Screens.named("osd"), "down down right right shot:capitulos-pildora ok shot:capitulos " +
        "down shot:capitulos-abajo back shot:capitulos-vuelta ok down ok shot:capitulos-elegido")

    /** Capítulos over the same film as most of the friend's come: «Capítulo N» and its start, no pictures, to its foot. */
    @Test
    fun osdCapitulosNumerados() = play(Screens.named("osd-numerados"), "down down right right ok shot:capitulos " +
        "down*12 shot:capitulos-abajo")

    /**
     * The subtitles as the controls come and go, frame by frame: playing, Down (the controls fade in and the lines rise
     * just over their foot), Down to a pill, OK (paused: the lines stay where they are), Back (the controls fade out and
     * the lines come down). Two lines of dialogue with a sign at the top, which stays where it is.
     */
    @Test
    fun osdLetrero() = play(Screens.named("osd-letrero"), SUBTITLES_PLAN)

    /** The same with a PGS picture, which sits lower than text and rises as far as the picture's foot asks. */
    @Test
    fun osdPgs() = play(Screens.named("osd-pgs"), SUBTITLES_PLAN)

    /** The same with libass's lines: the dialogue rises, the sign at the top stays on screen. */
    @Test
    fun osdAss() = play(Screens.named("osd-ass"), SUBTITLES_PLAN)

    /**
     * The player waiting paused: the controls, the pause screen 5 s on, then Up to the paused pills (¿Quién es este?
     * focused), and Right to Buscar una escena's and its panel.
     */
    @Test
    fun osdPausa() = play(Screens.named("osd-pausa"), "down shot:controles wait:6s shot:pausa ok up shot:pildoras-pausa " +
        "right ok shot:escenas")

    /** An episode at its credits: the next episode's card by itself, then the controls, Episodios and Información. */
    @Test
    fun osdSerie() = play(Screens.named("osd-serie"), "shot:siguiente down down right right ok shot:episodios " +
        "back right right ok shot:informacion")

    /** The third episode in a row at its credits: the next episode's card asks ¿Sigues ahí?, Seguir viendo focused. */
    @Test
    fun osdSigues() = play(Screens.named("osd-sigues"), "shot:pregunta")

    /**
     * The episode's pills with Capítulos (the longest row: Episodios, Capítulos, Información, Reparto and the next episode
     * after Audio y subtítulos), and its chapters as an anime's file names them, the last one playing.
     */
    @Test
    fun osdSerieCapitulos() = play(Screens.named("osd-serie"), "down down right right right shot:capitulos-pildoras ok " +
        "shot:capitulos")

    /**
     * The end panel over a film's end, focused on its rating (Me gusta), then Me encanta, Más como esta's first
     * card, its third and its last (the watched go last, with their tick), and Left back to the ratings. OK is pressed
     * on nothing: a rating would go to Jellyfin.
     */
    @Test
    fun fin() = play(Screens.named("fin"), "shot:valorada right shot:me-encanta right shot:mas-como-esta " +
        "right*2 shot:tercera right*3 shot:vistas left*6 shot:vuelta")

    /** The end panel over a series' last episode: the series' rating alone, Me encanta focused. */
    @Test
    fun finSerie() = play(Screens.named("fin-serie"), "shot:ultimo-capitulo")

    /**
     * The cards' menus over Inicio (OK held on a card): an app's, Mover carrying it a place on (OK leaves it there, on
     * the device), Seguir viendo's episode, a service's card there and a film of Top 10, each closed by Back and the
     * focus back on its card. Nothing picked writes to Jellyfin.
     */
    @Test
    fun menu() = play(Screens.named("menu"), "hold shot:app down ok shot:moviendo right shot:movida ok " +
        "down hold shot:episodio back right*4 hold shot:servicio back down hold shot:pelicula back shot:vuelta")

    /** An episode's menu on its series' own page: its playing and its mark, no Ir a la serie. */
    @Test
    fun menuSerie() = play(Screens.named("menu-serie"), "down*3 hold shot:episodio back shot:vuelta")

    /** A film's page: the menus of another film of its saga and of one of Más como esta. */
    @Test
    fun menuFicha() = play(Screens.named("menu-ficha"), "down*2 hold shot:saga back down hold shot:similar back")

    /**
     * Directo on Favoritos' first channel (the spotlight tells it), along the row, down to Tu biblioteca (Vesper's own
     * channels) and along it, down the groups' rows, up to the groups' chips and the pills, the heart marking the
     * spotlight's channel (in the shot only), up to the round buttons, and down to the chips again, OK on one taking the
     * focus to its row.
     */
    @Test
    fun directo() = play(Screens.named("directo"), "shot:favoritos right*2 shot:favoritos-derecha down shot:biblioteca " +
        "right*2 shot:biblioteca-derecha down shot:generalistas down*4 shot:abajo up*7 shot:grupos up shot:botones right*2 ok " +
        "shot:corazon up shot:barra down down right*4 ok shot:grupo")

    /** Directo on a fresh install, its first channels on their way: the sentence over the loading mark. */
    @Test
    fun directoPreparando() = play(Screens.named("directo-preparando"), "shot:preparando")

    /** Directo with no channel to offer: its sentence over what lay under the page. */
    @Test
    fun directoVacio() = play(Screens.named("directo-vacio"), "shot:vacio")

    /**
     * Guía on the first favourite's programme on now, along its row to one to come (Avísame) and OK on it (the reminder
     * set, its bell, the pill at the foot), on to the one with a reminder already (Quitar aviso), down the channels to
     * Vesper's own and a page further, the pills (Avísame last on a programme to come) and the round buttons.
     */
    @Test
    fun guia() = play(Screens.named("guia"), "shot:ahora right shot:despues ok shot:aviso right*2 shot:mas-tarde down*2 " +
        "shot:abajo down*3 shot:biblioteca down*3 shot:pagina up*8 up shot:botones right shot:favorito right shot:avisame " +
        "up shot:barra")

    /** Guía just past a half hour: the ruler's first time gives way to the line of now's dot, never half covered by it. */
    @Test
    fun guiaMedia() = play(Screens.named("guia-media"), "shot:ahora")

    /** A reminder told in Vesper over Directo: a programme starting, Ver ahora focused, then Ahora no. */
    @Test
    fun aviso() = play(Screens.named("aviso"), "shot:programa right shot:ahora-no")

    /** A reminder told over the player: an episode of a series that reached Vesper, in the player's dark card. */
    @Test
    fun avisoVideo() = play(Screens.named("aviso-video"), "shot:episodio")

    /**
     * A channel playing with its strip; Down opens the list on it (frame by frame), Down walks it, Right reaches a row's
     * heart, Up past the favourites and Tu biblioteca's four to the pill, OK lists Favoritos and then the first group (Tu
     * biblioteca), Back closes the list. OK is never pressed on a channel here: it would tune it.
     */
    @Test
    fun directoReproductor() = play(Screens.named("directo-reproductor"), "shot:tira down@0,60,120,220 shot:lista " +
        "down*3 shot:lista-abajo right shot:corazon left up*13 shot:filtro ok shot:favoritos ok shot:grupo back shot:cerrada")

    /**
     * Audio y subtítulos over a channel playing (a broadcaster's two sounds and the captions Media3 supposes): Right
     * opens it frame by frame on the sound playing, the strip making way, Down to the captions and Desactivados, Back
     * closes it. OK is never pressed on a track: it would keep it for the channel.
     */
    @Test
    fun directoAudio() = play(Screens.named("directo-audio"), "shot:tira right@0,130,260 shot:panel down*2 shot:subtitulos " +
        "down shot:desactivados back@0,110,220 shot:cerrado")

    /**
     * Juegos on Seguir jugando's first game (its buttons: Continuar, Partidas, which OK opens and Back closes, Desde el
     * principio and Eliminar, each naming itself under it with the focus), Up to the top bar and down again, down Seguir
     * jugando (the rows gliding up, frame by frame), along NES' row to its game with no picture, down to Game Boy's and
     * Sega's, and back up to the buttons.
     */
    @Test
    fun juegos() = play(Screens.named("juegos"), "shot:botones right ok shot:partidas back right shot:desde-principio " +
        "right shot:eliminar-boton up shot:arriba down down shot:seguir right shot:seguir-derecha down@0,80,160,250 " +
        "shot:nes right*5 shot:nes-sin-portada down shot:game-boy down*2 shot:sega up*5 shot:vuelta")

    /** Juegos with its folder read and no game in it: the sentence on glass where the buttons come, Up to the top bar. */
    @Test
    fun juegosVacio() = play(Screens.named("juegos-vacio"), "shot:vacio up shot:arriba")

    /** Juegos as its folder is first read: its name in the spotlight and the loading mark where the rows come. */
    @Test
    fun juegosCarga() = play(Screens.named("juegos-carga"), "shot:carga")

    /**
     * Deleting a game in Juegos (Kodyfin's retro study, Deleting a game): the buttons' Eliminar and its confirmation (Cancelar
     * first and focused, Eliminar and Eliminar también las partidas in red under it for a game left), Back to Eliminar;
     * then OK held on Salto de Nube, the last of its row: its menu, the confirmation, Eliminar frame by frame (its cards
     * and its row fade away, the rows after it rise, the focus on the row now in its place) and the notice; then the last
     * row's game, the focus up to the row before it.
     */
    @Test
    fun juegosEliminar() = play(Screens.named("juegos"), "right*3 shot:eliminar ok shot:confirmar back shot:cancelado " +
        "down*3 hold shot:menu down*3 ok shot:confirmar-tarjeta down ok@0,120,240,360,480,640 shot:eliminado " +
        "down*2 hold down ok down ok@0,240,480 shot:ultima-fila")

    /**
     * Juegos while a song plays: Up from its buttons to the capsule's mark (Juegos takes Up itself), Right to its pause and
     * on to Buscar, Down to the buttons; Up again and Back down from the mark.
     */
    @Test
    fun juegosSonando() = play(Screens.named("juegos-sonando"), "up shot:capsula right shot:pausa right shot:buscar " +
        "down shot:vuelta up back shot:vuelta-atras")

    /** Juegos without All files access: the line that says so and its button; Up to the top bar. */
    @Test
    fun juegosPermiso() = play(Screens.named("juegos-permiso"), "shot:permiso up shot:arriba")

    /** A game's pause over its frozen frame, Cargar partida's moments (OK opens them, Back goes back to the menu). */
    @Test
    fun juegosPausa() = play(Screens.named("juegos-pausa"), "shot:pausa down*2 ok shot:cargar back shot:menu")

    /** A trailer as it loads (its backdrop, logo, line and the loading mark, which comes after 400 ms), then its controls. */
    @Test
    fun trailer() = play(Screens.named("trailer"), "shot:cargando ok shot:controles")

    /**
     * Música: Para ti as it opens (its tab focused on the top bar, the spotlight telling the first card), Right along the
     * tabs (the page stays: only OK changes it) to Iniciar sesión, down its rows (each heading landing on one line, the
     * spotlight telling the card and what OK does), along a row, down to Mixes para ti and along it frame by frame, Back to
     * the tabs, then OK on Biblioteca (signed out: its sentence and Iniciar sesión), on Pódcasts and on Buscar (the keys,
     * and its results for "mar" landing row by row), Back to the tabs.
     */
    @Test
    fun musica() = play(Screens.named("musica"), "shot:pestanas right@0,60,120,200 shot:pestana-biblioteca right*2 " +
        "shot:pestana-buscar right shot:cuenta left*4 down shot:seleccion right*2 shot:seleccion-derecha down shot:escuchar " +
        "down shot:artistas down shot:mixes right@0,60,120,200,300 right*2 right@0,60,120,200,300 shot:mixes-derecha right*4 " +
        "shot:mixes-final back shot:vuelta-pestanas right ok shot:biblioteca down shot:iniciar-sesion up right ok " +
        "shot:podcasts right ok shot:buscar down shot:teclas right*7 shot:resultados down@0,80,160,300 shot:albumes down " +
        "shot:artistas-busqueda back shot:buscar-vuelta")

    /**
     * Música's top bar while a song plays: Left from Para ti to the clock's capsule's mark, Right to its pause and on along
     * the bar to Para ti, Left back to the mark, Back to the tab.
     */
    @Test
    fun musicaCapsula() = play(Screens.named("musica"), "left shot:capsula right shot:capsula-pausa right " +
        "shot:capsula-pestanas left back shot:capsula-vuelta")

    /**
     * An album's page: Reproducir focused, Right to Mi lista's heart and OK on it (filled, nothing moved), then Right into
     * its songs and down them.
     */
    @Test
    fun musicaAlbum() = play(Screens.named("musica-album"), "shot:pagina right*3 shot:mi-lista ok shot:en-mi-lista right " +
        "shot:canciones down*2 shot:canciones-abajo")

    /** An artist's page: Aleatorio focused, Right to Mi lista's heart, then down their rows. */
    @Test
    fun musicaArtista() = play(Screens.named("musica-artista"), "shot:artista right*2 shot:mi-lista down shot:canciones " +
        "down shot:albumes")

    /**
     * OK held on Para ti's album: its menu (ÁLBUM over its name, Abrir, Añadir a Mi lista); Añadir, the focus back on the
     * card, and held again: Quitar de Mi lista.
     */
    @Test
    fun musicaMenu() = play(Screens.named("musica"), "down*2 hold shot:menu-album down ok shot:anadido hold " +
        "shot:menu-en-mi-lista back shot:vuelta")

    /**
     * Sonando ahora: the cover, the bar and its five round buttons spread under it (Pausa focused), the synced lyrics; Up to
     * the bar (its knob), three Rights adding up 30 s ahead (frames as the third comes) and the music there once they stop;
     * Up to the first artist's name, Right along the names to the album's, Up to the panes, then A continuación.
     */
    @Test
    fun sonando() = play(Screens.named("sonando"), "shot:letra up shot:barra settle:400 right*2 right@0,300 settle:900 " +
        "shot:barra-adelante up shot:artista right*2 shot:album up shot:pestanas right shot:a-continuacion down shot:cola")

    /**
     * Sonando ahora's names: OK on the artist's opens their page over it (the music going on), Back comes back to Pausa;
     * the album's the same.
     */
    @Test
    fun sonandoEnlaces() = play(Screens.named("sonando"), "up up ok shot:pagina-artista back shot:vuelta up up right*2 ok " +
        "shot:pagina-album back shot:vuelta-album")

    /** Sonando ahora paused: Reproducir focused in the round button Pausa has, nothing moved, then Detener. */
    @Test
    fun sonandoPausa() = play(Screens.named("sonando-pausa"), "shot:reproducir right*2 shot:detener")

    /**
     * Sonando ahora signed in: Me gusta last of the row, nothing before it moved and the lyrics clear of it; focused, then
     * Detener beside it.
     */
    @Test
    fun sonandoMeGusta() = play(Screens.named("sonando-me-gusta"), "shot:fila right*3 shot:me-gusta left shot:detener")

    /** The song liked: Me gusta's thumb filled, at rest and focused. */
    @Test
    fun sonandoTeGusta() = play(Screens.named("sonando-te-gusta"), "shot:fila right*3 shot:me-gusta")

    /** Radio en directo: down from the tabs to its row (the hero tells the station), along it, then the row under it. */
    @Test
    fun musicaRadio() = play(Screens.named("musica-radio"), "shot:pestanas down*2 shot:radio right*3 shot:radio-derecha " +
        "right*7 shot:radio-final down shot:debajo")

    /**
     * A station on air: Pausa focused, Right to Detener, to Mi lista's heart and OK on it (filled, nothing moved), on to
     * its line in Emisoras, then down the list.
     */
    @Test
    fun sonandoRadio() = play(Screens.named("sonando-radio"), "shot:emisora right shot:detener right shot:corazon ok " +
        "shot:en-mi-lista right shot:emisoras down*3 shot:emisoras-abajo")

    /**
     * Pódcasts in Para ti: down from the tabs past Radio en directo to its row (the one followed first, the hero telling
     * it), along it, then the row under it.
     */
    @Test
    fun musicaPodcasts() = play(Screens.named("musica-podcasts"), "shot:pestanas down*3 shot:podcasts right*2 " +
        "shot:podcasts-derecha down shot:debajo")

    /**
     * A podcast's page: Reproducir focused, Right to Mi lista's heart (filled: it is followed) and OK on it (empty, nothing
     * moved), Right into the episodes and down them.
     */
    @Test
    fun musicaPodcast() = play(Screens.named("musica-podcast"), "shot:pagina right shot:en-mi-lista ok shot:fuera right " +
        "shot:episodios down*2 shot:episodios-abajo")

    /**
     * An episode in Sonando ahora, halfway: Pausa focused, Left to 15 s back, Right to 30 s on, Detener and Mi lista's
     * heart (filled: it is followed); Up to the bar and Left 10 s back on it; Up to the podcast's name, OK to its page, and
     * Back.
     */
    @Test
    fun sonandoPodcast() = play(Screens.named("sonando-podcast"), "shot:episodio left shot:atras right*2 shot:adelante " +
        "right shot:detener right shot:corazon up shot:barra left@0,300 shot:barra-atras up shot:podcast ok " +
        "shot:pagina-podcast back shot:vuelta")

    /**
     * YouTube's pódcasts in their own tab: from the tabs down to Tus pódcasts (the hero telling the first), down to
     * Episodios nuevos (wide cards, the hero's wide picture), along it to one watched in part and one seen to its end, and
     * down to YouTube's own rows.
     */
    @Test
    fun musicaPodcastsYoutube() = play(Screens.named("musica-podcasts-youtube"), "shot:pestana down shot:tus-podcasts " +
        "down shot:episodios right shot:a-medias right*2 shot:visto down shot:populares down shot:temas")

    /** A YouTube episode in Sonando ahora: its wide picture, Pausa focused, then Right past 30 s on to Ver vídeo. */
    @Test
    fun sonandoPodcastVideo() = play(Screens.named("sonando-podcast-video"), "shot:episodio right*2 shot:ver-video")

    /**
     * Tu resumen de noviembre told as a story: Tu tiempo, paused by OK (its sign), Left back to its start and the story
     * moving on by itself (the frames as Tu tiempo gives way to Tu top 5), Right's frames on to Tus favoritos, Right to
     * the close, and its end, every bar full.
     */
    @Test
    fun resumen() = play(Screens.named("resumen"), "shot:tiempo ok shot:pausa left wait:6500ms frames:sola@0,100,200,300,400 " +
        "shot:top right@0,60,120,180,240,300 shot:favoritos right shot:generos right shot:dias right shot:anime right " +
        "shot:cierre wait:10s shot:final")


    /**
     * The loading mark alone: a wait shows nothing for 400 ms, then the mark comes in over 200 ms (the frames at 390, 450,
     * 500 and 600 ms), its arc turning steadily (a quarter of a second apart), and goes over 160 ms once the wait ends.
     */
    @Test
    fun marca() = play(Screens.named("marca"), "shot:quieta ok@0,200,390,450,500,600 frames:giro@0,125,250,375,500 " +
        "shot:esperando ok@0,80,160")

    /** The player waiting: before the next episode's first frame, on its cover; then stalled mid-play, the mark alone. */
    @Test
    fun espera() = play(Screens.named("espera"), "shot:portada")

    @Test
    fun esperaCarga() = play(Screens.named("espera-carga"), "shot:marca")

    /** Pages while Jellyfin or Gemini answer: what they show at once, and the loading mark where the rest will come. */
    @Test
    fun fichaCarga() = play(Screens.named("ficha-carga"), "shot:filas")

    @Test
    fun serieCarga() = play(Screens.named("serie-carga"), "shot:episodios")

    @Test
    fun personaCarga() = play(Screens.named("persona-carga"), "shot:para-ver")

    @Test
    fun milistaCarga() = play(Screens.named("milista-carga"), "shot:lista")

    @Test
    fun rejillaCarga() = play(Screens.named("rejilla-carga"), "shot:rejilla")

    @Test
    fun buscarIa() = play(Screens.named("buscar-ia"), "shot:pidiendo")

    /** The first-run wizard's Bienvenida (Empezar focused), then Up to the modes. */
    @Test
    fun asistente() = play(Screens.named("asistente"), "shot:bienvenida up shot:modos")

    @Test
    fun asistenteBuscando() = play(Screens.named("asistente-buscando"), "shot:buscando")

    @Test
    fun asistenteEncontrado() = play(Screens.named("asistente-encontrado"), "shot:encontrado down shot:segundo")

    @Test
    fun asistenteNinguno() = play(Screens.named("asistente-ninguno"), "shot:ninguno")

    @Test
    fun asistenteEscribir() = play(Screens.named("asistente-escribir"), "shot:escribir")

    @Test
    fun asistenteProblema() = play(Screens.named("asistente-problema"), "shot:problema")

    @Test
    fun asistenteCodigo() = play(Screens.named("asistente-codigo"), "shot:codigo")

    @Test
    fun asistenteContrasena() = play(Screens.named("asistente-contrasena"), "shot:rechazada")

    @Test
    fun asistenteMovil() = play(Screens.named("asistente-movil"), "shot:movil")

    @Test
    fun asistenteSesion() = play(Screens.named("asistente-sesion"), "shot:sesion")

    @Test
    fun asistenteClaves() = play(Screens.named("asistente-claves"), "shot:claves")

    /** Trakt in the wizard: Conectar, its code over the wizard, Back to Conectar. */
    @Test
    fun asistenteTrakt() = play(Screens.named("asistente-trakt"), "shot:conectar ok shot:codigo back shot:vuelta")

    @Test
    fun asistenteTraktConectado() = play(Screens.named("asistente-trakt-conectado"), "shot:sincronizar")

    @Test
    fun asistenteMando() = play(Screens.named("asistente-mando"), "shot:mando")

    @Test
    fun asistenteListo() = play(Screens.named("asistente-listo"), "shot:listo")

    @Test
    fun asistenteOtraVez() = play(Screens.named("asistente-otra-vez"), "shot:otra-vez")

    @Test
    fun asistenteConectando() = play(Screens.named("asistente-conectando"), "shot:conectando")

    @Test
    fun asistentePidiendo() = play(Screens.named("asistente-pidiendo"), "shot:pidiendo")

    @Test
    fun asistenteCaducado() = play(Screens.named("asistente-caducado"), "shot:caducado")

    @Test
    fun asistenteBloqueado() = play(Screens.named("asistente-bloqueado"), "shot:bloqueado")

    @Test
    fun asistenteClavesSinRed() = play(Screens.named("asistente-claves-sin-red"), "shot:sin-red")

    @Test
    fun asistenteTraktSinApp() = play(Screens.named("asistente-trakt-sin-app"), "shot:sin-app")

    /** Ajustes › Configuración: the section, its rows (OpenSubtitles' with its key), Volver a configurar's question. */
    @Test
    fun ajustesConfiguracion() = play(Screens.named("ajustes-configuracion"), "down*11 shot:seccion right shot:filas " +
        "down*5 shot:volver ok shot:pregunta")

    /**
     * Ciudad del tiempo's dialog: OK on its row, the field focused over Automático and the city in use; Back to the row.
     * (The shots' keys come from no remote, so a text field keeps Down: on the TV the remote's Down leaves it.)
     */
    @Test
    fun ajustesCiudad() = play(Screens.named("ajustes-ciudad"), "down right ok shot:dialogo back shot:vuelta")
}

/**
 * The subtitles' walk with the controls: playing; Down, the controls fading in (180 ms) as the lines rise; Down to the
 * play pill; OK, paused; Back, the controls fading out as the lines come down.
 */
private const val SUBTITLES_PLAN = "shot:reproduce down@0,60,120,180,240 shot:controles down shot:pildora ok shot:pausado " +
    "back@0,60,120,180,240 shot:fuera"
