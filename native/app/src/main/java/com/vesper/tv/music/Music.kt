package com.vesper.tv.music

/** Someone a song or an album names: their channel's id on YouTube Music where it links one, and their name. */
data class ArtistRef(val id: String?, val name: String)

/** What can be on a shelf of YouTube Music: a song, an album or a playlist (a mix too), an artist. */
sealed interface MusicItem {
    val key: String
    val title: String
    val cover: String?
}

/**
 * A song (a YouTube video, a music video too): its id, name, who sings it, its album, its length in seconds, its
 * cover; [setVideoId] its place in a playlist where it has one.
 */
data class Song(
    val id: String,
    override val title: String,
    val artists: List<ArtistRef> = emptyList(),
    val album: AlbumRef? = null,
    val seconds: Int? = null,
    override val cover: String? = null,
    val explicit: Boolean = false,
    /** A video rather than a song (MUSIC_VIDEO_TYPE_OMV, UGC): the music video of a song, or anyone's upload. */
    val video: Boolean = false,
) : MusicItem {
    override val key get() = "song:$id"
    val byline: String get() = artists.joinToString(", ") { it.name }
}

data class AlbumRef(val id: String?, val name: String)

enum class CollectionKind { ALBUM, SINGLE, PLAYLIST, MIX, PODCAST }

/**
 * An album or a playlist (a mix, YouTube Music's own lists): its page's browse id, the playlist that plays it, its name,
 * the line under it ("Álbum · ROSALÍA · 2025", "Lista · 50 canciones"), its cover.
 */
data class Collection(
    val id: String,
    val playlistId: String?,
    override val title: String,
    val subtitle: String,
    override val cover: String?,
    val kind: CollectionKind,
) : MusicItem {
    override val key get() = "collection:$id"
}

/** An artist: their channel's browse id, name, the line under it ("Artista · 35,1 M usuarios mensuales"), their photo. */
data class Artist(val id: String, override val title: String, val subtitle: String, override val cover: String?) : MusicItem {
    override val key get() = "artist:$id"
}

/** A row of a page (Para ti's "Escuchar de nuevo", an artist's "Álbumes"): its name and its items. */
data class Shelf(val title: String, val items: List<MusicItem>, val subtitle: String? = null)

/** Para ti: its rows, and the token for the next ones. */
data class MusicHome(val shelves: List<Shelf>, val more: String?)

/** An album's or a playlist's page: its header, its songs and the token for more of them. */
data class CollectionPage(
    val id: String,
    val title: String,
    /** "Álbum · 2025", "Lista · Tú" */
    val subtitle: String,
    /** "15 canciones · 49 minutos" */
    val detail: String,
    /** Who made it: an album's artist, a playlist's author. */
    val by: ArtistRef?,
    val cover: String?,
    val playlistId: String?,
    val songs: List<Song>,
    val more: String?,
    val description: String? = null,
)

/** A way to start playing from a page: a song and the playlist (a radio, a shuffle) it starts. */
data class Start(val videoId: String?, val playlistId: String?, val params: String?)

/** An artist's page: name, their banner, the line under it, their rows, Aleatorio and Mix. */
data class ArtistPage(
    val id: String,
    val name: String,
    val banner: String?,
    val subtitle: String,
    val shelves: List<Shelf>,
    val shuffle: Start?,
    val radio: Start?,
)

/**
 * What plays next: the queue YouTube Music makes from a song or a playlist, the token for more, and its lyrics' page;
 * [likes] the Me gusta of the songs it names, where it says them (MusicParse.likes).
 */
data class Queue(val songs: List<Song>, val more: String?, val lyrics: String?, val playlistId: String?,
                 val likes: Map<String, Boolean> = emptyMap())

/** A line of lyrics at its moment (ms from the song's start); -1 where the lyrics have no times. */
data class LyricLine(val ms: Long, val text: String)

/** A song's lyrics: their lines, whether they follow the song (synced), and whose they are ("Fuente: LyricFind"). */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val source: String?)

/**
 * What a search found, each kind on its own: songs, albums, artists and playlists, podcasts (YouTube's shows first, then
 * Apple's directory's) and YouTube's episodes.
 */
data class MusicSearch(val query: String, val songs: List<Song>, val albums: List<Collection>, val artists: List<Artist>,
                       val playlists: List<Collection>, val podcasts: List<Podcast> = emptyList(),
                       val episodes: List<PodcastEpisode> = emptyList()) {
    val empty get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty() && podcasts.isEmpty() &&
        episodes.isEmpty()
}
