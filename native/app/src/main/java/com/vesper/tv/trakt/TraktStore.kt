package com.vesper.tv.trakt

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * What Vesper keeps of Trakt, in the app's private files under trakt/ (Kodyfin's service.kodyfin/trakt/): the account
 * (account.json), the sync's own record (state.json), Trakt's watched lists and ratings as last read (watched.json,
 * ratings.json), the films and series Trakt has watched for the rows to leave out (titles.json), the switch of the sync
 * both ways (sync.json, off until the household turns it on) and the outbox of ratings and Ya la he visto (outbox/).
 * Desconectar deletes the folder whole. Nothing here is ever logged.
 */
object TraktFiles {
    const val FOLDER = "trakt"
    const val ACCOUNT = "account.json"
    const val STATE = "state.json"
    const val WATCHED = "watched.json"
    const val RATINGS = "ratings.json"
    const val TITLES = "titles.json"
    const val SYNC = "sync.json"
    const val OUTBOX = "outbox"
    /** Trakt's calendar as last read, for Próximamente (Kodyfin's calendar.json). */
    const val CALENDAR = "calendar.json"

    fun read(folder: File, name: String): String? = File(folder, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    fun readObject(folder: File, name: String): JSONObject? = read(folder, name)?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** Whole or not at all: the new file takes the old one's place only once written. */
    fun write(folder: File, name: String, text: String) {
        val target = File(folder, name)
        target.parentFile?.mkdirs()
        val incoming = File(target.parentFile, "${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        incoming.writeText(text)
        if (!incoming.renameTo(target)) {
            target.delete()
            if (!incoming.renameTo(target)) {
                incoming.delete()
                throw java.io.IOException("not written: $name")
            }
        }
    }

    /** Whether the household turned the sync both ways on (Ajustes' Sincronizar lo visto con Trakt). */
    fun syncOn(folder: File): Boolean = readObject(folder, SYNC)?.optBoolean("on", false) == true

    fun setSync(folder: File, on: Boolean) = write(folder, SYNC, JSONObject().put("on", on).toString())

    /** The films and series Trakt has watched by TMDb id, as titles.json keeps them: {"titles": [["Movie", "603"], ...]}. */
    fun titlesText(titles: Set<TmdbRef>): String = JSONObject().put("titles", JSONArray().apply {
        titles.sortedWith(compareBy({ it.kind }, { it.id })).forEach { ref ->
            put(JSONArray().put(if (ref.kind == Kind.SERIES) "Series" else "Movie").put(ref.id.toString()))
        }
    }).toString()

    fun readTitles(text: String?): Set<TmdbRef> = runCatching {
        val titles = JSONObject(text ?: return emptySet()).optJSONArray("titles") ?: return emptySet()
        (0 until titles.length()).mapNotNullTo(HashSet()) { index ->
            val pair = titles.optJSONArray(index)?.takeIf { it.length() == 2 } ?: return@mapNotNullTo null
            val kind = when (pair.optString(0)) {
                "Movie" -> Kind.MOVIE
                "Series" -> Kind.SERIES
                else -> return@mapNotNullTo null
            }
            pair.optString(1).toIntOrNull()?.takeIf { it > 0 }?.let { TmdbRef(kind, it) }
        }
    }.getOrDefault(emptySet())

    /** Desconectar, and nothing else: everything Vesper kept of the account goes. */
    fun forgetAll(folder: File) {
        folder.deleteRecursively()
    }
}

/**
 * The account connected (Kodyfin's account.json): its token and when it ends (7 days; the refresh token serves once), its
 * name and username, when it was connected, a session id that tells this connection from the next, and [lost] once Trakt
 * refused a renewal (Ajustes then asks to connect again). Never printed whole.
 */
data class TraktAccount(
    val accessToken: String,
    val refreshToken: String,
    val createdAt: Long,
    val expiresAt: Long,
    val scope: String = "",
    val user: String = "",
    val username: String = "",
    val connectedAt: Long = createdAt,
    val session: String = UUID.randomUUID().toString().replace("-", ""),
    val lost: Boolean = false,
) {
    /** What Ajustes shows of it: its name, else its username. */
    val name: String get() = user.ifEmpty { username }

    /** Whose record the sync keeps: its username, else this connection's session. */
    val owner: String get() = username.ifEmpty { session }

    /** A renewal is due: less than [REFRESH_BEFORE] is left of the token. */
    fun refreshDue(now: Long): Boolean = refreshToken.isNotEmpty() && expiresAt - now < REFRESH_BEFORE

    /** The account with the token of a renewal. */
    fun refreshed(answer: JSONObject, now: Long): TraktAccount {
        val token = token(answer, now)
        return copy(accessToken = token.accessToken, refreshToken = token.refreshToken, createdAt = token.createdAt,
            expiresAt = token.expiresAt, scope = token.scope)
    }

    fun json(): JSONObject = JSONObject().put("access_token", accessToken).put("refresh_token", refreshToken)
        .put("created_at", createdAt).put("expires_at", expiresAt).put("scope", scope).put("user", user).put("username", username)
        .put("connected_at", connectedAt).put("session", session).put("lost", lost)

    override fun toString(): String = "TraktAccount(${name.length} characters, expires $expiresAt, lost $lost)"

    companion object {
        /** Seconds: a 7-day token is renewed when less than two days are left. */
        const val REFRESH_BEFORE = 2 * 86_400L

        /** The token of Trakt's answer (the sign-in's or a renewal's), with when it ends. */
        fun token(answer: JSONObject, now: Long): TraktAccount {
            val created = answer.optLong("created_at", 0L).takeIf { it > 0 } ?: now
            return TraktAccount(answer.optString("access_token"), answer.optString("refresh_token"), created,
                created + answer.optLong("expires_in", 0L), answer.optString("scope"))
        }

        /** The account after a sign-in: the token, the account's name and username (its settings), when it was connected. */
        fun connected(answer: JSONObject, settings: JSONObject?, now: Long): TraktAccount {
            val user = settings?.optJSONObject("user")
            val username = user?.optString("username").orEmpty().ifEmpty { user?.optJSONObject("ids")?.optString("slug").orEmpty() }
            return token(answer, now).copy(user = user?.optString("name").orEmpty().trim().ifEmpty { username }, username = username,
                connectedAt = now, lost = false)
        }

        fun read(json: JSONObject?): TraktAccount? {
            val token = json?.optString("access_token").orEmpty()
            if (json == null || token.isEmpty()) return null
            return TraktAccount(token, json.optString("refresh_token"), json.optLong("created_at"), json.optLong("expires_at"),
                json.optString("scope"), json.optString("user"), json.optString("username"), json.optLong("connected_at"),
                json.optString("session").ifEmpty { "-" }, json.optBoolean("lost", false))
        }
    }
}

/**
 * The sync's own record for the account connected (Kodyfin's traktservice.State, state.json): the ledger, the plays past
 * 80 % that wait for Trakt's history, the ratings Vesper sent ({key: rating}), where the next catch-up starts (epoch seconds)
 * and from which server and user, Trakt's activities when its lists were read, and the import's snapshot and the activities
 * then. Another account starts from nothing; with none, nothing is written. Its own lock: the live sends and the daily look
 * share it.
 */
class TraktState(private val folder: File) {
    /** A play past 80 % whose stop did not reach Trakt: it goes to the history. */
    data class Waiting(val ref: TraktRef, val at: Long, val from: Long)

    var owner: String? = null
        private set
    var ledger = Ledger()
        private set
    val waiting = ArrayList<Waiting>()
    val rated = HashMap<String, Int>()
    var since: Long? = null
    var source: String? = null
    var activities: JSONObject? = null
    var pulled: JSONObject? = null
    var pulledAt: JSONObject? = null

    init {
        load(TraktFiles.readObject(folder, TraktFiles.STATE) ?: JSONObject())
    }

    private fun load(data: JSONObject) {
        owner = data.optString("owner").takeIf { it.isNotEmpty() }
        ledger = Ledger(data.optJSONObject("ledger"))
        waiting.clear()
        data.optJSONArray("waiting")?.let { array ->
            for (index in 0 until array.length()) {
                val entry = array.optJSONObject(index) ?: continue
                val ref = TraktRef.read(entry.optJSONObject("ref")) ?: continue
                val at = entry.optLong("at", 0L).takeIf { it > 0 } ?: continue
                waiting += Waiting(ref, at, entry.optLong("from", at))
            }
        }
        rated.clear()
        data.optJSONObject("rated")?.let { json -> json.keys().forEach { key -> rated[key] = json.optInt(key) } }
        since = data.optLong("since", 0L).takeIf { it > 0 }
        source = data.optString("source").takeIf { it.isNotEmpty() }
        activities = data.optJSONObject("activities")
        pulled = data.optJSONObject("pulled")
        pulledAt = data.optJSONObject("pulled_at")
    }

    /** The record of [account]: another one's goes. False with none. */
    @Synchronized
    fun bind(account: TraktAccount?): Boolean {
        val next = account?.owner
        if (next != owner) {
            val stored = TraktFiles.readObject(folder, TraktFiles.STATE) ?: JSONObject()
            load(if (next != null && stored.optString("owner") == next) stored else JSONObject())
            owner = next
        }
        return next != null
    }

    /**
     * Written while its account is still the one connected: once Desconectar emptied the folder, work that began before
     * writes nothing. Plays that waited [WAITING_DAYS] for Trakt go.
     */
    @Synchronized
    fun save(now: Long) {
        val who = owner ?: return
        val account = TraktAccount.read(TraktFiles.readObject(folder, TraktFiles.ACCOUNT))
        if (account == null || account.owner != who) return
        waiting.removeAll { it.at < now - WAITING_DAYS * 86_400L }
        TraktFiles.write(folder, TraktFiles.STATE, JSONObject().put("owner", who).put("ledger", ledger.json())
            .put("waiting", JSONArray().apply {
                for (play in waiting) put(JSONObject().put("ref", play.ref.json()).put("at", play.at).put("from", play.from))
            })
            .put("rated", JSONObject().apply { rated.forEach { (key, value) -> put(key, value) } })
            .apply {
                since?.let { put("since", it) }
                source?.let { put("source", it) }
                activities?.let { put("activities", it) }
                pulled?.let { put("pulled", it) }
                pulledAt?.let { put("pulled_at", it) }
            }.toString())
    }

    companion object {
        /** A play that waited this long for Trakt goes. */
        const val WAITING_DAYS = 30L
    }
}

/**
 * Ratings and Ya la he visto on their way to Trakt (Kodyfin's outbox): a file each in trakt/outbox/, read in name order, sent
 * by the live sender while an account is connected and tried again while Trakt cannot be reached. Nothing is left when no
 * account is connected.
 */
object TraktOutbox {
    /** The files of Ya la he visto, beside the ratings'. */
    const val SEEN = "seen-"

    /** A rating of the household's three buttons for a Jellyfin film or series: 3, 7 or 10, or null to take it back. */
    data class Rating(val item: UUID, val series: Boolean, val rating: Int?, val at: Long)

    /** Ya la he visto on a title of the household's services: a film or a whole series, by its TMDb id. */
    data class Seen(val kind: Kind, val tmdb: Int, val title: String, val year: Int?, val at: Long)

    private fun box(folder: File) = File(folder, TraktFiles.OUTBOX)

    /** A name that sorts after every file already there, even within one millisecond (a rating and its taking back). */
    private fun name(folder: File, prefix: String, now: Long): String {
        val newest = box(folder).list().orEmpty().mapNotNull { it.removePrefix(prefix).take(13).toLongOrNull() }.maxOrNull() ?: 0L
        val stamp = maxOf(now * 1000, newest + 1)
        return "$prefix${stamp.toString().padStart(13, '0')}-${UUID.randomUUID().toString().take(8)}.json"
    }

    @Synchronized
    fun rate(folder: File, job: Rating) {
        val json = JSONObject().put("kind", "rating").put("item", job.item.toString()).put("series", job.series).put("at", job.at)
        job.rating?.let { json.put("rating", it) }
        TraktFiles.write(folder, "${TraktFiles.OUTBOX}/${name(folder, "", job.at)}", json.toString())
    }

    @Synchronized
    fun seen(folder: File, job: Seen) {
        val json = JSONObject().put("kind", "seen").put("media", if (job.kind == Kind.SERIES) "Series" else "Movie")
            .put("tmdb", job.tmdb).put("title", job.title).put("at", job.at)
        job.year?.let { json.put("year", it) }
        TraktFiles.write(folder, "${TraktFiles.OUTBOX}/${name(folder, SEEN, job.at)}", json.toString())
    }

    /** The ratings waiting, oldest first: (file, job), job null for a file that cannot be read (dropped). */
    fun ratings(folder: File): List<Pair<File, Rating?>> = files(folder) { !it.startsWith(SEEN) }.map { file ->
        file to runCatching {
            val json = JSONObject(file.readText())
            if (json.optString("kind") != "rating") null
            else Rating(UUID.fromString(json.getString("item")), json.optBoolean("series"),
                json.optInt("rating", 0).takeIf { it in 1..10 }, json.optLong("at"))
        }.getOrNull()
    }

    /** The titles marked Ya la he visto waiting, oldest first; job null for a file that cannot be read. */
    fun seen(folder: File): List<Pair<File, Seen?>> = files(folder) { it.startsWith(SEEN) }.map { file ->
        file to runCatching {
            val json = JSONObject(file.readText())
            val tmdb = json.optInt("tmdb", 0)
            if (json.optString("kind") != "seen" || tmdb <= 0) null
            else Seen(if (json.optString("media") == "Series") Kind.SERIES else Kind.MOVIE, tmdb, json.optString("title"),
                json.optInt("year", 0).takeIf { it > 0 }, json.optLong("at"))
        }.getOrNull()
    }

    fun pending(folder: File): Boolean = box(folder).list().orEmpty().any { it.endsWith(".json") }

    private fun files(folder: File, take: (String) -> Boolean): List<File> =
        box(folder).listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") && take(it.name) }.sortedBy { it.name }
}
