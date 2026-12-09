package com.vesper.tv.live

import com.vesper.tv.services.Services
import org.json.JSONArray
import org.json.JSONObject

/** The channels Vesper plays itself, as the keeper last made them (LiveKeeper): the broadcasters', Samsung's, Pluto's, Rakuten's. */
class Lineup(val made: Long, val channels: List<Channel>) {
    fun find(key: String): Channel? = channels.firstOrNull { it.key == key }

    fun write(): String = JSONObject().put("made", made).put("channels", JSONArray().apply {
        for (channel in channels) put(JSONObject()
            .put("key", channel.key).put("name", channel.name).put("group", channel.group.name)
            .put("origin", channel.origin.name).put("short", channel.short).put("tone", channel.tone)
            .put("fps", channel.fps.toDouble())
            .apply {
                channel.stream?.let { put("stream", it) }
                channel.agent?.let { put("agent", it) }
                channel.logo?.let { put("logo", it) }
            })
    }).toString()

    companion object {
        /** As [write] wrote it; null for anything else. A channel of a group or origin this Vesper lacks is left out. */
        fun read(text: String?): Lineup? {
            val json = runCatching { JSONObject(text ?: return null) }.getOrNull() ?: return null
            val array = json.optJSONArray("channels") ?: return null
            val channels = (0 until array.length()).mapNotNull { index ->
                val o = array.optJSONObject(index) ?: return@mapNotNull null
                val group = Group.entries.firstOrNull { it.name == o.optString("group") } ?: return@mapNotNull null
                val origin = Origin.entries.firstOrNull { it.name == o.optString("origin") } ?: return@mapNotNull null
                val key = o.optString("key").takeIf { ':' in it } ?: return@mapNotNull null
                val name = o.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Channel(key, name, group, origin,
                    stream = o.optString("stream").takeIf { it.isNotEmpty() },
                    agent = o.optString("agent").takeIf { it.isNotEmpty() },
                    logo = o.optString("logo").takeIf { it.isNotEmpty() },
                    short = o.optString("short").ifEmpty { LiveCatalog.letters(name) },
                    tone = o.optInt("tone", 0).coerceIn(0, LiveCatalog.TONES - 1),
                    fps = o.optDouble("fps", 0.0).toFloat())
            }
            return Lineup(json.optLong("made"), channels)
        }

        /**
         * The lineup from today's sources: the broadcasters TDTChannels lists today ([streams], key to address), then
         * Samsung's, Pluto's and Rakuten's channels as their parsers made them.
         */
        fun of(made: Long, streams: Map<String, String>, samsung: List<Channel>, pluto: List<Channel>,
               rakuten: List<Channel> = emptyList()): Lineup {
            val broadcasters = LiveCatalog.BROADCASTERS.mapNotNull { b ->
                val stream = streams[b.key] ?: return@mapNotNull null
                // Spain's broadcasters send 25 or 50 frames a second: the display goes to 50 Hz before the first frame
                Channel(b.key, b.name, b.group, Origin.BROADCASTER, stream = stream, short = b.short, tone = b.tone, fps = 50f)
            }
            return Lineup(made, broadcasters + samsung + pluto + rakuten)
        }
    }
}

/** What Directo, the guide and the player's list offer: the lineup and the apps' channels, by group. */
object LiveChannels {
    /**
     * The channels offered: the lineup's, every app channel, opening its app where it is on the TV ([installed]:
     * package to name) and its Play Store page where it is not (the user, 8 December 2026: Telecinco's were missing),
     * and the broadcasters on YouTube live Vesper plays itself (La Séptima: LiveCatalog.ON_YOUTUBE, no app needed),
     * group by group in Directo's order, the broadcasters' and the apps' first ([LiveCatalog.ORDER]), then Rakuten's,
     * Samsung's and Pluto's in their own order. A channel two sources carry ([sameChannel]: RTVE's Somos Cine on Samsung,
     * Rakuten's Comedia there too) is offered once, from the first of them in that order: the broadcaster's own, else
     * Rakuten's, whose streams need no redirect the household's DNS may block.
     */
    fun offered(lineup: Lineup?, installed: Map<String, String>): List<Channel> {
        val apps = LiveCatalog.APPS.map { app ->
            val pkg = LiveCatalog.appOnTv(app, installed)
            Channel(app.key, app.name, app.group, Origin.APP, app = pkg, link = app.link, short = app.short, tone = app.tone,
                storeName = if (pkg == null) LiveCatalog.storeName(app) else null,
                storeLink = if (pkg == null) LiveCatalog.storeLink(app) else null)
        }
        val all = (lineup?.channels.orEmpty() + LiveCatalog.onYouTube() + apps).withIndex()
            .sortedWith(compareBy({ ORIGINS.getValue(it.value.origin) }, { it.index }))
            .distinctBy { it.value.key }.distinctBy { sameChannel(it.value) }
        val order = LiveCatalog.ORDER.withIndex().associate { it.value to it.index }
        return all.sortedWith(compareBy(
            { it.value.group.ordinal },
            { ORIGINS.getValue(it.value.origin) },
            { order[it.value.key] ?: Int.MAX_VALUE },
            { it.index },
        )).map { it.value }
    }

    /** Where each source's channels come in a group, and which source keeps a channel two of them carry. */
    private val ORIGINS = mapOf(Origin.BROADCASTER to 0, Origin.APP to 0, Origin.YOUTUBE to 0, Origin.LIBRARY to 0,
        Origin.RAKUTEN to 1, Origin.SAMSUNG to 2, Origin.PLUTO to 3)

    /**
     * A channel by its name, whichever source carries it: no case, accents or signs, without Rakuten's tail ("Comedia -
     * Rakuten TV") or RTVE's head ("RTVE Somos Cine"), which the sources add to the same channel.
     */
    fun sameChannel(channel: Channel): String {
        val plain = Services.plain(channel.name).removeSuffix("rakutentv")
        return if (plain.startsWith("rtve") && plain.length > 6) plain.removePrefix("rtve") else plain
    }

    /** Directo's rows: Favoritos first while any is marked (Los que marcaste, primero), then each group that has channels. */
    fun rows(channels: List<Channel>, favourites: Favourites): List<Pair<Group, List<Channel>>> {
        val marked = favourites.of(channels)
        val groups = channels.groupBy { it.group }
        return listOfNotNull(if (marked.isEmpty()) null else Group.FAVOURITES to marked) +
            Group.entries.filter { it != Group.FAVOURITES }.mapNotNull { group -> groups[group]?.let { group to it } }
    }

    /**
     * The channels whose programmes the guide keeps: the lineup's, every app's (offered with their app or not) and the
     * broadcasters' on YouTube live (La Séptima, whose programmes the merge dropped until 9 December 2026).
     */
    fun guided(lineup: Lineup?): Set<String> =
        (lineup?.channels.orEmpty().map { it.key } + LiveCatalog.APPS.map { it.key } + LiveCatalog.ON_YOUTUBE.map { it.key }).toSet()

    /** The guide's and the player's list order: the favourites first, then the rest as Directo lists them. */
    fun favouritesFirst(channels: List<Channel>, favourites: Favourites): List<Channel> =
        favourites.of(channels) + channels.filter { it.key !in favourites }
}
