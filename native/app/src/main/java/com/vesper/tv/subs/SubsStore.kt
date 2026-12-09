package com.vesper.tv.subs

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

/**
 * A subtitle file kept on the device: OpenSubtitles' file id, what its search said of it, the Jellyfin items it was put on
 * and when it was last used. The household's titles never leave the device: the items are Jellyfin's ids, in the app's
 * private files.
 */
data class KeptSubtitle(
    val fileId: Long,
    val language: String,
    val release: String,
    val hearingImpaired: Boolean = false,
    val machineTranslated: Boolean = false,
    val aiTranslated: Boolean = false,
    val foreignPartsOnly: Boolean = false,
    val items: List<String> = emptyList(),
    val usedMs: Long = 0L,
) {
    /** As a search's row: a file on the device needs no download. */
    fun result(): SubtitleResult = SubtitleResult(fileId, language, release, 0L, hearingImpaired, machineTranslated, aiTranslated,
        foreignPartsOnly)

    companion object {
        fun of(result: SubtitleResult, items: List<String>, usedMs: Long) = KeptSubtitle(result.fileId, result.language,
            result.release, result.hearingImpaired, result.machineTranslated, result.aiTranslated, result.foreignPartsOnly, items, usedMs)
    }
}

/**
 * The subtitle files downloaded from OpenSubtitles, kept in the app's private files (files/opensubtitles/: one <file id>.srt
 * each, and kept.json, which says what each is and which titles it went on), so a title offers them again with no download:
 * as its tracks from its start, and as "En la tele" in Buscar subtítulos, for any copy of it whose search finds the same file.
 * The newest [keep] files stay; an older one goes with its file.
 */
class SubsStore(private val folder: File, private val keep: Int = KEEP) {
    private val index = File(folder, "kept.json")

    /** The file of [fileId] on the device; null when it is not there. */
    @Synchronized
    fun file(fileId: Long): File? = File(folder, "$fileId.srt").takeIf { it.isFile && it.length() > 0 }

    /** What is kept of [fileId]; null when nothing. */
    @Synchronized
    fun kept(fileId: Long): KeptSubtitle? = read().firstOrNull { it.fileId == fileId }?.takeIf { file(it.fileId) != null }

    /** The files put on Jellyfin item [item], newest first, those whose file is still there. */
    @Synchronized
    fun keptFor(item: String): List<KeptSubtitle> =
        read().filter { item in it.items && file(it.fileId) != null }.sortedByDescending { it.usedMs }

    /** Keeps a downloaded file of [result]'s for [item]: the text written whole, then the index; the oldest beyond [keep] go. */
    @Synchronized
    fun keep(item: String, result: SubtitleResult, text: String, now: Long): File {
        folder.mkdirs()
        val target = File(folder, "${result.fileId}.srt")
        val fresh = File(folder, "${result.fileId}.srt.new")
        fresh.writeText(text)
        Files.move(fresh.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        note(item, result, now)
        return target
    }

    /** A file already on the device put on [item] (another copy of a title, or the same again); null when it is not there. */
    @Synchronized
    fun use(item: String, result: SubtitleResult, now: Long): File? {
        val file = file(result.fileId) ?: return null
        note(item, result, now)
        return file
    }

    private fun note(item: String, result: SubtitleResult, now: Long) {
        val all = read()
        val before = all.firstOrNull { it.fileId == result.fileId }
        val items = (listOf(item) + before?.items.orEmpty().filter { it != item }).take(ITEMS)
        val updated = (listOf(KeptSubtitle.of(result, items, now)) + all.filter { it.fileId != result.fileId })
            .sortedByDescending { it.usedMs }
        val (kept, dropped) = updated.withIndex().partition { it.index < keep }
        dropped.forEach { File(folder, "${it.value.fileId}.srt").delete() }
        write(kept.map { it.value })
    }

    private fun read(): List<KeptSubtitle> = runCatching {
        val files = JSONObject(index.readText()).optJSONArray("files") ?: JSONArray()
        (0 until files.length()).mapNotNull { at ->
            val entry = files.optJSONObject(at) ?: return@mapNotNull null
            val id = entry.optLong("file", -1L).takeIf { it > 0 } ?: return@mapNotNull null
            val items = entry.optJSONArray("items")?.let { list -> (0 until list.length()).map { list.optString(it) } }.orEmpty()
            KeptSubtitle(id, entry.optString("language"), entry.optString("release"), entry.optBoolean("impaired"),
                entry.optBoolean("machine"), entry.optBoolean("ai"), entry.optBoolean("foreign"),
                items.filter { it.isNotEmpty() }, entry.optLong("used"))
        }
    }.getOrDefault(emptyList())

    private fun write(kept: List<KeptSubtitle>) {
        folder.mkdirs()
        val files = JSONArray()
        kept.forEach { entry ->
            files.put(JSONObject().put("file", entry.fileId).put("language", entry.language).put("release", entry.release)
                .put("impaired", entry.hearingImpaired).put("machine", entry.machineTranslated).put("ai", entry.aiTranslated)
                .put("foreign", entry.foreignPartsOnly).put("items", JSONArray(entry.items)).put("used", entry.usedMs))
        }
        val fresh = File(folder, "kept.json.new")
        fresh.writeText(JSONObject().put("files", files).toString())
        Files.move(fresh.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        /** Files kept: an SRT is some tens of kilobytes, so a few megabytes at most. */
        const val KEEP = 120
        /** Titles a file remembers being put on (a film's copies, a title watched again). */
        private const val ITEMS = 8
    }
}

/**
 * The household's OpenSubtitles login kept on the device (files/opensubtitles/session.json, private): its token, the server
 * it names, until when it serves and whose it is (a hash of the key and the account, so another key or account starts
 * again), so a login is made once and not at every download (its own rule: login is "expensive", 1 a second, 10 a minute,
 * 30 an hour). An account OpenSubtitles refused is noted the same way: nothing logs in with it again until it changes.
 */
class SubsSession(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    /** A token for [whose] account, good until [untilMs], for the server [host]. */
    class Token(val token: String, val host: String, val untilMs: Long, val whose: String) {
        override fun toString(): String = "Token(${token.length} characters, $host)"
    }

    /** The kept token for [whose], while it has more than a few minutes left; else null. */
    @Synchronized
    fun valid(whose: String): Token? = read()?.optJSONObject("token")?.let { json ->
        Token(json.optString("token"), json.optString("host"), json.optLong("until"), json.optString("whose"))
    }?.takeIf { it.whose == whose && it.token.isNotEmpty() && it.untilMs - MARGIN_MS > clock() }

    @Synchronized
    fun keep(token: Token) = write((read() ?: JSONObject()).put("token", JSONObject().put("token", token.token)
        .put("host", token.host).put("until", token.untilMs).put("whose", token.whose)))

    /** The token no longer serves (OpenSubtitles said 401 to it). */
    @Synchronized
    fun drop() {
        read()?.let { json ->
            json.remove("token")
            write(json)
        }
    }

    /** Whether OpenSubtitles refused [whose] account: no login with it until the key or the account changes. */
    @Synchronized
    fun refused(whose: String): Boolean = read()?.optString("refused") == whose

    @Synchronized
    fun refuse(whose: String) = write((read() ?: JSONObject()).put("refused", whose).apply { remove("token") })

    private fun read(): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()

    private fun write(json: JSONObject) {
        file.parentFile?.mkdirs()
        val fresh = File(file.parentFile, file.name + ".new")
        fresh.writeText(json.toString())
        Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        /** A token is renewed this long before its end. */
        private const val MARGIN_MS = 10 * 60_000L
        /** Without an expiry in it, a token is trusted this long; with one, a day at most. */
        private const val DEFAULT_MS = 12 * 3_600_000L
        private const val LONGEST_MS = 24 * 3_600_000L

        /** Until when a fresh [token] serves: its JWT's exp, a day at most; [DEFAULT_MS] when it says none. */
        fun until(token: String, now: Long): Long {
            val exp = runCatching {
                val payload = token.split('.')[1]
                JSONObject(String(Base64.getUrlDecoder().decode(payload.trimEnd('=')), Charsets.UTF_8)).optLong("exp", 0L)
            }.getOrDefault(0L)
            return if (exp > 0) (exp * 1000L).coerceAtMost(now + LONGEST_MS) else now + DEFAULT_MS
        }

        /** Whose credentials these are, as the session keeps it: a hash, never the key, the name or the password. */
        fun whose(key: String, user: String?, password: String?): String {
            val digest = MessageDigest.getInstance("SHA-256").digest("$key\n${user.orEmpty()}\n${password.orEmpty()}".toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
