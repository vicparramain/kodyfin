package com.vesper.tv.shots

import android.content.Context
import androidx.compose.ui.graphics.asImageBitmap
import com.vesper.tv.R
import com.vesper.tv.ai.AskCard
import com.vesper.tv.ai.AskRow
import com.vesper.tv.apps.AppTile
import com.vesper.tv.apps.PreviewProgram
import com.vesper.tv.apps.TvChannel
import com.vesper.tv.apps.TvListings
import com.vesper.tv.apps.WatchNextRow
import com.vesper.tv.daily.AiRows
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Credit
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Episode
import com.vesper.tv.jellyfin.Ficha
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Libraries
import com.vesper.tv.jellyfin.LibraryShelf
import com.vesper.tv.jellyfin.Library
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.MyList
import com.vesper.tv.jellyfin.Part
import com.vesper.tv.jellyfin.Person
import com.vesper.tv.jellyfin.PersonPage
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Saga
import com.vesper.tv.jellyfin.SearchResults
import com.vesper.tv.jellyfin.Season
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.ShelfData
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.TileMark
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.TitleMarks
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.resumen.LoggedPlay
import com.vesper.tv.resumen.Resumen
import com.vesper.tv.services.FreeTitle
import com.vesper.tv.services.FreeTitles
import com.vesper.tv.services.OnService
import com.vesper.tv.services.OnServiceTitle
import com.vesper.tv.services.OutsideResults
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.CareerCredit
import com.vesper.tv.tmdb.Found
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.ui.PersonCareer
import com.vesper.tv.ui.TvCards
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * The shots' household (docs/pc-shots.md): invented titles, people and rows, never the server's. Ids are made
 * from the names, so a title is the same title wherever it shows; pictures are painted (Pictures).
 */
internal object Fakes {
    fun id(name: String): UUID = UUID.nameUUIDFromBytes("vesper-shots:$name".toByteArray())

    /**
     * Tu resumen de noviembre de 2026: the household's plays of the month as Jellyfin and the play log would tell
     * them (a film twice, the second time in the log), worked out by Resumen's own rules; Gemini's lines written by
     * hand, as they would pass its checks.
     */
    fun resumen(): Pair<Resumen.Summary, Map<UUID, Title>> {
        val utc = ZoneOffset.UTC
        fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 11, day, hour, 0).toEpochSecond(utc)
        fun film(title: Title, day: Int, hour: Int, favourite: Boolean = false) = Resumen.Watched(
            id = title.id, episode = false, name = title.name, year = title.year, genres = title.genres,
            runtime = (title.minutes ?: 100).toDouble(), tmdb = "${title.seed}", played = true, lastPlayed = at(day, hour),
            favourite = favourite)
        fun episodes(series: Title, minutes: Int, times: List<Pair<Int, Int>>) = times.mapIndexed { index, (day, hour) ->
            Resumen.Watched(id = id("${series.name}:1:${index + 1}"), episode = true, name = "Episodio ${index + 1}",
                genres = series.genres, runtime = minutes.toDouble(), seriesId = series.id, seriesName = series.name, season = 1,
                number = index + 1, played = true, lastPlayed = at(day, hour))
        }
        val first = film(valdecuervo, 21, 22, favourite = true)
        val played = listOf(first, film(cometa, 8, 17), film(faro, 22, 18), film(cobalto, 28, 22)) +
            episodes(bruma, 52, listOf(6 to 21, 6 to 22, 10 to 22, 11 to 22, 12 to 22, 13 to 21, 13 to 22, 20 to 22)) +
            episodes(hoshikaze, 24, listOf(14 to 18, 14 to 19, 15 to 18, 15 to 19, 20 to 18, 27 to 18)) +
            episodes(aurora, 30, listOf(3 to 21, 27 to 21, 27 to 22))
        val shows = listOf(bruma, hoshikaze, aurora).associate {
            it.id to Resumen.Show(it.id, it.name, it.year, it.genres, "${it.seed}", favourite = it == bruma)
        }
        val logged = listOf(LoggedPlay(valdecuervo.id, at(7, 21), at(7, 21) + 125 * 60, 116.0) to first)
        val november = Resumen.Period(Resumen.PeriodKind.MONTH, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1))
        val plays = Resumen.playsOf(Resumen.epochOf(november.start, utc), Resumen.epochOf(november.end, utc), played,
            series = shows, logged = logged, anime = setOf(hoshikaze.id))
        val summary = Resumen.summarize(plays, november, utc)!!.copy(texts = mapOf(
            Resumen.HOURS to "«Distrito Bruma» se llevó la mayor parte de tus noches",
            Resumen.FAVOURITES to "Volviste a «Niebla sobre Valdecuervo» y no soltaste «Distrito Bruma»",
            Resumen.GENRES_CARD to "El drama manda, con «Distrito Bruma» en cabeza",
            Resumen.DAYS to "Los sábados son lo tuyo, y noviembre tuvo racha",
            Resumen.ANIME to "«Brigada Estelar Hoshikaze» puso el anime en tus tardes",
            Resumen.CLOSING to "Un mes de niebla, cometas y anime: hasta diciembre",
        ))
        return summary to listOf(valdecuervo, cometa, faro, cobalto, bruma, hoshikaze, aurora).associateBy { it.id }
    }

    /** 1 December 2026, in seconds: when the titles came. */
    private const val ADDED = 1_796_083_200L

    private fun film(seed: Int, name: String, year: Int, minutes: Int, rating: Float, age: String, genres: List<String>,
                     overview: String, badges: List<String> = emptyList()) = Title(
        id = id("film:$name"), kind = Kind.MOVIE, name = name, year = year, minutes = minutes, rating = rating,
        ageRating = age, genres = genres, overview = overview, badges = badges,
        backdrop = Pictures.url(Art.BACKDROP, seed), logo = Pictures.url(Art.LOGO, seed, name),
        art = Pictures.url(Art.POSTER, seed, name), blurred = Pictures.url(Art.BLUR, seed), dateAdded = ADDED - seed * 86_400L)

    private fun series(seed: Int, name: String, year: Int, seasons: Int, rating: Float, age: String, genres: List<String>,
                       overview: String, badges: List<String> = emptyList()) =
        film(seed, name, year, 0, rating, age, genres, overview, badges).copy(id = id("series:$name"), kind = Kind.SERIES,
            minutes = null, seasons = seasons)

    /** The seed a title's pictures were painted with. */
    private val Title.seed: Int get() = backdrop?.substringAfter("/backdrop/")?.substringBefore('/')?.toIntOrNull() ?: 0

    /** A card of a landscape row: its picture 16:9 and its small logo over it. */
    private fun Title.landscape(): Title = copy(art = backdrop?.replace("/backdrop/", "/card/"), cardLogo = logo)

    /** A series' episode as Seguir viendo shows it. */
    private fun Title.episode(season: Int, number: Int, name: String, progress: Float? = null, left: Int? = null): Title =
        copy(id = id("${this.name}:$season:$number"), kind = Kind.EPISODE, episodeName = name, season = season, episode = number,
            minutes = 52, art = Pictures.url(Art.STILL, seed * 100 + season * 10 + number),
            cardLogo = logo, progress = progress, remainingMinutes = left, nextUp = progress == null,
            resumeSeconds = if (progress != null) (52 * 60 * progress).toInt() else 0, seriesId = this.id)

    private fun Title.started(progress: Float, left: Int) =
        copy(progress = progress, remainingMinutes = left, resumeSeconds = ((minutes ?: 90) * 60 * progress).toInt())

    val valdecuervo = film(11, "Niebla sobre Valdecuervo", 2024, 118, 7.4f, "16", listOf("Suspense", "Drama"),
        "Una inspectora vuelve al valle donde creció para buscar a un guarda forestal desaparecido. Cada mañana la niebla borra las huellas del día anterior.",
        listOf("4K", "Dolby Vision"))
    val comillas = film(12, "El último verano en Comillas", 2022, 104, 6.9f, "12", listOf("Drama", "Romance"),
        "Tres amigas alquilan la casa de su infancia antes de venderla y descubren que cada una guarda una carta que nunca envió.")
    val cartografia = film(13, "Cartografía del silencio", 2021, 126, 7.8f, "12", listOf("Drama"),
        "Un cartógrafo sordo recorre los Pirineos para terminar el mapa que su padre dejó a medias.", listOf("4K", "HDR"))
    val mandarina = film(14, "Operación Mandarina", 2025, 97, 6.4f, "7", listOf("Comedia", "Acción"),
        "Un repartidor de fruta se ve envuelto por error en un golpe a la Casa de la Moneda. Nadie sabe por qué lleva tres kilos de mandarinas.")
    val cometa = film(15, "Polvo de cometa", 2023, 132, 8.2f, "12", listOf("Ciencia ficción", "Aventura"),
        "Una astrónoma aficionada recibe una señal desde el cometa que pasará sobre Almería dentro de nueve días. Solo ella sabe leerla.",
        listOf("4K", "Dolby Vision"))
    val tanger = film(16, "Ocho noches en Tánger", 2020, 111, 7.1f, "16", listOf("Suspense"),
        "Un traductor acepta un encargo nocturno en el puerto de Tánger y empieza a sospechar de las palabras que traduce.")
    val faro = film(17, "La teoría del faro", 2024, 101, 7.6f, "TP", listOf("Drama", "Familia"),
        "Una niña convence a su abuelo, farero jubilado, de encender una última vez la luz que guió a su padre de vuelta a casa.")
    val cobalto = film(18, "Desierto de cobalto", 2025, 140, 7.9f, "16", listOf("Ciencia ficción"),
        "En una mina de cobalto en Marte, la jefa de turno descubre que los informes de seguridad llevan años inventados.",
        listOf("4K", "HDR"))
    val albufera = film(19, "Fuego en la Albufera", 2019, 115, 6.8f, "16", listOf("Crimen", "Drama"),
        "Un incendio en los arrozales destapa una trama de herencias, silencios y barcas que nunca debieron zarpar.")
    val finisterre = film(20, "Un tren a Finisterre", 2021, 98, 7.3f, "7", listOf("Comedia", "Drama"),
        "Dos desconocidos comparten compartimento en el último tren nocturno a Galicia, y una apuesta absurda que ninguno quiere perder.")
    val jardin = film(21, "El jardín de las horas", 2023, 122, 7.0f, "12", listOf("Fantasía", "Drama"),
        "Una relojera hereda un jardín donde cada flor marca una hora distinta de su vida.")
    val irati = film(22, "Los guardianes de Irati", 2022, 94, 6.6f, "TP", listOf("Animación", "Aventura"),
        "Una ardilla, un búho miope y una niña perdida defienden el bosque de Irati de una tormenta que no es natural.")
    val brujula = film(23, "Brújula rota", 2018, 108, 6.5f, "12", listOf("Aventura"),
        "Un velero, una brújula que siempre señala el sur y tres hermanos que no se hablan desde hace diez años.")
    val sinfonia = film(24, "La última sinfonía de Elena", 2024, 129, 8.0f, "7", listOf("Drama", "Música"),
        "Una directora de orquesta que pierde el oído prepara su último concierto con una orquesta de barrio.", listOf("4K"))
    val lisboa = film(25, "Café para dos en Lisboa", 2020, 96, 6.2f, "TP", listOf("Romance", "Comedia"),
        "Ella reseña cafés, él los odia. Una semana en Lisboa para escribir juntos la guía definitiva.")
    val retiro = film(26, "Sombras en el Retiro", 2025, 117, 7.2f, "16", listOf("Misterio", "Suspense"),
        "Cada jueves aparece en el Retiro una escultura nueva que nadie ha visto llegar, y cada una se parece a alguien que falta.",
        listOf("4K", "HDR"))
    val olivos = film(27, "El robot que soñaba con olivos", 2023, 89, 7.7f, "TP", listOf("Animación", "Ciencia ficción"),
        "Un robot agrícola de Jaén empieza a soñar, y en sus sueños los olivos le hablan.")
    val marea = film(28, "Marea de plata", 2022, 113, 6.9f, "12", listOf("Drama"),
        "Una cofradía de pescadores de Cádiz se juega su futuro en una sola temporada de atún.")

    /** A plot longer than a film page's three lines (Leer más), invented as every title here. */
    const val LONG_PLOT = "La tripulación del Alcotán cruza el estrecho donde los barcos desaparecen, con un mapa robado y una " +
        "tormenta detrás. Su capitana juró no volver a esas aguas después del último viaje de su padre, y el cartógrafo " +
        "que la acompaña no es quien dice ser. Entre corrientes que cambian de rumbo cada noche, una flota que los " +
        "persigue desde el puerto y un faro que se enciende solo, tendrán que decidir qué están dispuestos a perder para " +
        "llegar a la costa que nadie ha vuelto a ver."

    /** Polvo de cometa's plot on Inicio: longer than the spotlight's lines, so it ends in its ellipsis there. */
    private const val COMET_PLOT = "Una astrónoma aficionada recibe una señal desde el cometa que pasará sobre Almería dentro de " +
        "nueve días. Solo ella sabe leerla, y nadie en el observatorio quiere escucharla: ni el director que la despidió hace " +
        "años ni el técnico joven que comparte con ella las noches de guardia. Mientras la señal se repite cada madrugada, el " +
        "pueblo se llena de curiosos, periodistas y vecinos que dicen haber soñado lo mismo."

    /** A plot taller than Leer más's room, so that its text moves with Up and Down. */
    const val LONGER_PLOT = "En un puerto del norte donde la niebla no se levanta nunca, una inspectora recién llegada hereda " +
        "un caso que todos quieren olvidar: la desaparición de tres marineros la noche de la gran tormenta, veinte años " +
        "atrás. El pueblo le cierra las puertas, su compañero cuenta los días para jubilarse y el único testigo vivo pasa " +
        "las tardes en la lonja repitiendo una canción que nadie entiende. A medida que la investigación avanza aparecen " +
        "cartas sin remite, un barco que figura como hundido pero sigue pagando amarre y una familia que lleva dos " +
        "generaciones comprando silencios. La inspectora descubre que su nombramiento no fue casual, y que alguien en la " +
        "comisaría lleva años esperando a que una persona como ella abra esa carpeta. Mientras la niebla se espesa y el " +
        "invierno corta la carretera de la costa, tendrá que elegir entre cerrar el caso como le piden o tirar del hilo " +
        "hasta el final, aunque eso signifique quedarse sola en un pueblo que no perdona a quien remueve el pasado. Tres " +
        "temporadas de un misterio que se resuelve poco a poco, cada episodio añadiendo una pieza y quitando una " +
        "certeza, hasta una verdad que cambia lo que el pueblo creía saber de sí mismo y de la noche en que todo empezó."

    val altamar1 = film(31, "Crónicas de Altamar", 2019, 134, 7.5f, "12", listOf("Aventura", "Fantasía"),
        "Una cartógrafa y un contrabandista buscan la isla que aparece en todos los mapas antiguos y en ningún mar.")
    val altamar2 = film(32, "Crónicas de Altamar: El estrecho", 2022, 141, 7.8f, "12", listOf("Aventura", "Fantasía"),
        "La tripulación del Alcotán cruza el estrecho donde los barcos desaparecen, con un mapa robado y una tormenta detrás.",
        listOf("4K", "Dolby Vision"))
    val altamar3 = film(33, "Crónicas de Altamar: La última costa", 2025, 152, 8.1f, "12", listOf("Aventura", "Fantasía"),
        "El final del viaje: la isla existe, y alguien la ha estado esperando.", listOf("4K", "Dolby Vision"))

    val bruma = series(41, "Distrito Bruma", 2023, 3, 8.1f, "16", listOf("Crimen", "Drama"),
        "En un puerto del norte donde la niebla no se levanta nunca, una inspectora recién llegada hereda un caso que todos quieren olvidar.",
        listOf("4K", "HDR"))
    val aurora = series(42, "Hotel Aurora", 2024, 2, 7.5f, "12", listOf("Comedia", "Drama"),
        "Una familia intenta salvar el hotel de montaña que lleva tres generaciones a punto de cerrar.")
    val cronistas = series(43, "Cronistas del Norte", 2021, 4, 7.9f, "16", listOf("Historia", "Drama"),
        "Los cronistas de una corte medieval inventan victorias para un rey que nunca sale de su castillo.")
    val ciudad = series(44, "Ciudad Cobalto", 2025, 1, 8.4f, "16", listOf("Ciencia ficción", "Suspense"),
        "En una ciudad que se apaga cada noche a las doce, alguien sigue encendiendo luces.", listOf("4K", "Dolby Vision"))
    val pasaporte = series(45, "Pasaporte al ayer", 2022, 2, 7.0f, "7", listOf("Aventura", "Familia"),
        "Dos hermanos encuentran en el desván un pasaporte con sellos de países que ya no existen.")
    val mendieta = series(46, "Los Mendieta", 2019, 5, 7.3f, "12", listOf("Comedia"),
        "Tres generaciones de una familia de Valladolid conviven en un piso de setenta metros.")
    val hoshikaze = series(47, "Brigada Estelar Hoshikaze", 2024, 2, 8.3f, "12", listOf("Animación", "Acción"),
        "Cinco cadetes pilotan un tren espacial que nadie más sabe conducir.")
    val academia = series(48, "La academia de los sueños", 2020, 3, 6.8f, "7", listOf("Drama", "Música"),
        "Una escuela de artes escénicas en Sevilla y sus alumnos, a un curso de cumplir su sueño o de dejarlo.")

    /**
     * A film Jellyfin has no backdrop for, its poster nearly all white (Pictures' bright seeds): the hero washes its poster
     * in where the backdrop goes, never the last title's picture (the TV's No salgas under a Christmas film).
     */
    val nieve = film(Pictures.BRIGHT_SEEDS + 1, "Nieve en agosto", 2023, 96, 7.0f, "12", listOf("Drama"),
        "Un verano en el Pirineo, una nevada imposible y dos hermanas que vuelven a hablarse.").copy(backdrop = null, logo = null)

    val films = listOf(valdecuervo, comillas, cartografia, mandarina, cometa, tanger, faro, cobalto, albufera, finisterre, jardin,
        irati, brujula, sinfonia, lisboa, retiro, olivos, marea, altamar1, altamar2, altamar3)
    val allSeries = listOf(bruma, aurora, cronistas, ciudad, pasaporte, mendieta, hoshikaze, academia)

    /**
     * What the household watched, the same wherever its cards show (Mi lista, the grids, Buscar, a person's page, a page's
     * rows, Inicio's rows of what came and of each library, the end panel), each with its tick. Inicio's suggestions and
     * Sin ver keep their cards as they were: on the TV they leave out what was watched.
     */
    private val watched: Set<UUID> by lazy {
        listOf(comillas, tanger, faro, finisterre, sinfonia, altamar1, aurora, mendieta).mapTo(HashSet()) { it.id }
    }

    /** This title as the household's user data gives it: played when watched. */
    fun Title.asWatched(): Title = if (id in watched) copy(played = true) else this

    private fun person(seed: Int, name: String, role: String?, director: Boolean = false) = Person(id("person:$name"), name, role,
        Pictures.url(Art.PERSON, seed), director, photoLarge = Pictures.url(Art.PERSON, seed))

    val lucia = person(51, "Lucía Ferrán", "Inspectora Garay")
    /** Someone Jellyfin has no photo of: the boards' mark for a person stands in. */
    private val noPhoto = Person(id("person:Andrés Lozoya"), "Andrés Lozoya", "El capitán", photo = null)
    /** Their portraits' faces sit higher and lower (Pictures' portrait), one of them square. */
    val cast = listOf(lucia, person(52, "Óscar Velasco", "Iñaki Ruiz"), person(53, "Marta Ibarguren", "Nerea"),
        person(54, "Julián Soto Arce", "El farero"), noPhoto, person(55, "Inés Valdivia", "Comisaria Llorente"),
        person(56, "Diego Montalvo", "Tomás"), person(57, "Carmen Aróstegui", "Abuela Pilar"),
        person(58, "Rubén Celaya", "Marcos"), person(59, "Sara Quintana", "Lola"))
    /** Who directs the pages' film and series: Jellyfin lists them last in a page's people, the page's credit pill names them. */
    private val director = person(60, "Elvira Monteagudo", null, director = true)

    /** The service whose titles the shots show (a card of Seguir viendo, Buscar, a career). */
    private val service = Services.ALL.first { it.key == "filmin" }
    private val serviceLogo = Pictures.path(Art.SERVICE, 63, service.name)

    // ----- Inicio's rows of 8 December 2026: Bibliotecas, Explorar por género, Recomendado para ti, De tus géneros -----

    /** The household's libraries in the server's order: Novedades (a tile, no row), Estrenos cine (switched off in the shots), the rest. */
    val libraries = listOf(
        Library(id("library:novedades"), "01.- Novedades Películas", series = false),
        Library(id("library:estrenos"), "02.- Estrenos cine", series = false),
        Library(id("library:peliculas"), "03.- Películas", series = false),
        Library(id("library:series"), "04.- Series", series = true),
        Library(id("library:anime"), "Series Anime", series = true),
        Library(id("library:infantil"), "Películas Infantil", series = false),
    )

    /** Libraries with long names, for Ajustes' long values (ajustes-largo): invented as the rest. */
    val longLibraries = listOf(
        Library(id("library:documentales"), "05.- Documentales de naturaleza, viajes y ciencia en 4K HDR", series = false),
        Library(id("library:clasicos"), "06.- Clásicos restaurados del cine europeo de los años cincuenta", series = false),
    )

    /** A library's tile as its request tells it: its newest backdrop, its count, its newest names. */
    private fun libraryTile(library: Library, shelf: LibraryShelf) = Title(id = library.id, kind = Kind.OTHER,
        name = library.shown, art = shelf.art, backdrop = shelf.backdrop,
        special = TileMark(Shelf.Library(library.id, library.shown, library.series), films = shelf.count.takeIf { !library.series },
            series = shelf.count.takeIf { library.series }, latest = shelf.latest))

    /**
     * Each library on Inicio and what its one request tells (Server.libraryShelf): its newest titles, one card a title,
     * the watched with their tick, its count, its newest picture and names. Novedades first, a tile with no row of its own.
     */
    private fun libraryShelves(): List<Pair<Library, LibraryShelf>> {
        fun shelf(seed: Int, count: Int, latest: List<Title>, titles: List<Title>) = LibraryShelf(titles, count,
            Pictures.url(Art.CARD, seed), Pictures.url(Art.BACKDROP, seed), latest.map { it.name })
        return listOf(
            libraries[0] to shelf(33, 112, listOf(altamar3, retiro, mandarina), listOf(altamar3, retiro, mandarina)),
            libraries[2] to shelf(18, 5214, listOf(cobalto, sinfonia, retiro), films.take(12).map { it.asWatched() }),
            libraries[3] to shelf(41, 412, listOf(ciudad, bruma, aurora), allSeries.map { it.asWatched() }),
            libraries[4] to shelf(47, 96, listOf(hoshikaze), listOf(hoshikaze)),
            libraries[5] to shelf(22, 230, listOf(irati, olivos, faro), listOf(irati, olivos, faro, pasaporte).map { it.asWatched() }),
        )
    }

    /** A library's tile and row as Inicio's request for it would bring them (LibraryFill's stand-in in the shots). */
    fun libraryShelf(library: Library): LibraryShelf? = libraryShelves().firstOrNull { it.first.id == library.id }?.second

    /**
     * Inicio's rows as Server.inicio lists them, before Inicio fills its own: each library's row waiting, Bibliotecas'
     * tiles with their names alone. Inicio fills them a library at a time ([libraryShelf]), as from Jellyfin on the TV.
     */
    fun inicioListed(context: Context): InicioData {
        val made = inicio(context)
        return made.copy(libraries = libraryShelves().map { it.first }, rows = made.rows.map { row ->
            when {
                row.key.startsWith("${Libraries.ROWS_KEY}:") -> row.copy(titles = emptyList(), pending = true)
                row.key == Libraries.TILES_KEY -> row.copy(titles = row.titles.map { tile ->
                    tile.copy(art = null, backdrop = null,
                        special = (tile.special as? TileMark)?.copy(films = null, series = null, latest = emptyList()))
                })
                else -> row
            }
        })
    }

    /** Seguir jugando's games as Juegos would list them, the one left last first: invented, each on its console. */
    val games = object : com.vesper.tv.ui.InicioShelf {
        override suspend fun recent(context: Context): List<com.vesper.tv.ui.ShelfItem> =
            listOf("Pradera de píxeles" to "Super Nintendo", "Carrera lunar" to "Mega Drive", "La torre de cristal" to "PlayStation",
                "Bosque de faroles" to "Game Boy Advance").mapIndexed { index, (name, console) ->
                com.vesper.tv.ui.ShelfItem("game$index", name, console, art = Pictures.url(Art.CARD, 120 + index, name))
            }

        override fun open(context: Context, item: com.vesper.tv.ui.ShelfItem) = Unit
    }

    /** A genre's tile as the day's discovery made it, counted as Inicio counts it; [seed] null: no backdrop, its tone. */
    private fun genreTile(name: String, seed: Int?, films: Int, series: Int, latest: List<Title>) = Title(
        id = UUID.nameUUIDFromBytes("genre:$name".toByteArray()), kind = Kind.OTHER, name = name,
        art = seed?.let { Pictures.url(Art.CARD, it) }, backdrop = seed?.let { Pictures.url(Art.BACKDROP, it) },
        special = TileMark(Shelf.Genre(name), films, series, latest.map { it.name }))

    /** When the shots' household last played Seguir viendo's first card (epoch seconds); each next card 10,000 s before. */
    private const val PLAYED_AT = 1_765_400_000L

    /**
     * Seguir viendo's cards of the household's services as Watch Next tells them, through TvCards.services as the TV reads
     * them: Filmin's series, between Jellyfin's fourth and fifth cards once Inicio merges them by the last activity; with
     * [more], the next episode of a series on Netflix, second after Jellyfin's latest, and a film left on Prime Video, older
     * than all of Jellyfin's. [bare]: Filmin's app gave no picture (Vesper's cover with its name).
     */
    fun serviceCards(more: Boolean = false, bare: Boolean = false): List<Title> {
        val minute = 60_000L
        val rows = buildList {
            add(WatchNextRow("com.filmin.androidtv", TvListings.CONTINUE, "Los años de Ébano", "La herencia", "1", "3",
                thumbnail = Pictures.url(Art.CARD, 61).takeIf { !bare }, intent = "intent://ebano#Intent;end",
                engagedMs = (PLAYED_AT - 35_000L) * 1000, positionMs = 21 * minute, durationMs = 52 * minute))
            if (more) {
                add(WatchNextRow("com.netflix.ninja", TvListings.NEXT, "Las islas de cristal", "El faro apagado", "2", "1",
                    thumbnail = Pictures.url(Art.CARD, 67), intent = "intent://islas#Intent;end",
                    engagedMs = (PLAYED_AT - 5_000L) * 1000))
                add(WatchNextRow("com.amazon.amazonvideo.livingroom", TvListings.CONTINUE, "La última travesía",
                    thumbnail = Pictures.url(Art.CARD, 68), intent = "intent://travesia#Intent;end",
                    engagedMs = (PLAYED_AT - 90_000L) * 1000, positionMs = 64 * minute, durationMs = 118 * minute))
            }
        }
        val chosen = listOf("filmin", "netflix", "prime").map { key -> Services.ALL.first { it.key == key } }
        val logos = mapOf(63 to serviceLogo, 8 to Pictures.path(Art.SERVICE, 8, "Netflix"),
            119 to Pictures.path(Art.SERVICE, 119, "Prime Video"))
        return TvCards.services(rows, TvCards.servicesByPackage(chosen, emptyMap()), logos, (PLAYED_AT + 3_600L) * 1000)
    }

    /**
     * Recomendado en YouTube as YouTube's channels tell it (TvCards.videos): its recommended channel's videos in YouTube's
     * order, with their channels and lengths; its other channel, listed first and weighed higher, passed over.
     */
    fun youtube(): List<Title> {
        val recommended = TvChannel(7L, TvListings.YOUTUBE, "Recomendados")
        val other = TvChannel(8L, TvListings.YOUTUBE, "Suscripciones")
        val videos = listOf(
            "Así se construyó el faro más alto del Cantábrico" to "Obras con historia",
            "Paella de la abuela, paso a paso y sin prisas" to "Cocina de domingo",
            "Lo que nadie te cuenta de vivir en una isla pequeña" to "Mapas y mareas",
            "Las diez mejores partidas de ajedrez del año" to "Tablero abierto",
            "En kayak por los acantilados del norte" to "Remo libre",
            "Cómo funciona de verdad un tren de alta velocidad" to "Ciencia en el vagón",
            "Concierto íntegro de la orquesta en el claustro" to "Orquesta del Sur",
            "Un día con los guardas de un parque natural" to "Bosques vivos")
        val programs = videos.mapIndexed { index, (name, author) ->
            PreviewProgram(100L + index, TvListings.YOUTUBE, recommended.id, name, thumbnail = Pictures.url(Art.CARD, 70 + index),
                intent = "intent://video$index#Intent;end", weight = 100 - index,
                durationMs = (7 + index * 4) * 60_000L + 30_000L, author = author)
        } + PreviewProgram(200L, TvListings.YOUTUBE, other.id, "Lo último de tus canales", thumbnail = Pictures.url(Art.CARD, 79),
            intent = "intent://other#Intent;end", weight = 500)
        return TvCards.videos(listOf(other, recommended), programs,
            mapOf(TvCards.YOUTUBE_PROVIDER to Pictures.path(Art.SERVICE, 192, "YouTube")))
    }

    fun inicio(context: Context): InicioData {
        // The spotlight tells the focused title's plot (13 December 2026): the first pick's longer than its lines, so it ends
        // in its ellipsis, Ciudad Cobalto's short; each episode of Seguir viendo its own, and Mudanza none, as Jellyfin has
        // none for many an episode
        val comet = cometa.copy(overview = COMET_PLOT)
        // Jellyfin's cards dated as Server.inicio dates them (their last play): the services' cards go among them by it
        val resume = listOf(
            bruma.episode(2, 4, "El puente de los cuervos", 0.35f, 31).copy(overview = "Garay sigue la pista de una barca " +
                "robada hasta el viejo puente, donde alguien ha dejado un mensaje que solo ella puede entender."),
            cobalto.started(0.62f, 53).landscape(),
            aurora.episode(1, 7, "La suite nupcial").copy(overview = "Una boda reserva el hotel entero el mismo fin de semana en " +
                "que la caldera decide dejar de funcionar."),
            cronistas.episode(3, 2, "La batalla que no fue", 0.12f, 44).copy(overview = "El rey exige la crónica de una " +
                "victoria que nadie presenció, y los cronistas discuten quién firmará la mentira."),
            finisterre.started(0.8f, 19).landscape(), mendieta.episode(5, 1, "Mudanza").copy(overview = null))
            .mapIndexed { index, title -> title.copy(activity = PLAYED_AT - index * 10_000L) }
        // A series the household is up to date on is watched until its next episode comes (Jellyfin's every episode played).
        // Days from today, so that each card's chip always has its day: fixed days went by and took the chips' days with them
        val today = LocalDate.now()
        val upcoming = listOf(ciudad.copy(coming = Coming(2, 1, today.plusDays(57).toEpochDay())),
            hoshikaze.copy(coming = Coming(2, 9, today.plusDays(2).toEpochDay())),
            mendieta.copy(coming = Coming(6, 1, null)), aurora.copy(coming = Coming(2, 5, today.plusDays(9).toEpochDay())))
            .map { it.asWatched() }
        // The day's AI pass (DailyKeeper.ai, with a Gemini key): the picks' reasons, Elegidas para ti and a themed
        // row, each in its place among the others as Server.inicio puts them, none of Top 10's or Porque viste's
        val gemini = context.getString(R.string.row_ai_note)
        val chosen = listOf(cartografia to "Drama de 2021 con un 7,8 en TMDb", nieve to "Drama de 2023 con un 7,0 en TMDb",
            jardin to "Si te gustó «La teoría del faro», más fantasía", olivos to "Un 7,7 en TMDb para ver en familia",
            comillas to "Si te gustó «Hotel Aurora», más drama", irati to "Animación de 2022 para una tarde de aventura",
            mandarina to "Si te gustó «Los Mendieta», más comedia", academia to "Si te gustó «La última sinfonía de Elena», más música")
            .map { (title, reason) -> title.copy(reason = reason) }
        // A title of the household's services after the library's, as Recomendado para ti mixes them
        val guardian = Title(id = elsewhereId(TmdbRef(Kind.MOVIE, 990_005)), kind = Kind.MOVIE, name = "El guardián de la luz",
            year = 2017, minutes = 104, rating = 7.1f, genres = listOf("Drama"),
            overview = "Un farero jubilado vuelve a encender la luz que apagaron hace treinta años.",
            backdrop = Pictures.url(Art.BACKDROP, 62), art = Pictures.url(Art.POSTER, 62, "El guardián de la luz"),
            elsewhere = ElsewhereMark(TmdbRef(Kind.MOVIE, 990_005), service.key, service.name, serviceLogo))
        val genres = listOf(genreTile("Drama", 13, 845, 132, listOf(faro, cobalto, retiro)),
            genreTile("Suspense", 16, 412, 98, listOf(retiro, valdecuervo, tanger)),
            genreTile("Ciencia ficción", 18, 230, 61, listOf(cobalto, olivos, cometa)),
            genreTile("Comedia", 20, 377, 140, listOf(mandarina, finisterre, lisboa)),
            genreTile("Animación", null, 96, 44, listOf(olivos, irati, hoshikaze)))
        val shelves = libraryShelves()
        val tilesRow = shelves.map { (library, shelf) -> libraryTile(library, shelf) }
        return InicioData(
            // Eight, as the TV's (Server.inicio asks the eight's streams). The first over a bright midday sky: what the hero
            // writes over it must read in every theme
            picks = listOf(comet.copy(reason = "Un 8,2 en TMDb para una noche de ciencia ficción",
                backdrop = Pictures.url(Art.BACKDROP, Pictures.BRIGHT_SEEDS)), bruma,
                retiro.copy(reason = "Si te gustó «Niebla sobre Valdecuervo», más suspense"), ciudad,
                sinfonia.copy(reason = "Drama de 2024 con un 8,0 en TMDb"), cobalto, faro,
                hoshikaze.copy(reason = "Anime de 2022 para una tarde de aventura")),
            rows = listOf(
                Row("continue", context.getString(R.string.row_continue), RowShape.LANDSCAPE, resume),
                // Filled by Inicio from what YouTube's channel keeps (TvRows), empty and out of the way in most shots
                Row(InicioRows.YOUTUBE, context.getString(R.string.row_youtube), RowShape.LANDSCAPE, emptyList(), pending = true),
                Row("top10", context.getString(R.string.row_top10), RowShape.POSTER,
                    listOf(comet, bruma, retiro, ciudad, cobalto, sinfonia, hoshikaze, faro, valdecuervo, cronistas),
                    note = context.getString(R.string.row_top10_note), ranked = true),
                Row(AiRows.CHOSEN_KEY, context.getString(R.string.row_chosen), RowShape.POSTER, chosen, note = gemini, spark = true),
                Row("because", context.getString(R.string.row_because, bruma.name), RowShape.POSTER,
                    listOf(valdecuervo, tanger, retiro, albufera, ciudad, cronistas, marea)),
                Row(AiRows.themedKey(0), "Viajes que lo cambian todo", RowShape.POSTER,
                    listOf(brujula, altamar1, lisboa, pasaporte, altamar3), note = gemini, spark = true),
                // Filled by Inicio from what En directo keeps (LiveFakes), as the focus nears it
                Row(InicioRows.LIVE, context.getString(R.string.row_live), RowShape.LANDSCAPE, emptyList(),
                    note = context.getString(R.string.row_live_note), pending = true),
                Row(InicioRows.RECOMMENDED, context.getString(R.string.row_recommended), RowShape.POSTER,
                    listOf(albufera, finisterre, marea, tanger, lisboa, pasaporte, guardian)),
                // What came, watched or not: the watched with their tick
                Row("movies", context.getString(R.string.row_new_movies), RowShape.POSTER,
                    listOf(altamar3, retiro, mandarina, cobalto, faro, sinfonia, valdecuervo, olivos, jardin, comillas)
                        .map { it.asWatched() }),
                Row("series", context.getString(R.string.row_new_episodes), RowShape.POSTER,
                    listOf(ciudad, hoshikaze, aurora, bruma, cronistas, academia, pasaporte).map { it.asWatched() }),
                // Filled by Inicio from YouTube Music's recent listens (MusicShelf) where a screen gives it some
                Row(InicioRows.LISTENING, context.getString(R.string.row_listening), RowShape.COVER, emptyList(), pending = true),
                Row(InicioRows.GENRES, context.getString(R.string.row_genres), RowShape.TILE, genres),
                Row(InicioRows.UNWATCHED, context.getString(R.string.row_unwatched), RowShape.POSTER,
                    listOf(cronistas, academia, comillas, sinfonia, cartografia, jardin)),
                Row("upcoming", context.getString(R.string.row_upcoming), RowShape.POSTER, upcoming + upcomingTheirs(),
                    note = context.getString(R.string.row_upcoming_note), caption = context.getString(R.string.upcoming_caption)),
                Row(InicioRows.GAMES, context.getString(R.string.row_games), RowShape.LANDSCAPE, emptyList(), pending = true),
                Row("saga", context.getString(R.string.row_finish_saga), RowShape.POSTER, listOf(altamar3, brujula, irati)),
                Row(Libraries.TILES_KEY, context.getString(R.string.row_libraries), RowShape.TILE, tilesRow),
            ) + shelves.drop(1).map { (library, shelf) ->
                // Each library's row as its request filled it: its newest, one card a title, the watched with their tick
                Row(Libraries.rowKey(library.id), library.shown, RowShape.POSTER, shelf.titles)
            },
            // What comes of each followed series, as the day's list holds it: their heroes say it in any row
            coming = upcoming.mapNotNull { title -> title.coming?.let { title.id to it } }.toMap(),
            // Para esta noche, one of Elegidas para ti's: first in the carousel in the evening, and out of that row meanwhile
            tonight = cartografia.copy(reason = "Otro drama, como «Niebla sobre Valdecuervo»"))
    }

    /**
     * Próximamente's cards of the household's services, after Jellyfin's (DailyKeeper.upcomingTheirs): a series of the Trakt
     * account's on Netflix opening its second season in four days, and a film of Mi lista coming to Prime Video in five
     * weeks, which only its Spanish release's note named (TMDb credited).
     */
    fun upcomingTheirs(): List<Title> {
        val today = LocalDate.now()
        val netflix = Services.ALL.first { it.key == "netflix" }
        val prime = Services.ALL.first { it.key == "prime" }
        val vigias = TmdbRef(Kind.SERIES, 990_021)
        val cartas = TmdbRef(Kind.MOVIE, 990_022)
        return listOf(
            Title(id = elsewhereId(vigias), kind = Kind.SERIES, name = "Los vigías del estrecho", year = 2025, rating = 7.6f,
                genres = listOf("Drama", "Misterio"), seasons = 1,
                overview = "Dos fareros de orillas opuestas descubren que alguien enciende las luces antes que ellos.",
                backdrop = Pictures.url(Art.BACKDROP, 71), art = Pictures.url(Art.POSTER, 71, "Los vigías del estrecho"),
                elsewhere = ElsewhereMark(vigias, netflix.key, netflix.name, Pictures.path(Art.SERVICE, 8, "Netflix")),
                coming = Coming(2, 1, today.plusDays(4).toEpochDay())),
            Title(id = elsewhereId(cartas), kind = Kind.MOVIE, name = "Cartas desde Ushuaia", year = 2026, minutes = 112,
                rating = 7.0f, genres = listOf("Drama", "Aventura"),
                overview = "Una cartógrafa sigue las cartas de su abuelo hasta el fin del mundo.",
                backdrop = Pictures.url(Art.BACKDROP, 72), art = Pictures.url(Art.POSTER, 72, "Cartas desde Ushuaia"),
                elsewhere = ElsewhereMark(cartas, prime.key, prime.name, Pictures.path(Art.SERVICE, 119, "Prime Video"), noted = true),
                coming = Coming(0, 0, today.plusDays(35).toEpochDay())))
    }

    /** Próximamente's day list as the shots' household has it: Distrito Bruma's ninth episode of its second season in three days. */
    fun upcomingList(): com.vesper.tv.daily.UpcomingList {
        val today = LocalDate.now().toEpochDay()
        return com.vesper.tv.daily.UpcomingList(today, listOf(bruma.id to Coming(2, 9, today + 3)))
    }

    fun apps(context: Context): List<AppTile> = listOf("Lumen", "Ondas", "Kiosco", "Arcade", "Radio Faro", "Ajustes del TV")
        .mapIndexed { index, label ->
            AppTile("com.shots.app$index", label, Pictures.banner(context, label, 70 + index).asImageBitmap())
        }

    /**
     * A film's page: its people, the titles like it and its saga (the watched with their tick); in Mi lista, rated Me encanta
     * (a like and the favourite).
     */
    val filmPage = Ficha(altamar2, headerLogo = altamar2.logo, directors = listOf("Elvira Monteagudo"), cast = cast + director,
        similar = listOf(brujula, cometa, irati, cobalto, faro, jardin, marea).map { it.asWatched() }, seasons = emptyList(),
        next = null, lastPlayed = LocalDate.of(2026, 11, 22),
        saga = Saga("Crónicas de Altamar", listOf(altamar1, altamar2, altamar3).map { it.asWatched() }, altamar2.id),
        marks = TitleMarks(favourite = true, likes = true),
        // Jellyfin's YouTube link (an invented video): the page's Ver tráiler, found with no request
        trailers = com.vesper.tv.trailer.TrailerInfo(remote = listOf(
            com.vesper.tv.trailer.RemoteTrailer("https://www.youtube.com/watch?v=altamarDos1", "Tráiler oficial"))))

    /**
     * That film in three libraries (Elegir versión): its 4K, left at 56:24, an HD of the same cut and a longer cut in HD,
     * so the versions say their lengths and the longer one starts from the beginning.
     */
    val versionPage: Ficha = altamar2.started(.4f, 85).let { title ->
        filmPage.copy(title = title, copies = listOf(
            Copies.Copy(title.id, 3840, 1608, bitrate = 42_000_000, positionTicks = title.resumeSeconds * 10_000_000L,
                lastPlayed = 1_795_800_000L, hdr = true, minutes = 141),
            Copies.Copy(id("film:altamar2:hd"), 1920, 804, bitrate = 11_600_000, minutes = 141),
            Copies.Copy(id("film:altamar2:extendida"), 1920, 1080, bitrate = 9_400_000, minutes = 168)))
    }

    val brumaSeasons = listOf(Season(id("bruma:s1"), 1, "Temporada 1", 8, 8), Season(id("bruma:s2"), 2, "Temporada 2", 8, 3),
        Season(id("bruma:s3"), 3, "Temporada 3", 6, 0))

    private val episodeNames = listOf("El faro apagado", "Cuarenta llaves", "La noche del ferry", "El puente de los cuervos",
        "Agua salada", "Los archivos del puerto", "Marea muerta", "Lo que trajo la niebla")

    /** A series' page: its seasons, the episode to go on with, its people and the titles like it. */
    val seriesPage = Ficha(bruma, headerLogo = bruma.logo, directors = listOf("Elvira Monteagudo"), cast = cast + director,
        similar = listOf(cronistas, ciudad, valdecuervo, tanger, academia, retiro).map { it.asWatched() }, seasons = brumaSeasons,
        next = bruma.episode(2, 4, "El puente de los cuervos", 0.35f, 31), lastPlayed = LocalDate.of(2026, 12, 6))

    /** Each season's episodes, as the page would read them. */
    val seriesEpisodes: Map<UUID, List<Episode>> = brumaSeasons.associate { season ->
        season.id to (1..season.episodes).map { n ->
            val number = season.number ?: 1
            val played = n <= season.watched
            val going = number == 2 && n == 4
            Episode(id("Distrito Bruma:$number:$n"), number, n, episodeNames[(n - 1 + number) % episodeNames.size], 48 + (n * 3) % 9,
                Pictures.url(Art.STILL, bruma.seed * 100 + number * 10 + n), progress = if (going) 0.35f else null,
                remainingMinutes = if (going) 31 else null, played = played, resumeSeconds = if (going) 1020 else 0)
        }
    }

    // ----- The longest of everything a page shows: nothing of it may run past its card ------------------------------

    /** A film with a long name and no logo, begun and watched before, in two libraries, with every quality and four genres. */
    val longFilm = film(34, "La extraordinaria y nunca contada historia del último farero de la Costa de los Naufragios", 2026,
        187, 8.6f, "16", listOf("Ciencia ficción", "Aventura", "Drama", "Misterio"), LONG_PLOT,
        listOf("4K", "Dolby Vision", "HDR10+", "Dolby Atmos")).copy(logo = null).started(.62f, 72)

    /** Someone with a long name (the director's pill), and people with long names and longer parts. */
    private val longDirector = person(61, "María de las Mercedes Villaverde Ortiz de Zárate", null, director = true)
    private val longCast = listOf(person(62, "Bartolomé Larrañaga Echeverría", "El cartógrafo que no es quien dice ser"),
        person(63, "Inmaculada Arrieta de la Fuente", "La capitana del Alcotán, años después"))

    val longFilmPage = Ficha(longFilm, headerLogo = null, directors = listOf(longDirector.name), cast = longCast + cast + longDirector,
        similar = listOf(altamar3, cometa, cobalto, jardin, retiro, olivos).map { it.asWatched() }, seasons = emptyList(), next = null,
        lastPlayed = LocalDate.of(2026, 12, 2),
        saga = Saga("Crónicas de la Costa de los Naufragios", listOf(altamar1, longFilm, altamar3).map { it.asWatched() }, longFilm.id),
        marks = TitleMarks(favourite = true, played = true, likes = true),
        copies = listOf(
            Copies.Copy(longFilm.id, 3840, 1608, bitrate = 48_000_000, positionTicks = longFilm.resumeSeconds * 10_000_000L,
                lastPlayed = 1_795_800_000L, hdr = true, minutes = 187),
            Copies.Copy(id("film:long:hd"), 1920, 804, bitrate = 11_600_000, minutes = 187)),
        trailers = filmPage.trailers)

    /** A series with a long name and no logo: its specials and fourteen seasons, the episode to go on with long-named. */
    val longSeries = series(49, "Los extraordinarios y verídicos misterios del Distrito de la Bruma Eterna", 2011, 14, 8.3f, "16",
        listOf("Crimen", "Drama", "Misterio", "Suspense"), LONG_PLOT, listOf("4K", "Dolby Vision", "HDR10+", "Dolby Atmos"))
        .copy(logo = null)

    private const val LONG_EPISODE = "El último invierno de los faros olvidados del norte y la canción de la lonja"

    private val longSeasons = listOf(Season(id("long:s0"), 0, "Especiales", 6, 0)) +
        (1..14).map { n -> Season(id("long:s$n"), n, "Temporada $n", 24, if (n < 12) 24 else if (n == 12) 23 else 0) }

    val longSeriesPage = Ficha(longSeries, headerLogo = null, directors = listOf(longDirector.name), cast = longCast + cast + longDirector,
        similar = seriesPage.similar, seasons = longSeasons, next = longSeries.episode(12, 24, LONG_EPISODE, .21f, 41),
        lastPlayed = LocalDate.of(2026, 12, 6), marks = TitleMarks(favourite = true, likes = false), trailers = filmPage.trailers)

    /** Its twelfth season's episodes, every one watched but the last, begun. */
    val longSeriesEpisodes: Map<UUID, List<Episode>> = mapOf(id("long:s12") to (1..24).map { n ->
        val going = n == 24
        Episode(id("${longSeries.name}:12:$n"), 12, n, if (going) LONG_EPISODE else episodeNames[n % episodeNames.size] + ", segunda parte",
            52, Pictures.url(Art.STILL, longSeries.seed * 100 + 20 + n), progress = if (going) .21f else null,
            remainingMinutes = if (going) 41 else null, played = !going, resumeSeconds = if (going) 655 else 0)
    })

    /**
     * Every other title without its picture, the first included, as Jellyfin keeps none of some (a film added by hand,
     * an anime's special): Vesper draws its own cover there. Tiles and other parts' items keep theirs.
     */
    fun bare(titles: List<Title>): List<Title> =
        titles.mapIndexed { index, title -> if (index % 2 == 0 && title.special == null) title.copy(art = null) else title }

    fun bare(data: InicioData): InicioData = data.copy(rows = data.rows.map { it.copy(titles = bare(it.titles)) })

    fun bare(list: MyList): MyList = list.copy(movies = bare(list.movies), series = bare(list.series))

    /** Mi lista, with films and a series the household watched (their tick by the V). */
    val myList = MyList(movies = listOf(cometa, faro, sinfonia, altamar1, retiro, olivos, cartografia).map { it.asWatched() },
        series = listOf(bruma, ciudad, hoshikaze, aurora, cronistas).map { it.asWatched() })

    /** "faro"'s results, the watched with their tick. */
    fun search(): SearchResults = SearchResults("faro", movies = listOf(faro, tanger, marea).map { it.asWatched() },
        series = listOf(bruma), people = listOf(cast[3], noPhoto, cast[1]), ambient = faro.blurred)

    fun outside(): OutsideResults = OutsideResults("faro", listOf(OnServiceTitle(
        Found(TmdbRef(Kind.MOVIE, 990_002), "El guardián de la luz", 2017, Pictures.path(Art.POSTER, 62, "El guardián de la luz"), 12.5),
        service)), logos = mapOf(service.providers.first() to serviceLogo))

    /**
     * Para lo que pides for [words] (Buscar con IA): three of the library's titles and one of the household's services, each
     * with a reason of Gemini's (invented, as the titles), and Más ideas after them.
     */
    fun askRow(words: String): AskRow {
        val ref = TmdbRef(Kind.MOVIE, 990_006)
        val theirs = Title(id = elsewhereId(ref), kind = Kind.MOVIE, name = "Mareas de invierno", year = 2019,
            art = Pictures.url(Art.POSTER, 66, "Mareas de invierno"), elsewhere = ElsewhereMark(ref, service.key, service.name, serviceLogo))
        val library = listOf(cometa to "Una señal en el cielo que solo una persona sabe leer",
            jardin to "Fantasía serena sobre el tiempo y lo que dejamos atrás",
            irati to "Aventura animada para ver en familia")
        return AskRow(words, library.map { (title, reason) -> AskCard(title, reason) },
            listOf(AskCard(theirs, "Un pueblo costero aislado por el temporal")), picked = emptySet(), refs = setOf(ref),
            more = true, few = false)
    }

    /** Lucía Ferrán's page: what of hers Vesper has, what a service has, and the rest of her career. */
    val personPage = PersonPage(lucia.id, lucia.name, lucia.photoLarge, Part.ACTING, born = 1984, died = null,
        place = "Bilbao, Vizcaya, España",
        overview = "Actriz de teatro antes que de cine, saltó a la pantalla con un papel secundario que acabó siendo el protagonista. " +
            "Ha rodado en cuatro idiomas y dice que su mejor papel sigue siendo el de la inspectora Garay.",
        credits = listOf(Credit(bruma, "Inspectora Garay"), Credit(valdecuervo, "Elena"), Credit(faro, "Madre de Irene"),
            Credit(altamar2, "Capitana Oria"), Credit(comillas, "Begoña")).map { it.copy(title = it.title.asWatched()) })

    val career = PersonCareer(library = personPage.credits, onServices = listOf(OnService(
        CareerCredit(TmdbRef(Kind.MOVIE, 990_003), "La isla de los relojes", "2016-05-13", Pictures.path(Art.POSTER, 64, "La isla de los relojes"),
            "Alba", 9.1, "Una isla donde todos los relojes se paran a la misma hora."), service)),
        elsewhere = listOf(CareerCredit(TmdbRef(Kind.MOVIE, 990_004), "Verano en Zarautz", "2012-07-20",
            Pictures.path(Art.POSTER, 65, "Verano en Zarautz"), "Ane", 4.2, "Una cuadrilla, un verano, una ola que nadie coge.")),
        logos = mapOf(service.providers.first() to serviceLogo), today = "2026-12-08")

    /** Someone with a long name, born and gone, from a long place, with a long life told and long parts. */
    val longPerson = person(66, "Inmaculada Concepción Arrieta de la Fuente y Salazar", "La capitana del Alcotán, años después")

    val longPersonPage = PersonPage(longPerson.id, longPerson.name, longPerson.photoLarge, Part.ACTING, born = 1931, died = 2019,
        place = "Santa María del Puerto de la Niebla, Costa de los Naufragios, España",
        overview = "Nació en una familia de titiriteros y debutó a los seis años en una gira por los pueblos de Castilla. Estudió " +
            "interpretación en Madrid y en París, trabajó dos décadas en el teatro clásico y no llegó al cine hasta los cuarenta, " +
            "con un papel de tres frases que acabó cambiando el final de la película. Rodó en cuatro idiomas, dirigió dos obras, " +
            "escribió unas memorias que nunca quiso publicar y enseñó a varias generaciones de actores en una escuela de barrio " +
            "que todavía lleva su nombre. Decía que su mejor papel fue el que nunca le dejaron hacer.",
        credits = listOf(Credit(longFilm, "La capitana del Alcotán, años después"), Credit(longSeries, "La abuela de la inspectora"),
            Credit(altamar3, "Narradora"), Credit(cometa, "Directora del observatorio astronómico"), Credit(retiro, "Escultora"),
            Credit(cartografia, "La madre del cartógrafo")).map { it.copy(title = it.title.asWatched()) })

    val longCareer = PersonCareer(library = longPersonPage.credits, onServices = career.onServices, elsewhere = career.elsewhere,
        logos = career.logos, today = career.today)

    /**
     * Gratis en tus servicios after the grid's own films: invented titles of RTVE Play, Plex, Pluto TV, Runtime and Rakuten
     * TV with their painted posters and logos, made into cards by the app's own rules (FreeTitles.block).
     */
    fun freeShelf(): List<ShelfTitle> {
        val today = LocalDate.of(2026, 12, 8).toEpochDay()
        fun free(id: Int, name: String, year: Int, genres: List<Int>, service: String, seed: Int, popularity: Double, daysAgo: Long = 3) =
            FreeTitle(TmdbRef(Kind.MOVIE, 991_000 + id), name, year, Pictures.path(Art.POSTER, seed, name), genres, "es", 6.9f,
                popularity, service, today - daysAgo)
        val titles = listOf(
            free(1, "El último tranvía", 1987, listOf(18), "rtve", 171, 40.0, daysAgo = 0),
            free(2, "Niebla en Cuenca", 2003, listOf(80, 53), "plex", 172, 38.0, daysAgo = 0),
            free(3, "La sastrería del puerto", 1979, listOf(35), "rtve", 173, 30.0),
            free(4, "Operación Cormorán", 1994, listOf(28, 12), "runtime", 174, 28.0),
            free(5, "Los veranos de Teresa", 2011, listOf(18, 10749), "pluto", 175, 26.0),
            free(6, "Tormenta sobre Gredos", 1972, listOf(37), "plex", 176, 24.0),
            free(7, "El cartero de Almagro", 1999, listOf(35, 18), "rakuten", 177, 22.0),
            free(8, "Doce campanadas", 2015, listOf(27), "runtime", 178, 20.0),
            free(9, "La ruta del azafrán", 2008, listOf(99), "rtve", 179, 18.0),
            free(10, "Hielo en el Ebro", 2019, listOf(53), "plex", 180, 16.0),
            free(11, "Pequeños astronautas", 2006, listOf(16, 10751), "pluto", 181, 14.0),
            free(12, "El faro de los ingleses", 1983, listOf(9648), "rtve", 182, 12.0),
        )
        val services = Services.ALL.filter { it.free.isNotEmpty() }
        val logos = services.withIndex().associate { (index, service) -> service.providers.first() to Pictures.path(Art.SERVICE, 70 + index, service.name) }
        return FreeTitles.block(titles, Shelf.MOVIES, shelf().titles, services, logos, inLibrary = { false },
            tmdbOf = { ServerIndex.tmdbKey(null, it) })
    }

    fun shelf(): ShelfData = ShelfData(films.map { title ->
        ShelfTitle(title, order = title.name.lowercase(), letter = title.name.first().uppercaseChar(),
            played = title.id in watched, is4k = "4K" in title.badges, genres = title.genres, added = title.dateAdded ?: 0L)
    }, ambient = cometa.blurred, done = true)

    /** A grid of both kinds, as Anime's and Documentales' are: the series first, then a few films. */
    fun seriesShelf(): ShelfData = ShelfData((allSeries + films.take(6)).map { title ->
        ShelfTitle(title, order = title.name.lowercase(), letter = title.name.first().uppercaseChar(),
            played = title.id in watched, is4k = "4K" in title.badges, genres = title.genres, added = title.dateAdded ?: 0L)
    }, ambient = bruma.blurred, done = true)
}
