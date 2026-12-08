package com.vesper.tv.live

import org.json.JSONArray
import org.json.JSONObject

/**
 * The guide as kept in the app's files (LiveKeeper): each channel's programmes as short arrays, when each source was last
 * read and the channels it was read for, so that each is asked for again on its own schedule ([GuideDue]).
 */
object GuideFile {
    /** The sources' names in [read]'s and [write]'s map. */
    const val TDT = "tdt"
    const val DOBLEM = "doblem"
    const val SAMSUNG = "samsung"
    const val PLUTO = "pluto"
    const val RAKUTEN = "rakuten"

    class Kept(val guide: Guide, val sources: Map<String, Long>, val asked: Map<String, Set<String>> = emptyMap())

    fun write(kept: Kept): String {
        val channels = JSONObject()
        for ((key, programmes) in kept.guide.channels) {
            if (programmes.isEmpty()) continue
            channels.put(key, JSONArray().apply {
                for (p in programmes) put(JSONArray().put(p.start).put(p.stop).put(p.title)
                    .put(p.subtitle ?: "").put(p.plot ?: "").put(p.genre?.name ?: "").put(p.art ?: ""))
            })
        }
        val asked = JSONObject().apply { kept.asked.forEach { (source, keys) -> put(source, JSONArray(keys.sorted())) } }
        return JSONObject().put("made", kept.guide.made).put("sources", JSONObject(kept.sources)).put("asked", asked)
            .put("channels", channels).toString()
    }

    /** As [write] wrote it; null for anything else. A programme it cannot read is left out. */
    fun read(text: String?): Kept? {
        val json = runCatching { JSONObject(text ?: return null) }.getOrNull() ?: return null
        val channels = json.optJSONObject("channels") ?: return null
        val out = LinkedHashMap<String, List<Programme>>()
        for (key in channels.keys()) {
            val list = channels.optJSONArray(key) ?: continue
            out[key] = (0 until list.length()).mapNotNull { index ->
                val a = list.optJSONArray(index) ?: return@mapNotNull null
                val title = a.optString(2).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Programme(a.optLong(0), a.optLong(1), title,
                    a.optString(3).ifEmpty { null }, a.optString(4).ifEmpty { null },
                    a.optString(5).let { name -> Genre.entries.firstOrNull { it.name == name } },
                    a.optString(6).ifEmpty { null })
            }.filter { it.stop > it.start }
        }
        val sources = json.optJSONObject("sources")?.let { s -> s.keys().asSequence().associateWith { s.optLong(it) } }.orEmpty()
        // A file of before the channels asked for has none: each source is read once more for a channel it lacks now
        val asked = json.optJSONObject("asked")?.let { a ->
            a.keys().asSequence().associateWith { source ->
                a.optJSONArray(source)?.let { list -> (0 until list.length()).mapNotNull { list.optString(it).takeIf(String::isNotEmpty) } }
                    .orEmpty().toSet()
            }
        }.orEmpty()
        return Kept(Guide(json.optLong("made"), out), sources, asked)
    }

    /**
     * The guide with [fresh] programmes from one source over what was kept: each channel the source answered for
     * merged ([Schedule.merge]), what ended before [from] or starts after [to] dropped, channels not [offered] gone.
     */
    fun merged(kept: Guide, fresh: Map<String, List<Programme>>, from: Long, to: Long, offered: Set<String>, made: Long): Guide {
        val out = LinkedHashMap<String, List<Programme>>()
        for ((key, programmes) in kept.channels) if (key in offered) out[key] = programmes
        for ((key, programmes) in fresh) {
            if (key !in offered) continue
            out[key] = Schedule.merge(out[key].orEmpty(), Schedule.tidy(programmes), from)
        }
        return Guide(made, out.mapValues { (_, list) -> list.filter { it.stop > from && it.start < to } }.filterValues { it.isNotEmpty() })
    }
}

/**
 * When one of the guide's sources is read again (LiveKeeper): once it was read a day ago, as always; and sooner, at most
 * once an hour, when a channel offered with its guide in that source has nothing kept from now to [SOON_S] ahead and the
 * source was not read for it last time: a channel newly offered (a new pick, an app installed) or one whose key changed
 * (La Séptima's "app:laseptima" became "yt:laseptima" on 8 December 2026, and its guide showed only "En directo" until the
 * next day's read). A channel the source was read for and gave nothing waits for the next day's read, so a guide that
 * lacks a channel is never read every hour for it. Pure.
 */
object GuideDue {
    /** A source read longer ago than this is read again (the hourly look finds it the next day). */
    const val DAY_S = 20 * 3_600L
    /** A source is read again for a channel missing at most this often. */
    const val RETRY_S = 3_600L
    /** A channel's guide counts as there when it has something from now to this far ahead. */
    const val SOON_S = 3 * 3_600L

    /**
     * Whether a source is read again now: [read], when it was last read (null never); [asked], the channels it was read
     * for then; [wanted], the offered channels whose programmes come from it now; [guide], what is kept.
     */
    fun due(read: Long?, asked: Set<String>, wanted: Collection<String>, guide: Guide, now: Long): Boolean {
        if (read == null || now - read !in 0..DAY_S) return true
        if (now - read < RETRY_S) return false
        return wanted.any { it !in asked && !covered(guide[it], now) }
    }

    /** Whether a channel's programmes say anything about the next [SOON_S]. */
    fun covered(programmes: List<Programme>, now: Long): Boolean = programmes.any { it.stop > now && it.start < now + SOON_S }
}
