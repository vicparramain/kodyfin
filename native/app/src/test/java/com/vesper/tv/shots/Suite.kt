package com.vesper.tv.shots

import org.junit.Test

/**
 * The screens every change is looked at with (python native/tools/shots.py; docs/pc-shots.md): each one at
 * rest and after the keys that show its other parts, in Oscuro, Negro and Claro.
 */
class Suite : ShotTest() {
    /**
     * Inicio as it opens (the focus on the apps, the first pick's reason over its logo), the rail open, the rows
     * going down (the first move frame by frame), Elegidas para ti and a themed row with their reasons, then Back
     * to Ver ficha, Down to the apps and Up again, and the carousel's next pick after 15 s with no key, its fill
     * on the way.
     */
    @Test
    fun inicio() = play(Screens.named("inicio"), "shot:arriba left shot:rail-abierto right " +
        "down@0,60,120,200,300,500 shot:seguir-viendo right@0,60,120,200,300 shot:seguir-viendo-derecha " +
        "down shot:top10 down shot:elegidas down right*3 shot:porque-viste-derecha down shot:tematica " +
        "down*3 shot:proximamente back down up shot:ver-ficha wait:6s shot:relleno " +
        "frames:carrusel@7500,7700,7850,8000,8200")

    /** A film at rest (in Mi lista, rated Me encanta), Valorar's tray (OK opens it; Back closes it), its rows. */
    @Test
    fun ficha() = play(Screens.named("ficha"), "shot:cabecera right*2 ok shot:valorar back down shot:reparto " +
        "down shot:saga down shot:similares")

    /**
     * A series at rest, Marcar como vista's tray (the series or the season on show), then its seasons, its
     * episodes and Reparto (where the backdrop once went away).
     */
    @Test
    fun serie() = play(Screens.named("serie"), "shot:cabecera right*3 ok shot:marcar-vista back left*3 " +
        "down shot:temporadas down shot:episodios right*2 shot:episodios-derecha down shot:reparto down shot:similares")

    @Test
    fun milista() = play(Screens.named("milista"), "shot:peliculas right*2 shot:peliculas-derecha down shot:series")

    @Test
    fun buscar() = play(Screens.named("buscar"), "shot:teclado")

    @Test
    fun buscarFaro() = play(Screens.named("buscar-faro"), "shot:resultados")

    /** Someone's page on its first title, along Para ver, down to the rest of the career and up to the filters. */
    @Test
    fun persona() = play(Screens.named("persona"), "shot:para-ver right*2 shot:para-ver-derecha down shot:carrera " +
        "up up shot:filtros")

    @Test
    fun rejilla() = play(Screens.named("rejilla"), "shot:rejilla right*2 down shot:segunda-fila")

    /** Each section of Ajustes with its panel, on a device with invented apps and Android's pages (Device). */
    @Test
    fun ajustes() = play(Screens.named("ajustes"), "shot:reproduccion down shot:inicio down shot:servicios " +
        "down shot:aplicaciones down shot:aspecto down shot:android")

    /**
     * The player at rest over its frame, its controls (Down: the seek bar), the pills (Down lands on Información,
     * the one nearest the bar's middle), Audio y subtítulos and Información. OK here only opens panels: the
     * stand-in plays nothing and reaches no server.
     */
    @Test
    fun osd() = play(Screens.named("osd"), "shot:reposo down shot:controles down shot:pildoras " +
        "left ok shot:audio-subtitulos back right ok shot:informacion")
}
