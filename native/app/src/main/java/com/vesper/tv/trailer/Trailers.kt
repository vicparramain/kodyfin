package com.vesper.tv.trailer

import com.vesper.tv.youtube.YouTubeIds
import java.text.Normalizer
import java.util.UUID

/** Where a trailer comes from: a file the library keeps beside the title, or a YouTube video. */
sealed interface TrailerRef {
    /** A local trailer Jellyfin has for the title (/Items/{itemId}/LocalTrailers): the title it belongs to. */
    data class Local(val titleId: UUID) : TrailerRef

    /** A YouTube video: its id, its language where known ("es", "en"), its name, and who named it. */
    data class YouTube(val videoId: String, val language: String?, val name: String?, val from: From) : TrailerRef
}

enum class From { JELLYFIN, TMDB }

/** One of Jellyfin's RemoteTrailers (YouTube links it has from TMDb), as the item gives it. */
data class RemoteTrailer(val url: String, val name: String?)

/**
 * A TMDb video of a film or a series (/3/movie/{id}/videos, /3/tv/{id}/videos): its site's key, the site, its kind
 * (Trailer, Teaser...), its language and country, whether it is the studio's own, its height and when it came out.
 */
data class TmdbVideo(val key: String, val site: String, val type: String, val language: String?, val country: String?,
                     val official: Boolean, val size: Int, val published: String, val name: String)

/** What Jellyfin's item says of its trailers: its local ones, its YouTube links, and its TMDb id for TMDb's videos. */
data class TrailerInfo(val local: Int = 0, val remote: List<RemoteTrailer> = emptyList(), val tmdb: Int? = null)

/**
 * The order a title's trailers are tried in (the household's wish of 8 December 2026; Kodyfin's Trailers):
 *
 * 1. a local trailer the library has, played from Jellyfin;
 * 2. TMDb's trailers in Spanish, Spain's first (a dub of Latin America after it), the studio's own first;
 * 3. Jellyfin's own YouTube links (TMDb's, in the library's metadata language), one named in Spanish with the
 *    Spanish ones;
 * 4. TMDb's trailers in English;
 * 5. TMDb's teasers, Spanish first, then English.
 *
 * One entry a video, the first met. Only YouTube's videos: TMDb lists a few on Vimeo, which Vesper does not play.
 */
object Trailers {
    fun order(info: TrailerInfo, titleId: UUID?, tmdb: List<TmdbVideo>): List<TrailerRef> {
        val youtube = tmdb.filter { it.site.equals("YouTube", ignoreCase = true) && it.key.isNotBlank() }
        val trailers = youtube.filter { it.type.equals("Trailer", ignoreCase = true) }
        val teasers = youtube.filter { it.type.equals("Teaser", ignoreCase = true) }
        val remote = info.remote.mapNotNull { trailer ->
            YouTubeIds.of(trailer.url)?.let { TrailerRef.YouTube(it, languageOf(trailer.name), trailer.name, From.JELLYFIN) }
        }
        val list = buildList {
            if (info.local > 0 && titleId != null) add(TrailerRef.Local(titleId))
            addAll(best(trailers.filter { it.language == "es" }).map(::fromTmdb))
            addAll(remote.filter { it.language == "es" })
            addAll(remote.filter { it.language != "es" })
            addAll(best(trailers.filter { it.language == "en" }).map(::fromTmdb))
            addAll(best(teasers.filter { it.language == "es" }).map(::fromTmdb))
            addAll(best(teasers.filter { it.language == "en" }).map(::fromTmdb))
        }
        val seen = HashSet<String>()
        return list.filter { ref -> ref !is TrailerRef.YouTube || seen.add(ref.videoId) }
    }

    /** Spain's first, the studio's own first, the sharpest, the newest. */
    private fun best(videos: List<TmdbVideo>): List<TmdbVideo> = videos.sortedWith(
        compareByDescending<TmdbVideo> { it.country.equals("ES", ignoreCase = true) }
            .thenByDescending { it.official }
            .thenByDescending { it.size }
            .thenByDescending { it.published })

    private fun fromTmdb(video: TmdbVideo) = TrailerRef.YouTube(video.key, video.language, video.name, From.TMDB)

    /** A trailer's language by its name's words, as Jellyfin names none: "Tráiler oficial (Español)" is Spanish. */
    fun languageOf(name: String?): String? {
        val words = plain(name ?: return null).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.toSet()
        return when {
            words.any { it in SPANISH } -> "es"
            words.any { it in ENGLISH } -> "en"
            else -> null
        }
    }

    /** Words of a Spanish name ("tráiler" is both languages' once its accent goes, so it says nothing). */
    private val SPANISH = setOf("espanol", "castellano", "doblado", "subtitulado", "avance", "adelanto", "oficial", "espana")
    private val ENGLISH = setOf("official", "english")

    private fun plain(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Whether [ref]'s video is in Spanish, for the screen's line ("Tráiler · Español"); null when unknown. */
    fun spanish(ref: TrailerRef): Boolean? = when (ref) {
        is TrailerRef.Local -> null
        is TrailerRef.YouTube -> ref.language?.let { it == "es" }
    }
}
