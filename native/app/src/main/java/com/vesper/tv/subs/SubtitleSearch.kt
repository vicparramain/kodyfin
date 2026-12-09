package com.vesper.tv.subs

import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import com.vesper.tv.BuildConfig
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.dev.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.io.File
import java.util.UUID

/** Where Buscar subtítulos is: not asked yet, asking, its list, nothing found, or failed (with no file on the device to show). */
enum class SubsPhase { IDLE, SEARCHING, FOUND, NONE, FAILED }

/** A row of Buscar subtítulos: a file OpenSubtitles offers, and whether it is on the device already (no download). */
data class SubsRow(val result: SubtitleResult, val kept: Boolean)

/** The player's tracks from OpenSubtitles: their ids, and the label the panel shows under their language. */
object SubsTracks {
    private const val PREFIX = "opensubtitles:"

    fun id(fileId: Long) = PREFIX + fileId

    /** Whether a Media3 format's id is [id]'s: a side-loaded file's comes back with its place in front ("1:opensubtitles:5"). */
    fun matches(formatId: String?, id: String) = formatId == id || formatId?.endsWith(":$id") == true

    /** Whether a Media3 format is one of these files'. */
    fun isOurs(formatId: String?) = formatId != null && (formatId.startsWith(PREFIX) || formatId.contains(":$PREFIX"))

    private val FORCED_WORDS = Regex("forzad|forced|signs|carteles|letreros", RegexOption.IGNORE_CASE)

    /**
     * "OpenSubtitles · <release>": the panel's line under the track's language. A release whose name reads as only the signs
     * ("Forced", "Signs"), which the rules would then take for a forced track, is left out of it unless the file is one.
     */
    fun label(release: String, foreignPartsOnly: Boolean): String {
        val name = release.trim().take(RELEASE_CHARS)
        return if (name.isEmpty() || (!foreignPartsOnly && FORCED_WORDS.containsMatchIn(name))) "OpenSubtitles" else "OpenSubtitles · $name"
    }

    private const val RELEASE_CHARS = 80
}

/** A subtitle file on the device, as the player adds it: its track's id and its Media3 configuration. */
class SubsTrack(val file: File, val kept: KeptSubtitle) {
    val id: String get() = SubsTracks.id(kept.fileId)

    fun configuration(): MediaItem.SubtitleConfiguration = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
        .setMimeType(MimeTypes.APPLICATION_SUBRIP)
        .setId(id)
        .setLanguage(kept.language)
        .setLabel(SubsTracks.label(kept.release, kept.foreignPartsOnly))
        .setSelectionFlags(if (kept.foreignPartsOnly) C.SELECTION_FLAG_FORCED else 0)
        .build()
}

/**
 * Buscar subtítulos for one player (the Audio y subtítulos panel's row, Kodyfin's subtitle search): OpenSubtitles.com's files
 * for what plays, in Spanish and then English ([LANGUAGES]), the most downloaded first, by the title's IMDb or TMDb id from
 * Jellyfin (an episode by its series' with its season and number). OK on one downloads it once (the login once for a token,
 * then its link, then the file), keeps it on the device for the title ([SubsStore]) and hands it to the player ([add]),
 * which adds it as a track of its own and puts it on. Offered only with the household's app key, for a film or an episode
 * from a page. The search is asked once a title and kept while it plays. The log says counts, kinds and times alone: never
 * a title, a release, a key, an account or a token.
 */
class SubtitleSearch(
    private val app: VesperApp,
    private val scope: CoroutineScope,
    private val add: (SubsTrack) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val folder = File(app.filesDir, FOLDER)
    private val store = SubsStore(folder)
    private val session = SubsSession(File(folder, SESSION))

    /** The panel's row shows: a key, and a film or an episode the household plays from a page. */
    var offered by mutableStateOf(false)
        private set
    var phase by mutableStateOf(SubsPhase.IDLE)
        private set
    var rows by mutableStateOf<List<SubsRow>>(emptyList())
        private set
    /** The file being downloaded (its id): one at a time. */
    var fetching by mutableStateOf<Long?>(null)
        private set
    /** The file added in this player and put on: its row is ticked. */
    var onScreen by mutableStateOf<Long?>(null)
        private set
    /** Why the last search or download failed; null when it did not. */
    var problem by mutableStateOf<SubsError?>(null)
        private set
    /** Downloads left today, as the last download said. */
    var remaining by mutableStateOf<Int?>(null)
        private set

    /** The track the player waits for, to put it on as it comes (its id); the player reads and clears it. */
    var pending: String? = null

    private var item: BaseItemDto? = null
    private var searching: Job? = null
    private var downloading: Job? = null

    private fun config(): Config? = app.server()?.config

    /** A new title plays (or none): what was found for the last one goes. [allowed]: the household's own plays alone. */
    fun reset(next: BaseItemDto?, allowed: Boolean) {
        searching?.cancel()
        downloading?.cancel()
        searching = null
        downloading = null
        item = next
        val kind = next?.type
        offered = allowed && (kind == BaseItemKind.MOVIE || kind == BaseItemKind.EPISODE) && config()?.openSubtitlesKey != null
        phase = SubsPhase.IDLE
        rows = emptyList()
        fetching = null
        onScreen = null
        problem = null
        pending = null
    }

    /** The files Buscar subtítulos put on item [id] before, as its tracks from its start: no download. */
    suspend fun keptTracks(id: UUID): List<MediaItem.SubtitleConfiguration> = withContext(Dispatchers.IO) {
        runCatching {
            store.keptFor(id.toString()).mapNotNull { kept -> store.file(kept.fileId)?.let { SubsTrack(it, kept).configuration() } }
        }.getOrDefault(emptyList())
    }

    /** Looks for the title's files, once a title ([again]: after a failure, or Buscar otra vez). */
    fun search(again: Boolean = false) {
        if (!offered) return
        if (!again && (phase == SubsPhase.SEARCHING || phase == SubsPhase.FOUND || phase == SubsPhase.NONE)) return
        val current = item ?: return
        val key = config()?.openSubtitlesKey ?: return
        searching?.cancel()
        phase = SubsPhase.SEARCHING
        problem = null
        searching = scope.launch {
            val started = SystemClock.elapsedRealtime()
            val kept = withContext(Dispatchers.IO) { runCatching { store.keptFor(current.id.toString()) }.getOrDefault(emptyList()) }
            try {
                val (found, stored, failed) = withContext(Dispatchers.IO) {
                    val query = queryOf(current) ?: throw SubsError(SubsWhy.NO_IDS)
                    val client = client(key)
                    // A language that fails leaves the other's files: the search fails only when nothing came
                    var failed: SubsError? = null
                    val found = LANGUAGES.flatMap { language ->
                        try {
                            client.search(query, language)
                        } catch (error: SubsError) {
                            failed = failed ?: error
                            emptyList()
                        }
                    }
                    failed?.takeIf { found.isEmpty() }?.let { throw it }
                    // Files on the device already, put on another copy of the title or on this one
                    Triple(found, found.filter { store.file(it.fileId) != null }.map { it.fileId }.toSet(), failed)
                }
                show(found, kept, stored)
                Out.i("subs: search: ${found.count { it.language == "es" }} in Spanish, ${found.count { it.language == "en" }} " +
                    "in English, ${kept.size} on the device, in ${SystemClock.elapsedRealtime() - started} ms" +
                    (failed?.let { " (a language failed: ${it.why.name.lowercase()})" } ?: ""))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val why = (error as? SubsError) ?: SubsError(SubsWhy.NETWORK)
                if (error !is SubsError) Out.failure("subs: search", error)
                else Out.i("subs: search failed: ${why.why.name.lowercase()}${why.status?.let { " ($it)" } ?: ""}")
                problem = why
                // What is on the device still shows, with no download
                if (kept.isNotEmpty()) show(emptyList(), kept, emptySet()) else phase = SubsPhase.FAILED
            }
        }
    }

    /**
     * The list: what the search found and the files kept for this title; [stored]: found ones on the device (put on another
     * copy). Those on the device come first: they need no download.
     */
    private fun show(found: List<SubtitleResult>, kept: List<KeptSubtitle>, stored: Set<Long>) {
        val onDevice = kept.map { it.fileId }.toSet() + stored
        val known = found.map { it.fileId }.toSet()
        // A file kept for this title that the search did not bring (or no search) still shows, as the device has it
        val all = found + kept.filter { it.fileId !in known }.map { it.result() }
        rows = SubsRanking.ranked(all, LANGUAGES, onDevice).map { SubsRow(it, it.fileId in onDevice) }
        phase = if (rows.isEmpty()) SubsPhase.NONE else SubsPhase.FOUND
    }

    /** OK on a row: the file on the device, else downloaded and kept; then the player adds it and puts it on. */
    fun pick(row: SubsRow) {
        if (fetching != null) return
        val current = item ?: return
        val config = config() ?: return
        val key = config.openSubtitlesKey ?: return
        val result = row.result
        // On screen already: it stays as it is
        if (onScreen == result.fileId) return
        fetching = result.fileId
        problem = null
        downloading = scope.launch {
            try {
                val (track, left) = withContext(Dispatchers.IO) { fetch(current.id.toString(), result, config, key) }
                left?.let { remaining = it }
                onScreen = result.fileId
                rows = rows.map { if (it.result.fileId == result.fileId) it.copy(kept = true) else it }
                add(track)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val why = (error as? SubsError) ?: SubsError(SubsWhy.NETWORK)
                if (error !is SubsError) Out.failure("subs: download", error)
                else Out.i("subs: not downloaded: ${why.why.name.lowercase()}${why.status?.let { " ($it)" } ?: ""}")
                problem = why
            } finally {
                fetching = null
            }
        }
    }

    /** The file of [result] for [item]: the device's when it has it, else one download (a login first, when one is due). */
    private fun fetch(item: String, result: SubtitleResult, config: Config, key: String): Pair<SubsTrack, Int?> {
        store.use(item, result, clock())?.let { file ->
            Out.i("subs: a file on the device, no download")
            return SubsTrack(file, store.kept(result.fileId) ?: KeptSubtitle.of(result, listOf(item), clock())) to null
        }
        val client = client(key)
        val user = config.openSubtitlesUser
        val password = config.openSubtitlesPassword
        val whose = SubsSession.whose(key, user, password)
        var token = if (user != null && password != null) token(client, whose, user, password, fresh = false) else null
        val link = try {
            client.download(result.fileId, token?.token, token?.host ?: OpenSubtitlesClient.API_HOST)
        } catch (error: SubsError) {
            if (error.status != 401 || token == null || user == null || password == null) throw error
            // The token no longer serves: one login more, and one try more
            session.drop()
            token = token(client, whose, user, password, fresh = true)
            client.download(result.fileId, token.token, token.host)
        }
        val text = client.file(link)
        val file = store.keep(item, result, text, clock())
        Out.i("subs: downloaded a file${link.remaining?.let { " ($it left today)" } ?: ""}")
        return SubsTrack(file, store.kept(result.fileId) ?: KeptSubtitle.of(result, listOf(item), clock())) to link.remaining
    }

    /** The account's token: the kept one while it serves, else one login, never again with an account OpenSubtitles refused. */
    private fun token(client: OpenSubtitlesClient, whose: String, user: String, password: String, fresh: Boolean): SubsSession.Token {
        if (!fresh) session.valid(whose)?.let { return it }
        if (session.refused(whose)) throw SubsError(SubsWhy.ACCOUNT)
        val login = try {
            client.login(user, password)
        } catch (error: SubsError) {
            if (error.why == SubsWhy.ACCOUNT) session.refuse(whose)
            throw error
        }
        Out.i("subs: logged in")
        val now = clock()
        return SubsSession.Token(login.token, login.host, SubsSession.until(login.token, now), whose).also { session.keep(it) }
    }

    /** What to look for: the title's ids, and for an episode its series' (one read of the series, as a page reads it). */
    private suspend fun queryOf(item: BaseItemDto): SubsQuery? {
        val episode = item.type == BaseItemKind.EPISODE
        val series = item.seriesId?.takeIf { episode }?.let { id ->
            try {
                app.server()?.item(id)?.providerIds
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Out.failure("subs: the series' ids", error)
                null
            }
        }
        return SubsQuery.of(episode, item.providerIds, series, item.parentIndexNumber, item.indexNumber)
    }

    private fun client(key: String) = OpenSubtitlesClient(key, BuildConfig.VERSION_NAME, SubsTransport.okhttp(app.http))

    companion object {
        /** The household's languages, in their order: Spanish, then English. */
        val LANGUAGES = listOf("es", "en")
        /** In the app's private files. */
        private const val FOLDER = "opensubtitles"
        private const val SESSION = "session.json"
    }
}
