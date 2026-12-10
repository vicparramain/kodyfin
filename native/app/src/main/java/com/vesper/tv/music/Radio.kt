package com.vesper.tv.music

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** What a station's card says it is: one of the national stations, else its ambit in the list. */
enum class StationKind { NATIONAL, TALK, MUSIC, SPORTS, KIDS, REGIONAL }

/** One way to hear a station: its address (HTTPS) and whether it is HLS (a playlist) rather than a plain stream. */
data class RadioStream(val url: String, val hls: Boolean)

/**
 * A live radio station of Radio en directo (TDTChannels' radio list): its id (made from its name), its name, its logo,
 * its kind and, for a regional one, its autonomous community, and its HTTPS streams in the list's order (the next one
 * is tried when one fails).
 */
data class Station(
    val id: String,
    override val title: String,
    override val cover: String?,
    val kind: StationKind,
    val region: String? = null,
    val streams: List<RadioStream>,
) : MusicItem {
    override val key get() = "station:$id"
}

/**
 * TDTChannels' radio list (the project whose TV list En directo reads): countries, their ambits (Populares, Musicales,
 * Deportivas, Infantiles, then the autonomous communities), each with its stations (name, logo, options of a format and an
 * address). Spain's stations alone, and only those with an HTTPS stream: the national ones first, in the household's
 * order ([NATIONAL]), then the rest in the list's own order.
 */
object RadioList {
    const val URL = "https://www.tdtchannels.com/lists/radio.json"

    /**
     * The national stations in the order the household gave (9 December 2026: RNE, Radio 3, Cadena SER, COPE, Onda Cero,
     * Los40, Cadena 100, Europa FM, Rock FM, Kiss FM...), each by the names the list may give it. A station the list
     * renames beyond these still shows, among the rest.
     */
    private val NATIONAL: List<List<String>> = listOf(
        listOf("Radio Nacional", "RNE", "Radio Nacional de España", "RNE Radio Nacional"),
        listOf("Radio 3 RNE", "Radio 3", "RNE Radio 3"),
        listOf("Cadena SER", "SER"),
        listOf("COPE", "Cadena COPE"),
        listOf("Onda Cero"),
        listOf("LOS40", "Los 40", "Los 40 Principales"),
        listOf("Cadena 100"),
        listOf("Europa FM"),
        listOf("Rock FM"),
        listOf("Kiss FM"),
        listOf("Cadena Dial"),
        listOf("Radio 5 RNE", "Radio 5", "RNE Radio 5"),
        listOf("Radio Clásica RNE", "Radio Clásica", "RNE Radio Clásica"),
        listOf("esRadio"),
        listOf("Radio Marca"),
        listOf("MegaStar FM"),
        listOf("LOS40 Classic"),
        listOf("LOS40 Urban"),
        listOf("LOS40 Dance"),
        listOf("Hit FM"),
        listOf("Melodía FM"),
        listOf("Radiolé"),
        listOf("Radio María"),
    )

    /** Addresses of playlists Media3 cannot open (a .pls, an .asx...): their stations go by their other streams. */
    private val UNPLAYABLE = listOf(".pls", ".asx", ".m3u", ".xspf", ".ram")

    /** Spain's stations with an HTTPS stream, the national ones first. */
    fun stations(json: JSONObject): List<Station> {
        val found = ArrayList<Station>()
        val ids = HashSet<String>()
        val countries = json.optJSONArray("countries") ?: return emptyList()
        for (c in 0 until countries.length()) {
            val country = countries.optJSONObject(c) ?: continue
            if (country.text("name") != "Spain") continue
            val ambits = country.optJSONArray("ambits") ?: continue
            for (a in 0 until ambits.length()) {
                val ambit = ambits.optJSONObject(a) ?: continue
                val ambitName = ambit.text("name")?.trim().orEmpty()
                val kind = kindOf(ambitName)
                val channels = ambit.optJSONArray("channels") ?: continue
                for (i in 0 until channels.length()) {
                    val channel = channels.optJSONObject(i) ?: continue
                    val name = channel.text("name")?.replace(SPACES, " ")?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    val streams = streams(channel.optJSONArray("options"))
                    if (streams.isEmpty()) continue
                    val logo = channel.text("logo")?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
                    val base = slug(name).ifEmpty { "station" }
                    var id = base
                    var n = 2
                    while (!ids.add(id)) id = "$base-${n++}"
                    found += Station(id, name, logo, kind, ambitName.takeIf { kind == StationKind.REGIONAL && it.isNotEmpty() }, streams)
                }
            }
        }
        return ordered(found)
    }

    /** The national stations first, in [NATIONAL]'s order (each the first of its names in the list), then the rest as they came. */
    internal fun ordered(stations: List<Station>): List<Station> {
        val taken = HashSet<String>()
        val head = NATIONAL.mapNotNull { names ->
            val wanted = names.map(::normal).toSet()
            stations.firstOrNull { it.id !in taken && normal(it.title) in wanted }?.also { taken += it.id }
        }.map { it.copy(kind = StationKind.NATIONAL, region = null) }
        return head + stations.filter { it.id !in taken }
    }

    /** A station's HTTPS streams in the list's order, each once; plain http (Vesper sends none) and playlists left out. */
    private fun streams(options: JSONArray?): List<RadioStream> {
        options ?: return emptyList()
        val out = LinkedHashMap<String, RadioStream>()
        for (o in 0 until options.length()) {
            val option = options.optJSONObject(o) ?: continue
            val url = option.text("url")?.trim() ?: continue
            if (!url.startsWith("https://", ignoreCase = true)) continue
            val path = url.substringBefore('#').substringBefore('?').lowercase()
            if (UNPLAYABLE.any { path.endsWith(it) }) continue
            val hls = option.text("format").equals("m3u8", ignoreCase = true) || path.endsWith(".m3u8")
            out.putIfAbsent(url, RadioStream(url, hls))
        }
        return out.values.toList()
    }

    private fun kindOf(ambit: String): StationKind = when (normal(ambit)) {
        "populares" -> StationKind.TALK
        "musicales" -> StationKind.MUSIC
        "deportivas" -> StationKind.SPORTS
        "infantiles" -> StationKind.KIDS
        else -> StationKind.REGIONAL
    }

    /** A name to compare: no accents, lower case, single spaces. */
    internal fun normal(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(MARKS, "").lowercase().replace(SPACES, " ").trim()

    /** A name as an id: its letters and digits, dashes between. */
    internal fun slug(text: String): String = normal(text).replace(NOT_WORD, "-").trim('-')

    private val MARKS = Regex("\\p{Mn}+")
    private val SPACES = Regex("\\s+")
    private val NOT_WORD = Regex("[^a-z0-9]+")
}

/** A string value, or null where the key is missing or null (Android's org.json reads a null as "null"). */
private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key)

/**
 * A station as Vesper keeps it on the device: its id, name, kind, logo, region and HTTPS streams. One shape for the radio's
 * list ([RadioKept]) and Mi lista's music (MusicSaved), so a station saved there plays as the list's would.
 */
internal object StationJson {
    fun write(station: Station): JSONObject = JSONObject()
        .put("id", station.id).put("name", station.title).put("kind", station.kind.name)
        .apply {
            station.cover?.let { put("logo", it) }
            station.region?.let { put("region", it) }
        }
        .put("streams", JSONArray().apply {
            for (stream in station.streams) put(JSONObject().put("url", stream.url).put("hls", stream.hls))
        })

    /** As [write] wrote it; null for a station without an HTTPS stream or of a kind this Vesper lacks. */
    fun read(o: JSONObject): Station? {
        val id = o.text("id")?.takeIf { it.isNotEmpty() } ?: return null
        val name = o.text("name")?.takeIf { it.isNotEmpty() } ?: return null
        val kind = StationKind.entries.firstOrNull { it.name == o.text("kind") } ?: return null
        val list = o.optJSONArray("streams") ?: return null
        val streams = (0 until list.length()).mapNotNull { s ->
            val stream = list.optJSONObject(s) ?: return@mapNotNull null
            val url = stream.text("url")?.takeIf { it.startsWith("https://", ignoreCase = true) } ?: return@mapNotNull null
            RadioStream(url, stream.optBoolean("hls"))
        }
        if (streams.isEmpty()) return null
        return Station(id, name, o.text("logo")?.takeIf { it.startsWith("https://", ignoreCase = true) }, kind,
            o.text("region")?.takeIf { it.isNotEmpty() }, streams)
    }
}

/**
 * The list as Vesper keeps it on the device ("radio-stations.json"): when it was fetched ([made], 0 if never), when it
 * was last asked for ([tried]), and its stations.
 */
class RadioKept(val made: Long, val tried: Long, val stations: List<Station>) {
    fun write(): String = JSONObject().put("made", made).put("tried", tried).put("stations", JSONArray().apply {
        for (station in stations) put(StationJson.write(station))
    }).toString()

    companion object {
        /** A day between two fetches of the list; an hour between tries while none is kept. */
        const val DAY_MS = 24 * 3600_000L
        const val HOUR_MS = 3600_000L

        /** As [write] wrote it; null for anything else. A station without an HTTPS stream or a kind this Vesper lacks is left out. */
        fun read(text: String?): RadioKept? {
            val json = runCatching { JSONObject(text ?: return null) }.getOrNull() ?: return null
            val array = json.optJSONArray("stations") ?: return null
            val stations = (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(StationJson::read) }
            return RadioKept(json.optLong("made"), json.optLong("tried"), stations)
        }

        /**
         * Whether to ask TDTChannels again: never while the list kept is less than a day old, then once a day (a failed
         * try waits a day too), or once an hour while none is kept. A clock that went back asks at once.
         */
        fun due(made: Long, tried: Long, now: Long): Boolean {
            if (made > now || tried > now) return true
            if (made > 0 && now - made < DAY_MS) return false
            return now - tried >= if (made > 0) DAY_MS else HOUR_MS
        }
    }
}

/** A station's logo at the size it is drawn: Facebook's page pictures and X's profile pictures come in any size asked. */
object RadioLogo {
    fun sized(url: String, side: Int): String = when {
        url.contains("graph.facebook.com/", ignoreCase = true) -> {
            val px = side.coerceIn(48, 720)
            url.replace(WIDTH) { it.groupValues[1] + px }.replace(HEIGHT) { it.groupValues[1] + px }
        }
        url.contains("pbs.twimg.com/profile_images/", ignoreCase = true) && side > 200 -> url.replace(TWITTER, "_400x400.")
        else -> url
    }

    fun handles(url: String): Boolean =
        url.contains("graph.facebook.com/", ignoreCase = true) || url.contains("pbs.twimg.com/profile_images/", ignoreCase = true)

    private val WIDTH = Regex("([?&]width=)\\d+")
    private val HEIGHT = Regex("([?&]height=)\\d+")
    private val TWITTER = Regex("_(?:normal|bigger|mini|200x200)\\.")
}

/**
 * What a station's stream says plays now, as Sonando ahora's line: its ICY title ("Artista - Canción", as the stream
 * writes it), or an HLS stream's ID3 title and artist. Null where it tells nothing: empty, only the station's name, a
 * web address, a placeholder.
 */
object RadioNow {
    fun line(title: CharSequence?, artist: CharSequence?, station: String): String? {
        var song = title?.toString()?.replace(SPACES, " ")?.trim().orEmpty()
        var by = artist?.toString()?.replace(SPACES, " ")?.trim().orEmpty()
        // StreamTheWorld's and iHeart's way: Artista - text="Canción" song_spot="M" MediaBaseId="…" …
        TEXT.find(song)?.let { text ->
            val before = song.substring(0, text.range.first).trim().removeSuffix("-").trim()
            song = text.groupValues[1].trim()
            if (by.isEmpty()) by = before
        }
        val line = listOf(by, song).filter { it.isNotEmpty() && !it.all { c -> c == '-' || c.isWhitespace() } }
            .joinToString(" - ")
            .trim().removePrefix("-").removeSuffix("-").trim()
        if (line.none { it.isLetterOrDigit() }) return null
        val plain = RadioList.normal(line)
        if (plain == RadioList.normal(station) || plain in PLACEHOLDERS) return null
        if (plain.startsWith("http://") || plain.startsWith("https://") || plain.startsWith("www.")) return null
        return line
    }

    private val TEXT = Regex("text=\"([^\"]*)\"")
    private val SPACES = Regex("\\s+")
    private val PLACEHOLDERS = setOf("unknown", "untitled", "null", "undefined", "n/a", "stream", "live", "-", "desconocido")
}
