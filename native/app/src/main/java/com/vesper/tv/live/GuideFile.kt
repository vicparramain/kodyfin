package com.vesper.tv.live

import org.json.JSONArray
import org.json.JSONObject

/**
 * The guide as kept in the app's files (LiveKeeper): each channel's programmes as short arrays, and when each source
 * was last read, so that each is asked for again on its own schedule.
 */
object GuideFile {
    /** The sources' names in [read]'s and [write]'s map. */
    const val TDT = "tdt"
    const val DOBLEM = "doblem"
    const val SAMSUNG = "samsung"
    const val PLUTO = "pluto"
    const val RAKUTEN = "rakuten"

    class Kept(val guide: Guide, val sources: Map<String, Long>)

    fun write(kept: Kept): String {
        val channels = JSONObject()
        for ((key, programmes) in kept.guide.channels) {
            if (programmes.isEmpty()) continue
            channels.put(key, JSONArray().apply {
                for (p in programmes) put(JSONArray().put(p.start).put(p.stop).put(p.title)
                    .put(p.subtitle ?: "").put(p.plot ?: "").put(p.genre?.name ?: "").put(p.art ?: ""))
            })
        }
        return JSONObject().put("made", kept.guide.made).put("sources", JSONObject(kept.sources)).put("channels", channels).toString()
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
        return Kept(Guide(json.optLong("made"), out), sources)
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
