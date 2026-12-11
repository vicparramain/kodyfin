package com.vesper.tv.games

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Whether Vesper may read Juegos: Android's All files access, which the TV session grants once (appops). */
enum class Access { UNKNOWN, GRANTED, MISSING }

/**
 * Juegos read in the background and kept (Kodyfin's gamesservice): the folder as Juegos lists it, in Vesper's
 * own files (games/games.json), so the place draws at once and never reads the folder as it opens; then, a step
 * at a time while nobody presses a key and nothing plays ([Quiet]), each game's fingerprint (its dump's name) and
 * its pictures. Never on Inicio's load: MainActivity runs [run] while Vesper is started, and Juegos asks for a
 * pass as it opens ([scan]).
 */
object GamesKeeper {
    private const val START_AFTER_MS = 20_000L
    private const val EVERY_MS = 10 * 60_000L
    private const val PAUSE_MS = 1_500L
    private const val AGENT = "Vesper (Android TV)"

    private val _library = MutableStateFlow<Library?>(null)
    /** Juegos as last read, null before anything was (the kept index comes first). */
    val library: StateFlow<Library?> get() = _library

    private val _access = MutableStateFlow(Access.UNKNOWN)
    val access: StateFlow<Access> get() = _access

    /** One more each time pictures came: the place draws them again. */
    private val _pictures = MutableStateFlow(0)
    val pictures: StateFlow<Int> get() = _pictures

    private val passes = Mutex()
    /** The folder's reading and its publishing, and a deletion: one at a time, so no pass lists again a game just deleted. */
    private val reading = Mutex()
    private val wake = MutableStateFlow(0)
    @Volatile
    private var loaded = false
    /** covers.json is read, changed and written back by one at a time (the pictures' pass, a deletion). */
    private val coversLock = Any()
    /** Deletions go on whatever screen shows meanwhile: Back right after Eliminar still deletes. */
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The games deleted since Vesper started, by key (snapshot state): Inicio's Seguir jugando drops their cards at once,
     * before its next filling. A game added again leaves it as the folder lists it.
     */
    var deleted by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Juegos' folder on the TV's shared storage: Almacenamiento interno › Juegos. */
    fun root(): File = File(Environment.getExternalStorageDirectory(), "Juegos")

    /** Where Send Files to TV leaves what it is sent (Kodyfin's intake looked there too). */
    private fun download(): File = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS)

    fun folder(context: Context) = File(context.filesDir, "games")

    /** The kept index, at once (before the place's first frame). */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        _access.value = access()
        if (_library.value != null) return
        runCatching { Library.fromJson(JSONObject(File(folder(context), "games.json").readText())) }.getOrNull()
            ?.let { kept -> _library.update { it ?: kept } }
    }

    /** All files access as Android says it now; MISSING where it cannot say (the PC's shots: no app of Android's own). */
    private fun access(): Access =
        if (runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)) Access.GRANTED else Access.MISSING

    /** Juegos opened: a pass now (only the folder's reading; fingerprints and pictures wait for a quiet moment). */
    fun scan() {
        _access.value = access()
        wake.update { it + 1 }
    }

    suspend fun run(context: Context) {
        load(context)
        var seen = wake.value
        // A pass soon after the start, quietly; then as Juegos opens, or every ten minutes
        withTimeoutOrNull(START_AFTER_MS) { wake.collectUntil { it != seen } }
        while (true) {
            seen = wake.value
            try {
                pass(context, seen)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("games: pass failed", failed)
            }
            withTimeoutOrNull(EVERY_MS) { wake.collectUntil { it != seen } }
        }
    }

    private suspend fun <T> StateFlow<T>.collectUntil(done: (T) -> Boolean) {
        while (!done(value)) delay(250)
    }

    /**
     * The folder read again, and what it lists kept; then the names and pictures still due, a step at a time. A scan
     * asked for meanwhile ([since] no longer the wake's count) ends the steps, so the folder is read again at once.
     */
    private suspend fun pass(context: Context, since: Int) = passes.withLock {
        suspend fun quiet() = quiet(since)
        _access.value = access()
        if (_access.value != Access.GRANTED) return@withLock
        val store = FingerprintStore(folder(context))
        val read = readFolder(context, store)
        val listed = listedFiles(read)
        // The fingerprints: one file at a time, a pause before each, until every listed file has one
        var named = false
        for ((file, system) in withContext(Dispatchers.IO) { store.stale(listed) }) {
            if (!quiet()) break
            // A key meanwhile stops the reading between two bands: the file is read again whole next time
            var stopped = false
            val crcs = withContext(Dispatchers.IO) {
                Fingerprints.fingerprint(file, system) {
                    if (!Quiet.now()) {
                        stopped = true
                        throw Busy()
                    }
                }
            }
            if (stopped) break
            withContext(Dispatchers.IO) { store.keep(file, system, crcs) }
        }
        // The dats the fingerprints wait for, one request at a time
        val http = VesperApp.of(context).http
        for (attempt in 0 until 8) {
            val dat = withContext(Dispatchers.IO) { store.wanted(listed) } ?: break
            if (!quiet() || !fetchDat(http, store, dat)) break
        }
        withContext(Dispatchers.IO) {
            if (store.dirty) named = true
            store.save()
            store.rest()
        }
        val library = if (named) readFolder(context, store) else read
        pictures(context, http, library, ::quiet)
    }

    private class Busy : IOException("busy")

    private suspend fun quiet(since: Int): Boolean {
        while (!Quiet.now()) {
            if (wake.value != since) return false
            delay(1_000)
        }
        delay(PAUSE_MS)
        return Quiet.now() && wake.value == since
    }

    private suspend fun readFolder(context: Context, store: FingerprintStore): Library = withContext(Dispatchers.IO) {
        reading.withLock {
            val root = root()
            val started = System.nanoTime()
            val library = Scan.library(root, store.names(), Scan.freeTitles(root), arcade = {
                ArcadeSets.load { name -> context.assets.open(name) }
            })
            publish(context, library)
            // A game deleted and added again is Juegos' once more
            if (deleted.isNotEmpty()) {
                val back = library.games.mapTo(HashSet()) { it.key }
                if (deleted.any { it in back }) deleted = deleted - back
            }
            Out.i("games: ${library.games.size} games, ${library.hidden.values.sum()} not listed, read in " +
                "${(System.nanoTime() - started) / 1_000_000} ms")
            library
        }
    }

    /** Juegos as the place draws it now, kept in Vesper's files (games/games.json) when it changed. */
    private fun publish(context: Context, library: Library) {
        val before = _library.value
        _library.value = library
        if (before?.games == library.games && before.hidden == library.hidden) return
        runCatching {
            val target = File(folder(context), "games.json")
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, "games.json.part")
            part.writeText(library.toJson().toString())
            if (!part.renameTo(target)) {
                target.delete()
                part.renameTo(target)
            }
        }.onFailure { Out.w("games: index not kept (${it.javaClass.simpleName})") }
    }

    // ----- deleting a game ----------------------------------------------------------------------------------

    /** What the confirmation of a game's deletion says: what it frees (bytes), and whether it has saves to offer. */
    class DeleteAsk(val game: Game, val size: Long, val saves: Boolean)

    /** What a deletion did: what it freed (bytes, its saves' too when asked), and how many paths it could not delete. */
    class DeleteOutcome(val game: Game, val freed: Long, val failed: Int)

    /** A game's deletion as its confirmation tells it (GameDelete's plan, the copies for the intake aside). */
    suspend fun ask(game: Game): DeleteAsk = withContext(Dispatchers.IO) {
        val root = root()
        val games = _library.value?.games.orEmpty()
        DeleteAsk(game, GameDelete.plan(root, game, games).size, GameDelete.saveFolders(root, game, games).isNotEmpty())
    }

    /**
     * Deletes a game from Juegos (Kodyfin's retro study, Deleting a game; GameDelete): every file of it and nothing else, the
     * copies waiting for Kodyfin's intake, its pictures and its entry; its saves only with [saves]. It starts [after] ms
     * from now (the rows fold first) and goes on whatever screen shows meanwhile. Juegos lists again at once without it;
     * then the folder is read again, so a game partly deleted shows as it is now.
     */
    fun delete(context: Context, game: Game, saves: Boolean, after: Long = 0): Deferred<DeleteOutcome> = work.async {
        val app = context.applicationContext
        if (after > 0) delay(after)
        val outcome = reading.withLock {
            val root = root()
            val games = _library.value?.games.orEmpty()
            val boxes = GameDelete.inboxes(root, download())
            val plan = GameDelete.plan(root, game, games, boxes)
            // A game whose files lie where nothing may be deleted stays listed (one already gone is forgotten)
            if (plan.files.isEmpty() && plan.folders.isEmpty() && GameDelete.pathsOf(game).any { File(it).exists() }) {
                Out.w("games: a game not deleted: its files lie outside Juegos' consoles' folders")
                return@withLock DeleteOutcome(game, 0L, 1)
            }
            val done = GameDelete.apply(root, plan, boxes)
            val kept = if (saves) GameDelete.deleteSaves(root, GameDelete.saveFolders(root, game, games)) else null
            if (done.failed.isEmpty()) {
                forgetPictures(app, game.key)
                _library.value?.let { publish(app, it.without(game.key)) }
                deleted = deleted + game.key
            }
            Out.i("games: a game deleted: ${plan.files.size} files, ${plan.folders.size} folders, ${plan.leftovers.size} " +
                "copies${if (saves) ", its saves" else ""}; ${done.failed.size + (kept?.failed?.size ?: 0)} not deleted")
            DeleteOutcome(game, done.freed + (kept?.freed ?: 0L), done.failed.size + (kept?.failed?.size ?: 0))
        }
        scan()
        outcome
    }

    /** A deleted game's pictures and its entry of covers.json. */
    private fun forgetPictures(context: Context, key: String) {
        val folder = File(folder(context), "covers")
        val (card, hero) = Covers.files(folder, key)
        card.delete()
        hero.delete()
        keepCover(folder, key, null)
    }

    /** covers.json's entry of a game written (or taken away: null), read again first, so no one's change is lost. */
    private fun keepCover(folder: File, key: String, entry: JSONObject?) = synchronized(coversLock) {
        val state = Covers.readState(folder)
        if (entry == null && state.remove(key) == null) return@synchronized
        if (entry != null) state[key] = entry
        Covers.writeState(folder, state)
    }

    /** Whether Juegos lists a game now. */
    private fun listed(key: String) = _library.value?.games?.any { it.key == key } == true

    private fun listedFiles(library: Library): List<Pair<File, GameSystem>> = library.games.flatMap { game ->
        val system = Systems.BY_KEY[game.system] ?: return@flatMap emptyList()
        (game.versions.map { it.path }.ifEmpty { listOf(game.path) }).map { File(it) to system }
    }

    /** A dat, whole, kept as its table: asked with its ETag when one is kept (unchanged: 304, nothing read). */
    private suspend fun fetchDat(http: OkHttpClient, store: FingerprintStore, dat: Dat): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(Fingerprints.url(dat)).header("User-Agent", AGENT)
            .apply { store.etag(dat)?.let { header("If-None-Match", it) } }.build()
        try {
            http.newCall(request).execute().use { response ->
                when {
                    response.code == 304 -> store.heard(dat, null, null)
                    response.isSuccessful -> {
                        val table = response.body!!.byteStream().bufferedReader(Charsets.UTF_8)
                            .useLines { Fingerprints.parseDat(it, dat.redump) }
                        store.heard(dat, table, response.header("ETag"))
                        Out.i("games: dat of ${dat.name}: ${table.size} dumps")
                    }
                    response.code == 404 -> store.heard(dat, emptyMap(), null)
                    else -> {
                        Out.i("games: dat of ${dat.name} answered ${response.code}")
                        return@withContext false
                    }
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.i("games: dat of ${dat.name} not read (${failed.javaClass.simpleName})")
            false
        }
    }

    // ----- the pictures -------------------------------------------------------------------------------------

    /** Each game's pictures still due, one game at a time, a pause before every request. */
    private suspend fun pictures(context: Context, http: OkHttpClient, library: Library, quiet: suspend () -> Boolean) {
        val folder = File(folder(context), "covers")
        val now = System.currentTimeMillis()
        val due = withContext(Dispatchers.IO) {
            val state = Covers.readState(folder)
            library.games.filter { game ->
                if (Systems.BY_KEY[game.system]?.thumbnails?.isNotEmpty() != true) return@filter false
                val entry = state[game.key]
                // An entry whose pictures are gone (a game deleted as they came, and added again) looks again
                Covers.due(entry, now, game.name) || Covers.files(folder, game.key).let { (card, hero) -> Covers.lost(entry, card, hero) }
            }
        }
        if (due.isEmpty()) return
        val listings = HashMap<Pair<String, String>, Covers.Listing?>()
        val tops = HashMap<String, JSONObject?>()
        for (game in due) {
            if (!quiet()) return
            // A game deleted meanwhile is looked for no more
            if (!listed(game.key)) continue
            val entry = try {
                withContext(Dispatchers.IO) { lookFor(http, folder, game, listings, tops) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: Refused) {
                Out.i("games: GitHub refused (${refused.message}); the pictures wait")
                return
            } catch (failed: IOException) {
                Out.i("games: pictures not read (${failed.javaClass.simpleName})")
                return
            }
            val kept = withContext(Dispatchers.IO) {
                if (!listed(game.key)) {
                    // Deleted as its pictures came: they go too
                    Covers.files(folder, game.key).toList().forEach { it.delete() }
                    false
                } else {
                    keepCover(folder, game.key, entry)
                    true
                }
            }
            if (kept && (entry.optBoolean("card") || entry.optBoolean("hero"))) _pictures.update { it + 1 }
        }
    }

    private class Refused(why: String) : IOException(why)

    private fun ask(http: OkHttpClient, url: String): Pair<Int, ByteArray?> {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).build()
        http.newCall(request).execute().use { response ->
            if (response.code == 403 || response.code == 429) throw Refused("${response.code}")
            if (response.code >= 500) throw IOException("answered ${response.code}")
            return response.code to (if (response.isSuccessful) response.body?.bytes() else null)
        }
    }

    private fun listing(http: OkHttpClient, folder: File, repo: String, kind: String,
                        tops: HashMap<String, JSONObject?>): Covers.Listing {
        val kept = File(folder, "listings/${Covers.repoName(repo)} $kind.txt")
        if (kept.isFile && System.currentTimeMillis() - kept.lastModified() < Covers.LISTING_DAYS * 86_400_000L) {
            return Covers.Listing.fromLines(kept.readLines())
        }
        val top = tops.getOrPut(repo) {
            ask(http, Covers.API.format(Covers.repoName(repo), "HEAD")).second?.let { JSONObject(String(it)) }
        }
        val tree = top?.let { Covers.folderTree(it, Covers.KINDS.getValue(kind)) }
        val names = tree?.let { sha ->
            ask(http, Covers.API.format(Covers.repoName(repo), sha)).second?.let { Covers.treeNames(JSONObject(String(it))) }
        }.orEmpty()
        val listing = Covers.Listing(names)
        kept.parentFile?.mkdirs()
        kept.writeText(listing.lines())
        Out.i("games: listing of $repo $kind: ${names.size} pictures")
        return listing
    }

    /** A picture's PNG, a link followed one step; null when the repository has none of that name. */
    private fun picture(http: OkHttpClient, repo: String, kind: String, name: String): ByteArray? {
        var wanted = name
        repeat(2) {
            val (status, body) = ask(http, Covers.pictureUrl(repo, kind, wanted))
            if (status != 200 || body == null) return null
            if (Covers.isPng(body)) return body
            wanted = Covers.linkTarget(body) ?: return null
        }
        return null
    }

    /** Looks for a game's pictures and keeps them: covers.json's entry for it. */
    private fun lookFor(http: OkHttpClient, folder: File, game: Game, listings: HashMap<Pair<String, String>, Covers.Listing?>,
                        tops: HashMap<String, JSONObject?>): JSONObject {
        val system = Systems.BY_KEY.getValue(game.system)
        val stem = game.name.ifEmpty { Names.stem(File(game.path).name) }
        val entry = JSONObject().put("at", System.currentTimeMillis()).put("by", game.name).put("card", false).put("hero", false)
        val repos = (listOfNotNull(game.dat.takeIf { dat -> dat in system.thumbnails }) + system.thumbnails).distinct()
        for (repo in repos) {
            var name: String? = null
            for (kind in listOf("title", "snap", "box")) {
                val listing = listings.getOrPut(repo to kind) { listing(http, folder, repo, kind, tops) } ?: continue
                name = Covers.best(listing, stem, game.title)
                if (name != null) break
            }
            if (name == null) continue
            val (card, hero) = Covers.files(folder, game.key)
            card.parentFile?.mkdirs()
            val title = picture(http, repo, "title", name)
            val snap = picture(http, repo, "snap", name)
            val box = if (title == null && snap == null) picture(http, repo, "box", name) else null
            // The card: the title screen, else a shot, else the box; the hero: a shot, else the title screen
            keep(title ?: snap ?: box, card, minWidth = 440, maxWidth = 960)?.let { entry.put("card", true) }
            keep(snap ?: title, hero, minWidth = 900, maxWidth = 1100)?.let { entry.put("hero", true) }
            entry.put("name", name).put("repo", repo).put("v", System.currentTimeMillis())
            Out.i("games: pictures of ${game.system} found")
            return entry
        }
        return entry
    }

    /** A picture grown by whole pixels to [minWidth] (pixel art stays crisp), never past [maxWidth], kept as a PNG. */
    private fun keep(data: ByteArray?, target: File, minWidth: Int, maxWidth: Int): File? {
        data ?: return null
        val source = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val factor = Covers.growth(source.width, source.height, minWidth, maxWidth)
        val grown = if (factor > 1) Bitmap.createScaledBitmap(source, source.width * factor, source.height * factor, false) else source
        val out = ByteArrayOutputStream()
        grown.compress(Bitmap.CompressFormat.PNG, 100, out)
        if (grown !== source) grown.recycle()
        source.recycle()
        val part = File(target.parentFile, target.name + ".part")
        part.writeBytes(out.toByteArray())
        target.delete()
        return if (part.renameTo(target)) target else null
    }

    /** A game's pictures as kept: its card's and its hero's, or null each. */
    fun picturesOf(context: Context, key: String): Pair<File?, File?> {
        val (card, hero) = Covers.files(File(folder(context), "covers"), key)
        return card.takeIf { it.isFile } to hero.takeIf { it.isFile }
    }
}
