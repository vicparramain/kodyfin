package com.vesper.tv.jellyfin

import android.content.Context
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.daily.Discovery
import com.vesper.tv.daily.DiscoveryMade
import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.FinishSagas
import com.vesper.tv.daily.FinishedFilm
import com.vesper.tv.daily.Outside
import com.vesper.tv.daily.OutsideTitles
import com.vesper.tv.daily.SagaPicks
import com.vesper.tv.daily.Upcoming
import com.vesper.tv.daily.UpcomingList
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.tmdb.Sagas
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.withTimeoutOrNull
import com.vesper.tv.daily.Top10
import com.vesper.tv.dev.Config
import com.vesper.tv.ai.DailyAi
import com.vesper.tv.ai.Genres
import com.vesper.tv.ai.LibraryTitle
import com.vesper.tv.ai.RecapEpisode
import com.vesper.tv.ai.RecapItem
import com.vesper.tv.ai.Taste
import com.vesper.tv.ai.Themes
import com.vesper.tv.daily.AiRows
import com.vesper.tv.daily.AiShown
import com.vesper.tv.ai.SubtitleText
import com.vesper.tv.ai.TextTrack
import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.Segments
import com.vesper.tv.player.TrackInfo
import com.vesper.tv.player.TrackRules
import com.vesper.tv.player.chapterPicture
import com.vesper.tv.player.chaptersOf
import com.vesper.tv.services.MyListDates
import com.vesper.tv.services.Ratings
import com.vesper.tv.resumen.Resumen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.personApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.api.client.extensions.videoApi
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.PersonKind
import org.jellyfin.sdk.model.api.BaseItemPerson
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.SortOrder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/**
 * Jellyfin through the official SDK (1.9.4, the server's API 12.4.0): documented routes only, each
 * checked by native/tools/check_routes.py; reads, the playback reports ([report]) and the marks ([favourite],
 * [played], [likes]): every request goes through [Guard], which lets no other write reach the server.
 */
class Server(appContext: Context, val config: Config, http: OkHttpClient) {
    private val context: Context = appContext.applicationContext
    /** TMDb with the household's key, for the sagas; null without one. */
    private val tmdb: Tmdb? = config.tmdbKey?.let { Tmdb(http, it) }

    init {
        // The Spanish plots kept, read before the first rows ask for them
        SpanishPlots.start(context)
    }
    /**
     * For a subtitle file the recaps read: its first request has the server extract every text track of
     * the file, two minutes for a film (Kodyfin's FETCH_TIMEOUT).
     */
    private val patient: OkHttpClient = http.newBuilder().readTimeout(300, TimeUnit.SECONDS)
        .callTimeout(310, TimeUnit.SECONDS).build()

    private val jellyfin = createJellyfin {
        // Inside the builder a bare `context` is its own property: name the app's apart, or it stays null
        // and the SDK throws "An Android context is required" (the TV, 7 December 2026)
        context = appContext.applicationContext
        clientInfo = ClientInfo(name = config.client, version = config.version)
        deviceInfo = DeviceInfo(id = config.deviceId, name = config.device)
        val factory = OkHttpFactory(http)
        apiClientFactory = factory
        socketConnectionFactory = factory
    }

    val api: ApiClient = jellyfin.createApi(baseUrl = config.server, accessToken = config.token)

    /**
     * The writes' own client (the playback reports, the marks): a short timeout, so a write never waits long, and no
     * redirect, so a write goes to the configured server alone (the Guard sees only the first request).
     */
    private val writesApi: ApiClient by lazy {
        jellyfin.createApi(baseUrl = config.server, accessToken = config.token, httpClientOptions = HttpClientOptions(
            followRedirects = false, requestTimeout = REPORT_TIMEOUT, connectTimeout = REPORT_CONNECT, socketTimeout = REPORT_TIMEOUT))
    }

    /** One playback report (player/PlayReports.kt, jellyfin/PlayState.kt). Throws when the server does not take it. */
    suspend fun report(report: PlayReport) = PlayState.send(writesApi, report)

    /** Mi lista's heart, Me encanta's favourite ([Marks.favourite]). Throws when the server does not take it. */
    suspend fun favourite(id: UUID, on: Boolean) = Marks.favourite(writesApi, id, on)

    /** Marcar como vista, or taken back ([Marks.played]). Throws when the server does not take it. */
    suspend fun played(id: UUID, on: Boolean) = Marks.played(writesApi, id, on)

    /** A play brought from Trakt, at its date ([Marks.playedOn]; trakt/TraktKeeper.kt). Throws when the server does not take it. */
    suspend fun playedOn(id: UUID, at: Long) = Marks.playedOn(writesApi, id, at)

    /** Valorar's like (true), dislike (false) or none (null) ([Marks.likes]). Throws when the server does not take it. */
    suspend fun likes(id: UUID, likes: Boolean?) = Marks.likes(writesApi, id, likes)

    /** The header Media3 sends with a stream (the token stays out of every address). */
    val authorization: String
        get() = AuthorizationHeaderBuilder.buildHeader(config.client, config.version, config.deviceId, config.device,
            config.token)

    @Volatile
    private var userId: UUID? = null

    suspend fun userId(): UUID = userId ?: api.userApi.getCurrentUser().content.id.also { userId = it }

    /**
     * The titles of the libraries switched off in Ajustes › Inicio, as now ([LibraryMembers]): every listing below leaves
     * them out, so such a library is nowhere in Vesper. [Hidden.NONE] while every library is on.
     */
    private fun off(): Hidden = LibraryMembers.hidden(context)

    /** These items but those of a library switched off (an episode or a season by its series). */
    private fun List<BaseItemDto>.shown(off: Hidden): List<BaseItemDto> =
        if (off.none) this else filterNot { off.hides(it.id, it.seriesId) }

    /** A daily list's ids as the household sees them: each title's copy in a library on, or none ([Hidden.visible]). */
    private fun List<UUID>.visible(off: Hidden): List<UUID> =
        if (off.none) this else DailyKeeper.index(context).let { index -> mapNotNull { off.visible(it, index) }.distinct() }

    /**
     * The server's libraries of films and series in its order (/UserViews): Bibliotecas' tiles and rows and Ajustes'
     * switches. Kept on the device, so both show them before asking again.
     */
    suspend fun libraries(): List<Library> = api.userViewApi.getUserViews(userId = userId()).content.items
        .filter { it.collectionType == CollectionType.MOVIES || it.collectionType == CollectionType.TVSHOWS }
        .map { Library(it.id, it.name.orEmpty(), series = it.collectionType == CollectionType.TVSHOWS) }
        .also { LibraryPrefs.keep(context, it) }

    /**
     * A library's tile and row (Bibliotecas, then a row per library), in one request as Inicio asks for it, near the
     * focus or a few seconds after it shows: its newest titles (a series by its newest episode), one card per title, how
     * many it holds (Jellyfin's count of the library's films or series), its newest backdrop and names.
     */
    suspend fun libraryShelf(library: Library): LibraryShelf {
        val off = off()
        val answer = api.libraryApi.getItems(
            userId = userId(), parentId = library.id, includeItemTypes = listOf(if (library.series) BaseItemKind.SERIES else BaseItemKind.MOVIE),
            recursive = true,
            sortBy = listOf(if (library.series) ItemSortBy.DATE_LAST_CONTENT_ADDED else ItemSortBy.DATE_CREATED, ItemSortBy.SORT_NAME),
            sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING), limit = LIBRARY_FETCH,
            fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.CHILD_COUNT, ItemFields.DATE_CREATED,
                ItemFields.DATE_LAST_MEDIA_ADDED),
            enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB, ImageType.LOGO), imageTypeLimit = 1,
            enableUserData = true, enableTotalRecordCount = true,
        ).content
        val items = answer.items.shown(off)
        val titles = items.map { title(it) }.oneEach(tmdbKeys()).take(LIBRARY_ROW)
        val pictured = items.firstOrNull { !it.backdropImageTags.isNullOrEmpty() }
        return LibraryShelf(titles, answer.totalRecordCount, pictured?.let { backdrop(it, TILE_W, TILE_H) },
            pictured?.let { backdrop(it) }, titles.take(Discovery.LATEST).map { it.name })
    }

    /** Titles' names and their backdrops' tags by ids, in one request: Explorar por género's tiles (the daily pass). */
    suspend fun tileFacts(ids: List<UUID>): Map<UUID, Pair<String, String?>> {
        if (ids.isEmpty()) return emptyMap()
        return api.libraryApi.getItems(userId = userId(), ids = ids, enableImageTypes = listOf(ImageType.BACKDROP), imageTypeLimit = 1,
            enableUserData = false, enableTotalRecordCount = false).content.items
            .associate { it.id to (it.name.orEmpty() to it.backdropImageTags?.firstOrNull()) }
    }

    /**
     * Inicio: the carousel's picks of the day and the rows, asked at once, in Inicio's own order (the household's comes
     * after). Seguir viendo puts what is in progress first, by when it was last played, then the next episodes of series
     * not already in it. Top 10, Porque viste, Recomendado para ti, De tus géneros and Termina la saga take the day's
     * titles of the household's services ([outside]) after their own (Outside.mix). Elegidas para ti and the themed rows
     * are the day's AI pass's ([ai]), as the carousel's reasons; Recomendado para ti, De tus géneros and Explorar por
     * género the day's discovery ([discovery]): their titles as they are now, those begun or rated since left out, in one
     * request by their ids. Ahora en directo, Seguir escuchando and jugando and a row for each library ([libraries]) hold
     * their places and are filled by Inicio near the focus or a few seconds after it shows; Bibliotecas' tiles show their
     * names at once. The rows [hidden] in Ajustes › Inicio (their keys) ask for nothing, and nothing of a library switched
     * off shows anywhere ([off]).
     */
    suspend fun inicio(titles: RowTitles, top10: List<UUID> = emptyList(), sagas: SagaPicks? = null,
                       upcoming: UpcomingList? = null, outside: OutsideTitles? = null,
                       hidden: Set<String> = emptySet(), ai: AiShown? = null, discovery: DiscoveryMade? = null,
                       libraries: List<Library> = emptyList(), upcomingTheirs: List<Title> = emptyList()): InicioData = coroutineScope {
        val user = userId()
        val off = off()
        val images = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB, ImageType.LOGO)
        val fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES)
        val resume = async {
            api.libraryApi.getResumeItems(
                userId = user, limit = 20, mediaTypes = listOf(MediaType.VIDEO), fields = fields,
                enableImageTypes = images, imageTypeLimit = 1, enableUserData = true,
            ).content.items.shown(off)
        }
        val nextUp = async {
            api.showApi.getNextUp(
                userId = user, limit = 20, fields = fields + ItemFields.DATE_CREATED, enableImageTypes = images, imageTypeLimit = 1,
                enableUserData = true,
            ).content.items.shown(off)
        }
        // The episodes watched last, which date Seguir viendo's next episodes by their series' last play (Kodyfin's rule 2:
        // the server takes about as long for any limit); none on a failure, the next episodes then after the dated cards
        val watchedLast = async {
            runCatching {
                api.libraryApi.getItems(
                    userId = user, includeItemTypes = listOf(BaseItemKind.EPISODE), recursive = true, isPlayed = true,
                    sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING), limit = WATCHED_LAST,
                    enableImages = false, enableUserData = true, enableTotalRecordCount = false,
                ).content.items
            }.getOrDefault(emptyList())
        }
        val movies = if ("movies" in hidden) null else async {
            api.libraryApi.getLatestMedia(
                userId = user, includeItemTypes = listOf(BaseItemKind.MOVIE), limit = 30, fields = fields + ItemFields.DATE_CREATED,
                enableImageTypes = images, imageTypeLimit = 1,
            ).content.shown(off)
        }
        val series = if ("series" in hidden) null else async {
            api.libraryApi.getItems(
                userId = user, includeItemTypes = listOf(BaseItemKind.SERIES), recursive = true,
                sortBy = listOf(ItemSortBy.DATE_LAST_CONTENT_ADDED), sortOrder = listOf(SortOrder.DESCENDING),
                limit = 30, fields = fields + ItemFields.DATE_CREATED + ItemFields.DATE_LAST_MEDIA_ADDED, enableImageTypes = images,
                imageTypeLimit = 1,
                enableTotalRecordCount = false,
            ).content.items.shown(off)
        }
        val candidates = async { pickCandidates(user).shown(off) }
        val day = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
        // Elegidas para ti and the themed rows (DailyKeeper's AI pass), Recomendado para ti and De tus géneros (the day's
        // discovery): their titles as they are now, in one request by their ids, each title's copy in a library on
        val chosenIds = if (ai == null || AiRows.CHOSEN_KEY in hidden) emptyList() else ai.chosen.map { it.first }.visible(off)
        val themes = if (ai == null || AiRows.THEMED_KEY in hidden) emptyList()
            else ai.themes.map { it.copy(ids = it.ids.visible(off)) }
        val recommendedIds = if (discovery == null || InicioRows.RECOMMENDED in hidden) emptyList() else discovery.recommended.visible(off)
        val unwatchedIds = if (discovery == null || InicioRows.UNWATCHED in hidden) emptyList() else discovery.unwatched.visible(off)
        // Para esta noche: the day's proposal, which Inicio puts first in the carousel in the evening
        val tonightId = ai?.tonight?.first?.let { listOf(it).visible(off).firstOrNull() }
        val byIds = (chosenIds + listOfNotNull(tonightId) + themes.flatMap { it.ids } + recommendedIds + unwatchedIds).distinct()
        val suggested = if (byIds.isEmpty()) null else async {
            runCatching {
                byIds.chunked(AiRows.IDS_A_REQUEST).flatMap { chunk ->
                    api.libraryApi.getItems(userId = user, ids = chunk, fields = fields + ItemFields.CHILD_COUNT,
                        enableImageTypes = images, imageTypeLimit = 1, enableUserData = true, enableTotalRecordCount = false,
                    ).content.items
                }.shown(off).associateBy { it.id }
            }.getOrNull()
        }
        // A saga's films come in order: Porque viste offers none of them, Termina la saga the next; nor Elegidas para ti's
        val sagaFilms = sagas?.let { it.next.toSet() + it.rest }.orEmpty()
        val because = if ("because" in hidden) null else async {
            runCatching { because(user, day, skip = sagaFilms + chosenIds + listOfNotNull(tonightId), off = off) }.getOrNull()
        }
        // Termina la saga: the day's next films (DailyKeeper) as they are now, those begun or finished since left out
        val sagaNext = sagas?.next.orEmpty().visible(off)
        val finishing = if (sagaNext.isEmpty() || "saga" in hidden) null else async {
            runCatching {
                val found = api.libraryApi.getItems(userId = user, ids = sagaNext, fields = fields,
                    enableImageTypes = images, imageTypeLimit = 1, enableUserData = true, enableTotalRecordCount = false,
                ).content.items.shown(off).associateBy { it.id }
                val next = sagaNext.mapNotNull { found[it] }.filter { !begun(it) }.take(FinishSagas.SHOWN).map { title(it) }
                Outside.mix(next, outside?.saga.orEmpty(), FinishSagas.SHOWN, ranked = false, tmdbOf = tmdbKeys())
            }.getOrNull()
        }
        // Próximamente: the day's followed series (DailyKeeper) as they are now, each with what comes; then, Jellyfin first,
        // the household's services' cards (DailyKeeper.upcomingTheirs)
        val followed = upcoming?.series.orEmpty().mapNotNull { (id, next) -> off.visible(id, DailyKeeper.index(context))?.let { it to next } }
        val coming = if ((followed.isEmpty() && upcomingTheirs.isEmpty()) || "upcoming" in hidden) null else async {
            runCatching {
                val found = if (followed.isEmpty()) emptyMap() else api.libraryApi.getItems(userId = user, ids = followed.map { it.first },
                    fields = fields + ItemFields.CHILD_COUNT, enableImageTypes = images, imageTypeLimit = 1, enableUserData = true,
                    enableTotalRecordCount = false,
                ).content.items.shown(off).associateBy { it.id }
                (followed.mapNotNull { (id, next) -> found[id]?.let { title(it).copy(coming = next) } } + upcomingTheirs).take(Upcoming.SHOWN)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        // Top 10 de la semana: the day's ranking (DailyKeeper), its titles as they are now, those finished since left out
        val top = top10.visible(off)
        val ranked = if (top.isEmpty() || "top10" in hidden) null else async {
            runCatching {
                val found = api.libraryApi.getItems(userId = user, ids = top, fields = fields + ItemFields.CHILD_COUNT,
                    enableImageTypes = images, imageTypeLimit = 1, enableUserData = true, enableTotalRecordCount = false,
                ).content.items.shown(off).associateBy { it.id }
                top.mapNotNull { found[it] }.filter { it.userData?.played != true }.take(Top10.SHOWN).map { title(it) }
            }.getOrNull()?.takeIf { it.size >= Top10.FEWEST }
        }
        val chosen = dailyPicks(candidates.await().map { title(it) }, day)
        // The picks' video streams, for their 4K and HDR badges: asked for the eight alone, and Para esta noche's
        val streams = runCatching {
            api.libraryApi.getItems(userId = user, ids = (chosen.map { it.id } + listOfNotNull(tonightId)).distinct(),
                fields = listOf(ItemFields.MEDIA_STREAMS),
                enableImages = false, enableTotalRecordCount = false).content.items.associateBy { it.id }
        }.getOrDefault(emptyMap())
        val picks = chosen.map { pick -> streams[pick.id]?.let { pick.copy(badges = badges(it)) } ?: pick }
            .map { pick -> ai?.reasons?.get(pick.id)?.let { pick.copy(reason = it) } ?: pick }
        // The AI rows' titles neither begun nor rated since, none of today's picks
        val found = suggested?.await()
        val keys = tmdbKeys()
        // Para esta noche as it is now: neither begun nor rated since, and with a backdrop for the carousel's hero
        // (its copy in a library on, as the AI rows' titles)
        val tonight = tonightId?.let { found?.get(it) }?.takeIf { !begun(it) && it.userData?.likes == null }?.let { item ->
            title(item).let { made -> streams[item.id]?.let { made.copy(badges = badges(it)) } ?: made }.copy(reason = ai?.tonight?.second)
        }?.takeIf { it.backdrop != null }
        fun stillSuggested(ids: List<UUID>): List<Title> {
            val seen = OneEach(keys).apply { picks.forEach { add(it) } }
            return ids.mapNotNull { found?.get(it) }
                .filter { !begun(it) && it.userData?.likes == null }.map { title(it) }
                .filter { seen.add(it) }
        }
        val reasons = ai?.chosen?.toMap().orEmpty()
        val elegidas = stillSuggested(chosenIds).map { it.copy(reason = reasons[it.id]) }.take(DailyAi.CHOSEN)
        val themed = themes.mapIndexed { n, theme ->
            Row(AiRows.themedKey(n), theme.name, RowShape.POSTER,
                Outside.mix(stillSuggested(theme.ids), theme.outside, Themes.MOST, ranked = false, tmdbOf = keys), note = titles.aiNote,
                spark = true)
        }

        val started = resume.await().sortedByDescending { it.userData?.lastPlayedDate }
        val startedSeries = started.mapNotNull { it.seriesId }.toSet()
        val next = nextUp.await().filter { it.seriesId !in startedSeries }
        // Seguir viendo by the last activity, in progress or next alike (Kodyfin's rules 2 and 3): what is in progress by its
        // last play, a next episode by its series' last play among the episodes watched last, or by its arrival after it
        val lastPlays = HashMap<UUID, Long>()
        watchedLast.await().forEach { episode ->
            val series = episode.seriesId ?: return@forEach
            val at = episode.userData?.lastPlayedDate?.let(::epochOf) ?: return@forEach
            if (at > (lastPlays[series] ?: Long.MIN_VALUE)) lastPlays[series] = at
        }
        val continuing = ContinueOrder.byActivity(
            started.map { title(it, landscape = true).copy(activity = it.userData?.lastPlayedDate?.let(::epochOf)) } +
                next.map { episode ->
                    title(episode, landscape = true).copy(activity = ContinueOrder.nextActivity(
                        episode.seriesId?.let { lastPlays[it] }, episode.dateCreated?.let(::epochOf)))
                }).take(ContinueOrder.MOST)
        val topRow = ranked?.await()?.let {
            Row("top10", titles.top10, RowShape.POSTER, Outside.mix(it, outside?.top10.orEmpty(), Top10.SHOWN, ranked = true, tmdbOf = keys),
                note = titles.top10Note, ranked = true)
        }
        val becauseRow = because?.await()?.let { (source, like) ->
            Row("because", titles.because.format(source.name), RowShape.POSTER,
                Outside.mix(like, outside?.because?.get(source.id).orEmpty(), Because.LIMIT, ranked = false, tmdbOf = keys))
        }
        val moviesRow = movies?.let { latest -> Row("movies", titles.newMovies, RowShape.POSTER, latest.await().map { title(it) }.oneEach(keys)) }
        val seriesRow = series?.let { latest -> Row("series", titles.newEpisodes, RowShape.POSTER, latest.await().map { title(it) }.oneEach(keys)) }
        // Recomendado para ti and De tus géneros: one place for each suggestion (Kodyfin's order: Top 10, Porque viste,
        // then these), none of today's picks nor of what the new films and series show (Kodyfin's rule), each title once
        val shownBefore = OneEach(keys).apply {
            (picks + listOfNotNull(tonight) + topRow?.titles.orEmpty() + becauseRow?.titles.orEmpty() + moviesRow?.titles.orEmpty() +
                seriesRow?.titles.orEmpty()).forEach { add(it) }
        }
        fun daily(key: String, name: String, ids: List<UUID>, theirs: List<Title>): Row? {
            val mine = ids.mapNotNull { found?.get(it) }.filter { !begun(it) && it.userData?.likes == null }.map { title(it) }
                .filter { shownBefore.add(it) }.take(Discovery.SHOWN)
            if (mine.size < Discovery.FEWEST) return null
            return Row(key, name, RowShape.POSTER, Outside.mix(mine, theirs, Discovery.SHOWN, ranked = false, tmdbOf = keys))
        }
        val recommendedRow = daily(InicioRows.RECOMMENDED, titles.recommended, recommendedIds, outside?.recommended.orEmpty())
        val unwatchedRow = daily(InicioRows.UNWATCHED, titles.unwatched, unwatchedIds, outside?.unwatched.orEmpty())
        // Explorar por género: the day's tiles, each counted as the library is now (a library switched off leaves at once)
        val genresRow = if (discovery == null || InicioRows.GENRES in hidden) null else genreTiles(discovery, off)
            ?.let { Row(InicioRows.GENRES, titles.genres, RowShape.TILE, it) }
        // Bibliotecas: a tile per library on, its name at once and its count and picture as Inicio asks for it
        val switchedOff = LibraryPrefs.off(context)
        val tiled = if (Libraries.TILES_KEY in hidden) emptyList() else Libraries.tiles(libraries, switchedOff)
        val rowed = if (Libraries.ROWS_KEY in hidden) emptyList() else Libraries.rows(libraries, switchedOff)
        val rows = listOf(
            Row(InicioRows.CONTINUE, titles.resume, RowShape.LANDSCAPE, continuing),
            // Recomendado en YouTube: YouTube's recommended channel on the TV, which Inicio fills itself (TvRows)
            pendingRow(InicioRows.YOUTUBE, titles.youtube, hidden),
            topRow,
            Row(AiRows.CHOSEN_KEY, titles.chosen, RowShape.POSTER, elegidas, note = titles.aiNote, spark = true),
            becauseRow,
            themed.getOrNull(0),
            pendingRow(InicioRows.LIVE, titles.live, hidden, note = titles.liveNote),
            recommendedRow,
            moviesRow,
            seriesRow,
            pendingRow(InicioRows.LISTENING, titles.listening, hidden, shape = RowShape.COVER),
            themed.getOrNull(1),
            genresRow,
            unwatchedRow,
            coming?.await()?.let { Row("upcoming", titles.upcoming, RowShape.POSTER, it, note = titles.upcomingNote,
                caption = titles.upcomingCaption) },
            pendingRow(InicioRows.GAMES, titles.games, hidden),
            themed.getOrNull(2),
            finishing?.await()?.let { Row("saga", titles.finishSaga, RowShape.POSTER, it) },
            tiled.takeIf { it.isNotEmpty() }?.let { Row(Libraries.TILES_KEY, titles.libraries, RowShape.TILE, it.map(::libraryTile)) },
        // Seguir viendo stays even with nothing of Jellyfin's in progress: the household's services' cards may fill it
        // (TvRows), and Inicio leaves out a row still empty as it shows the rows (shownRows)
        ).filterNotNull().filter { it.titles.isNotEmpty() || it.pending || it.key == InicioRows.CONTINUE } +
            rowed.map { Row(Libraries.rowKey(it.id), it.shown, RowShape.POSTER, emptyList(), pending = true) }
        // One place for each suggestion: the AI rows leave out what Top 10 and Porque viste show
        InicioData(picks, AiRows.withoutShown(rows, keys), libraries = (tiled + rowed).distinct(), tonight = tonight)
    }

    /**
     * A row Inicio fills itself (Ahora en directo, Seguir escuchando and jugando): its place, unless hidden in Ajustes; its
     * cards landscape, Seguir escuchando's square covers.
     */
    private fun pendingRow(key: String, name: String, hidden: Set<String>, note: String? = null,
                           shape: RowShape = RowShape.LANDSCAPE): Row? =
        if (key in hidden) null else Row(key, name, shape, emptyList(), note = note, pending = true)

    /** A library's tile before its request came: its name, the grid OK opens. */
    private fun libraryTile(library: Library): Title = Title(id = library.id, kind = Kind.OTHER, name = library.shown,
        special = TileMark(Shelf.Library(library.id, library.shown, library.series)))

    /**
     * Explorar por género's tiles as the library is now: the day's (Discovery), each counted again from the index, one per
     * title, none of a library switched off; a tile left under [Discovery.TILE_MINIMUM] goes, and its backdrop is the first
     * of its titles still on. None before the index or the day's discovery.
     */
    private fun genreTiles(discovery: DiscoveryMade, off: Hidden): List<Title>? {
        val index = DailyKeeper.index(context)?.takeIf { it.detailed } ?: return null
        val counts = Discovery.counts(index, off) { off.hides(it) }
        return discovery.tiles.mapNotNull { tile ->
            val (films, series) = counts[tile.name] ?: (0 to 0)
            if (films + series < Discovery.TILE_MINIMUM) return@mapNotNull null
            val art = tile.backdrops.firstOrNull { !off.hides(it.first) }
            Title(id = UUID.nameUUIDFromBytes("genre:${tile.name}".toByteArray()), kind = Kind.OTHER, name = tile.name,
                backdrop = art?.let { imageUrl(it.first, ImageType.BACKDROP, it.second, 1920, 1080) },
                art = art?.let { imageUrl(it.first, ImageType.BACKDROP, it.second, TILE_W, TILE_H) },
                special = TileMark(Shelf.Genre(tile.name), films, series, tile.latest.filter { !off.hides(it.first) }.map { it.second }))
        }.takeIf { it.isNotEmpty() }
    }

    /**
     * Porque viste «…»: the titles watched lately (films, and the series of episodes), today's source among
     * them ([Because.sources]) and Jellyfin's titles like it, those not begun. A source with too few gives way
     * to the next. Null when nothing was watched or no source gives a row.
     */
    private suspend fun because(user: UUID, day: Long, skip: Set<UUID>, off: Hidden): Pair<Watched, List<Title>>? {
        for (source in becauseSources(user, day)) {
            val similar = api.libraryApi.getSimilarItems(itemId = source.id, userId = user, limit = SIMILAR_LIMIT,
                fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.CHILD_COUNT)).content.items.shown(off)
            val begun = similar.filter { begun(it) }.map { it.id }.toSet()
            // Another copy of the source (a 4K beside the HD) is the source too
            val copies = DailyKeeper.index(context)?.copies(source.id).orEmpty()
            val shown = Because.suggestions(source, similar.map { title(it) }, begun + skip + copies, tmdbKeys())
            if (shown.size >= Because.FEWEST) return source to shown
        }
        return null
    }

    /**
     * Porque viste's sources today, in the order Inicio tries them (Because.sources, [Because.TRIES] at most):
     * the titles watched lately, films and the series of episodes. One request; the daily work asks it to find
     * the services' titles for each.
     */
    suspend fun becauseSources(day: Long): List<Watched> = becauseSources(userId(), day)

    private suspend fun becauseSources(user: UUID, day: Long): List<Watched> {
        val played = api.libraryApi.getItems(
            userId = user, includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.EPISODE), recursive = true,
            isPlayed = true, sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING),
            limit = PLAYED_LIMIT, enableImages = false, enableUserData = false, enableTotalRecordCount = false,
        ).content.items
        val watched = played.mapNotNull { item ->
            if (item.type == BaseItemKind.EPISODE) item.seriesId?.let { Watched(it, item.seriesName.orEmpty()) }
            else Watched(item.id, item.name.orEmpty())
        }.filter { it.name.isNotBlank() }
        return Because.sources(watched, day).take(Because.TRIES)
    }

    /**
     * The series the household follows (Próximamente; Kodyfin's): those of the episodes played or begun in
     * the last [days] days, the latest first, then Mi lista's. Three requests at once.
     */
    suspend fun followedSeries(days: Long): List<UUID> = coroutineScope {
        val user = userId()
        val since = LocalDateTime.now().minusDays(days)
        val played = async {
            api.libraryApi.getItems(
                userId = user, includeItemTypes = listOf(BaseItemKind.EPISODE), recursive = true, isPlayed = true,
                sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING), limit = FOLLOW_PLAYED_LIMIT,
                enableImages = false, enableUserData = true, enableTotalRecordCount = false,
            ).content.items
        }
        val begun = async {
            api.libraryApi.getResumeItems(userId = user, limit = 20, mediaTypes = listOf(MediaType.VIDEO), enableUserData = true)
                .content.items
        }
        val listed = async {
            api.libraryApi.getItems(
                userId = user, includeItemTypes = listOf(BaseItemKind.SERIES), recursive = true, isFavorite = true,
                enableImages = false, enableUserData = false, enableTotalRecordCount = false,
            ).content.items
        }
        val lately = (begun.await() + played.await())
            .filter { it.type == BaseItemKind.EPISODE && it.userData?.lastPlayedDate?.isAfter(since) == true }
            .sortedByDescending { it.userData?.lastPlayedDate }
            .mapNotNull { it.seriesId }
        (lately + listed.await().map { it.id }).distinct()
    }

    /**
     * A page of the library's films or series for the daily index (DailyKeeper), each item with its TMDb id when
     * Jellyfin knows one, its genres, community rating and the day it came (a series: its newest episode's), for
     * Explorar por género; with [since], only those the server saved after it. Fewer than [limit]: the last.
     */
    suspend fun indexPage(kind: Kind, start: Int, limit: Int, since: LocalDateTime? = null): List<Pair<UUID, IndexEntry>> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(itemKind(kind)), recursive = true, minDateLastSaved = since,
            sortBy = listOf(ItemSortBy.SORT_NAME),
            fields = listOf(ItemFields.PROVIDER_IDS, ItemFields.GENRES, ItemFields.DATE_CREATED, ItemFields.DATE_LAST_MEDIA_ADDED),
            enableImages = false, enableUserData = false, startIndex = start, limit = limit, enableTotalRecordCount = false,
        ).content.items.map { item ->
            val added = (if (kind == Kind.SERIES) item.dateLastMediaAdded else null) ?: item.dateCreated
            item.id to IndexEntry(kind, ServerIndex.tmdbOf(item.providerIds?.get("Tmdb")), Genres.distinct(item.genres),
                item.communityRating?.takeIf { it > 0f }, added?.toLocalDate()?.toEpochDay()?.toInt() ?: 0)
        }

    /**
     * The films the household finished, the latest first, with their TMDb ids and the collection the server
     * names for each when it can be trusted (Termina la saga, DailyKeeper).
     */
    suspend fun finishedFilms(limit: Int): List<FinishedFilm> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(BaseItemKind.MOVIE), recursive = true, isPlayed = true,
            sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING), limit = limit,
            fields = listOf(ItemFields.PROVIDER_IDS), enableImages = false, enableUserData = false, enableTotalRecordCount = false,
        ).content.items.mapNotNull { item ->
            ServerIndex.tmdbOf(item.providerIds?.get("Tmdb"))?.let { FinishedFilm(it, Sagas.ownCollection(item.providerIds)) }
        }

    /** How many films or series the library holds, as the index compares its own count with it. */
    suspend fun countOf(kind: Kind): Int =
        api.libraryApi.getItems(userId = userId(), includeItemTypes = listOf(itemKind(kind)), recursive = true, limit = 0,
            enableImages = false, enableUserData = false, enableTotalRecordCount = true).content.totalRecordCount

    private fun itemKind(kind: Kind) = if (kind == Kind.SERIES) BaseItemKind.SERIES else BaseItemKind.MOVIE

    /** Which of [ids] the household has finished (a series: every episode played). */
    suspend fun finishedAmong(ids: List<UUID>): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        return api.libraryApi.getItems(userId = userId(), ids = ids, enableImages = false, enableUserData = true,
            enableTotalRecordCount = false).content.items.filter { it.userData?.played == true }.map { it.id }.toSet()
    }

    /** Watched, or started: a film or episode part played, a series with an episode played. */
    private fun begun(item: BaseItemDto): Boolean {
        val data = item.userData ?: return false
        return data.played || data.playbackPositionTicks > 0 || (data.playedPercentage ?: 0.0) > 0.0
    }

    /** The carousel's candidates: the newest films and series not played, well rated, with their pictures. */
    private suspend fun pickCandidates(user: UUID): List<BaseItemDto> =
        api.libraryApi.getItems(
            userId = user, includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), recursive = true,
            isPlayed = false, minCommunityRating = 6.5, sortBy = listOf(ItemSortBy.DATE_CREATED),
            sortOrder = listOf(SortOrder.DESCENDING), limit = 80,
            fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.CHILD_COUNT),
            enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB, ImageType.LOGO), imageTypeLimit = 1,
            enableTotalRecordCount = false,
        ).content.items

    // ----- the AI rows' daily pass (DailyKeeper, ai/DailyAi): reads, no pictures --------------------------

    /**
     * What the household played of a [kind] (films, or episodes for their series), the latest first, [limit]
     * at most: the AI rows' history.
     */
    suspend fun aiPlayed(kind: Kind, limit: Int): List<LibraryTitle> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(if (kind == Kind.EPISODE) BaseItemKind.EPISODE else itemKind(kind)),
            recursive = true, isPlayed = true, sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING),
            limit = limit, fields = listOf(ItemFields.GENRES), enableImages = false, enableUserData = true,
            enableTotalRecordCount = false,
        ).content.items.map(::libraryTitle)

    /** The films and episodes begun, as Seguir viendo has them: the AI rows' history. */
    suspend fun aiInProgress(): List<LibraryTitle> =
        api.libraryApi.getResumeItems(userId = userId(), limit = AI_RESUME_LIMIT, mediaTypes = listOf(MediaType.VIDEO),
            fields = listOf(ItemFields.GENRES), enableImages = false, enableUserData = true,
        ).content.items.map(::libraryTitle)

    /**
     * The films and series the household liked (Me gusta, Me encanta: Jellyfin's Likes) or, with [favourites],
     * saved in Mi lista, the latest played first, [limit] at most. Jellyfin cannot list what was disliked (its
     * Dislikes filter returns every title not liked): a dislike comes with a title's own data.
     */
    suspend fun aiRated(favourites: Boolean, limit: Int): List<LibraryTitle> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), recursive = true,
            filters = if (favourites) emptyList() else listOf(ItemFilter.LIKES), isFavorite = if (favourites) true else null,
            sortBy = listOf(ItemSortBy.DATE_PLAYED, ItemSortBy.SORT_NAME), sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING),
            limit = limit, fields = listOf(ItemFields.GENRES), enableImages = false, enableUserData = true,
            enableTotalRecordCount = false,
        ).content.items.map(::libraryTitle)

    /** Films and series by their ids (the episodes' series, the titles Kodyfin rated), with how much of a series is played. */
    suspend fun aiTitles(ids: List<UUID>): List<LibraryTitle> {
        if (ids.isEmpty()) return emptyList()
        return api.libraryApi.getItems(userId = userId(), ids = ids,
            fields = listOf(ItemFields.GENRES, ItemFields.RECURSIVE_ITEM_COUNT), enableImages = false, enableUserData = true,
            enableTotalRecordCount = false).content.items.map(::libraryTitle)
    }

    /**
     * A page of the library's films and series never played, rated [Taste.MIN_RATING] or more, the best rated
     * first: the AI rows' candidates.
     */
    suspend fun aiUnplayed(start: Int, limit: Int): List<LibraryTitle> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), recursive = true,
            isPlayed = false, minCommunityRating = Taste.MIN_RATING.toDouble(),
            sortBy = listOf(ItemSortBy.COMMUNITY_RATING, ItemSortBy.SORT_NAME),
            sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING), startIndex = start, limit = limit,
            fields = listOf(ItemFields.GENRES), enableImages = false, enableUserData = true, enableTotalRecordCount = false,
        ).content.items.shown(off()).map(::libraryTitle)

    /** The children's libraries (their names say so: Infantil, Niños, Kids), whose titles are no one's AI picks. */
    suspend fun kidsLibraries(): List<UUID> =
        api.userViewApi.getUserViews(userId = userId()).content.items.filter { AiRows.kids(it.name) }.map { it.id }

    /** A page of the ids of a library's films and series. */
    suspend fun libraryIds(library: UUID, start: Int, limit: Int): List<UUID> =
        api.libraryApi.getItems(
            userId = userId(), parentId = library, includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
            recursive = true, sortBy = listOf(ItemSortBy.SORT_NAME), startIndex = start, limit = limit, enableImages = false,
            enableUserData = false, enableTotalRecordCount = false,
        ).content.items.map { it.id }

    // ----- Tu resumen's daily pass (resumen/ResumenKeeper.kt): reads, no pictures ---------------------------

    /**
     * A page of the films, or the episodes, the household played whose data changed since [since] (UTC), the latest
     * played first: each one's last play, the summaries' plays besides the log's.
     */
    suspend fun resumenPlayed(episodes: Boolean, since: LocalDateTime, start: Int, limit: Int): List<Resumen.Watched> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(if (episodes) BaseItemKind.EPISODE else BaseItemKind.MOVIE), recursive = true,
            isPlayed = true, minDateLastSavedForUser = since, sortBy = listOf(ItemSortBy.DATE_PLAYED, ItemSortBy.SORT_NAME),
            sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING), startIndex = start, limit = limit,
            fields = listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS), enableImages = false, enableUserData = true,
            enableTotalRecordCount = false,
        ).content.items.mapNotNull(::watched)

    /** The films and episodes begun, as Seguir viendo has them, each at its position. */
    suspend fun resumenInProgress(): List<Resumen.Watched> =
        api.libraryApi.getResumeItems(userId = userId(), limit = RESUMEN_RESUME_LIMIT, mediaTypes = listOf(MediaType.VIDEO),
            fields = listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS), enableImages = false, enableUserData = true,
        ).content.items.mapNotNull(::watched)

    /** Films and episodes by their ids: the play log's. */
    suspend fun resumenItems(ids: List<UUID>): List<Resumen.Watched> {
        if (ids.isEmpty()) return emptyList()
        return api.libraryApi.getItems(userId = userId(), ids = ids, fields = listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS),
            enableImages = false, enableUserData = true, enableTotalRecordCount = false).content.items.mapNotNull(::watched)
    }

    /** Series by their ids: the episodes' played. */
    suspend fun resumenShows(ids: List<UUID>): List<Resumen.Show> {
        if (ids.isEmpty()) return emptyList()
        return api.libraryApi.getItems(userId = userId(), ids = ids, fields = listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS),
            enableImages = false, enableUserData = true, enableTotalRecordCount = false).content.items.map { item ->
            Resumen.Show(item.id, item.name.orEmpty(), item.productionYear, item.genres.orEmpty(), tmdbOf(item),
                item.userData?.isFavorite == true, likesOf(item), item.communityRating?.toDouble() ?: 0.0)
        }
    }

    /** The libraries named Anime (their words, as the rail's Anime): their titles are anime in Tu resumen. */
    suspend fun animeLibraries(): List<UUID> {
        val words = Shelves.LIBRARY_WORDS.getValue(Shelf.ANIME)
        return api.userViewApi.getUserViews(userId = userId()).content.items.filter { view ->
            view.name.orEmpty().lowercase().split(Regex("[^\\p{L}]+")).any { it in words }
        }.map { it.id }
    }

    private fun tmdbOf(item: BaseItemDto): String? = item.providerIds?.get("Tmdb")?.trim()?.takeIf { it.isNotEmpty() }

    private fun likesOf(item: BaseItemDto): Boolean? = item.userData?.let { data -> data.likes ?: data.rating?.let { it >= LIKE_FROM } }

    private fun watched(item: BaseItemDto): Resumen.Watched? {
        val episode = when (item.type) {
            BaseItemKind.MOVIE -> false
            BaseItemKind.EPISODE -> true
            else -> return null
        }
        val data = item.userData
        return Resumen.Watched(
            id = item.id, episode = episode, name = item.name.orEmpty(), year = item.productionYear, genres = item.genres.orEmpty(),
            runtime = (item.runTimeTicks ?: 0L) / 600_000_000.0, tmdb = if (episode) null else tmdbOf(item),
            seriesId = item.seriesId, seriesName = item.seriesName, season = item.parentIndexNumber, number = item.indexNumber,
            played = data?.played == true, lastPlayed = data?.lastPlayedDate?.let(::epochOf),
            position = (data?.playbackPositionTicks ?: 0L) / 600_000_000.0, favourite = data?.isFavorite == true,
            likes = likesOf(item), rating = item.communityRating?.toDouble() ?: 0.0,
        )
    }

    /** Today's carousel picks as Inicio makes them, for the reasons the daily pass writes for them. */
    suspend fun carouselPicks(day: Long): List<Title> = dailyPicks(pickCandidates(userId()).shown(off()).map { title(it) }, day)

    private fun libraryTitle(item: BaseItemDto): LibraryTitle {
        val data = item.userData
        return LibraryTitle(
            id = item.id,
            kind = when (item.type) {
                BaseItemKind.MOVIE -> Kind.MOVIE
                BaseItemKind.SERIES -> Kind.SERIES
                BaseItemKind.EPISODE -> Kind.EPISODE
                else -> Kind.OTHER
            },
            name = item.name.orEmpty(),
            year = item.productionYear,
            rating = item.communityRating?.takeIf { it > 0f },
            genres = Genres.distinct(item.genres),
            played = data?.played == true,
            percent = data?.playedPercentage ?: 0.0,
            resumed = (data?.playbackPositionTicks ?: 0L) > 0L,
            lastPlayed = data?.lastPlayedDate?.let(::epochOf),
            // Jellyfin keeps a like as a rating of 10 and a dislike as 1: its Likes is a rating of 6.5 or more
            likes = data?.likes ?: data?.rating?.let { it >= LIKE_FROM },
            favourite = data?.isFavorite == true,
            seriesId = item.seriesId,
            minutes = item.runTimeTicks?.let { (it / 600_000_000L).toInt() }?.takeIf { it > 0 },
        )
    }

    /** A title's TMDb key as the daily index knows the library now, for one entry per title ([OneEach]). */
    private fun tmdbKeys(): (Title) -> String? {
        val index = DailyKeeper.index(context)
        return { title -> ServerIndex.tmdbKey(index, title) }
    }

    /**
     * What OK on a series plays: its next episode, else its first; with its plot, which Inicio's spotlight tells over Plan de
     * maratón's card in Seguir viendo, as over the row's other episodes.
     */
    suspend fun episodeToPlay(series: UUID): Title? {
        val user = userId()
        val fields = listOf(ItemFields.OVERVIEW)
        val next = api.showApi.getNextUp(userId = user, seriesId = series, limit = 1, fields = fields, enableUserData = true)
            .content.items
        val episode = next.firstOrNull() ?: api.showApi.getEpisodes(seriesId = series, userId = user, limit = 1, fields = fields,
            enableUserData = true).content.items.firstOrNull() ?: return null
        return title(episode, landscape = true)
    }

    /**
     * A title's page: the item with its people (GET /Items/{itemId} gives every field), the titles like
     * it, and for a series its seasons and the episode its button plays.
     */
    suspend fun ficha(id: UUID): Ficha = coroutineScope {
        val user = userId()
        val similar = async {
            runCatching {
                api.libraryApi.getSimilarItems(itemId = id, userId = user, limit = 16,
                    fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES)).content.items.shown(off())
            }.getOrDefault(emptyList())
        }
        // A film in several libraries (Copies): its other copies' pictures and marks, asked beside the item
        val othersAsked = async {
            runCatching { otherCopies(id).takeIf { it.isNotEmpty() }?.let { readCopies(it, sources = true) } }.getOrNull().orEmpty()
        }
        val item = api.libraryApi.getItem(itemId = id, userId = user).content
        val spanish = spanishPlot(item)
        val copyItems = if (item.type != BaseItemKind.MOVIE) emptyList<BaseItemDto>().also { othersAsked.cancel() }
        else othersAsked.await().filter { it.id != id }.let { others -> if (others.isEmpty()) others else listOf(item) + others }
        val copies = copyItems.map(::copyOf)
        // Copies whose lengths disagree (one cut short, or another film under its id), none left unfinished: TMDb's
        // length tells the film's
        val film = if (Copies.needsFilm(copies)) withTimeoutOrNull(FILM_LENGTH_MS) { filmMinutes(id) } else null
        // The best copy's picture and length are the title's (the player plays it), and it goes on where any copy was
        // left last
        val best = Copies.best(copies, id, film)?.let { found -> copyItems.first { it.id == found.id } } ?: item
        val bestMinutes = best.runTimeTicks?.let { (it / 600_000_000L).toInt() }?.takeIf { it > 0 }
        val resumed = Copies.resumed(copies)?.let { found -> copyItems.first { it.id == found.id } }
        val series = item.type == BaseItemKind.SERIES
        val seasons = if (!series) null else async {
            api.showApi.getSeasons(seriesId = id, userId = user, fields = listOf(ItemFields.CHILD_COUNT),
                enableImages = false, enableUserData = true).content.items
        }
        val next = if (!series) null else async { runCatching { episodeToPlay(id) }.getOrNull() }
        val people = item.people.orEmpty()
        val sagaTitle = title(item).let { own -> own.copy(badges = badges(best), minutes = bestMinutes ?: own.minutes) }
        val saga = if (item.type != BaseItemKind.MOVIE) null else async { runCatching { sagaOf(item, sagaTitle, user) }.getOrNull() }
        val directors = people.filter { it.type == PersonKind.DIRECTOR }
        val actors = people.filter { it.type == PersonKind.ACTOR || it.type == PersonKind.GUEST_STAR }
        val shown = title(item).let { it.copy(minutes = bestMinutes ?: it.minutes) }.copy(badges = badges(best),
            logo = logo(item, PAGE_LOGO_W, PAGE_LOGO_H), blurred = backdrop(item, BLURRED_W, BLURRED_H, blur = BLUR)).let { own ->
            val watched = own.played || copies.any { it.played }
            val from = resumed?.takeIf { it.id != id }?.let { title(it) }
            if (from == null) own.copy(played = watched)
            else own.copy(progress = from.progress, remainingMinutes = from.remainingMinutes, resumeSeconds = from.resumeSeconds,
                played = watched)
        }
        // Más como esta is what a film's page waits for (0.4 s); its saga gets a moment more at most, and what
        // TMDb says later, kept, serves the next opening
        val like = similar.await()
        val sagaShown = saga?.let { pending -> withTimeoutOrNull(SAGA_EXTRA_MS) { pending.await() }.also { if (it == null) pending.cancel() } }
        // A plot in Spanish when TMDb has one: a moment more at most, and one later is kept for the next opening
        val plot = spanish?.let { pending -> withTimeoutOrNull(PLOT_EXTRA_MS) { pending.await() } }
        Ficha(
            title = plot?.let { PlotText.shown(it) }?.let { shown.copy(overview = it) } ?: shown,
            headerLogo = logo(item, HEADER_LOGO_W, HEADER_LOGO_H),
            directors = directors.mapNotNull { it.name },
            cast = (actors.take(15).map { person(it, director = false) } + directors.take(1).map { person(it, director = true) })
                .distinctBy { it.id to it.director },
            // Another copy of this very title (a 4K beside the HD) is the same entry: never like itself, nor the films the
            // saga row shows right above it
            similar = OneEach(tmdbKeys()).let { seen ->
                seen.add(shown)
                sagaShown?.titles?.forEach { seen.add(it) }
                like.filter { it.id != id }.map { title(it) }.filter { seen.add(it) }
            },
            seasons = seasons?.await().orEmpty().map { season(it) },
            next = next?.await(),
            // The SDK's dates are already the device's wall time ([epochOf])
            lastPlayed = (resumed ?: item).userData?.lastPlayedDate?.toLocalDate(),
            saga = sagaShown,
            marks = if (copies.isNotEmpty()) Copies.marks(copies, id) else item.userData.let { data ->
                TitleMarks(favourite = data?.isFavorite == true, played = data?.played == true,
                    likes = Ratings.likesOf(data?.likes, data?.rating))
            },
            copies = copies,
            resumedFrom = resumed?.id?.takeIf { it != id },
            trailers = trailerInfo(item),
        )
    }

    /**
     * TMDb's Spanish plot for a film or series whose own reads as English ([SpanishPlots]): the one kept, else asked at
     * once and outside the page's own work, so a slow answer never holds the page and still serves the next opening; null
     * when there is nothing to ask. Its answer is null while TMDb has no Spanish plot.
     */
    private fun spanishPlot(item: BaseItemDto): Deferred<String?>? = SpanishPlots.now(context, item, tmdb)

    /** What an item says of its trailers: its local ones, its YouTube links (TMDb's, through Jellyfin) and its TMDb id. */
    private fun trailerInfo(item: BaseItemDto) = com.vesper.tv.trailer.TrailerInfo(
        local = item.localTrailerCount ?: 0,
        remote = item.remoteTrailers.orEmpty().mapNotNull { trailer ->
            trailer.url?.takeIf { it.isNotBlank() }?.let { com.vesper.tv.trailer.RemoteTrailer(it, trailer.name) }
        },
        tmdb = ServerIndex.tmdbOf(item.providerIds?.get("Tmdb"))?.toIntOrNull(),
    )

    /** A title's trailers as its item says them (GET /Items/{itemId}, every field): a card's menu, Inicio's carousel. */
    suspend fun trailers(id: UUID): com.vesper.tv.trailer.TrailerInfo = trailerInfo(item(id))

    /**
     * A title's first local trailer as the player takes it: its file as it is and the header Media3 sends
     * (GET /Items/{itemId}/LocalTrailers, then the trailer's own item for its media source). Null when it has none.
     */
    suspend fun localTrailer(id: UUID): Pair<String, Map<String, String>>? {
        val trailer = api.libraryApi.getLocalTrailers(itemId = id, userId = userId()).content.firstOrNull() ?: return null
        val full = item(trailer.id)
        val source = full.mediaSources?.firstOrNull() ?: return null
        return streamUrl(full, source) to mapOf("Authorization" to authorization)
    }

    /**
     * A film's saga row: its collection (Sagas, TMDb's answers kept) matched through the daily index, the
     * films' cards in one request, this film in its place. None without a TMDb key or an index, or with one
     * film alone.
     */
    private suspend fun sagaOf(item: BaseItemDto, shown: Title, user: UUID): Saga? {
        val film = ServerIndex.tmdbOf(item.providerIds?.get("Tmdb")) ?: return null
        val index = DailyKeeper.index(context) ?: return null
        val today = LocalDate.now(ZoneId.systemDefault()).toString()
        val ref = Sagas.lookup(context, tmdb, film, item.providerIds, today).await() ?: return null
        val off = off()
        val ids = ref.films.mapNotNull { tmdbId ->
            if (tmdbId == film) item.id else tmdbId.toIntOrNull()?.let { index.find(TmdbRef(Kind.MOVIE, it)) }?.let { off.visible(it, index) }
        }.distinct()
        if (ids.size < Sagas.MINIMUM) return null
        val others = ids.filter { it != item.id }
        val found = api.libraryApi.getItems(userId = user, ids = others, fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES),
            enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB, ImageType.LOGO), imageTypeLimit = 1,
            enableUserData = true, enableTotalRecordCount = false).content.items.associateBy { it.id }
        val titles = ids.mapNotNull { id ->
            if (id == item.id) title(item, landscape = true).copy(badges = shown.badges) else found[id]?.let { title(it, landscape = true) }
        }
        return if (titles.size < Sagas.MINIMUM) null else Saga(ref.name, titles, item.id)
    }

    /**
     * Someone's page: the person (GET /Items/{itemId}) and their films and series in the library, the newest
     * first, each with the part they play in it (the titles' People). A title in two copies is one.
     */
    suspend fun persona(id: UUID): PersonPage = coroutineScope {
        val user = userId()
        val credits = async {
            api.libraryApi.getItems(
                userId = user, personIds = listOf(id), recursive = true,
                includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
                sortBy = listOf(ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME),
                sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING),
                fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.PEOPLE, ItemFields.CHILD_COUNT),
                enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.LOGO), imageTypeLimit = 1,
                enableUserData = true, enableTotalRecordCount = false, limit = 80,
            ).content.items.shown(off())
        }
        val item = api.libraryApi.getItem(itemId = id, userId = user).content
        val items = credits.await()
        val entries = items.map { title -> title to title.people?.firstOrNull { it.id == id } }
        val part = entries.mapNotNull { it.second?.type }.groupingBy { part(it) }.eachCount().maxByOrNull { it.value }?.key
        PersonPage(
            id = id,
            name = item.name.orEmpty(),
            photo = item.imageTags.orEmpty()[ImageType.PRIMARY]?.let { imageUrl(id, ImageType.PRIMARY, it, PERSON_PHOTO, PERSON_PHOTO) },
            part = part,
            born = item.premiereDate?.year,
            died = item.endDate?.year,
            place = item.productionLocations?.firstOrNull()?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() },
            overview = PlotText.shown(item.overview),
            credits = OneEach(tmdbKeys()).let { seen ->
                entries.map { (title, person) -> Credit(title(title), person?.role?.trim()?.takeIf { it.isNotEmpty() }) }
                    .filter { seen.add(it.title) }
            },
            tmdb = ServerIndex.tmdbOf(item.providerIds?.get("Tmdb")),
        )
    }

    /**
     * Titles of the library by their ids, in that order, drawn as a person's page draws its own: those of
     * someone's career on TMDb that Jellyfin's short cast lists leave out of their credits.
     */
    suspend fun titles(ids: List<UUID>): List<Title> {
        if (ids.isEmpty()) return emptyList()
        val found = api.libraryApi.getItems(userId = userId(), ids = ids,
            fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.CHILD_COUNT),
            enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.LOGO), imageTypeLimit = 1,
            enableUserData = true, enableTotalRecordCount = false).content.items.shown(off()).associateBy { it.id }
        return ids.mapNotNull { id -> found[id]?.let { title(it) } }
    }

    /**
     * A shelf's titles (the rail's grids), every one, as they come: [onUpdate] hears the newest first
     * ([FIRST_PAGE] of them, at once) and then the whole shelf as each page of [SHELF_PAGE] arrives, one
     * card per title; the last call has [ShelfData.done]. Anime and Documentales gather films and series
     * from the libraries named so and from their genres anywhere (Kodyfin's CATEGORIES), and a genre's grid
     * its genre in every library: every library asked at once, heard once whole.
     */
    suspend fun shelf(shelf: Shelf, onUpdate: suspend (ShelfData) -> Unit) = coroutineScope {
        val user = userId()
        val off = off()
        val fourK = async { runCatching { fourK(user, shelf) }.getOrDefault(emptySet()) }
        val seriesOnly = shelf == Shelf.SERIES || (shelf is Shelf.Library && shelf.series)
        val types = when {
            shelf == Shelf.MOVIES || (shelf is Shelf.Library && !shelf.series) -> listOf(BaseItemKind.MOVIE)
            seriesOnly -> listOf(BaseItemKind.SERIES)
            else -> listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES)
        }
        // Jellyfin's newest first, as the grid's own Recién añadidas orders them: the first page needs no moving
        val newest = if (seriesOnly) ItemSortBy.DATE_LAST_CONTENT_ADDED else ItemSortBy.DATE_CREATED
        // The libraries Ajustes › Inicio took out of this place of the rail (Kodyfin's Bibliotecas en Películas...): while
        // there are any, the place asks each library it still draws on, so a title another library has shows from that copy
        val placeOff = if (Libraries.chosenPerPlace(shelf)) LibraryPrefs.placeOff(context, shelf) else emptySet()
        val drawn = if (placeOff.isEmpty()) null
            else Libraries.forPlace(libraries(), shelf, LibraryPrefs.off(context)).filter { it.id !in placeOff }
        // A genre is asked library by library, all at once: Jellyfin finds one in a library in a fraction of a second, and in
        // every library together in 5.6 s (Documentales took 9.6 s on the TV, 9 December 2026; library by library, 0.7 s)
        val sources: List<Pair<UUID?, List<String>?>> = when (shelf) {
            is Shelf.Library -> listOf(shelf.id to null)
            // A genre by every name the server may give it, in every library on
            is Shelf.Genre -> {
                val names = Genres.serverNames(shelf.name)
                val switchedOff = LibraryPrefs.off(context)
                libraries().filter { it.id !in switchedOff }.map { it.id to names }
            }
            Shelf.ANIME, Shelf.DOCUMENTARIES -> {
                val words = Shelves.LIBRARY_WORDS.getValue(shelf)
                val switchedOff = LibraryPrefs.off(context)
                val views = api.userViewApi.getUserViews(userId = user).content.items
                    .filter { it.id !in switchedOff && it.id !in placeOff }
                // The libraries named so, whole; the genre in each other library of films or series
                val named = views.filter { view -> view.name.orEmpty().lowercase().split(Regex("[^\\p{L}]+")).any { it in words } }
                    .map { it.id }
                val genres = Shelves.GENRES.getValue(shelf)
                val others = views.filter { view ->
                    view.id !in named && (view.collectionType == CollectionType.MOVIES || view.collectionType == CollectionType.TVSHOWS)
                }
                named.map { it to null } + others.map { it.id to genres }
            }
            else -> drawn?.map { it.id to null } ?: listOf(null to null)
        }
        val items = LinkedHashMap<UUID, BaseItemDto>()
        var ambient: String? = null
        if (shelf.mixed) {
            /** A source's titles, a page at a time, the first with backdrops (the light behind the grid). */
            suspend fun whole(parent: UUID?, genres: List<String>?): List<BaseItemDto> {
                val found = ArrayList<BaseItemDto>()
                while (true) {
                    val images = if (found.isEmpty()) listOf(ImageType.PRIMARY, ImageType.BACKDROP) else listOf(ImageType.PRIMARY)
                    val page = api.libraryApi.getItems(
                        userId = user, parentId = parent, genres = genres, includeItemTypes = types, recursive = true,
                        sortBy = listOf(newest, ItemSortBy.SORT_NAME), sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING),
                        startIndex = found.size, limit = SHELF_PAGE,
                        fields = listOf(ItemFields.GENRES, ItemFields.DATE_CREATED, ItemFields.DATE_LAST_MEDIA_ADDED),
                        enableImageTypes = images, imageTypeLimit = 1, enableUserData = true, enableTotalRecordCount = false,
                    ).content.items
                    found += page
                    if (page.size < SHELF_PAGE) return found
                }
            }
            // Every source at once, put together in the sources' order: a title in two keeps the first one's copy
            val answers = sources.map { (parent, genres) -> async { whole(parent, genres) } }
            answers.forEach { answer -> answer.await().shown(off).forEach { items.putIfAbsent(it.id, it) } }
            ambient = items.values.firstNotNullOfOrNull { backdrop(it, BLURRED_W, BLURRED_H, BLUR) }
            onUpdate(ShelfData(shelfTitles(items.values, fourK.await()), ambient, done = true))
            return@coroutineScope
        }
        for ((parent, genres) in sources) {
            var start = 0
            while (true) {
                val limit = if (items.isEmpty()) FIRST_PAGE else SHELF_PAGE
                val images = if (ambient == null) listOf(ImageType.PRIMARY, ImageType.BACKDROP) else listOf(ImageType.PRIMARY)
                val page = api.libraryApi.getItems(
                    userId = user, parentId = parent, genres = genres, includeItemTypes = types, recursive = true,
                    sortBy = listOf(newest, ItemSortBy.SORT_NAME), sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING),
                    startIndex = start, limit = limit,
                    fields = listOf(ItemFields.GENRES, ItemFields.DATE_CREATED, ItemFields.DATE_LAST_MEDIA_ADDED),
                    enableImageTypes = images, imageTypeLimit = 1, enableUserData = true, enableTotalRecordCount = false,
                ).content.items
                val kept = page.shown(off)
                if (ambient == null) ambient = kept.firstNotNullOfOrNull { backdrop(it, BLURRED_W, BLURRED_H, BLUR) }
                kept.forEach { items.putIfAbsent(it.id, it) }
                start += page.size
                if (page.size < limit) break
                if (!shelf.mixed) onUpdate(ShelfData(shelfTitles(items.values, fourKNow(fourK)), ambient, done = false))
            }
        }
        onUpdate(ShelfData(shelfTitles(items.values, fourK.await()), ambient, done = true))
    }

    /**
     * Buscar (docs/redesign: Buscar): the films and series whose name has the words, one card per title,
     * and the people whose name has them, asked at once.
     */
    suspend fun search(query: String): SearchResults = coroutineScope {
        val user = userId()
        val people = async {
            runCatching {
                api.personApi.getPersons(searchTerm = query, limit = 12, userId = user, enableImages = true,
                    enableImageTypes = listOf(ImageType.PRIMARY), imageTypeLimit = 1).content.items
            }.getOrDefault(emptyList())
        }
        val items = api.libraryApi.getItems(
            userId = user, searchTerm = query, includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
            recursive = true, limit = 60, fields = listOf(ItemFields.GENRES),
            enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP), imageTypeLimit = 1, enableUserData = true,
            enableTotalRecordCount = false,
        ).content.items.shown(off())
        val titles = items.map { title(it) }.oneEach(tmdbKeys())
        SearchResults(
            query = query,
            movies = titles.filter { it.kind == Kind.MOVIE },
            series = titles.filter { it.kind == Kind.SERIES },
            people = people.await().map { item ->
                val tag = item.imageTags.orEmpty()[ImageType.PRIMARY]
                Person(id = item.id, name = item.name.orEmpty(), role = null,
                    photo = tag?.let { imageUrl(item.id, ImageType.PRIMARY, it, PHOTO, PHOTO) },
                    photoLarge = tag?.let { imageUrl(item.id, ImageType.PRIMARY, it, PERSON_PHOTO, PERSON_PHOTO) })
            },
            ambient = items.firstNotNullOfOrNull { backdrop(it, BLURRED_W, BLURRED_H, BLUR) },
        )
    }

    /**
     * The day's Top 10 de la semana ([ids], DailyKeeper's ranking) as Inicio lists it: the titles as they are now, those
     * finished since left out, none when fewer than its row shows. Buscar with nothing typed asks for it only when
     * Inicio kept none (DreamStore: the row hidden in Ajustes, or Inicio not listed yet).
     */
    suspend fun topTitles(ids: List<UUID>): List<Title> {
        val off = off()
        val top = ids.visible(off)
        if (top.isEmpty()) return emptyList()
        val found = api.libraryApi.getItems(userId = userId(), ids = top,
            fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.CHILD_COUNT),
            enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB, ImageType.LOGO), imageTypeLimit = 1,
            enableUserData = true, enableTotalRecordCount = false,
        ).content.items.shown(off).associateBy { it.id }
        return top.mapNotNull { found[it] }.filter { it.userData?.played != true }.take(Top10.SHOWN).map { title(it) }
            .takeIf { it.size >= Top10.FEWEST }.orEmpty()
    }

    /**
     * Mi lista (docs/redesign: MiLista): the household's favourite films and series, Jellyfin's
     * IsFavorite, which every Jellyfin app shares, asked at once. Jellyfin keeps no date for a favourite:
     * [dates] (MyListDates, Kodyfin's mylist.json) put the last saved first, then the rest come in the
     * server's order, the newest on the server first (a series by its last episode); one card per title,
     * where its first copy stands (Kodyfin's mylist.ordered, then its copies merged).
     */
    suspend fun myList(dates: Map<String, Long> = emptyMap()): MyList = coroutineScope {
        val user = userId()
        suspend fun favourites(kind: BaseItemKind): List<Title> {
            val newest = if (kind == BaseItemKind.SERIES) ItemSortBy.DATE_LAST_CONTENT_ADDED else ItemSortBy.DATE_CREATED
            return api.libraryApi.getItems(
                userId = user, includeItemTypes = listOf(kind), recursive = true, isFavorite = true,
                sortBy = listOf(newest, ItemSortBy.SORT_NAME), sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING),
                limit = LIST_FETCH, fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES, ItemFields.CHILD_COUNT),
                enableImageTypes = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.LOGO), imageTypeLimit = 1,
                enableUserData = true, enableTotalRecordCount = false,
            ).content.items.map { title(it) }
        }
        val movies = async { favourites(BaseItemKind.MOVIE) }
        val series = async { favourites(BaseItemKind.SERIES) }
        val (films, shows) = movies.await() to series.await()
        // A library switched off leaves the rows; its favourites keep their dates, for when it is on again
        val off = off()
        fun row(titles: List<Title>) =
            MyListDates.ordered(titles.filterNot { off.hides(it) }, dates) { it.id.toString() }.oneEach(tmdbKeys()).take(LIST_LIMIT)
        MyList(row(films), row(shows), ids = (films + shows).map { MyListDates.key(it.id.toString()) },
            whole = films.size < LIST_FETCH && shows.size < LIST_FETCH)
    }

    /**
     * The series with something new for the household ([FreshRule]): Jellyfin's NextUp gives each series
     * they watch with its next episode (one under way left out; one never begun finds no episode watched).
     * For each whose next episode came in the last [FreshRule.DAYS] days, the episode they watched last
     * says whether it came after it. One request, and one for each series with a recent episode.
     */
    suspend fun fresh(): Map<UUID, Fresh> = coroutineScope {
        val user = userId()
        val now = LocalDateTime.now()
        val since = now.minusDays(FreshRule.DAYS)
        val next = api.showApi.getNextUp(
            userId = user, limit = NEXT_LIMIT, fields = listOf(ItemFields.DATE_CREATED), enableImages = false,
            enableUserData = false, enableTotalRecordCount = false, enableResumable = false,
        ).content.items
        next.filter { it.seriesId != null && it.dateCreated?.isAfter(since) == true }.map { episode ->
            async {
                val series = episode.seriesId ?: return@async null
                val last = api.libraryApi.getItems(
                    userId = user, parentId = series, includeItemTypes = listOf(BaseItemKind.EPISODE), recursive = true,
                    isPlayed = true, sortBy = listOf(ItemSortBy.DATE_PLAYED), sortOrder = listOf(SortOrder.DESCENDING),
                    limit = 1, enableImages = false, enableUserData = true, enableTotalRecordCount = false,
                ).content.items.firstOrNull()
                FreshRule.of(episode.dateCreated, episode.parentIndexNumber, last?.userData?.lastPlayedDate,
                    last?.parentIndexNumber, now)?.let { series to it }
            }
        }.awaitAll().filterNotNull().toMap()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun fourKNow(fourK: Deferred<Set<UUID>>): Set<UUID> = if (fourK.isCompleted) fourK.getCompleted() else emptySet()

    /** What is 4K on a shelf: any version of a film, a series with any 4K episode (Jellyfin's is4K). */
    private suspend fun fourK(user: UUID, shelf: Shelf): Set<UUID> = coroutineScope {
        suspend fun all(kind: BaseItemKind): List<BaseItemDto> {
            val found = ArrayList<BaseItemDto>()
            while (true) {
                val page = api.libraryApi.getItems(userId = user, includeItemTypes = listOf(kind), recursive = true, is4k = true,
                    startIndex = found.size, limit = SHELF_PAGE, enableImages = false, enableUserData = false,
                    enableTotalRecordCount = false).content.items
                found += page
                if (page.size < SHELF_PAGE) return found
            }
        }
        val films = if (shelf != Shelf.SERIES && !(shelf is Shelf.Library && shelf.series)) async {
            all(BaseItemKind.MOVIE).map { it.id }
        } else null
        val series = if (shelf != Shelf.MOVIES && !(shelf is Shelf.Library && !shelf.series)) async {
            all(BaseItemKind.EPISODE).mapNotNull { it.seriesId }
        } else null
        (films?.await().orEmpty() + series?.await().orEmpty()).toSet()
    }

    private fun shelfTitles(items: Collection<BaseItemDto>, fourK: Set<UUID>): List<ShelfTitle> = Shelves.merge(items.map { item ->
        val order = Shelves.orderKey(item.name.orEmpty())
        val added = (if (item.type == BaseItemKind.SERIES) item.dateLastMediaAdded else null) ?: item.dateCreated
        ShelfTitle(title = title(item), order = order, letter = Shelves.letterOf(order), played = item.userData?.played == true,
            is4k = item.id in fourK, genres = Genres.distinct(item.genres), added = added?.let(::epochOf) ?: 0L)
    }, tmdbKeys())

    private fun part(kind: PersonKind): Part = when (kind) {
        PersonKind.ACTOR, PersonKind.GUEST_STAR -> Part.ACTING
        PersonKind.DIRECTOR -> Part.DIRECTING
        PersonKind.WRITER -> Part.WRITING
        PersonKind.PRODUCER -> Part.PRODUCTION
        PersonKind.COMPOSER -> Part.MUSIC
        else -> Part.OTHER
    }

    /** A series' seasons, each with its episodes and how many are watched (the player's Episodios). */
    suspend fun seasons(seriesId: UUID): List<Season> =
        api.showApi.getSeasons(seriesId = seriesId, userId = userId(), fields = listOf(ItemFields.CHILD_COUNT),
            enableImages = false, enableUserData = true).content.items.map { season(it) }

    /** A season's episodes, in order, with their stills and where the household is in each. */
    suspend fun episodes(seriesId: UUID, seasonId: UUID): List<Episode> =
        api.showApi.getEpisodes(seriesId = seriesId, userId = userId(), seasonId = seasonId,
            fields = listOf(ItemFields.OVERVIEW), enableImageTypes = EPISODE_IMAGES, imageTypeLimit = 1,
            enableUserData = true).content.items.map { episode(it) }

    private fun person(person: BaseItemPerson, director: Boolean) = Person(
        id = person.id,
        name = person.name.orEmpty(),
        role = person.role?.trim()?.takeIf { it.isNotEmpty() },
        photo = person.primaryImageTag?.let { imageUrl(person.id, ImageType.PRIMARY, it, PHOTO, PHOTO) },
        director = director,
        photoLarge = person.primaryImageTag?.let { imageUrl(person.id, ImageType.PRIMARY, it, PERSON_PHOTO, PERSON_PHOTO) },
    )

    private fun season(item: BaseItemDto): Season {
        val episodes = item.childCount ?: 0
        val unplayed = item.userData?.unplayedItemCount
        return Season(
            id = item.id,
            number = item.indexNumber,
            name = item.name.orEmpty(),
            episodes = episodes,
            watched = if (unplayed == null) 0 else (episodes - unplayed).coerceAtLeast(0),
        )
    }

    private fun episode(item: BaseItemDto): Episode {
        val position = item.userData?.playbackPositionTicks ?: 0L
        val played = item.userData?.playedPercentage?.toFloat()?.div(100f)?.takeIf { it > 0f && position > 0 }
        return Episode(
            id = item.id,
            season = item.parentIndexNumber,
            number = item.indexNumber,
            name = item.name.orEmpty(),
            minutes = item.runTimeTicks?.let { (it / 600_000_000L).toInt() }?.takeIf { it > 0 },
            still = episodePicture(item)?.let { imageUrl(it.item, it.type, it.tag, LANDSCAPE_W, LANDSCAPE_H) },
            progress = played,
            remainingMinutes = item.runTimeTicks?.let { ((it - position) / 600_000_000L).toInt() }
                ?.takeIf { played != null && it > 0 },
            played = item.userData?.played == true,
            resumeSeconds = (position / 10_000_000L).toInt(),
        )
    }

    /** One item, all its fields (media sources and streams, user data), for the player. */
    suspend fun item(id: UUID): BaseItemDto = api.libraryApi.getItem(itemId = id, userId = userId()).content

    /**
     * The other copies of a film the daily index knows in several libraries (Copies), by its TMDb id: none for one copy,
     * a series, or before the first index.
     */
    private fun otherCopies(id: UUID): List<UUID> {
        val index = DailyKeeper.index(context) ?: return emptyList()
        if (index.entries[id]?.kind != Kind.MOVIE) return emptyList()
        return index.copies(id).filter { it != id }
    }

    /** A film's copies with the household's marks, and with [sources] the media sources Copies weighs, in one request. */
    private suspend fun readCopies(ids: List<UUID>, sources: Boolean): List<BaseItemDto> {
        val user = userId()
        val items = if (sources) {
            api.libraryApi.getItems(userId = user, ids = ids, fields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.MEDIA_STREAMS),
                enableImages = false, enableUserData = true, enableTotalRecordCount = false).content.items
        } else {
            api.libraryApi.getItems(userId = user, ids = ids, enableImages = false, enableUserData = true,
                enableTotalRecordCount = false).content.items
        }
        return items.filter { it.type == BaseItemKind.MOVIE }
    }

    /** A copy as Copies weighs it: its first media source's picture and bitrate, and the household's marks on it. */
    private fun copyOf(item: BaseItemDto): Copies.Copy {
        val source = item.mediaSources?.firstOrNull()
        val video = (source?.mediaStreams ?: item.mediaStreams).orEmpty().firstOrNull { it.type == MediaStreamType.VIDEO }
        val data = item.userData
        val range = video?.videoRangeType?.toString().orEmpty().uppercase()
        return Copies.Copy(item.id, width = video?.width ?: 0, height = video?.height ?: 0,
            bitrate = source?.bitrate ?: video?.bitRate ?: 0,
            positionTicks = data?.playbackPositionTicks ?: 0L,
            lastPlayed = data?.lastPlayedDate?.let(::epochOf),
            favourite = data?.isFavorite == true, played = data?.played == true,
            likes = Ratings.likesOf(data?.likes, data?.rating),
            hdr = "DOVI" in range || "HDR" in range || "HLG" in range || video?.videoRange?.toString()?.uppercase() == "HDR",
            minutes = item.runTimeTicks?.let { (it / 600_000_000L).toInt() } ?: 0)
    }

    /** Films' lengths on TMDb by TMDb id, 0 where TMDb has none, as asked this run ([filmMinutes]). */
    private val filmLengths = ConcurrentHashMap<Int, Int>()

    /**
     * A film's length on TMDb in minutes, for its copies whose lengths disagree (Copies.disagree): asked once a run, its
     * TMDb id from the daily index; null with no TMDb key or id, when TMDb has none or did not answer.
     */
    suspend fun filmMinutes(id: UUID): Int? {
        val client = tmdb ?: return null
        val raw = DailyKeeper.index(context)?.entries?.get(id)?.tmdb?.toIntOrNull() ?: return null
        filmLengths[raw]?.let { known -> return known.takeIf { it > 0 } }
        val details = runCatching { client.details(TmdbRef(Kind.MOVIE, raw)) }.getOrNull() ?: return null
        filmLengths[raw] = details.minutes ?: 0
        return details.minutes
    }

    /**
     * A film's copies when the daily index knows it in several libraries (Copies), [id] among them, with their media
     * sources and marks, in one request: what the player picks from (Copies.best) and Info's Versión lists. None for one.
     */
    suspend fun filmCopies(id: UUID): List<Copies.Copy> {
        val others = otherCopies(id).takeIf { it.isNotEmpty() } ?: return emptyList()
        return readCopies(listOf(id) + others, sources = true).map(::copyOf)
    }

    /**
     * After a play ends: a film Jellyfin now counts as watched is marked watched in its other copies too (Copies.toMark),
     * each one not marked yet, as Kodyfin did. How many it marked: none for one copy, an episode or a play not finished.
     */
    suspend fun watchedEverywhere(id: UUID): Int {
        val others = otherCopies(id).takeIf { it.isNotEmpty() } ?: return 0
        val marked = Copies.toMark(readCopies(listOf(id) + others, sources = false).map(::copyOf), id)
        for (copy in marked) played(copy, true)
        return marked.size
    }

    /**
     * A page of the films the household watched, by name, their ids alone: what the daily sweep of copies starts from
     * (DailyKeeper's markCopies, Copies.sweep).
     */
    suspend fun playedFilms(start: Int, limit: Int): List<UUID> =
        api.libraryApi.getItems(userId = userId(), includeItemTypes = listOf(BaseItemKind.MOVIE), recursive = true, isPlayed = true,
            sortBy = listOf(ItemSortBy.SORT_NAME), startIndex = start, limit = limit, enableImages = false, enableUserData = true,
            enableTotalRecordCount = false).content.items.filter { it.userData?.played == true }.map { it.id }

    /** These films' copies with the household's marks and their lengths (no media source), a hundred a request, each after [pause]. */
    suspend fun copiesWithMarks(ids: List<UUID>, pause: suspend () -> Unit): List<Copies.Copy> =
        ids.chunked(IDS_A_REQUEST).flatMap { chunk ->
            pause()
            readCopies(chunk, sources = false).map(::copyOf)
        }

    /**
     * Trakt's side (trakt/TraktJellyfin.kt): these items with their ids and the household's marks (a series' DisplayOrder and
     * an episode's numbers come with every item), no picture.
     */
    suspend fun traktItems(ids: List<UUID>): List<BaseItemDto> =
        api.libraryApi.getItems(userId = userId(), ids = ids, fields = listOf(ItemFields.PROVIDER_IDS), enableImages = false,
            enableUserData = true, enableTotalRecordCount = false).content.items

    /** A series' episodes with their ids, numbers and the household's marks, the missing ones left out (Trakt's import). */
    suspend fun traktEpisodes(seriesId: UUID): List<BaseItemDto> =
        api.showApi.getEpisodes(seriesId = seriesId, userId = userId(), fields = listOf(ItemFields.PROVIDER_IDS), isMissing = false,
            enableImages = false, enableUserData = true).content.items

    /**
     * A page of the films, or the episodes, the household played, the latest played first, with their ids; with [since]
     * (the device's time, as the SDK sends it), only those whose user data changed after it (Jellyfin to Trakt).
     */
    suspend fun traktPlayed(episodes: Boolean, start: Int, limit: Int, since: LocalDateTime?): List<BaseItemDto> =
        api.libraryApi.getItems(
            userId = userId(), includeItemTypes = listOf(if (episodes) BaseItemKind.EPISODE else BaseItemKind.MOVIE), recursive = true,
            isPlayed = true, minDateLastSavedForUser = since, sortBy = listOf(ItemSortBy.DATE_PLAYED, ItemSortBy.SORT_NAME),
            sortOrder = listOf(SortOrder.DESCENDING, SortOrder.ASCENDING), startIndex = start, limit = limit,
            fields = listOf(ItemFields.PROVIDER_IDS), enableImages = false, enableUserData = true, enableTotalRecordCount = false,
        ).content.items

    /** Each film the daily index knows in several libraries, by every copy's id (ServerIndex.filmGroups); none before it. */
    fun filmGroups(): Map<UUID, List<UUID>> = DailyKeeper.index(context)?.filmGroups().orEmpty()

    /**
     * Which of [ids] Jellyfin counts watched: the copies of the films in several libraries ([filmGroups]), whose mark
     * ui/Seen.kt spreads to the other copies of each, as a film watched in one library is watched in all. A hundred ids
     * a request, only the watched coming back (isPlayed, checked again in their user data), no picture or field.
     */
    suspend fun playedAmong(ids: Collection<UUID>): List<UUID> {
        val user = userId()
        return ids.chunked(IDS_A_REQUEST).flatMap { chunk ->
            api.libraryApi.getItems(userId = user, ids = chunk, isPlayed = true, enableImages = false, enableUserData = true,
                enableTotalRecordCount = false).content.items.filter { it.userData?.played == true }.map { it.id }
        }
    }

    /** Who acts in an item (a series' regulars, for ¿Quién es este?): every one of them, with their roles. */
    suspend fun actors(id: UUID): List<Person> = actorsOf(item(id))

    private fun actorsOf(item: BaseItemDto): List<Person> =
        item.people.orEmpty().filter { it.type == PersonKind.ACTOR || it.type == PersonKind.GUEST_STAR }
            .map { person(it, director = false) }.distinctBy { it.id }

    /** What the player draws of the item it plays: [item] as [item] gave it, with its streams and chapters. */
    fun nowPlaying(item: BaseItemDto): NowPlaying {
        val video = item.mediaSources?.firstOrNull()?.mediaStreams.orEmpty().firstOrNull { it.type == MediaStreamType.VIDEO }
            ?: item.mediaStreams?.firstOrNull { it.type == MediaStreamType.VIDEO }
        // With their pictures where Jellyfin made them (Capítulos), each address made here: no request until a row shows
        val chapters = chaptersOf(item) { index, tag -> chapterPicture(api, item.id, index, tag) }
        val runtime = (item.runTimeTicks ?: 0L) / 10_000L
        val actors = actorsOf(item)
        val (sourceId, texts) = textTracks(item)
        return NowPlaying(title(item), videoKind(video?.width, video?.height, video?.videoRangeType?.toString(),
            video?.videoRange?.toString()), chapters, Segments.of(chapters, runtime),
            seriesId = item.seriesId.takeIf { item.type == BaseItemKind.EPISODE },
            directors = item.people.orEmpty().filter { it.type == PersonKind.DIRECTOR }.mapNotNull { it.name }.distinct(),
            cast = actors.take(15),
            seasonId = item.seasonId.takeIf { item.type == BaseItemKind.EPISODE },
            sourceId = sourceId, texts = texts,
            runtimeSeconds = (item.runTimeTicks ?: 0L) / 10_000_000.0,
            characters = actors,
            imageLanguages = imageLanguages(item),
            before = SeenBefore((item.userData?.playbackPositionTicks ?: 0L) / 10_000_000.0, item.userData?.played == true,
                item.userData?.lastPlayedDate?.toString().orEmpty()))
    }

    /** The languages of the playing source's image subtitle tracks that are not forced (they cannot be read, but they are there). */
    private fun imageLanguages(item: BaseItemDto): List<String?> {
        val streams = item.mediaSources?.firstOrNull()?.mediaStreams ?: item.mediaStreams.orEmpty()
        return streams.filter { it.type == MediaStreamType.SUBTITLE && !SubtitleText.isText(it.codec, it.isTextSubtitleStream) }
            .map { TrackInfo(it.language, it.title, forcedFlag = it.isForced == true) }
            .filter { !TrackRules.forced(it) }
            .map { TrackRules.language(it) }
    }

    /** The media source that plays (the first) and its text subtitle tracks, as the recaps read them. */
    fun textTracks(item: BaseItemDto): Pair<String?, List<TextTrack>> {
        val source = item.mediaSources?.firstOrNull()
        val streams = source?.mediaStreams ?: item.mediaStreams.orEmpty()
        val tracks = streams.filter { it.type == MediaStreamType.SUBTITLE && SubtitleText.isText(it.codec, it.isTextSubtitleStream) }
            .map { stream ->
                val info = TrackInfo(stream.language, stream.title, forcedFlag = stream.isForced == true)
                TextTrack(index = stream.index, language = TrackRules.language(info), codec = stream.codec.orEmpty().lowercase(),
                    title = stream.title.orEmpty(), forced = TrackRules.forced(info),
                    impaired = SubtitleText.impaired(stream.isHearingImpaired, stream.title), default = stream.isDefault == true)
            }
        return (source?.id ?: item.id.toString()) to tracks
    }

    /** A film or an episode as the recaps read it: where it was left, its length, its text tracks. */
    suspend fun recapItem(id: UUID): RecapItem {
        val item = item(id)
        val (source, tracks) = textTracks(item)
        return RecapItem(item.id, source, tracks, (item.userData?.playbackPositionTicks ?: 0L) / 10_000_000.0,
            (item.runTimeTicks ?: 0L) / 10_000_000.0, item.userData?.played == true,
            item.userData?.lastPlayedDate?.toString().orEmpty())
    }

    /** A series' episodes with what was seen of them and their summaries, for Ponme al día. */
    suspend fun recapEpisodes(seriesId: UUID): List<RecapEpisode> =
        api.showApi.getEpisodes(seriesId = seriesId, userId = userId(), fields = listOf(ItemFields.OVERVIEW),
            enableUserData = true).content.items.map { item ->
            RecapEpisode(id = item.id.toString(), season = item.parentIndexNumber, number = item.indexNumber,
                name = item.name.orEmpty(), overview = PlotText.plain(item.overview.orEmpty()), played = item.userData?.played == true,
                position = (item.userData?.playbackPositionTicks ?: 0L) / 10_000_000.0,
                runtime = (item.runTimeTicks ?: 0L) / 10_000_000.0,
                lastPlayed = item.userData?.lastPlayedDate?.toString().orEmpty())
        }

    /**
     * A subtitle track's file as the server gives it (a read: the documented subtitle route, the token in
     * the header only); null when the server refuses it. Throws IOException when the server does not answer.
     */
    suspend fun subtitleFile(itemId: UUID, sourceId: String, index: Int, format: String): ByteArray? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${config.server}/Videos/$itemId/$sourceId/Subtitles/$index/Stream.$format")
            .header("Authorization", authorization).build()
        patient.newCall(request).execute().use { response -> if (response.isSuccessful) response.body?.bytes() else null }
    }

    /** The episode after [item] in its series' order, as the series' page lists them; null after the last. */
    suspend fun nextEpisode(item: BaseItemDto): Episode? {
        val series = item.seriesId ?: return null
        val list = api.showApi.getEpisodes(seriesId = series, userId = userId(), startItemId = item.id, limit = 2,
            fields = listOf(ItemFields.OVERVIEW), enableImageTypes = EPISODE_IMAGES, imageTypeLimit = 1,
            enableUserData = true).content.items
        return list.drop(1).firstOrNull { it.id != item.id }?.let { episode(it) }
    }

    /** A series the household follows, by its TVDb and TMDb ids, and whether the server shows it in its absolute order. */
    data class Followed(val id: UUID, val tvdb: Int?, val tmdb: Int?, val absolute: Boolean)

    /**
     * The series the household follows (Kodyfin's ledger, for the filler marks: anime/FillerKeeper): those with a next
     * episode played within the year (/Shows/NextUp), and those in Mi lista, with their provider ids, in three requests.
     */
    suspend fun followedSeries(): List<Followed> = coroutineScope {
        val user = userId()
        val next = async {
            api.showApi.getNextUp(userId = user, limit = 300, enableImages = false, enableUserData = false,
                nextUpDateCutoff = java.time.LocalDateTime.now().minusYears(1), enableTotalRecordCount = false)
                .content.items.mapNotNull { it.seriesId }
        }
        val saved = api.libraryApi.getItems(userId = user, includeItemTypes = listOf(BaseItemKind.SERIES), recursive = true,
            isFavorite = true, fields = listOf(ItemFields.PROVIDER_IDS), enableImages = false, enableUserData = false,
            enableTotalRecordCount = false).content.items
        val known = saved.map { it.id }.toSet()
        val others = next.await().distinct().filter { it !in known }
        val more = others.chunked(100).flatMap { chunk ->
            api.libraryApi.getItems(userId = user, ids = chunk, fields = listOf(ItemFields.PROVIDER_IDS), enableImages = false,
                enableUserData = false, enableTotalRecordCount = false).content.items
        }
        (saved + more).filter { it.type == BaseItemKind.SERIES }.distinctBy { it.id }.map { item ->
            val ids = item.providerIds.orEmpty()
            Followed(item.id, ids["Tvdb"]?.trim()?.toIntOrNull()?.takeIf { it > 0 },
                ids["Tmdb"]?.trim()?.toIntOrNull()?.takeIf { it > 0 }, item.displayOrder.equals("absolute", ignoreCase = true))
        }
    }

    /** Every episode of a series in its order, as the filler marks' match reads them: ids, numbers and air dates. */
    suspend fun seriesEpisodes(seriesId: UUID): List<com.vesper.tv.anime.Filler.ServerEpisode> =
        api.showApi.getEpisodes(seriesId = seriesId, userId = userId(), enableImages = false, enableUserData = false)
            .content.items.map { item ->
                com.vesper.tv.anime.Filler.ServerEpisode(item.id, item.parentIndexNumber, item.indexNumber,
                    item.premiereDate?.toLocalDate())
            }

    /** [count] episodes of a series from [startId] on, in its order (the filler skip's look at what lies between). */
    suspend fun episodesFrom(seriesId: UUID, startId: UUID, count: Int): List<Episode> =
        api.showApi.getEpisodes(seriesId = seriesId, userId = userId(), startItemId = startId, limit = count,
            fields = listOf(ItemFields.OVERVIEW), enableImageTypes = EPISODE_IMAGES, imageTypeLimit = 1,
            enableUserData = true).content.items.map { episode(it) }

    /**
     * Plan de maratón's count: every episode of a series from [startId] on, in its order, with where the household is in
     * each and when it was last played; no pictures, and none the library only lists as missing. None when Jellyfin no
     * longer has [startId]. A read: nothing of a plan is written to Jellyfin.
     */
    suspend fun planEpisodes(seriesId: UUID, startId: UUID): List<com.vesper.tv.marathon.PlanEpisode> =
        api.showApi.getEpisodes(seriesId = seriesId, userId = userId(), startItemId = startId, isMissing = false,
            enableImages = false, enableUserData = true).content.items.map { item ->
            com.vesper.tv.marathon.PlanEpisode(item.id, item.parentIndexNumber, item.runTimeTicks, item.userData?.played == true,
                item.userData?.playbackPositionTicks ?: 0L, item.userData?.lastPlayedDate?.atZone(ZoneId.systemDefault())?.toInstant())
        }

    /**
     * The end panel's rating, read ahead of the credits: a title's marks as Jellyfin has them (GET /Items/{itemId}),
     * and for a series whether it has ended (its status: Has terminado, else Estás al día).
     */
    suspend fun endMarks(id: UUID): EndMarks = coroutineScope {
        // A film in several libraries (Copies): the others' marks, asked beside the item
        val othersAsked = async {
            runCatching { otherCopies(id).takeIf { it.isNotEmpty() }?.let { readCopies(it, sources = false) } }.getOrNull().orEmpty()
        }
        val item = item(id)
        val data = item.userData
        val own = TitleMarks(favourite = data?.isFavorite == true, played = data?.played == true,
            likes = Ratings.likesOf(data?.likes, data?.rating))
        val copies = if (item.type != BaseItemKind.MOVIE) emptyList<Copies.Copy>() else othersAsked.await().filter { it.id != id }
            .let { others -> if (others.isEmpty()) emptyList() else (listOf(item) + others).map(::copyOf) }
        EndMarks(if (copies.isEmpty()) own else Copies.marks(copies, id), item.status.equals("Ended", ignoreCase = true), copies)
    }

    /**
     * Más como esta over a film's credits (the end panel): Jellyfin's titles like it, as the page asks for them
     * (GET /Items/{itemId}/Similar), as landscape cards with whether each was watched; none rated No me gusta.
     */
    suspend fun similarCards(id: UUID): List<Title> =
        api.libraryApi.getSimilarItems(itemId = id, userId = userId(), limit = 16,
            fields = listOf(ItemFields.OVERVIEW, ItemFields.GENRES)).content.items.shown(off())
            .filter { Ratings.likesOf(it.userData?.likes, it.userData?.rating) != false }
            .map { title(it, landscape = true) }

    /** The file as it is (static: no remux, no transcoding; the reports say DirectPlay). */
    fun streamUrl(item: BaseItemDto, source: MediaSourceInfo): String =
        api.videoApi.getVideoStreamUrl(
            itemId = item.id, container = source.container, static = true, mediaSourceId = source.id,
        )

    /** A picture cut to fill [width]x[height] (cards, backdrops). */
    fun imageUrl(itemId: UUID, type: ImageType, tag: String, width: Int, height: Int, blur: Int? = null): String =
        api.imageApi.getItemImageUrl(
            itemId = itemId, imageType = type, tag = tag, fillWidth = width, fillHeight = height, quality = 90,
            blur = blur,
        )

    /** A picture kept whole within [width]x[height] (logos). */
    private fun fitUrl(itemId: UUID, type: ImageType, tag: String, width: Int, height: Int): String =
        api.imageApi.getItemImageUrl(itemId = itemId, imageType = type, tag = tag, maxWidth = width, maxHeight = height,
            quality = 90)

    /** The item's own backdrop, else its series'. */
    fun backdrop(item: BaseItemDto, width: Int = 1920, height: Int = 1080, blur: Int? = null): String? {
        item.backdropImageTags?.firstOrNull()?.let { return imageUrl(item.id, ImageType.BACKDROP, it, width, height, blur) }
        val parent = item.parentBackdropItemId ?: return null
        val tag = item.parentBackdropImageTags?.firstOrNull() ?: return null
        return imageUrl(parent, ImageType.BACKDROP, tag, width, height, blur)
    }

    private fun logo(item: BaseItemDto, width: Int, height: Int): String? {
        item.imageTags?.get(ImageType.LOGO)?.let { return fitUrl(item.id, ImageType.LOGO, it, width, height) }
        val parent = item.parentLogoItemId ?: return null
        val tag = item.parentLogoImageTag ?: return null
        return fitUrl(parent, ImageType.LOGO, tag, width, height)
    }

    /**
     * A 16:9 card's picture: the backdrop (a series' for its episodes), which carries no title, as the
     * card draws the title's logo over it; else the landscape art, else an episode's still. The
     * landscape art mostly has the title written in it: under the logo it read twice (the TV, 8 December
     * 2026).
     */
    private fun landscapeArt(item: BaseItemDto): String? {
        val tags = item.imageTags.orEmpty()
        val (w, h) = LANDSCAPE_W to LANDSCAPE_H
        backdrop(item, w, h)?.let { return it }
        if (item.type == BaseItemKind.EPISODE) {
            val thumbParent = item.parentThumbItemId
            val thumbTag = item.parentThumbImageTag
            if (thumbParent != null && thumbTag != null) return imageUrl(thumbParent, ImageType.THUMB, thumbTag, w, h)
            return (tags[ImageType.PRIMARY]?.let { ImageRef(item.id, ImageType.PRIMARY, it) } ?: seriesPoster(item))
                ?.let { imageUrl(it.item, it.type, it.tag, w, h) }
        }
        return tags[ImageType.THUMB]?.let { imageUrl(item.id, ImageType.THUMB, it, w, h) }
            ?: tags[ImageType.PRIMARY]?.let { imageUrl(item.id, ImageType.PRIMARY, it, w, h) }
    }

    private fun title(item: BaseItemDto, landscape: Boolean = false): Title {
        val kind = when (item.type) {
            BaseItemKind.MOVIE -> Kind.MOVIE
            BaseItemKind.SERIES -> Kind.SERIES
            BaseItemKind.EPISODE -> Kind.EPISODE
            else -> Kind.OTHER
        }
        val runtime = item.runTimeTicks?.let { (it / 600_000_000L).toInt() }?.takeIf { it > 0 }
        val position = item.userData?.playbackPositionTicks ?: 0L
        val played = item.userData?.playedPercentage?.toFloat()?.div(100f)?.takeIf { it > 0f && position > 0 }
        val remaining = item.runTimeTicks?.let { ((it - position) / 600_000_000L).toInt() }?.takeIf { played != null && it > 0 }
        val poster = item.imageTags.orEmpty()[ImageType.PRIMARY]?.let { imageUrl(item.id, ImageType.PRIMARY, it, POSTER_W, POSTER_H) }
        return Title(
            id = item.id,
            kind = kind,
            name = (if (kind == Kind.EPISODE) item.seriesName else null) ?: item.name.orEmpty(),
            episodeName = if (kind == Kind.EPISODE) item.name else null,
            season = item.parentIndexNumber,
            episode = item.indexNumber,
            year = item.productionYear,
            minutes = runtime,
            rating = item.communityRating?.takeIf { it > 0f },
            ageRating = spanishAge(item.officialRating),
            // One Spanish name per genre, as the grids say them: the server keeps some of TMDb's series genres in English
            // ("Action & Adventure", "Sci-Fi & Fantasy"), which the hero showed beside Spanish ones
            genres = Genres.distinct(item.genres, 2),
            // TMDb's Spanish plot where Jellyfin's reads as English (SpanishPlots)
            overview = PlotText.shown(SpanishPlots.over(context, item, tmdb) ?: item.overview),
            seasons = if (kind == Kind.SERIES) item.childCount?.takeIf { it > 0 } else null,
            backdrop = backdrop(item),
            logo = logo(item, LOGO_W, LOGO_H),
            art = if (landscape) landscapeArt(item) else poster,
            cardLogo = if (landscape) logo(item, CARD_LOGO_W, CARD_LOGO_H) else null,
            progress = played,
            played = item.userData?.played == true,
            favourite = item.userData?.isFavorite == true,
            seriesId = item.seriesId.takeIf { kind == Kind.EPISODE },
            remainingMinutes = remaining,
            nextUp = kind == Kind.EPISODE && played == null,
            resumeSeconds = (position / 10_000_000L).toInt(),
            dateAdded = ((if (kind == Kind.SERIES) item.dateLastMediaAdded else null) ?: item.dateCreated)?.let(::epochOf),
        )
    }

    /** "4K", "HDR", "Dolby Vision" from the first video stream. */
    private fun badges(item: BaseItemDto): List<String> {
        val video = item.mediaStreams?.firstOrNull { it.type == MediaStreamType.VIDEO } ?: return emptyList()
        val range = video.videoRangeType?.toString().orEmpty().uppercase()
        val hdr = when {
            "DOVI" in range -> "Dolby Vision"
            "HDR" in range || "HLG" in range || video.videoRange?.toString()?.uppercase() == "HDR" -> "HDR"
            else -> null
        }
        val uhd = (video.width ?: 0) >= 3200
        return listOfNotNull(if (uhd && hdr != null) "4K $hdr" else if (uhd) "4K" else hdr)
    }

    companion object {
        /** A write's whole call (a report, a mark), and its connection: the server answers one in a fraction of a second. */
        val REPORT_TIMEOUT = 5.seconds
        val REPORT_CONNECT = 4.seconds

        /**
         * How long a film's page waits for its saga once the rest is here: on a first opening TMDb's two answers
         * (0.1 to 0.3 s each from the PC) and the films' cards come after Más como esta (0.4 s) at times.
         */
        const val SAGA_EXTRA_MS = 400L
        /** How long a page waits for TMDb's Spanish plot once the rest is here (TMDb answers in 0.1 to 0.3 s, asked early). */
        const val PLOT_EXTRA_MS = 400L
        /**
         * How long a film's page, or its play, waits for the film's length on TMDb where its copies' lengths disagree
         * (Copies.disagree: about one in twelve of the films in several libraries); without it the usual pick plays.
         */
        const val FILM_LENGTH_MS = 800L
        /** Porque viste: the films and episodes played lately it reads, and the suggestions it asks of each source. */
        const val PLAYED_LIMIT = 100
        /** The episodes played that Próximamente reads for the series followed, the latest first. */
        const val FOLLOW_PLAYED_LIMIT = 400
        const val SIMILAR_LIMIT = 40
        // Drawn sizes at 1080p with the focus's zoom (docs/redesign: .land 352x198, .poster 240x360, 1.08)
        const val LANDSCAPE_W = 380
        const val LANDSCAPE_H = 214
        const val POSTER_W = 260
        const val POSTER_H = 390
        const val LOGO_W = 560
        const val LOGO_H = 120
        const val CARD_LOGO_W = 184
        const val CARD_LOGO_H = 54
        /** A chapter's picture in Capítulos (its plate, 168x94, in a focused row 3 % larger). */
        const val CHAPTER_W = 172
        const val CHAPTER_H = 96
        /**
         * A person's round photo (CardShape.PERSON: 180, 190 with the focus's zoom; the ficha's Reparto, Buscar's people):
         * the whole 2:3 portrait, which the frame cuts about the face it finds (FaceFrame), down to half its width for a
         * small face, so asked larger than it is drawn (asked at 430 while it was 240, and kept: a face cut from it stays sharp).
         */
        const val PHOTO = 430
        /** A page's logo (docs/redesign: Pelicula, at most 600x130). */
        const val PAGE_LOGO_W = 620
        const val PAGE_LOGO_H = 136
        /** The small logo of a page's header once its rows have the focus (docs/redesign: PeliculaFilas, 240x52). */
        const val HEADER_LOGO_W = 260
        const val HEADER_LOGO_H = 56
        /** Someone's photo on their page (docs/redesign: Persona, 220 round), asked larger for the cut about the face as [PHOTO]. */
        const val PERSON_PHOTO = 400
        /**
         * The light behind a person's page: the backdrop of the page it came from, small and blurred by
         * Jellyfin (docs/redesign: .amb, blur 64 px over 2160), then drawn large.
         */
        const val BLURRED_W = 480
        const val BLURRED_H = 270
        const val BLUR = 14

        /**
         * A backdrop's address ([backdrop], at any size) as the light behind a screen asks for it: [BLURRED_W] by
         * [BLURRED_H], blurred [BLUR] by Jellyfin; its picture and version as they were. For a title kept without one
         * (Buscar's Top 10, from what Inicio kept).
         */
        fun blurred(backdrop: String): String {
            val at = backdrop.indexOf('?')
            val base = if (at < 0) backdrop else backdrop.substring(0, at)
            val asked = if (at < 0) emptyList() else backdrop.substring(at + 1).split('&').filter { it.isNotEmpty() }
            val sized = asked.filterNot { it.startsWith("blur=") }.map { part ->
                when {
                    part.startsWith("fillWidth=") -> "fillWidth=$BLURRED_W"
                    part.startsWith("fillHeight=") -> "fillHeight=$BLURRED_H"
                    else -> part
                }
            }
            val size = listOf("fillWidth=$BLURRED_W", "fillHeight=$BLURRED_H").filter { wanted ->
                sized.none { it.substringBefore('=') == wanted.substringBefore('=') }
            }
            return base + "?" + (sized + size + "blur=$BLUR").joinToString("&")
        }

        /** A grid's first cards, asked alone so they show at once; then the rest, a page at a time. */
        const val FIRST_PAGE = 60
        /** A tile's picture (docs/redesign: .tile 320x180) with the focus's zoom. */
        const val TILE_W = 346
        const val TILE_H = 195
        /** A library's row: its newest titles, asked with a few more so that one card a title still leaves twenty. */
        const val LIBRARY_ROW = 20
        const val LIBRARY_FETCH = 24
        const val SHELF_PAGE = 1000
        /** Ids one request asks about by name (the copies watched, ui/Seen.kt): its address stays a few KB. */
        const val IDS_A_REQUEST = 100
        /** Titles a row of Mi lista holds, so a long list still opens at once (Kodyfin's mylist.LIMIT). */
        const val LIST_LIMIT = 100
        /**
         * Favourites of each kind a listing asks for (Kodyfin's mylist.FETCH): the last saved may be old on the
         * server, and fewer than this means the listing saw them all.
         */
        const val LIST_FETCH = 400
        /** The series NextUp is asked for when looking for what is new: every series the household watches. */
        const val NEXT_LIMIT = 300
        /** The episodes watched last that date Seguir viendo's next episodes (Kodyfin's 100). */
        const val WATCHED_LAST = 100
        /** The films and episodes begun the AI rows' history reads. */
        const val AI_RESUME_LIMIT = 50
        /** Begun titles Tu resumen reads, the latest first. */
        const val RESUMEN_RESUME_LIMIT = 100
        /** Jellyfin's MinLikeValue: a user's rating of 6.5 or more is a like. */
        const val LIKE_FROM = 6.5
        /** What an episode's request asks pictures of: its still, and its series' backdrop and thumb ([episodePicture]). */
        val EPISODE_IMAGES = listOf(ImageType.PRIMARY, ImageType.BACKDROP, ImageType.THUMB)
    }
}

/**
 * A date of Jellyfin's as epoch seconds. The SDK's dates are the device's wall time (its DateTimeSerializer turns the
 * server's UTC into the system's zone, and back as it sends one): read as UTC they were an hour or two late, and Tu
 * resumen counted a play at half past eleven at night on the next day.
 */
internal fun epochOf(date: LocalDateTime): Long = date.atZone(ZoneId.systemDefault()).toEpochSecond()

/** One of Jellyfin's pictures: whose ([item]), which ([type]) and its version ([tag]). */
internal data class ImageRef(val item: UUID, val type: ImageType, val tag: String)

/**
 * An episode card's picture, never none while Jellyfin has one of its series (the TV, 9 December 2026: Le Rouge et le
 * Noir's first two episodes, which have no still, drew empty plates beside the next ones' stills): its own still, else a
 * backdrop of its own or its series' (a frame, no title written on it), else its series' thumb, else its series' poster.
 * The series' pictures come only for the image types the request asks for ([Server.EPISODE_IMAGES]).
 */
internal fun episodePicture(item: BaseItemDto): ImageRef? {
    item.imageTags?.get(ImageType.PRIMARY)?.let { return ImageRef(item.id, ImageType.PRIMARY, it) }
    item.backdropImageTags?.firstOrNull()?.let { return ImageRef(item.id, ImageType.BACKDROP, it) }
    val backdropOf = item.parentBackdropItemId
    val backdrop = item.parentBackdropImageTags?.firstOrNull()
    if (backdropOf != null && backdrop != null) return ImageRef(backdropOf, ImageType.BACKDROP, backdrop)
    val thumbOf = item.parentThumbItemId
    val thumb = item.parentThumbImageTag
    if (thumbOf != null && thumb != null) return ImageRef(thumbOf, ImageType.THUMB, thumb)
    return seriesPoster(item)
}

/** An episode's series' poster: the last picture an episode's card may take. */
internal fun seriesPoster(item: BaseItemDto): ImageRef? {
    val series = item.seriesId ?: return null
    val tag = item.seriesPrimaryImageTag ?: return null
    return ImageRef(series, ImageType.PRIMARY, tag)
}
