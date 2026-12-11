package com.vesper.tv.daily

import android.content.Context
import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.AiEntry
import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.AskPool
import com.vesper.tv.ai.DailyAi
import com.vesper.tv.ai.History
import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.Taste
import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Coming
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.LibraryMembers
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.services.Service
import com.vesper.tv.services.Services
import com.vesper.tv.resumen.ResumenKeeper
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.CareerPick
import com.vesper.tv.services.Elsewhere
import com.vesper.tv.services.KodyfinImport
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.SavedTitles
import com.vesper.tv.services.PutAside
import com.vesper.tv.tmdb.SagaCache
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.trakt.TraktFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZoneId
import java.util.UUID

/**
 * The work done once a day while Vesper is in front (Kodyfin's dailyrows): the library's index by TMDb
 * id (with each title's genres, rating and day), the server's libraries and the titles of those switched off
 * ([LibraryMembers]), the films watched in one copy marked watched in their others ([markCopies]), then Top 10 de la semana from TMDb's trending titles, Termina la saga from the films finished and
 * their TMDb collections, Próximamente from the followed series' next episodes, where Mi lista's titles
 * from elsewhere are, Recomendado para ti, De tus géneros and Explorar por género ([Discovery]), the titles of the
 * household's services for Top 10, Porque viste, Recomendado, De tus géneros and Termina la saga ([Outside]), the titles
 * free on their services for the grids' second block ([FreeKeeper]), and
 * with a Gemini key Elegidas para ti, the carousel's reasons and the themed rows ([AiRows]), and the titles
 * Buscar's AI row chooses from ([AskPool]).
 * One request at a time, each after a pause and
 * only while nobody presses a key and nothing plays ([Quiet]); what it makes stays in the app's files, so
 * Inicio only reads it. MainActivity runs [run] while it is started: nothing while the TV sleeps.
 */
object DailyKeeper {
    /** After Inicio's own requests and the weather's. */
    private const val START_AFTER_MS = 45_000L
    /** Whether a day has passed is looked at once an hour (and after each start). */
    private const val LOOK_EVERY_MS = 3_600_000L
    private const val PAUSE_MS = 1_500L
    /** The index asks for this many titles a request (about half a megabyte from the server). */
    private const val PAGE = 1000
    private const val INDEX_FILE = "server-index.txt"
    private const val TOP10_FILE = "top10.txt"
    private const val SAGAS_FILE = "finish-sagas.txt"
    private const val UPCOMING_FILE = "upcoming.txt"
    /** The series Inicio named under the clock today, as their day came. */
    private const val TOLD_FILE = "upcoming-told.txt"
    private const val OUTSIDE_FILE = "outside-rows.json"
    /** TMDb's answers about the rows' candidates, kept a week. */
    private const val LOOKS_FILE = "outside-looks.json"
    /** What Buscar's AI row chooses from, made with the AI rows (Kodyfin's prepared search pool). */
    private const val POOL_FILE = "search-pool.json"
    /** The day the films watched in one copy last had their other copies marked ([markCopies]). */
    private const val SWEPT_FILE = "copies-swept.txt"
    /** The day the dry run last counted them: once a day too, though it keeps no day on the device. */
    @Volatile
    private var countedOn = -1L
    /** The films watched, a request: their ids alone. */
    private const val PLAYED_PAGE = 500
    /** Copies marked a day at most: the rest the next day. */
    private const val MARKS_A_DAY = 300
    private val KINDS = listOf(Kind.MOVIE, Kind.SERIES)

    suspend fun run(context: Context) {
        delay(START_AFTER_MS)
        while (true) {
            try {
                step(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("daily: failed", failed)
            }
            delay(LOOK_EVERY_MS)
        }
    }

    @Volatile
    private var held: Pair<Long, ServerIndex>? = null

    /** When the server's libraries were last asked for (uptime ms), and how often: once a day. */
    @Volatile
    private var librariesAt = 0L
    private const val LIBRARIES_EVERY_MS = 20 * 3_600_000L

    /**
     * The index as kept, for a page's saga: read from its file once and again only when the file changes
     * (about a megabyte); null before the first is made.
     */
    fun index(context: Context): ServerIndex? {
        val file = File(context.filesDir, INDEX_FILE)
        val stamp = if (file.isFile) file.lastModified() else return null
        held?.let { (seen, index) -> if (seen == stamp) return index }
        val index = read(context, INDEX_FILE)?.let(ServerIndex::read) ?: return null
        held = stamp to index
        return index
    }

    /** Today's Top 10 for Inicio, best first: the list kept, while it is recent; none before the first. */
    fun top10(context: Context): List<UUID> = Top10.current(read(context, TOP10_FILE)?.let(Top10::read), today())

    /** Today's Termina la saga for Inicio: the picks kept, while they are recent; none before the first. */
    fun sagas(context: Context): SagaPicks? = FinishSagas.current(read(context, SAGAS_FILE)?.let(FinishSagas::read), today())

    /** Today's Próximamente for Inicio: the list kept, while it is recent, without the days passed; none before the first. */
    fun upcoming(context: Context): UpcomingList? = Upcoming.current(read(context, UPCOMING_FILE)?.let(Upcoming::read), today())

    /**
     * Today's Próximamente cards of the household's services for Inicio, after the library's, as their services are now
     * ([Upcoming.shown]); none before the first, nor with no service of theirs.
     */
    fun upcomingTheirs(context: Context, list: UpcomingList?): List<Title> {
        val theirs = list?.theirs.orEmpty()
        if (theirs.isEmpty()) return emptyList()
        val (chosen, rentals) = CareerKeeper.mine(context)
        return Upcoming.shown(theirs, chosen, rentals, ProviderLogos.kept(context),
            SavedTitles.all(context).mapTo(HashSet()) { it.ref }, PutAside.notForMe(context))
    }

    /** The shots' Próximamente: [list] kept as the day's, or none (its file gone); never the TV's. */
    fun standInUpcoming(context: Context, list: UpcomingList?) {
        if (list == null) File(context.filesDir, UPCOMING_FILE).delete() else write(context, UPCOMING_FILE, Upcoming.write(list))
    }

    /**
     * Today's titles of the household's services for Inicio's rows as their services are now (one switched
     * off since loses its titles at once), ready to draw; none before the first, or with nothing to show.
     */
    fun outside(context: Context): OutsideTitles? {
        val rows = Outside.current(read(context, OUTSIDE_FILE)?.let(Outside::readRows), today()) ?: return null
        val (chosen, rentals) = CareerKeeper.mine(context)
        return Outside.titles(rows, chosen, rentals, ProviderLogos.kept(context), PutAside.refs(context))
    }

    /**
     * Today's AI rows for Inicio ([AiRows]: Elegidas para ti, the carousel's reasons, the themed rows) as the
     * household's services are now; none without a Gemini key (the rows go with it), nor before the first.
     */
    fun ai(context: Context): AiShown? {
        if (VesperApp.of(context).recaps.key() == null) return null
        val made = AiRows.current(read(context, AiRows.FILE)?.let(AiRows::read), today()) ?: return null
        val (chosen, rentals) = CareerKeeper.mine(context)
        return AiRows.shown(made, chosen, rentals, ProviderLogos.kept(context), PutAside.refs(context))
    }

    @Volatile
    private var pool: Pair<Long, AskPool>? = null

    /**
     * What Buscar's AI row chooses from, as the last pass made it: read from its file once and again only
     * when the file changes; null before the first (made with a Gemini key only).
     */
    fun searchPool(context: Context): AskPool? {
        val file = File(context.filesDir, POOL_FILE)
        val stamp = if (file.isFile) file.lastModified() else return null
        pool?.let { (seen, kept) -> if (seen == stamp) return kept }
        val read = read(context, POOL_FILE)?.let(AskPool::read) ?: return null
        pool = stamp to read
        return read
    }

    /**
     * The titles of the household's services the day's rows hold (Top 10's, Porque viste's, Termina la saga's
     * and the themed rows' candidates), of the services theirs now and none put aside ([PutAside]: No me interesa,
     * Kodyfin's too): Buscar's AI row offers these, with no request to TMDb of its own.
     */
    fun serviceCards(context: Context): List<OutsideCard> {
        val rows = Outside.current(read(context, OUTSIDE_FILE)?.let(Outside::readRows), today()) ?: return emptyList()
        val (chosen, rentals) = CareerKeeper.mine(context)
        val putAside = PutAside.refs(context)
        val cards = rows.top10 + rows.because.values.flatten() + rows.saga + rows.recommended + rows.unwatched + rows.themes
        return Outside.kept(cards, chosen.map { it.key }.toSet(), rentals).filter { it.ref !in putAside }
    }

    /** The series whose day is today that Inicio has not named yet, and a note that it named them. */
    fun untold(context: Context, today: Collection<UUID>): List<UUID> {
        val day = today()
        val told = Upcoming.readTold(read(context, TOLD_FILE), day)
        return today.filter { it !in told }
    }

    fun told(context: Context, ids: Collection<UUID>) {
        val day = today()
        write(context, TOLD_FILE, Upcoming.writeTold(day, Upcoming.readTold(read(context, TOLD_FILE), day) + ids))
    }

    private suspend fun step(context: Context) {
        val app = VesperApp.of(context)
        val server = app.server() ?: return
        val index = keepIndex(context, server, System.currentTimeMillis() / 1000)
        val today = today()
        // The server's libraries (Bibliotecas, Ajustes' switches) and the titles of those switched off in Ajustes › Inicio,
        // read again once a day: a library new on the server comes, and a title added to one switched off leaves too
        if (librariesAt == 0L || SystemClock.elapsedRealtime() - librariesAt >= LIBRARIES_EVERY_MS) {
            guarded("the libraries") {
                pause()
                withContext(Dispatchers.IO) { server.libraries() }
                librariesAt = SystemClock.elapsedRealtime()
            }
        }
        guarded("the libraries switched off") { LibraryMembers.refresh(context, server) { pause() } }
        // Before the taste is read: a copy watched elsewhere is no title never played
        guarded("the watched copies") { markCopies(context, server, index, today) }
        val tmdb = server.config.tmdbKey?.let { Tmdb(app.http, it) }
        // TMDb's part failing leaves the rest their turn: they read what it made, or none of it
        var trending: List<TmdbRef>? = null
        if (tmdb != null) guarded("TMDb's rows") { trending = withTmdb(context, server, tmdb, index, today) }
        // What the household watched and said, read once for the rows that suit their taste and for the AI's
        val discoveryDue = Discovery.due(read(context, Discovery.FILE)?.let(Discovery::read), today)
        val aiDue = aiDue(context, today)
        val reads = if (discoveryDue || aiDue) guarded("the household's taste") { readTaste(context, server) } else null
        if (reads != null && discoveryDue) {
            guarded("the discovery rows") { makeDiscovery(context, server, tmdb, index, today, reads) }
        }
        if (tmdb != null) guarded("the services' titles") { makeOutside(context, server, tmdb, index, today, trending) }
        // The grids' free titles of the household's services: a part of them each turn, never as a grid opens
        if (tmdb != null) guarded("the free titles") { FreeKeeper.step(context, tmdb) { pause() } }
        // Tu resumen: the summaries offered that are missing, and their lines; failing, it leaves the AI rows their turn
        guarded("Tu resumen") { ResumenKeeper.keep(context, server) { pause() } }
        if (reads != null && aiDue) makeAi(context, server, today, reads)
        // The filler and recap marks of the anime followed (anime/FillerKeeper): their own day, after the rest
        guarded("the filler marks") { com.vesper.tv.anime.FillerKeeper.step(context, server) }
    }

    /** A part of the day's work: its failure is logged and leaves the next parts their turn. */
    private suspend fun <T> guarded(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Out.failure("daily: $what failed", failed)
        null
    }

    /**
     * The films watched in one copy and not in another of their length (Copies.sweep; Kodyfin's mark_copies, the household's
     * choice of 9 December 2026), once a day: the films watched (a request per [PLAYED_PAGE]), the daily index's films in
     * several libraries among them with a copy not watched, those copies' marks and lengths (a request a hundred), then a
     * mark on each copy at the date of the play, [MARKS_A_DAY] at most, each after a pause. Kodyfin swept every day, so
     * most days there is nothing to mark: a film watched on Jellyfin's phone app. The dry run counts and marks nothing, nor
     * keeps the day. The log counts; it never names a title.
     */
    private suspend fun markCopies(context: Context, server: Server, index: ServerIndex, today: Long) {
        if (read(context, SWEPT_FILE)?.trim()?.toLongOrNull() == today || (DryRun.on && countedOn == today)) return
        val groups = index.filmGroups()
        val watched = HashSet<UUID>()
        if (groups.isNotEmpty()) {
            var start = 0
            while (true) {
                pause()
                val page = withContext(Dispatchers.IO) { server.playedFilms(start, PLAYED_PAGE) }
                watched += page
                if (page.size < PLAYED_PAGE) break
                start += PLAYED_PAGE
            }
        }
        val films = watched.mapNotNull { groups[it] }.distinct().filter { ids -> ids.any { it !in watched } }
        val copies = if (films.isEmpty()) emptyMap()
            else server.copiesWithMarks(films.flatten()) { pause() }.associateBy { it.id }
        val marks = films.flatMap { ids -> Copies.sweep(ids.mapNotNull { copies[it] }) }
        if (DryRun.on) {
            countedOn = today
            Out.i("daily: the watched copies (dry run, nothing marked), ${marks.size} to mark in ${films.size} films")
            return
        }
        var marked = 0
        try {
            for ((id, at) in marks.take(MARKS_A_DAY)) {
                pause()
                withContext(Dispatchers.IO) { server.playedOn(id, at) }
                marked++
            }
        } finally {
            // What Jellyfin now has as watched shows on the pages and in Inicio (ui/Seen.kt reads again)
            if (marked > 0) VesperApp.of(context).changed.update { it + 1 }
        }
        withContext(Dispatchers.IO) { write(context, SWEPT_FILE, today.toString()) }
        Out.i("daily: the watched copies, $marked marked at their play's date (${films.size} films with a copy not watched, " +
            "${watched.size} films watched)")
    }

    /** Top 10, Termina la saga, Próximamente and Mi lista's titles from elsewhere: TMDb's trending titles as read, or null. */
    private suspend fun withTmdb(context: Context, server: Server, tmdb: Tmdb, index: ServerIndex, today: Long): List<TmdbRef>? {
        val trending = if (read(context, TOP10_FILE)?.let(Top10::read)?.first == today) null
        else makeTop10(context, server, tmdb, index, today)
        if (read(context, SAGAS_FILE)?.let(FinishSagas::read)?.day != today) makeSagas(context, server, tmdb, index, today)
        // Mi lista's looks first: Próximamente's cards of theirs take where each title is from them
        lookElsewhere(context, tmdb, index, today)
        if (read(context, UPCOMING_FILE)?.let(Upcoming::read)?.day != today) makeUpcoming(context, server, tmdb, index, today)
        return trending
    }

    /** Today's Recomendado para ti, De tus géneros and Explorar por género for Inicio: the last made, while recent. */
    fun discovery(context: Context): DiscoveryMade? = Discovery.current(read(context, Discovery.FILE)?.let(Discovery::read), today())

    /**
     * What the household watched and said, and the library's titles never played (Kodyfin's dailyrows reads), once a day
     * for Recomendado para ti, De tus géneros and the AI rows: the films and episodes played, what is begun, liked or saved
     * in Mi lista, and Kodyfin's ratings that came over (the server's answer wins); the children's libraries' titles; the
     * library's films and series never played, rated 6 or more, the best first. A request at a time, each after a pause.
     */
    private class TasteReads(val history: History, val library: List<LibraryTitle>, val kids: Set<UUID>,
                             val watching: List<LibraryTitle>, val requests: Int, val started: Long)

    private suspend fun readTaste(context: Context, server: Server): TasteReads {
        val started = SystemClock.uptimeMillis()
        var requests = 0
        suspend fun <T> ask(block: suspend () -> T): T {
            pause()
            requests++
            return withContext(Dispatchers.IO) { block() }
        }
        val films = ask { server.aiPlayed(Kind.MOVIE, AiRows.FILMS_PLAYED) }
        val episodes = ask { server.aiPlayed(Kind.EPISODE, AiRows.EPISODES_PLAYED) }
        val begun = ask { server.aiInProgress() }
        val liked = ask { server.aiRated(favourites = false, limit = AiRows.RATED) }
        val saved = ask { server.aiRated(favourites = true, limit = AiRows.RATED) }
        // Kodyfin's record of what it rated, No me gusta included, which Jellyfin cannot list: the server's answer wins
        val ratedThere = withContext(Dispatchers.IO) { AiRows.rated(kodyfin(context, KodyfinImport.RATINGS)) }
        val seriesIds = (episodes + begun).mapNotNull { it.seriesId }.distinct()
        val looked = HashMap<UUID, LibraryTitle>()
        for (chunk in (seriesIds + ratedThere).distinct().chunked(AiRows.IDS_A_REQUEST)) {
            ask { server.aiTitles(chunk) }.forEach { looked[it.id] = it }
        }
        val now = System.currentTimeMillis() / 1000
        val history = Taste.history(films, episodes, seriesIds.mapNotNull { looked[it] }, begun,
            liked + saved + ratedThere.mapNotNull { looked[it] }, now)
        val kids = HashSet<UUID>()
        for (library in ask { server.kidsLibraries() }) {
            var start = 0
            while (true) {
                val page = ask { server.libraryIds(library, start, AiRows.KIDS_PAGE) }
                kids += page
                if (page.size < AiRows.KIDS_PAGE) break
                start += page.size
            }
        }
        val library = ArrayList<LibraryTitle>()
        while (library.size < AiRows.LIBRARY_MOST) {
            val page = ask { server.aiUnplayed(library.size, AiRows.LIBRARY_PAGE) }
            library += page
            if (page.size < AiRows.LIBRARY_PAGE) break
        }
        return TasteReads(history, library, kids, episodes + begun, requests, started)
    }

    /**
     * Recomendado para ti, De tus géneros sin ver and Explorar por género ([Discovery]; Kodyfin's discovery), once a day,
     * never as Inicio loads. Recomendado: TMDb's recommendations for the day's seeds (with a TMDb key; each seed's list kept
     * a week), the library's among them as Jellyfin has them now (a request a hundred). De tus géneros: the library's
     * titles never played, scored by the household's taste. Neither takes Top 10's titles, a saga's (Termina la saga offers
     * them in order), each other's, the children's (unless nothing else is left) or a library's switched off. The tiles:
     * the index's genres, then their titles' names and backdrops in a request or two. TMDb leaving a seed unanswered makes
     * them again within the hour, three tries a day at most. The log counts; it never names a title.
     */
    private suspend fun makeDiscovery(context: Context, server: Server, tmdb: Tmdb?, index: ServerIndex, today: Long,
                                      reads: TasteReads) {
        val started = SystemClock.uptimeMillis()
        val made = withContext(Dispatchers.IO) { read(context, Discovery.FILE)?.let(Discovery::read) }
        val off = withContext(Dispatchers.IO) { LibraryMembers.hidden(context) }
        val profile = Taste.profile(reads.history)
        val now = System.currentTimeMillis() / 1000
        // What Top 10 and Termina la saga hold is theirs, every copy of it
        val skip = HashSet<UUID>()
        (top10(context) + sagas(context)?.let { it.next + it.rest }.orEmpty()).forEach { skip += index.copies(it) }
        var requests = 0
        var complete = true
        var recommended = emptyList<UUID>()
        var boosted = emptySet<String>()
        var outside = emptyList<TmdbRef>()
        if (tmdb != null) {
            val seeds = Discovery.seeds(reads.history, { title -> refOf(index, title) }, reads.kids, today, now)
            val cache = withContext(Dispatchers.IO) { Discovery.RecsCache(read(context, Discovery.RECS_FILE)) }
            val asked = ArrayList<Pair<Double, List<TmdbRef>>>()
            for (seed in seeds) {
                val refs = cache.get(seed.ref, today) ?: run {
                    pause()
                    requests++
                    tmdb.recommendations(seed.ref)?.map { it.ref }?.also { cache.put(seed.ref, today, it) }
                }
                if (refs == null) {
                    complete = false
                    break
                }
                asked += seed.weight to refs
            }
            withContext(Dispatchers.IO) { write(context, Discovery.RECS_FILE, cache.write(today)) }
            val ranked = Discovery.rank(asked)
            val looked = HashMap<UUID, LibraryTitle>()
            for (chunk in ranked.mapNotNull { index.find(it) }.distinct().chunked(AiRows.IDS_A_REQUEST)) {
                pause()
                requests++
                withContext(Dispatchers.IO) { server.aiTitles(chunk) }.forEach { looked[it.id] = it }
            }
            recommended = Discovery.recommended(ranked, { index.find(it) }, looked, reads.history, skip, reads.kids) { off.hides(it) }
            boosted = looked.values.map { it.key }.toSet()
            outside = ranked.filter { index.find(it) == null }.take(Discovery.OUTSIDE_KEPT)
        }
        val year = LocalDate.now(ZoneId.systemDefault()).year
        val taken = skip + recommended.flatMap { index.copies(it) }
        val unwatched = Discovery.unwatched(reads.library, profile, reads.history, today, year, boosted, taken, reads.kids) { off.hides(it) }
        // Explorar por género: the index's genres, then their titles' pictures and names
        val drafts = if (index.detailed) Discovery.tiles(index, profile, today) { off.hides(it) } else emptyList()
        val wanted = drafts.flatMap { it.choices.take(Discovery.TILE_CHOICES * 2) + it.latest }.distinct()
        val facts = HashMap<UUID, Pair<String, String?>>()
        for (chunk in wanted.chunked(AiRows.IDS_A_REQUEST)) {
            pause()
            requests++
            facts += withContext(Dispatchers.IO) { server.tileFacts(chunk) }
        }
        val tiles = Discovery.tileArt(drafts, facts)
        val tries = if (made?.day == today) made.tries + 1 else 1
        withContext(Dispatchers.IO) {
            write(context, Discovery.FILE, Discovery.write(DiscoveryMade(today, recommended, unwatched, tiles, profile, outside, complete, tries)))
        }
        Out.i("daily: discovery, ${recommended.size} for Recomendado para ti (${outside.size} the library lacks), " +
            "${unwatched.size} for De tus géneros, ${tiles.size} genre tiles; $requests requests in " +
            "${(SystemClock.uptimeMillis() - started) / 1000} s${if (complete) "" else ", TMDb left a seed unanswered"}")
    }

    /** A title of the history by its TMDb id, as the index knows its copy. */
    private fun refOf(index: ServerIndex, title: LibraryTitle): TmdbRef? {
        val entry = index.entries[title.id] ?: return null
        return entry.tmdb?.toIntOrNull()?.let { TmdbRef(entry.kind, it) }
    }

    /** Whether the AI rows or Buscar's pool are to be made today (with a Gemini key). */
    private suspend fun aiDue(context: Context, today: Long): Boolean {
        if (VesperApp.of(context).recaps.key() == null) return false
        return withContext(Dispatchers.IO) {
            AiRows.due(read(context, AiRows.FILE)?.let(AiRows::read), today) || searchPool(context)?.day != today
        }
    }

    /**
     * De tus géneros' titles of the household's services (Kodyfin's services_rows): TMDb's discover of their three favourite
     * genres on their services' plans (their rentals too with Mostrar alquiler y compra), films and series by turns, a few
     * pages as the library has the most popular; those the library lacks. Null when TMDb did not answer.
     */
    private suspend fun discoverGenres(tmdb: Tmdb, profile: Map<String, Double>, chosen: List<Service>, rentals: Boolean,
                                       index: ServerIndex): List<TmdbRef>? {
        val providers = chosen.flatMap { Services.discoverIds(it, rentals) }.distinct()
        if (providers.isEmpty()) return emptyList()
        val kinds = CareerPick.PLAN_KINDS + if (rentals) CareerPick.RENTAL_KINDS else emptyList()
        val found = HashMap<Kind, List<TmdbRef>>()
        for (kind in listOf(Kind.MOVIE, Kind.SERIES)) {
            val genres = Discovery.genreIds(profile, kind)
            if (genres.isEmpty()) continue
            val refs = ArrayList<TmdbRef>()
            var page = 1
            var pages = 1
            while (page <= minOf(pages, Discovery.DISCOVER_PAGES) && refs.count { index.find(it) == null } < Outside.PER_ROW + 4) {
                pause()
                val answer = tmdb.discover(kind, genres, providers, kinds, page) ?: return null
                refs += answer.ids.map { TmdbRef(kind, it) }
                pages = answer.pages
                page++
            }
            found[kind] = refs.filter { index.find(it) == null }
        }
        return Discovery.interleave(found[Kind.MOVIE].orEmpty(), found[Kind.SERIES].orEmpty())
    }

    /**
     * The titles of the household's services for Inicio's rows ([Outside]; Kodyfin's outside, spec: Outside
     * titles), a title in one row only, in Kodyfin's order: Termina la saga's, the next film of each saga begun
     * that the library lacks (today's picks); for each of Porque viste's sources today (Because.TRIES, as
     * Inicio may take any of them), TMDb's recommendations for it, a request each; then Top 10's, this week's
     * trending titles the library lacks ([trending] as Top 10 read them, else their first page). A candidate
     * counts once TMDb's details with where to watch appended say a service of theirs has it: a request a
     * title, kept a week, [Outside.LOOKUPS] a day at most, so the rows fill over a few days. Last, the themed
     * rows' candidates ([Outside.THEMES]): what Porque viste's sources left, in no row. No row takes a title put
     * aside ([PutAside]: No me interesa, Kodyfin's too).
     * Made each day, and again within the hour of a service switched on (or rentals); nothing is asked with no
     * service of theirs. TMDb not answering leaves the rows for within the hour, what it said kept.
     */
    private suspend fun makeOutside(context: Context, server: Server, tmdb: Tmdb, index: ServerIndex, today: Long,
                                    trending: List<TmdbRef>?) {
        val (chosen, rentals) = withContext(Dispatchers.IO) { CareerKeeper.mine(context) }
        val keys = chosen.map { it.key }.toSet()
        if (!Outside.remake(read(context, OUTSIDE_FILE)?.let(Outside::readRows), today, keys, rentals)) return
        if (chosen.isEmpty()) {
            write(context, OUTSIDE_FILE, Outside.writeRows(OutsideRows(today, keys, rentals, emptyList(), emptyMap())))
            return
        }
        val looks = HashMap(read(context, LOOKS_FILE)?.let(Outside::readLooks).orEmpty())
        val gatherer = OutsideGatherer(looks, chosen, rentals, today) { ref ->
            pause()
            tmdb.detailsAndOffers(ref)
        }
        try {
            val putAside = withContext(Dispatchers.IO) { PutAside.refs(context) }
            val gaps = sagas(context)?.gaps.orEmpty().map { TmdbRef(Kind.MOVIE, it) }.filter { index.find(it) == null }
            val saga = gatherer.take(gaps, Outside.PER_ROW, ranked = false, tries = Outside.TRIES, skip = putAside)
            if (gatherer.failed) return
            pause()
            val sources = withContext(Dispatchers.IO) { server.becauseSources(today) }
            val because = LinkedHashMap<UUID, List<OutsideCard>>()
            val left = ArrayList<TmdbRef>()
            for (source in sources) {
                val entry = index.entries[source.id] ?: continue
                val id = entry.tmdb?.toIntOrNull() ?: continue
                pause()
                val recommended = tmdb.recommendations(TmdbRef(entry.kind, id)) ?: return
                val candidates = recommended.filter { it.poster != null && index.find(it.ref) == null }.map { it.ref }
                because[source.id] = gatherer.take(candidates, Outside.PER_ROW, ranked = false, tries = Outside.TRIES,
                    skip = saga.map { it.ref }.toSet() + putAside)
                left += candidates
                if (gatherer.failed) return
            }
            // Recomendado para ti's: the day's TMDb recommendations for its seeds that the library lacks, the best first;
            // De tus géneros': TMDb's discover of the household's favourite genres on their services, scored by the taste
            val discovery = discovery(context)
            val profile = discovery?.profile.orEmpty()
            val before = (saga + because.values.flatten()).map { it.ref }.toSet()
            val recommended = gatherer.take(discovery?.outside.orEmpty().filter { index.find(it) == null }, Outside.PER_ROW,
                ranked = false, tries = Outside.TRIES, skip = before + putAside)
            if (gatherer.failed) return
            val discovered = if (profile.isEmpty()) emptyList() else discoverGenres(tmdb, profile, chosen, rentals, index).orEmpty()
            val unwatched = Discovery.scoredCards(gatherer.take(discovered, Outside.PER_ROW + 4, ranked = false, tries = Outside.TRIES,
                skip = before + recommended.map { it.ref } + putAside), profile, today).take(Outside.PER_ROW)
            if (gatherer.failed) return
            val ranking = trending ?: run {
                pause()
                tmdb.trending(1)?.refs
            } ?: return
            val taken = before + (recommended + unwatched).map { it.ref }
            val top10 = gatherer.take(ranking.filter { index.find(it) == null }, Outside.TOP_PER_ROW, ranked = true,
                tries = Outside.TOP_TRIES, skip = taken + putAside)
            if (gatherer.failed) return
            // The themed rows' candidates (Kodyfin's outside.THEMES): what the sources left, De tus géneros' first; TMDb
            // failing here keeps the rows made, with the candidates found so far
            val inRows = taken + top10.map { it.ref }
            val themes = gatherer.take((discovered + discovery?.outside.orEmpty() + left).distinct().filter { it !in inRows && index.find(it) == null },
                Outside.THEMES, ranked = false, tries = Outside.TRIES, skip = inRows + putAside)
            write(context, OUTSIDE_FILE, Outside.writeRows(OutsideRows(today, keys, rentals, top10, because, saga, themes,
                recommended, unwatched)))
            Out.i("daily: the services' titles, ${saga.size} for Termina la saga, ${top10.size} for Top 10, " +
                "${because.values.sumOf { it.size }} for ${because.size} of Porque viste's sources, ${recommended.size} for " +
                "Recomendado para ti, ${unwatched.size} for De tus géneros and ${themes.size} for the " +
                "themed rows, ${gatherer.asked} asked of TMDb")
        } finally {
            withContext(Dispatchers.IO) { write(context, LOOKS_FILE, Outside.writeLooks(looks, today)) }
        }
    }

    /**
     * Where Mi lista's titles from elsewhere are (Mi lista para todo; Kodyfin's providers): each saved title
     * not looked at today, the library's by the index, the others by TMDb's details with watch/providers
     * appended, a request a title after a pause, each look kept as it comes. One that came to Vesper or a
     * service of theirs from nowhere is news for Inicio.
     */
    private suspend fun lookElsewhere(context: Context, tmdb: Tmdb, index: ServerIndex, today: Long) {
        val saved = withContext(Dispatchers.IO) { SavedTitles.all(context) }
        if (saved.isEmpty()) return
        val refs = saved.map { it.ref }.toSet()
        val kept = withContext(Dispatchers.IO) { Elsewhere.read(context) }
        val due = saved.filter { kept[it.ref]?.day != today }
        if (due.isEmpty()) return
        val (chosen, rentals) = withContext(Dispatchers.IO) { CareerKeeper.mine(context) }
        var asked = 0
        var arrived = 0
        for (title in due) {
            val old = kept[title.ref]
            val look = if (index.find(title.ref) != null) Elsewhere.next(old, Elsewhere.VESPER, today, null) else {
                pause()
                asked++
                // TMDb not answering: the rest at the next look, within the hour
                val found = tmdb.detailsAndOffers(title.ref) ?: return
                Elsewhere.next(old, CareerPick.serviceOf(found.offers, chosen, rentals)?.key ?: "", today, found.details)
            }
            if (look.news && old?.news != true) arrived++
            withContext(Dispatchers.IO) { Elsewhere.change(context, refs, mapOf(title.ref to look)) }
        }
        Out.i("daily: Mi lista's ${due.size} titles from elsewhere looked at, $asked TMDb requests, $arrived arrived")
    }

    /** The index as kept while it is good, brought up to date once a day, read whole when it must be. */
    private suspend fun keepIndex(context: Context, server: Server, now: Long): ServerIndex {
        val kept = read(context, INDEX_FILE)?.let(ServerIndex::read)
        // An index of before the genres (Explorar por género) is read whole once
        if (kept != null && kept.detailed && now - kept.builtAt in 0 until ServerIndex.REBUILD_S) {
            if (now - kept.syncedAt in 0 until ServerIndex.SYNC_EVERY_S) return kept
            update(context, server, kept, now)?.let { return it }
        }
        return build(context, server, now)
    }

    /** Every film and series of the library, a page at a time. */
    private suspend fun build(context: Context, server: Server, now: Long): ServerIndex {
        val started = SystemClock.uptimeMillis()
        val entries = LinkedHashMap<UUID, IndexEntry>()
        var requests = 0
        for (kind in KINDS) requests += pages(server, kind, since = null) { id, entry -> entries.putIfAbsent(id, entry) }
        val index = ServerIndex(now, now, entries)
        write(context, INDEX_FILE, ServerIndex.write(index))
        Out.i("daily: the library's index read whole, ${entries.size} titles (${entries.values.count { it.tmdb != null }} " +
            "with a TMDb id), $requests requests in ${(SystemClock.uptimeMillis() - started) / 1000} s")
        return index
    }

    /**
     * What the server saved since the last sync (and a day before it), then the server's counts: a count
     * that no longer matches the index's means something left the library, and null asks for a whole read.
     */
    private suspend fun update(context: Context, server: Server, kept: ServerIndex, now: Long): ServerIndex? {
        val since = LocalDateTime.ofEpochSecond(kept.syncedAt - ServerIndex.OVERLAP_S, 0, ZoneOffset.UTC)
        val saved = LinkedHashMap<UUID, IndexEntry>()
        var requests = 0
        for (kind in KINDS) requests += pages(server, kind, since) { id, entry -> saved[id] = entry }
        val index = kept.updated(saved, now)
        for (kind in KINDS) {
            pause()
            val total = withContext(Dispatchers.IO) { server.countOf(kind) }
            requests++
            if (total != index.count(kind)) {
                Out.i("daily: the library's count of ${kind.name.lowercase()} changed, read whole again")
                return null
            }
        }
        write(context, INDEX_FILE, ServerIndex.write(index))
        Out.i("daily: the library's index updated, ${saved.size} titles saved since, $requests requests")
        return index
    }

    /** A kind's pages (since a moment, or all), each item to [take]. The number of requests made. */
    private suspend fun pages(server: Server, kind: Kind, since: LocalDateTime?, take: (UUID, IndexEntry) -> Unit): Int {
        var start = 0
        var requests = 0
        while (true) {
            pause()
            val page = withContext(Dispatchers.IO) { server.indexPage(kind, start, PAGE, since) }
            requests++
            page.forEach { (id, entry) -> take(id, entry) }
            if (page.size < PAGE) return requests
            start += PAGE
        }
    }

    /**
     * TMDb's trending titles a page at a time, until the library's not finished make the ten and their
     * stand-ins: whether a title is finished is asked of Jellyfin for those the index found. The trending
     * titles read, for the services' titles; null when TMDb did not answer.
     */
    private suspend fun makeTop10(context: Context, server: Server, tmdb: Tmdb, index: ServerIndex, today: Long): List<TmdbRef>? {
        val trending = ArrayList<TmdbRef>()
        val asked = HashSet<UUID>()
        val finished = HashSet<UUID>()
        var ranked = emptyList<UUID>()
        for (page in 1..Top10.PAGES) {
            pause()
            val answer = tmdb.trending(page) ?: return null  // TMDb did not answer: within the hour again
            trending += answer.refs
            val found = trending.mapNotNull { index.find(it) }.distinct().filter { it !in asked }
            if (found.isNotEmpty()) {
                pause()
                finished += withContext(Dispatchers.IO) { server.finishedAmong(found) }
                asked += found
            }
            ranked = Top10.rank(trending, index, finished)
            if (ranked.size >= Top10.SHOWN + Top10.SPARE || page >= answer.pages) break
        }
        write(context, TOP10_FILE, Top10.write(today, ranked))
        Out.i("daily: Top 10, ${ranked.size} of the library's titles among ${trending.size} trending (${finished.size} finished)")
        return trending
    }

    /**
     * Termina la saga: the films finished (one request), each one's collection as the server names it or as
     * kept, else asked of TMDb ([FinishSagas.FILMS_A_DAY] a day, the latest finished first, so the rest come
     * over the next days), then each collection's films, kept a month. TMDb not answering leaves the day's
     * picks for within the hour, what it said kept.
     */
    private suspend fun makeSagas(context: Context, server: Server, tmdb: Tmdb, index: ServerIndex, today: Long) {
        pause()
        val finished = withContext(Dispatchers.IO) { server.finishedFilms(FinishSagas.FINISHED_LIMIT) }
        val cache = SagaCache.of(context)
        val collectionOf = HashMap<String, String>()
        var asked = 0
        for (film in finished) {
            if (film.tmdb in collectionOf) continue
            val known = film.collection ?: cache.film(film.tmdb)
            if (known != null) {
                collectionOf[film.tmdb] = known
                continue
            }
            if (asked >= FinishSagas.FILMS_A_DAY) continue
            pause()
            asked++
            val answer = tmdb.movieCollection(film.tmdb) ?: return
            cache.putFilm(film.tmdb, answer)
            collectionOf[film.tmdb] = answer
        }
        val parts = HashMap<String, List<Pair<String, String>>>()
        for (collection in collectionOf.values.filter { it.isNotEmpty() }.distinct()) {
            parts[collection] = cache.collection(collection)?.parts ?: run {
                pause()
                val answer = tmdb.collection(collection) ?: return
                cache.putCollection(collection, answer)
                answer.parts
            }
        }
        val picks = FinishSagas.pick(finished, collectionOf, parts, today, index)
        write(context, SAGAS_FILE, FinishSagas.write(picks))
        Out.i("daily: Termina la saga, ${picks.next.size} next films of ${parts.size} sagas begun among ${finished.size} films " +
            "finished ($asked asked of TMDb, ${picks.rest.size} films left for later)")
    }

    /**
     * Próximamente ([Upcoming]; Kodyfin's dailyrows.coming): the series followed (three requests), then each one's next
     * episode from TMDb by its id in the index, the latest followed first, [Upcoming.ASKED] at most, the day of the same
     * episode in Trakt's calendar winning; the Trakt account's watched shows in its calendar, the library's as its cards;
     * then the services' cards ([comingTheirs]). TMDb not answering for the library's leaves the day's list for within
     * the hour.
     */
    private suspend fun makeUpcoming(context: Context, server: Server, tmdb: Tmdb, index: ServerIndex, today: Long) {
        pause()
        val followed = withContext(Dispatchers.IO) { server.followedSeries(Upcoming.PLAYED_DAYS) }
        val calendar = calendar(context, today)
        val aired = Upcoming.nextAired(calendar, today, ZoneId.systemDefault())
        val found = ArrayList<Pair<UUID, Coming>>()
        val asked = HashSet<Int>()
        for (series in followed) {
            val tmdbId = index.entries[series]?.tmdb?.toIntOrNull() ?: continue
            // A series in two copies is asked once, and shows as the first
            if (tmdbId in asked) continue
            if (asked.size >= Upcoming.ASKED) break
            asked += tmdbId
            pause()
            val next = tmdb.seriesNext(tmdbId) ?: return
            Upcoming.next(next, today, aired[tmdbId])?.let { found += series to it }
        }
        // The Trakt account's watched shows in its calendar: the library's are its cards (a title once), the others the
        // services' (Kodyfin's)
        val watched = withContext(Dispatchers.IO) { traktSeries(context) }
        val shown = found.mapNotNullTo(HashSet()) { (id, _) -> index.entries[id]?.tmdb?.toIntOrNull() }
        val others = ArrayList<Pair<Int, Coming>>()
        for ((tmdbId, coming) in aired) {
            if (tmdbId !in watched || !Upcoming.soon(coming.day, today)) continue
            val id = index.find(TmdbRef(Kind.SERIES, tmdbId))
            if (id == null) others += tmdbId to coming else if (shown.add(tmdbId)) found += id to coming
        }
        val theirs = comingTheirs(context, tmdb, index, today, others)
        val list = UpcomingList(today, Upcoming.order(found), theirs)
        write(context, UPCOMING_FILE, Upcoming.write(list))
        Out.i("daily: Próximamente, ${list.series.size} series coming (${list.series.count { it.second.day != null }} with a day) " +
            "of ${followed.size} followed, ${asked.size} asked of TMDb, ${calendar.size} episodes in Trakt's calendar; " +
            "${theirs.size} of the household's services (${theirs.count { it.coming.season == 0 }} films)")
    }

    /** The series the Trakt account has watched (trakt/titles.json, as its last look read it), by TMDb id; none without one. */
    private fun traktSeries(context: Context): Set<Int> {
        val trakt = VesperApp.of(context).trakt
        if (trakt.session.account()?.lost != false) return emptySet()
        return TraktFiles.readTitles(TraktFiles.read(trakt.folder, TraktFiles.TITLES)).filter { it.kind == Kind.SERIES }
            .mapTo(HashSet()) { it.id }
    }

    /**
     * Trakt's calendar for Próximamente (Kodyfin's upcoming.CALENDAR): the account's shows airing in the next month, read
     * only, once a day from yesterday (its days are UTC's), kept in Trakt's folder; a read of the last
     * [Upcoming.CALENDAR_KEEP] days serves while Trakt fails. None without an account.
     */
    private suspend fun calendar(context: Context, today: Long): List<CalendarShow> {
        val trakt = VesperApp.of(context).trakt
        if (trakt.session.account()?.lost != false) return emptyList()
        val kept = withContext(Dispatchers.IO) { Upcoming.readCalendar(TraktFiles.read(trakt.folder, TraktFiles.CALENDAR)) }
        if (kept?.first == today) return kept.second
        pause()
        val start = LocalDate.now(ZoneOffset.UTC).minusDays(1).toString()
        val answer = try {
            trakt.session.call("calendar") { it.calendar(start, Upcoming.CALENDAR_DAYS) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.i("daily: Trakt's calendar not read (${failed.javaClass.simpleName})")
            return Upcoming.calendarServes(kept, today)
        }
        val shows = Upcoming.calendar(answer)
        // Desconectar meanwhile: nothing of the account is kept
        if (trakt.session.account() == null) return emptyList()
        withContext(Dispatchers.IO) { runCatching { TraktFiles.write(trakt.folder, TraktFiles.CALENDAR, Upcoming.writeCalendar(today, shows)) } }
        return shows
    }

    /**
     * Próximamente's cards of the household's services (Kodyfin's dailyrows.coming), with a service of theirs: the
     * calendar's shows the library lacks ([shows]), none put aside, by their looks (TMDb's details with where they are,
     * kept a week with the rows', [Upcoming.LOOKUPS] asked a day); then Mi lista's titles the library lacks, by where Mi
     * lista's look found them: a series' next episode, and a film of this year or the last coming to a service of theirs
     * in Spain ([Upcoming.filmRelease]). TMDb not answering keeps what was found, the rest the next day.
     */
    private suspend fun comingTheirs(context: Context, tmdb: Tmdb, index: ServerIndex, today: Long,
                                     shows: List<Pair<Int, Coming>>): List<ComingCard> {
        val (chosen, rentals) = withContext(Dispatchers.IO) { CareerKeeper.mine(context) }
        if (chosen.isEmpty()) return emptyList()
        val keys = chosen.mapTo(HashSet()) { it.key }
        val out = ArrayList<ComingCard>()
        if (shows.isNotEmpty()) {
            val notForMe = withContext(Dispatchers.IO) { PutAside.notForMe(context) }
            val looks = HashMap(withContext(Dispatchers.IO) { read(context, LOOKS_FILE)?.let(Outside::readLooks).orEmpty() })
            val gatherer = OutsideGatherer(looks, chosen, rentals, today, budget = Upcoming.LOOKUPS) { ref ->
                pause()
                tmdb.detailsAndOffers(ref)
            }
            try {
                for ((tmdbId, coming) in shows) {
                    val ref = TmdbRef(Kind.SERIES, tmdbId)
                    if (ref in notForMe) continue
                    gatherer.take(listOf(ref), 1, ranked = true, tries = 1).firstOrNull()?.let { out += ComingCard(it, coming) }
                    if (gatherer.failed) return Upcoming.orderTheirs(out)
                }
            } finally {
                if (gatherer.asked > 0) withContext(Dispatchers.IO) { write(context, LOOKS_FILE, Outside.writeLooks(looks, today)) }
            }
        }
        // Mi lista's own titles from elsewhere: what the household saved stays, put aside or not
        val saved = withContext(Dispatchers.IO) { SavedTitles.all(context) }
        val where = withContext(Dispatchers.IO) { Elsewhere.read(context) }
        val year = LocalDate.ofEpochDay(today).year
        var series = 0
        var films = 0
        for (title in saved) {
            if (out.any { it.card.ref == title.ref } || index.find(title.ref) != null) continue
            val at = where[title.ref]
            val offered = at?.where?.takeIf { it in keys }
            if (title.ref.kind == Kind.SERIES) {
                if (offered == null || series >= Upcoming.NEXT_A_DAY) continue
                series++
                pause()
                val next = tmdb.seriesNext(title.ref.id) ?: break
                val coming = Upcoming.next(next, today)?.takeIf { Upcoming.soon(it.day, today) } ?: continue
                Upcoming.savedCard(title, at, offered)?.let { out += ComingCard(it, coming, listed = true) }
            } else {
                // Out long ago: only a film of this year or the last may still be coming
                val released = title.date.take(4).toIntOrNull()
                if ((released != null && released < year - 1) || films >= Upcoming.RELEASES_A_DAY) continue
                films++
                pause()
                val releases = tmdb.releaseDates(title.ref.id) ?: break
                val release = Upcoming.filmRelease(releases, today, keys, offered)?.takeIf { Upcoming.soon(it.day, today) } ?: continue
                Upcoming.savedCard(title, at, release.service)?.let {
                    out += ComingCard(it, Coming(0, 0, release.day), noted = release.noted, listed = true)
                }
            }
        }
        return Upcoming.orderTheirs(out)
    }

    /**
     * Elegidas para ti, the carousel's reasons and the themed rows (ai/DailyAi; Kodyfin's daily AI pass), with
     * a Gemini key, once a day: the household's history (what they played, began, liked or saved, and what
     * Kodyfin rated, as the server says it now) and the library's films and series never played, the children's
     * libraries left out, a request at a time after a pause; then one request to Gemini, in its turn among the
     * recaps'. Neither Top 10's titles nor a saga's (Termina la saga offers the next), Recomendado para ti's, De tus
     * géneros' nor the carousel's picks are Elegidas para ti's. The reads are the day's ([readTaste]), shared with them. What the answer made shows [AiRows.KEEP_DAYS] days, so a day with none shows the last;
     * [AiRows.TRIES] tries a day at most, none after Google refuses the key or the day's quota is spent. The log
     * counts; it never names a title.
     */
    private suspend fun makeAi(context: Context, server: Server, today: Long, reads: TasteReads) {
        val recaps = VesperApp.of(context).recaps
        if (recaps.key() == null) return
        val record = withContext(Dispatchers.IO) { read(context, AiRows.FILE)?.let(AiRows::read) }
        val rowsDue = AiRows.due(record, today)
        val poolDue = withContext(Dispatchers.IO) { searchPool(context)?.day != today }
        if (!rowsDue && !poolDue) return
        val started = reads.started
        var requests = reads.requests
        suspend fun <T> ask(block: suspend () -> T): T {
            pause()
            requests++
            return withContext(Dispatchers.IO) { block() }
        }
        val history = reads.history
        val library = reads.library
        val kids = reads.kids
        if (poolDue) {
            // Buscar's AI row: the same reads, kept whole for any request (its file about 200 KB for 2,000 titles)
            val made = AskPool.of(today, history, library, kids, reads.watching)
            withContext(Dispatchers.IO) { write(context, POOL_FILE, AskPool.write(made)) }
            Out.i("daily: Buscar's AI pool, ${made.titles.size} titles (${made.kids.size} of the children's), " +
                "${made.history.size} of the history, ${made.watching.size} series under way")
        }
        if (!rowsDue) return
        val picks = ask { server.carouselPicks(today) }
        val skip = HashSet<UUID>(kids)
        skip += top10(context)
        sagas(context)?.let { skip += it.next + it.rest }
        // Recomendado para ti's and De tus géneros' titles are theirs (Kodyfin's order: those rows take before the AI's)
        discovery(context)?.let { skip += it.recommended + it.unwatched }
        val outside = withContext(Dispatchers.IO) {
            val rows = Outside.current(read(context, OUTSIDE_FILE)?.let(Outside::readRows), today)
            val (chosen, rentals) = CareerKeeper.mine(context)
            val putAside = PutAside.refs(context)
            Outside.kept(rows?.themes.orEmpty(), chosen.map { it.key }.toSet(), rentals).filter { it.ref !in putAside }
        }
        val year = LocalDate.now(ZoneId.systemDefault()).year
        val input = DailyAi.input(today, year, history, library.filter { it.id !in kids }, outside,
            picks.map { AiEntry.of(it) }, AiRows.avoid(record), skip)
        val counts = "${history.titles.size} titles in the history, ${input.candidates.size} candidates, " +
            "${input.more.size} more for the themes, ${input.picks.size} picks; $requests requests to the server in " +
            "${(SystemClock.uptimeMillis() - started) / 1000} s"
        if (!DailyAi.worthAsking(input)) {
            withContext(Dispatchers.IO) { write(context, AiRows.FILE, AiRows.write(AiRows.failed(record, today, final = true))) }
            Out.i("daily: the AI rows, nothing to ask ($counts)")
            return
        }
        pause()
        val answered = try {
            recaps.daily(DailyAi.TIMEOUT_MS) { client -> DailyAi.ask(client, input) }
        } catch (error: AiError) {
            val final = error.kind in AiRows.FINAL || (error.kind == AiKind.QUOTA && error.daily)
            withContext(Dispatchers.IO) { write(context, AiRows.FILE, AiRows.write(AiRows.failed(record, today, final))) }
            Out.i("daily: the AI rows, no answer (${error.kind}${error.status?.let { " $it" } ?: ""}${if (final) ", none more today" else ""}; $counts)")
            return
        } ?: return
        val (result, answer) = answered
        val next = if (result.empty) AiRows.failed(record, today, final = true)
            else AiRows.succeeded(record, AiMade(today, result.chosen, result.reasons, result.themes, result.tonight))
        withContext(Dispatchers.IO) { write(context, AiRows.FILE, AiRows.write(next)) }
        Out.i("daily: the AI rows, ${result.chosen.size} for Elegidas para ti, ${if (result.tonight != null) 1 else 0} for " +
            "Para esta noche, reasons for ${result.reasons.size} of the " +
            "carousel's ${input.picks.size}, ${result.themes.size} themed rows of " +
            "${result.themes.map { it.ids.size + it.cards.size }.joinToString("+")} titles ($counts); Gemini: " +
            "${answer.usage.prompt}+${answer.usage.output} tokens, ${answer.tries} tries, ${"%.1f".format(answer.seconds)} s")
    }

    /** Kodyfin's records as they came over (KodyfinImport): its ratings, the services' titles it put aside. */
    private fun kodyfin(context: Context, name: String): String? =
        KodyfinImport.kept(context, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    private suspend fun pause() {
        Quiet.await()
        delay(PAUSE_MS)
        Quiet.await()
    }

    private fun today(): Long = LocalDate.now(ZoneId.systemDefault()).toEpochDay()

    private fun read(context: Context, name: String): String? =
        File(context.filesDir, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    /** Whole or not at all: a new file takes the old one's place only once written. */
    private fun write(context: Context, name: String, text: String) {
        val target = File(context.filesDir, name)
        val incoming = File(context.filesDir, "$name.new")
        incoming.writeText(text)
        if (!incoming.renameTo(target)) {
            target.delete()
            incoming.renameTo(target)
        }
    }
}
