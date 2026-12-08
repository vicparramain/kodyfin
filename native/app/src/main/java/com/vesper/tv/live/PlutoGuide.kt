package com.vesper.tv.live

import org.json.JSONObject
import java.time.OffsetDateTime

/**
 * Pluto TV's line-up and schedule as Vesper offers them, from the answers of its channels service (player/Pluto.kt
 * asks, with the anonymous session's token): which channels, by their categories ([LiveCatalog.PLUTO_GROUPS]), and
 * what each shows. Nothing here holds the session or boot's answer.
 */
object PlutoGuide {
    const val NAME = "Pluto TV"

    fun key(id: String) = "pluto:$id"

    fun idOf(key: String): String? = key.removePrefix("pluto:").takeIf { key.startsWith("pluto:") && it.isNotEmpty() }

    /**
     * The channels offered: each in the group of its first category that maps to one (categories that only gather
     * others aside), never one whose name says it is for adults, [LiveCatalog.PLUTO_PER_GROUP] a group at most in
     * Pluto's order (its numbers); the household's picks whatever the rule, its drops never.
     */
    fun lineup(channels: JSONObject, categories: JSONObject): List<Channel> {
        val groups = HashMap<String, Group>()
        val list = categories.optJSONArray("data")
        if (list != null) for (c in 0 until list.length()) {
            val category = list.optJSONObject(c) ?: continue
            val group = groupOf(category.optString("name")) ?: continue
            val ids = category.optJSONArray("channelIDs") ?: continue
            for (i in 0 until ids.length()) ids.optString(i).takeIf { it.isNotEmpty() }?.let { groups.putIfAbsent(it, group) }
        }
        val data = channels.optJSONArray("data") ?: return emptyList()
        val found = (0 until data.length()).mapNotNull { data.optJSONObject(it) }
            .filter { !it.optBoolean("plutoOfficeOnly") && it.optBoolean("isStitched", true) && it.optString("id").isNotEmpty() }
            .sortedBy { it.optInt("number", Int.MAX_VALUE) }
        val counts = HashMap<Group, Int>()
        return found.mapNotNull { channel ->
            val id = channel.optString("id")
            val name = channel.optString("name").trim()
            if (name.isEmpty() || id in LiveCatalog.PLUTO_DROP) return@mapNotNull null
            val picked = LiveCatalog.PLUTO_PICKS[id]
            val group = picked ?: groups[id] ?: return@mapNotNull null
            if (picked == null) {
                val folded = Genres.fold(name)
                if (LiveCatalog.PLUTO_DENY.any { it in folded }) return@mapNotNull null
                val count = counts[group] ?: 0
                if (count >= LiveCatalog.PLUTO_PER_GROUP) return@mapNotNull null
                counts[group] = count + 1
            }
            val key = key(id)
            Channel(key, name, group, Origin.PLUTO, logo = logo(channel), tone = LiveCatalog.toneOf(key))
        }
    }

    /** A category's group by the words of its name; none for one that only gathers others, or matches nothing. */
    fun groupOf(name: String): Group? {
        val folded = Genres.fold(name)
        if (folded.isBlank() || LiveCatalog.PLUTO_SKIP.any { it in folded } || LiveCatalog.PLUTO_DENY.any { it in folded }) return null
        return LiveCatalog.PLUTO_GROUPS.firstOrNull { (word, _) -> word in folded }?.second
    }

    /** A channel's logo: its colour one, else its plain one. */
    private fun logo(channel: JSONObject): String? {
        val images = channel.optJSONArray("images") ?: return null
        val byType = (0 until images.length()).mapNotNull { images.optJSONObject(it) }
            .associate { it.optString("type") to it.optString("url") }
        return listOf("colorLogoPNG", "solidLogoPNG", "logo").firstNotNullOfOrNull { type ->
            byType[type]?.takeIf { it.startsWith("https://") }
        }
    }

    /** The timelines' answer by channel key: each programme's times, its title and episode, plot, genre and picture. */
    fun programmes(timelines: JSONObject): Map<String, List<Programme>> {
        val data = timelines.optJSONArray("data") ?: return emptyMap()
        val out = LinkedHashMap<String, List<Programme>>()
        for (c in 0 until data.length()) {
            val entry = data.optJSONObject(c) ?: continue
            val id = entry.optString("channelId").takeIf { it.isNotEmpty() } ?: continue
            val items = entry.optJSONArray("timelines") ?: continue
            val programmes = (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val start = time(item.optString("start")) ?: return@mapNotNull null
                val stop = time(item.optString("stop")) ?: return@mapNotNull null
                val title = Xmltv.clean(item.optString("title")).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val episode = item.optJSONObject("episode")
                val name = episode?.optString("name")?.let(Xmltv::clean)
                    ?.takeIf { it.isNotEmpty() && !title.contains(it, ignoreCase = true) }
                val series = episode?.optJSONObject("series")
                val art = listOfNotNull(episode?.optJSONObject("featuredImage"), series?.optJSONObject("featuredImage"),
                    series?.optJSONObject("tile")).firstNotNullOfOrNull { it.optString("path").takeIf { path -> path.startsWith("https://") } }
                Programme(start, stop, title, name, episode?.optString("description")?.let(Xmltv::plot),
                    Genres.of(episode?.optString("genre")) ?: Genres.of(episode?.optString("subGenre")), art)
            }
            out[key(id)] = Schedule.tidy(programmes)
        }
        return out
    }

    /** A Pluto picture asked for at the size it is drawn: Pluto's image service crops and scales it. */
    fun sized(url: String, width: Int, height: Int): String {
        if (!url.contains("pluto.tv")) return url
        val bare = url.substringBefore('?')
        return "$bare?fit=crop&fm=jpg&q=75&w=$width&h=$height"
    }

    private fun time(text: String?): Long? =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() }
}
