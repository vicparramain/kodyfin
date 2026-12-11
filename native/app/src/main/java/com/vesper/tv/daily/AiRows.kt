package com.vesper.tv.daily

import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.DailyAi
import com.vesper.tv.ai.Plain
import com.vesper.tv.ai.Theme
import com.vesper.tv.ai.Themes
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.OneEach
import com.vesper.tv.services.Service
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.services.PutAside
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * What one day's request to Gemini made ([DailyAi]): Elegidas para ti's titles with their reasons, in the
 * model's order; a reason for each carousel pick that has one; the themed rows; Para esta noche's title with
 * its reason.
 */
data class AiMade(val day: Long, val chosen: List<Pair<UUID, String>>, val reasons: Map<UUID, String>,
                  val themes: List<Theme>, val tonight: Pair<UUID, String>? = null)

/**
 * The daily AI pass's record: the last good set ([made]), the names the last days' themes had (the newest
 * first, which the next request is told not to say again), and the day's tries: how many ([tries], on
 * [triedDay]) and whether the day is over for it ([stopped]: Google refused the key or the request, or the
 * day's quota is spent).
 */
data class AiRecord(val made: AiMade? = null, val names: List<String> = emptyList(), val triedDay: Long = NEVER,
                    val tries: Int = 0, val stopped: Boolean = false) {
    companion object {
        const val NEVER = Long.MIN_VALUE
    }
}

/** A themed row as Inicio draws it: its name, the library's titles (ids, in the model's order) and the services' as cards. */
data class ThemeShown(val name: String, val ids: List<UUID>, val outside: List<Title>)

/** Today's AI rows for Inicio: Elegidas para ti (ids and reasons), the carousel's reasons, the themed rows, Para esta noche. */
data class AiShown(val chosen: List<Pair<UUID, String>>, val reasons: Map<UUID, String>, val themes: List<ThemeShown>,
                   val tonight: Pair<UUID, String>? = null)

/**
 * Elegidas para ti, Para esta noche, the carousel's reasons and the themed rows as the app keeps them (Kodyfin's ai.json and
 * themes): made once a day by [DailyKeeper] with a Gemini key, never as Inicio loads; a day Gemini gives
 * nothing shows the last good set, [KEEP_DAYS] days at most, and Inicio shows none of it before the first.
 * Pure but for the files [DailyKeeper] reads and writes.
 */
object AiRows {
    const val FILE = "ai-rows.json"
    /** Requests a day at most: one, and two more within the hours after an answer that did not come. */
    const val TRIES = 3
    /** The last good set shows this many days after it was made. */
    const val KEEP_DAYS = 3L
    /** Errors that end the day's tries: the next request would get the same. */
    val FINAL = setOf(AiKind.KEY, AiKind.REGION, AiKind.MODEL, AiKind.REQUEST, AiKind.BLOCKED)
    /** Inicio's rows (their keys, for Ajustes › Inicio and the order): Elegidas para ti, and the themed rows' switch. */
    const val CHOSEN_KEY = "picks"
    const val THEMED_KEY = "themed"
    /** The history read: the films played, the episodes played (for their series), the liked and saved at most. */
    const val FILMS_PLAYED = 300
    const val EPISODES_PLAYED = 500
    const val RATED = 300
    /** Ids asked for in one request (the episodes' series, the titles Kodyfin rated). */
    const val IDS_A_REQUEST = 100
    /** The library's films and series never played, the best rated first, a page at a time. */
    const val LIBRARY_PAGE = 500
    const val LIBRARY_MOST = 2000
    /** The ids of a children's library, a page at a time. */
    const val KIDS_PAGE = 1000
    /** A library whose name has one of these words (plain) is the children's: its titles are no one's picks. */
    private val KIDS_WORDS = setOf("infantil", "infantiles", "ninos", "ninas", "nino", "nina", "crios", "peques",
        "pequenos", "chavales", "kids", "children", "childrens")

    /** Whether a library is the children's, by its name. */
    fun kids(name: String?): Boolean = Plain.of(name).split(' ').any { it in KIDS_WORDS }

    /** The row key of the [n]-th themed row (0, 1, 2): stable by place, whatever the day's names. */
    fun themedKey(n: Int): String = "$THEMED_KEY:$n"

    /** Whether to ask today: not made today, and the day's tries not over. */
    fun due(record: AiRecord?, today: Long): Boolean {
        record ?: return true
        if (record.made?.day == today) return false
        if (record.triedDay != today) return true
        return !record.stopped && record.tries < TRIES
    }

    /** The set to show today: the last good one, while it is at most [KEEP_DAYS] days old. */
    fun current(record: AiRecord?, today: Long): AiMade? = record?.made?.takeIf { today - it.day in 0..KEEP_DAYS }

    /** The names the next request is told not to say again. */
    fun avoid(record: AiRecord?): List<String> = record?.names.orEmpty().take(Themes.MEMORY)

    private fun triesToday(record: AiRecord?, today: Long): Int = if (record?.triedDay == today) record.tries else 0

    /** The record after an answer: its set, and its themes' names before the last days'. */
    fun succeeded(record: AiRecord?, made: AiMade): AiRecord = AiRecord(made,
        Themes.remembered(made.themes.map { it.name }, record?.names.orEmpty()), made.day, triesToday(record, made.day) + 1)

    /** The record after a try that gave nothing: the last good set kept; [final], no more tries today. */
    fun failed(record: AiRecord?, today: Long, final: Boolean): AiRecord {
        val stopped = final || (record?.triedDay == today && record.stopped)
        return AiRecord(record?.made, record?.names.orEmpty(), today, triesToday(record, today) + 1, stopped)
    }

    /**
     * The set as Inicio shows it, the household's services as they are now: a themed row keeps the cards of a
     * service still theirs (a rental only while rentals count), none of them put aside, each drawn with its
     * service's logo.
     */
    fun shown(made: AiMade, chosen: List<Service>, rentals: Boolean, logos: Map<Int, String>,
              putAside: Set<TmdbRef> = emptySet()): AiShown {
        val keys = chosen.map { it.key }.toSet()
        // A set made before a name's check held drops the themes the check now refuses
        val themes = made.themes.filter { Themes.mayShow(it.name) }.map { theme ->
            val outside = Outside.kept(theme.cards, keys, rentals).filter { it.ref !in putAside }.mapNotNull { card ->
                chosen.firstOrNull { it.key == card.service }?.let { Outside.title(card, it, logos) }
            }
            ThemeShown(theme.name, theme.ids, outside)
        }
        return AiShown(made.chosen, made.reasons, themes, made.tonight)
    }

    /**
     * Inicio's rows with the AI rows' titles each shown once: Elegidas para ti and the themed rows leave out
     * what Top 10, Porque viste or an AI row before them shows (one title, one place among the suggestions);
     * Elegidas para ti then shows with [DailyAi.SHOWN_FEWEST] titles at least, a themed row with
     * [Themes.SHOWN_FEWEST].
     */
    fun withoutShown(rows: List<Row>, tmdbOf: (Title) -> String? = { null }): List<Row> {
        val suggested = OneEach(tmdbOf).apply {
            rows.filter { it.key == "top10" || it.key == "because" }.forEach { row -> row.titles.forEach { add(it) } }
        }
        val kept = ArrayList<Row>()
        for (row in rows) {
            val fewest = when {
                row.key == CHOSEN_KEY -> DailyAi.SHOWN_FEWEST
                row.key.startsWith("$THEMED_KEY:") -> Themes.SHOWN_FEWEST
                else -> {
                    kept += row
                    continue
                }
            }
            val titles = row.titles.filter { !suggested.met(it) }
            if (titles.size < fewest) continue
            titles.forEach { suggested.add(it) }
            kept += row.copy(titles = titles)
        }
        return kept
    }

    // ----- Kodyfin's records, kept by KodyfinImport -----

    /** The titles Kodyfin rated (its ratings.json, {item id: {"r": "down", "up" or "love"}}), whatever the rating. */
    fun rated(text: String?): List<UUID> {
        val json = jsonObject(text) ?: return emptyList()
        return json.keys().asSequence().filter { json.optJSONObject(it)?.optString("r") in RATINGS }.mapNotNull(::idOf).toList()
    }

    /** The services' titles a dismissed.json puts aside ({"titles": {"Movie:603": {...}}}, [PutAside]'s): no row offers them. */
    fun putAside(text: String?): Set<TmdbRef> = PutAside.refsOf(text)

    private val RATINGS = setOf("down", "up", "love")

    /** An item id as Jellyfin writes it ("1a2b…", 32 hex digits) or as a UUID's text. */
    internal fun idOf(text: String): UUID? {
        val hex = text.trim().replace("-", "")
        if (hex.length != 32 || !hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
        return UUID(java.lang.Long.parseUnsignedLong(hex.substring(0, 16), 16), java.lang.Long.parseUnsignedLong(hex.substring(16), 16))
    }

    private fun jsonObject(text: String?): JSONObject? = try {
        text?.let(::JSONObject)
    } catch (_: JSONException) {
        null
    }

    // ----- the file -----

    private const val VERSION = 1

    fun write(record: AiRecord): String {
        val json = JSONObject().put("version", VERSION).put("names", JSONArray(record.names))
            .put("tried", record.triedDay).put("tries", record.tries).put("stopped", record.stopped)
        record.made?.let { made ->
            json.put("made", JSONObject().put("day", made.day)
                .put("chosen", JSONArray(made.chosen.map { (id, reason) -> JSONObject().put("id", id.toString()).put("reason", reason) }))
                .put("reasons", JSONObject().apply { made.reasons.forEach { (id, reason) -> put(id.toString(), reason) } })
                .put("themes", JSONArray(made.themes.map { theme ->
                    JSONObject().put("name", theme.name).put("ids", JSONArray(theme.ids.map { it.toString() }))
                        .put("cards", JSONArray(theme.cards.map(Outside::writeCard)))
                })))
            made.tonight?.let { (id, reason) ->
                json.getJSONObject("made").put("tonight", JSONObject().put("id", id.toString()).put("reason", reason))
            }
        }
        return json.toString()
    }

    fun read(text: String): AiRecord? = try {
        val json = JSONObject(text)
        if (json.optInt("version") != VERSION) null else {
            val made = json.optJSONObject("made")?.let { data ->
                val chosen = data.optJSONArray("chosen")
                val reasons = data.optJSONObject("reasons")
                val themes = data.optJSONArray("themes")
                AiMade(data.getLong("day"),
                    (0 until (chosen?.length() ?: 0)).mapNotNull { at ->
                        val pick = chosen!!.optJSONObject(at) ?: return@mapNotNull null
                        val reason = pick.optString("reason").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        uuid(pick.optString("id"))?.let { it to reason }
                    },
                    reasons?.keys()?.asSequence()?.mapNotNull { key ->
                        val reason = reasons.optString(key).takeIf { it.isNotEmpty() }
                        uuid(key)?.let { id -> reason?.let { id to it } }
                    }?.toMap().orEmpty(),
                    (0 until (themes?.length() ?: 0)).mapNotNull { at ->
                        val theme = themes!!.optJSONObject(at) ?: return@mapNotNull null
                        val name = theme.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val ids = theme.optJSONArray("ids")
                        Theme(name, (0 until (ids?.length() ?: 0)).mapNotNull { uuid(ids!!.optString(it)) },
                            Outside.cards(theme.optJSONArray("cards")))
                    },
                    // A file from before Para esta noche has none
                    data.optJSONObject("tonight")?.let { night ->
                        val reason = night.optString("reason").takeIf { it.isNotEmpty() }
                        uuid(night.optString("id"))?.let { id -> reason?.let { id to it } }
                    })
            }
            val names = json.optJSONArray("names")
            AiRecord(made, (0 until (names?.length() ?: 0)).mapNotNull { names!!.optString(it).takeIf(String::isNotBlank) },
                json.optLong("tried", AiRecord.NEVER), json.optInt("tries"), json.optBoolean("stopped"))
        }
    } catch (_: JSONException) {
        null
    }

    private fun uuid(text: String): UUID? = runCatching { UUID.fromString(text) }.getOrNull()
}
