package com.vesper.tv.music

import org.json.JSONArray
import org.json.JSONObject

/**
 * YouTube Music's InnerTube answers as Vesper reads them (WEB_REMIX's, ANDROID_MUSIC's for timed lyrics), pure and tested
 * on invented answers of the shapes YouTube Music gave on 8 December 2026. It looks for the renderers it knows wherever
 * they are nested, so a wrapper YouTube adds or moves leaves the pages readable; what it does not know it leaves out.
 */
object MusicParse {
    // ----- small readers ------------------------------------------------------------------------------------

    /** A path of keys and indices into an answer; null where any step is missing. */
    internal fun at(node: Any?, vararg path: Any): Any? {
        var here = node
        for (step in path) {
            here = when {
                here is JSONObject && step is String -> here.opt(step)
                here is JSONArray && step is Int -> here.opt(step)
                else -> null
            } ?: return null
        }
        return here
    }

    internal fun obj(node: Any?, vararg path: Any): JSONObject? = at(node, *path) as? JSONObject
    internal fun arr(node: Any?, vararg path: Any): JSONArray? = at(node, *path) as? JSONArray
    internal fun str(node: Any?, vararg path: Any): String? = (at(node, *path) as? String)?.takeIf { it.isNotEmpty() }

    /** A text's words: its runs joined, or its simpleText. */
    internal fun text(node: JSONObject?): String {
        node ?: return ""
        node.optJSONArray("runs")?.let { runs -> return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() } }
        return node.optString("simpleText")
    }

    internal fun objects(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }

    /** The largest of a thumbnail list (the square covers come up to 544, an artist's banner to 2880). */
    internal fun cover(thumbnails: JSONArray?): String? =
        objects(thumbnails).maxByOrNull { it.optInt("width", 0) }?.optString("url")?.takeIf { it.isNotEmpty() }

    private fun thumbnailOf(renderer: JSONObject): String? =
        cover(arr(renderer, "thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails"))
            ?: cover(arr(renderer, "thumbnailRenderer", "musicThumbnailRenderer", "thumbnail", "thumbnails"))
            ?: cover(arr(renderer, "thumbnail", "croppedSquareThumbnailRenderer", "thumbnail", "thumbnails"))
            ?: cover(arr(renderer, "thumbnail", "thumbnails"))

    internal fun pageType(endpoint: JSONObject?): String? =
        str(endpoint, "browseEndpoint", "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType")

    private val DURATION = Regex("^\\d{1,2}(:\\d{2}){1,2}$")

    /** The words a line opens with to say what an item is, in YouTube Music's Spanish and English. */
    private val KINDS = setOf("canción", "vídeo", "video", "song", "episodio", "episode", "álbum", "album", "single", "ep", "lista",
        "playlist", "artista", "artist")

    /** "3:51" in seconds; null for anything else. */
    internal fun seconds(text: String?): Int? {
        val clean = text?.trim()?.takeIf { DURATION.matches(it) } ?: return null
        return clean.split(':').fold(0) { total, part -> total * 60 + part.toInt() }
    }

    // ----- items ---------------------------------------------------------------------------------------------

    /** A shelf's item, whichever renderer it comes in; null for what Vesper does not show. */
    internal fun item(wrapper: JSONObject): MusicItem? {
        wrapper.optJSONObject("musicTwoRowItemRenderer")?.let { return twoRow(it) }
        wrapper.optJSONObject("musicResponsiveListItemRenderer")?.let { return listItem(it) }
        // A YouTube podcast's episode, on a row of YouTube Music's Pódcasts (its show named under it)
        wrapper.optJSONObject("musicMultiRowListItemRenderer")?.let { return TubePodcasts.episodeRow(it, null) }
        wrapper.optJSONObject("playlistPanelVideoRenderer")?.let { return panelSong(it) }
        wrapper.optJSONObject("playlistPanelVideoWrapperRenderer")?.let { wrapped ->
            obj(wrapped, "primaryRenderer", "playlistPanelVideoRenderer")?.let { return panelSong(it) }
        }
        return null
    }

    /** A card (musicTwoRowItemRenderer): an album, a playlist or a mix, an artist, or a song that plays. */
    private fun twoRow(item: JSONObject): MusicItem? {
        val title = text(item.optJSONObject("title")).trim().takeIf { it.isNotEmpty() } ?: return null
        val subtitle = text(item.optJSONObject("subtitle")).trim()
        val cover = thumbnailOf(item)
        val endpoint = item.optJSONObject("navigationEndpoint")
        // A YouTube podcast's episode as a card: only with the show its line names
        if (TubePodcasts.playsEpisode(endpoint)) return TubePodcasts.episodeCard(item)
        str(endpoint, "watchEndpoint", "videoId")?.let { videoId ->
            val runs = objects(arr(item, "subtitle", "runs"))
            return Song(videoId, title, artistsOf(runs).ifEmpty { listOfNotNull(subtitle.substringBefore(" • ").trim().takeIf { it.isNotEmpty() }?.let { ArtistRef(null, it) }) },
                cover = cover, video = isVideo(endpoint))
        }
        val browse = str(endpoint, "browseEndpoint", "browseId") ?: return null
        val play = obj(item, "thumbnailOverlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
            "playNavigationEndpoint")
        val playlist = str(play, "watchPlaylistEndpoint", "playlistId") ?: str(play, "watchEndpoint", "playlistId")
        return when (pageType(endpoint)) {
            "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL" -> Artist(browse, title, subtitle, cover)
            "MUSIC_PAGE_TYPE_ALBUM", "MUSIC_PAGE_TYPE_AUDIOBOOK" ->
                Collection(browse, playlist, title, subtitle, cover, if (subtitle.startsWith("Single") || subtitle.startsWith("EP")) CollectionKind.SINGLE else CollectionKind.ALBUM)
            "MUSIC_PAGE_TYPE_PLAYLIST" -> Collection(browse, playlist ?: browse.removePrefix("VL"), title, subtitle, cover,
                if (browse.startsWith("VLRDTMAK") || browse.startsWith("VLRDAT") || browse.startsWith("RD")) CollectionKind.MIX else CollectionKind.PLAYLIST)
            // A YouTube podcast (its page lists its episodes); an episode's own page is not one Vesper opens
            "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" -> TubePodcasts.show(browse, title, TubePodcasts.authorOf(subtitle), cover)
            "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" -> null
            else -> if (browse.startsWith("MPRE")) Collection(browse, playlist, title, subtitle, cover, CollectionKind.ALBUM)
                else if (browse.startsWith("VL")) Collection(browse, playlist ?: browse.removePrefix("VL"), title, subtitle, cover, CollectionKind.PLAYLIST)
                else if (browse.startsWith("UC")) Artist(browse, title, subtitle, cover)
                else null
        }
    }

    private fun isVideo(endpoint: JSONObject?): Boolean {
        val type = str(endpoint, "watchEndpoint", "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig", "musicVideoType")
        return type != null && type != "MUSIC_VIDEO_TYPE_ATV"
    }

    /** The artists a line's runs link (an artist's channel), in order. */
    private fun artistsOf(runs: List<JSONObject>): List<ArtistRef> = runs.mapNotNull { run ->
        val endpoint = run.optJSONObject("navigationEndpoint") ?: return@mapNotNull null
        val id = str(endpoint, "browseEndpoint", "browseId") ?: return@mapNotNull null
        val type = pageType(endpoint)
        if (type == "MUSIC_PAGE_TYPE_ARTIST" || type == "MUSIC_PAGE_TYPE_USER_CHANNEL" || (type == null && id.startsWith("UC"))) {
            ArtistRef(id, run.optString("text").trim())
        } else null
    }

    private fun albumOf(runs: List<JSONObject>): AlbumRef? = runs.firstNotNullOfOrNull { run ->
        val id = str(run, "navigationEndpoint", "browseEndpoint", "browseId") ?: return@firstNotNullOfOrNull null
        if (id.startsWith("MPRE")) AlbumRef(id, run.optString("text").trim()) else null
    }

    /**
     * A row of a list (musicResponsiveListItemRenderer): a song, with its artists, album and length wherever its columns
     * put them (a search's "ROSALÍA • LUX • 3:16", Para ti's "Quevedo • 81 M reproducciones" and the album beside, a
     * playlist's fixed column for the length); else an album, a playlist or an artist by where it leads.
     */
    private fun listItem(item: JSONObject): MusicItem? {
        val columns = objects(item.optJSONArray("flexColumns")).map { obj(it, "musicResponsiveListItemFlexColumnRenderer", "text") }
        val fixed = objects(item.optJSONArray("fixedColumns")).map { obj(it, "musicResponsiveListItemFixedColumnRenderer", "text") }
        val title = text(columns.firstOrNull()).trim().takeIf { it.isNotEmpty() } ?: return null
        val play = obj(item, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint")
        val first = objects(arr(columns.firstOrNull(), "runs")).firstOrNull()?.optJSONObject("navigationEndpoint")
        val videoId = str(item, "playlistItemData", "videoId") ?: str(play, "watchEndpoint", "videoId") ?: str(first, "watchEndpoint", "videoId")
        val cover = thumbnailOf(item)
        // A YouTube podcast's episode (a search's Episodios): with its show, never as a song
        if (videoId != null && TubePodcasts.isEpisode(item)) return TubePodcasts.episodeItem(item)
        if (videoId != null) {
            val rest = columns.drop(1).flatMap { objects(arr(it, "runs")) }
            val restText = columns.drop(1).map { text(it) }
            val artists = artistsOf(rest).ifEmpty {
                // A line with no links: its first part that is neither the item's kind ("Canción", "Vídeo") nor a count
                restText.firstOrNull()?.split(" • ")?.map { it.trim() }
                    ?.firstOrNull { it.isNotEmpty() && it.lowercase() !in KINDS && !it.endsWith("reproducciones") && seconds(it) == null }
                    ?.let { listOf(ArtistRef(null, it)) }.orEmpty()
            }
            val length = (rest.map { it.optString("text") } + fixed.map { text(it) }).firstNotNullOfOrNull { seconds(it) }
            val explicit = objects(item.optJSONArray("badges")).any {
                str(it, "musicInlineBadgeRenderer", "icon", "iconType") == "MUSIC_EXPLICIT_BADGE"
            }
            return Song(videoId, title, artists, albumOf(rest), length, cover, explicit, isVideo(play ?: first))
        }
        val endpoint = item.optJSONObject("navigationEndpoint") ?: return null
        val browse = str(endpoint, "browseEndpoint", "browseId") ?: return null
        val subtitle = columns.drop(1).joinToString(" • ") { text(it).trim() }.trim()
        val playlist = str(play, "watchPlaylistEndpoint", "playlistId") ?: str(play, "watchEndpoint", "playlistId")
        return when (pageType(endpoint)) {
            "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL" -> Artist(browse, title, subtitle, cover)
            "MUSIC_PAGE_TYPE_ALBUM" -> Collection(browse, playlist, title, subtitle, cover,
                if (subtitle.startsWith("Single") || subtitle.startsWith("EP")) CollectionKind.SINGLE else CollectionKind.ALBUM)
            "MUSIC_PAGE_TYPE_PLAYLIST" -> Collection(browse, playlist ?: browse.removePrefix("VL"), title, subtitle, cover, CollectionKind.PLAYLIST)
            "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" -> TubePodcasts.show(browse, title, TubePodcasts.authorOf(subtitle), cover)
            else -> null
        }
    }

    /** A song of a queue (playlistPanelVideoRenderer): "ROSALÍA • LUX • 2025" under its name, its length apart. */
    private fun panelSong(item: JSONObject): Song? {
        val id = item.optString("videoId").takeIf { it.isNotEmpty() } ?: str(item, "navigationEndpoint", "watchEndpoint", "videoId") ?: return null
        val title = text(item.optJSONObject("title")).trim().takeIf { it.isNotEmpty() } ?: return null
        val runs = objects(arr(item, "longBylineText", "runs"))
        val artists = artistsOf(runs).ifEmpty {
            text(item.optJSONObject("shortBylineText")).trim().takeIf { it.isNotEmpty() }?.let { listOf(ArtistRef(null, it)) }.orEmpty()
        }
        return Song(id, title, artists, albumOf(runs), seconds(text(item.optJSONObject("lengthText"))), thumbnailOf(item),
            video = isVideo(item.optJSONObject("navigationEndpoint")))
    }

    // ----- shelves, wherever they are ---------------------------------------------------------------------

    private val SHELVES = listOf("musicCarouselShelfRenderer", "musicShelfRenderer", "gridRenderer", "musicPlaylistShelfRenderer")

    /** Every shelf in [root] with its items, in the answer's order; shelves are not looked into for more shelves. */
    internal fun shelves(root: Any?): List<Shelf> {
        val found = ArrayList<Shelf>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    for (name in SHELVES) {
                        node.optJSONObject(name)?.let { shelf ->
                            shelfOf(shelf)?.let(found::add)
                            return
                        }
                    }
                    for (key in node.keys()) walk(node.opt(key))
                }
                is JSONArray -> for (index in 0 until node.length()) walk(node.opt(index))
            }
        }
        walk(root)
        return found
    }

    private fun shelfOf(shelf: JSONObject): Shelf? {
        val header = obj(shelf, "header", "musicCarouselShelfBasicHeaderRenderer") ?: obj(shelf, "header", "gridHeaderRenderer")
        val title = text(header?.optJSONObject("title")).ifEmpty { text(shelf.optJSONObject("title")) }.trim()
        val strapline = text(header?.optJSONObject("strapline")).trim().takeIf { it.isNotEmpty() }
        val items = objects(shelf.optJSONArray("contents") ?: shelf.optJSONArray("items")).mapNotNull(::item)
        return if (items.isEmpty()) null else Shelf(title, items, strapline)
    }

    /** The token for more of a list: a continuation item at its end, or the old continuations' next. */
    internal fun more(root: Any?): String? {
        var token: String? = null
        fun walk(node: Any?) {
            if (token != null) return
            when (node) {
                is JSONObject -> {
                    str(node, "continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token")?.let { token = it; return }
                    str(node, "nextContinuationData", "continuation")?.let { token = it; return }
                    str(node, "nextRadioContinuationData", "continuation")?.let { token = it; return }
                    for (key in node.keys()) walk(node.opt(key))
                }
                is JSONArray -> for (index in 0 until node.length()) walk(node.opt(index))
            }
        }
        walk(root)
        return token
    }

    /**
     * The token for more of a list's own items: its shelf's or grid's, never its page's (a playlist page's own token
     * brings its related lists, which a list with 100 songs or fewer offers alone).
     */
    internal fun listMore(root: Any?): String? =
        (find(root, "musicPlaylistShelfRenderer") ?: find(root, "musicShelfRenderer") ?: find(root, "gridRenderer"))?.let(::more)

    // ----- pages ---------------------------------------------------------------------------------------------

    /** Para ti (browse FEmusic_home) or a page more of it: its rows and the token for the next ones. */
    fun home(answer: JSONObject): MusicHome {
        val more = obj(answer, "continuationContents", "sectionListContinuation")
        val sections = more ?: obj(answer, "contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content",
            "sectionListRenderer")
        return MusicHome(shelves(arr(sections, "contents")), str(sections, "continuations", 0, "nextContinuationData", "continuation"))
    }

    /** A library page (Tus listas, Álbumes, Artistas): every item of its shelves, and the token for more. */
    fun library(answer: JSONObject): Pair<List<MusicItem>, String?> {
        val items = shelves(answer).flatMap { it.items }
        return items to listMore(answer)
    }

    /** More of a library page or a playlist (a continuation's answer): its items and the next token. */
    fun continued(answer: JSONObject): Pair<List<MusicItem>, String?> {
        val appended = arr(answer, "onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems")
        if (appended != null) return objects(appended).mapNotNull(::item) to more(appended)
        val contents = obj(answer, "continuationContents")
        val inner = contents?.let { c -> c.keys().asSequence().mapNotNull { c.optJSONObject(it) }.firstOrNull() }
        val items = objects(inner?.optJSONArray("contents") ?: inner?.optJSONArray("items")).mapNotNull(::item)
        return items to str(inner, "continuations", 0, "nextContinuationData", "continuation")
    }

    /**
     * An album's or a playlist's page: its header (musicResponsiveHeaderRenderer, wrapped for one's own playlists) and its
     * songs; an album's songs take its cover and, with no artist of their own, its artist.
     */
    fun collection(id: String, answer: JSONObject): CollectionPage? {
        val header = find(answer, "musicResponsiveHeaderRenderer") ?: find(answer, "musicDetailHeaderRenderer")
        val title = text(header?.optJSONObject("title")).trim()
        val cover = header?.let(::thumbnailOf)
        val byRuns = objects(arr(header, "straplineTextOne", "runs"))
        val by = byRuns.firstOrNull()?.let { run ->
            ArtistRef(str(run, "navigationEndpoint", "browseEndpoint", "browseId"), run.optString("text").trim())
        }
        val shelf = shelves(obj(answer, "contents", "twoColumnBrowseResultsRenderer", "secondaryContents") ?: answer)
            .firstOrNull { it.items.any { item -> item is Song } }
        val songs = shelf?.items?.filterIsInstance<Song>().orEmpty().map { song ->
            song.copy(cover = song.cover ?: cover, artists = song.artists.ifEmpty { listOfNotNull(by) },
                album = song.album ?: if (id.startsWith("MPRE")) AlbumRef(id, title) else null)
        }
        if (title.isEmpty() && songs.isEmpty()) return null
        val play = find(header, "musicPlayButtonRenderer")?.optJSONObject("playNavigationEndpoint")
        val playlistId = str(play, "watchEndpoint", "playlistId") ?: str(play, "watchPlaylistEndpoint", "playlistId")
            ?: id.removePrefix("VL").takeIf { id.startsWith("VL") }
        val description = find(header, "musicDescriptionShelfRenderer")?.optJSONObject("description")?.let(::text)?.trim()
        return CollectionPage(id, title, text(header?.optJSONObject("subtitle")).trim(), text(header?.optJSONObject("secondSubtitle")).trim(),
            by?.takeIf { it.name.isNotEmpty() }, cover, playlistId, songs, listMore(obj(answer, "contents", "twoColumnBrowseResultsRenderer",
                "secondaryContents") ?: answer), description?.takeIf { it.isNotEmpty() })
    }

    /** An artist's page: their header (immersive, with the banner, or visual), Aleatorio and Mix, and their rows. */
    fun artist(id: String, answer: JSONObject): ArtistPage? {
        val header = obj(answer, "header", "musicImmersiveHeaderRenderer") ?: obj(answer, "header", "musicVisualHeaderRenderer")
            ?: find(answer, "musicImmersiveHeaderRenderer")
        val name = text(header?.optJSONObject("title")).trim().takeIf { it.isNotEmpty() } ?: return null
        val listeners = text(header?.optJSONObject("monthlyListenerCount")).trim()
        val subscribers = text(obj(header, "subscriptionButton", "subscribeButtonRenderer", "subscriberCountText")).trim()
        fun start(button: String): Start? {
            val endpoint = obj(header, button, "buttonRenderer", "navigationEndpoint") ?: return null
            val watch = endpoint.optJSONObject("watchEndpoint") ?: endpoint.optJSONObject("watchPlaylistEndpoint") ?: return null
            return Start(str(watch, "videoId"), str(watch, "playlistId"), str(watch, "params"))
        }
        val sections = obj(answer, "contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content")
        return ArtistPage(id, name, header?.let(::thumbnailOf), listeners.ifEmpty { subscribers }, shelves(sections),
            start("playButton"), start("startRadioButton"))
    }

    /** A search filtered to one kind: its shelf's items. */
    fun search(answer: JSONObject): List<MusicItem> = shelves(answer).flatMap { it.items }

    /** What plays next (next): the queue's songs, the token for more, the lyrics' page and the queue's playlist. */
    fun queue(answer: JSONObject): Queue {
        val tabs = arr(answer, "contents", "singleColumnMusicWatchNextResultsRenderer", "tabbedRenderer", "watchNextTabbedResultsRenderer", "tabs")
        val panel = obj(tabs, 0, "tabRenderer", "content", "musicQueueRenderer", "content", "playlistPanelRenderer")
            ?: obj(answer, "continuationContents", "playlistPanelContinuation")
        val songs = objects(panel?.optJSONArray("contents")).mapNotNull { item(it) as? Song }
        val lyrics = objects(tabs).firstNotNullOfOrNull { tab ->
            str(tab, "tabRenderer", "endpoint", "browseEndpoint", "browseId")?.takeIf { it.startsWith("MPLY") }
        }
        return Queue(songs, str(panel, "continuations", 0, "nextRadioContinuationData", "continuation")
            ?: str(panel, "continuations", 0, "nextContinuationData", "continuation"), lyrics, str(panel, "playlistId"),
            likes(answer))
    }

    /**
     * The Me gusta of the songs an answer names, by song: true for LIKE, false for INDIFFERENT and DISLIKE (a disliked song
     * is not among the liked). next says it for the song it answers about in its player's overlay
     * (playerOverlays.playerOverlayRenderer.actions[].likeButtonRenderer), and for each song of its queue in its menu
     * (menu.menuRenderer.topLevelButtons[].likeButtonRenderer.likeStatus, as ytmusicapi reads it); a list's rows carry it
     * the same way. A like button names its song (target.videoId), else it is the song around it, else the answer's own
     * (currentVideoEndpoint). A playlist's own like is no song's; an unknown status says nothing.
     */
    fun likes(answer: JSONObject): Map<String, Boolean> {
        val found = LinkedHashMap<String, Boolean>()
        fun read(button: JSONObject, around: String?) {
            val liked = when (button.optString("likeStatus")) {
                "LIKE" -> true
                "INDIFFERENT", "DISLIKE" -> false
                else -> return
            }
            val target = button.optJSONObject("target")
            val id = str(target, "videoId") ?: if (target?.has("playlistId") == true) return else around ?: return
            if (id !in found) found[id] = liked
        }
        fun walk(node: Any?, around: String?) {
            when (node) {
                is JSONObject -> {
                    // A queue's song names itself (videoId), a list's row its playlistItemData
                    val here = node.optString("videoId").takeIf { it.isNotEmpty() } ?: str(node, "playlistItemData", "videoId") ?: around
                    node.optJSONObject("likeButtonRenderer")?.let { read(it, here) }
                    for (key in node.keys()) if (key != "likeButtonRenderer") walk(node.opt(key), here)
                }
                is JSONArray -> for (index in 0 until node.length()) walk(node.opt(index), around)
            }
        }
        val current = str(answer, "currentVideoEndpoint", "watchEndpoint", "videoId")
        // The player's own first: the song the answer is about, whatever its queue's menu says
        walk(obj(answer, "playerOverlays"), current)
        walk(answer, current)
        return found
    }

    /**
     * A song's lyrics: ANDROID_MUSIC's timed ones (timedLyricsModel, each line at its start), or WEB_REMIX's plain text,
     * by lines; null where the answer holds none.
     */
    fun lyrics(answer: JSONObject): Lyrics? {
        val timed = obj(answer, "contents", "elementRenderer", "newElement", "type", "componentType", "model", "timedLyricsModel", "lyricsData")
        val data = arr(timed, "timedLyricsData")
        if (data != null && data.length() > 0) {
            val lines = objects(data).mapNotNull { line ->
                val words = line.optString("lyricLine").trim()
                val start = str(line, "cueRange", "startTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null
                LyricLine(start, if (words == "♪") "" else words)
            }
            if (lines.isNotEmpty()) return Lyrics(lines, synced = true, source = str(timed, "sourceMessage"))
        }
        val shelf = find(answer, "musicDescriptionShelfRenderer") ?: return null
        val words = text(shelf.optJSONObject("description")).replace("\r\n", "\n").trim()
        if (words.isEmpty()) return null
        return Lyrics(words.split('\n').map { LyricLine(-1, it.trim()) }, synced = false,
            source = text(shelf.optJSONObject("footer")).trim().takeIf { it.isNotEmpty() })
    }

    /** The history's ping of a song's player answer (playbackTracking.videostatsPlaybackUrl), if it has one. */
    fun playbackPing(answer: JSONObject): String? = str(answer, "playbackTracking", "videostatsPlaybackUrl", "baseUrl")

    /** The account's name as its menu says it (account/account_menu, signed in), else null. */
    fun accountName(answer: JSONObject): String? =
        find(answer, "activeAccountHeaderRenderer")?.optJSONObject("accountName")?.let(::text)?.trim()?.takeIf { it.isNotEmpty() }

    /** The first object named [name] anywhere in [root]. */
    internal fun find(root: Any?, name: String): JSONObject? {
        when (root) {
            is JSONObject -> {
                root.optJSONObject(name)?.let { return it }
                for (key in root.keys()) find(root.opt(key), name)?.let { return it }
            }
            is JSONArray -> for (index in 0 until root.length()) find(root.opt(index), name)?.let { return it }
        }
        return null
    }

    /**
     * The cover at another size: YouTube Music's addresses end in "=w544-h544-l90-rj" and serve any size asked; a radio
     * station's logo from Facebook or X too ([RadioLogo]), and a podcast's artwork from Apple ([PodcastArt]).
     */
    fun sized(url: String?, side: Int): String? = when {
        url != null && RadioLogo.handles(url) -> RadioLogo.sized(url, side)
        url != null && PodcastArt.handles(url) -> PodcastArt.sized(url, side)
        else -> resized(url, "=w$side-h$side-l90-rj")
    }

    /** A wide picture (an artist's banner, "=w1440-h600-p-l90-rj") at another size, cropped to it. */
    fun sizedWide(url: String?, width: Int, height: Int): String? = resized(url, "=w$width-h$height-p-l90-rj")

    private fun resized(url: String?, size: String): String? {
        url ?: return null
        val at = url.lastIndexOf("=w")
        return if (at > 0 && ("googleusercontent.com" in url || "ggpht.com" in url)) url.substring(0, at) + size else url
    }
}
