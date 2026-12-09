package com.vesper.tv

import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.tmdb.TmdbRead
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.trailer.From
import com.vesper.tv.trailer.RemoteTrailer
import com.vesper.tv.trailer.TmdbVideo
import com.vesper.tv.trailer.TrailerAsk
import com.vesper.tv.trailer.TrailerInfo
import com.vesper.tv.trailer.TrailerRef
import com.vesper.tv.trailer.Trailers
import com.vesper.tv.ui.CardChoices
import com.vesper.tv.ui.Choice
import com.vesper.tv.ui.MenuAt
import com.vesper.tv.youtube.AudioKind
import com.vesper.tv.youtube.GoogleVideoUrl
import com.vesper.tv.youtube.StreamFmt
import com.vesper.tv.youtube.StreamPick
import com.vesper.tv.youtube.YouTubeIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/**
 * Trailers (trailer/, youtube/): which of a title's trailers plays first, a YouTube link's id, the streams chosen for
 * the Streamer, googlevideo's pieces, TMDb's videos as read, what the Guard lets YouTube's reads do, and the card's
 * menu. Every id, key and title here is invented.
 */
class TrailersTest {
    private val title = UUID(0L, 7L)

    private fun video(key: String, language: String?, country: String? = null, type: String = "Trailer", official: Boolean = true,
                      size: Int = 1080, published: String = "2026-01-01", site: String = "YouTube") =
        TmdbVideo(key, site, type, language, country, official, size, published, "v $key")

    private fun keys(refs: List<TrailerRef>) = refs.map { if (it is TrailerRef.YouTube) it.videoId else "local" }

    @Test
    fun aLocalTrailerComesFirstThenSpainsSpanishThenJellyfinsLinksThenEnglishThenTeasers() {
        val info = TrailerInfo(local = 1, remote = listOf(RemoteTrailer("https://www.youtube.com/watch?v=jellyfinEN1", "Official Trailer")))
        val tmdb = listOf(
            video("teaserES001", "es", "ES", type = "Teaser"),
            video("trailerEN01", "en", "US"),
            video("trailerMX01", "es", "MX"),
            video("trailerES01", "es", "ES"),
            video("vimeoES0001", "es", "ES", site = "Vimeo"),
            video("featurete01", "en", "US", type = "Featurette"),
        )
        assertEquals(listOf("local", "trailerES01", "trailerMX01", "jellyfinEN1", "trailerEN01", "teaserES001"),
            keys(Trailers.order(info, title, tmdb)))
        // Without a local trailer, the title's id is no trailer
        assertEquals("trailerES01", keys(Trailers.order(TrailerInfo(), title, tmdb)).first())
    }

    @Test
    fun aJellyfinLinkNamedInSpanishGoesWithTheSpanishOnes() {
        val info = TrailerInfo(remote = listOf(
            RemoteTrailer("https://youtu.be/jellyfinEN2", "Trailer"),
            RemoteTrailer("https://www.youtube.com/watch?v=jellyfinES1&t=3", "Tráiler oficial (Español)")))
        val tmdb = listOf(video("trailerEN02", "en", "US"))
        val order = Trailers.order(info, title, tmdb)
        assertEquals(listOf("jellyfinES1", "jellyfinEN2", "trailerEN02"), keys(order))
        assertEquals(From.JELLYFIN, (order.first() as TrailerRef.YouTube).from)
        assertEquals("es", (order.first() as TrailerRef.YouTube).language)
    }

    @Test
    fun oneEntryAVideoAndTheStudiosOwnFirst() {
        val info = TrailerInfo(remote = listOf(RemoteTrailer("https://www.youtube.com/watch?v=trailerES03", null)))
        val tmdb = listOf(video("fanmadeES01", "es", "ES", official = false, size = 2160), video("trailerES03", "es", "ES"))
        assertEquals(listOf("trailerES03", "fanmadeES01"), keys(Trailers.order(info, title, tmdb)))
    }

    @Test
    fun aTrailersLanguageByItsName() {
        assertEquals("es", Trailers.languageOf("Tráiler oficial en ESPAÑOL"))
        assertEquals("es", Trailers.languageOf("Avance castellano"))
        assertEquals("en", Trailers.languageOf("Official Trailer #2"))
        assertNull(Trailers.languageOf("Tráiler"))
        assertNull(Trailers.languageOf(null))
    }

    @Test
    fun aYouTubeLinksId() {
        assertEquals("abcDEF12_-3", YouTubeIds.of("https://www.youtube.com/watch?v=abcDEF12_-3"))
        assertEquals("abcDEF12_-3", YouTubeIds.of("http://youtube.com/watch?feature=share&v=abcDEF12_-3"))
        assertEquals("abcDEF12_-3", YouTubeIds.of("https://youtu.be/abcDEF12_-3?si=xyz"))
        assertEquals("abcDEF12_-3", YouTubeIds.of("https://www.youtube-nocookie.com/embed/abcDEF12_-3"))
        assertEquals("abcDEF12_-3", YouTubeIds.of("abcDEF12_-3"))
        assertNull(YouTubeIds.of("https://vimeo.com/12345678"))
        assertNull(YouTubeIds.of("https://www.youtube.com/watch?v=short"))
        assertNull(YouTubeIds.of(""))
    }

    // ----- the streams chosen --------------------------------------------------------------------------------

    private fun picture(itag: Int, codec: String, height: Int, fps: Int = 24, bitrate: Int = 1_000_000) =
        StreamFmt("https://r1.googlevideo.com/videoplayback?itag=$itag", itag, if (codec.startsWith("avc")) "video/mp4" else "video/webm",
            codec, height * 16 / 9, height, fps, bitrate)

    private fun sound(itag: Int, codec: String, bitrate: Int, language: String? = null, kind: AudioKind = AudioKind.UNKNOWN) =
        StreamFmt("https://r1.googlevideo.com/videoplayback?itag=$itag", itag, if (codec == "opus") "audio/webm" else "audio/mp4",
            codec, bitrate = bitrate, language = language, kind = kind)

    @Test
    fun thePictureUpTo1080VP9FirstWhereTheDeviceDecodesItNeverAV1() {
        val formats = listOf(picture(137, "avc1.640028", 1080), picture(248, "vp9", 1080), picture(399, "av01.0.08M.08", 1080),
            picture(313, "vp9", 2160), picture(136, "avc1.4d401f", 720), picture(299, "avc1.64002a", 1080, fps = 60))
        assertEquals(248, StreamPick.video(formats, vp9 = true)?.itag)
        // Without a VP9 decoder, H.264 at the same height; 60 frames a second before 24 there
        assertEquals(299, StreamPick.video(formats, vp9 = false)?.itag)
        assertEquals(136, StreamPick.video(listOf(picture(136, "avc1.4d401f", 720), picture(399, "av01.0.08M.08", 1080)), vp9 = true)?.itag)
        assertNull(StreamPick.video(listOf(picture(399, "av01.0.08M.08", 1080)), vp9 = true))
    }

    @Test
    fun theSoundInSpanishWhereThereIsADubElseTheOriginalNeverTheDescription() {
        val formats = listOf(
            sound(140, "mp4a.40.2", 129_000, "en", AudioKind.ORIGINAL),
            sound(251, "opus", 140_000, "en", AudioKind.ORIGINAL),
            sound(250, "opus", 70_000, "en", AudioKind.ORIGINAL),
            sound(252, "opus", 141_000, "es", AudioKind.DUBBED),
            sound(253, "opus", 150_000, "en", AudioKind.DESCRIPTIVE),
        )
        assertEquals(252, StreamPick.audio(formats, "es")?.itag)
        assertEquals(251, StreamPick.audio(formats, "fr")?.itag)
        assertEquals(251, StreamPick.audio(formats.filter { it.itag != 252 }, "es")?.itag)
        // Opus before AAC at about the same bitrate; the higher first otherwise
        assertEquals(251, StreamPick.audio(listOf(sound(140, "mp4a.40.2", 129_000), sound(251, "opus", 135_000)))?.itag)
        assertEquals(140, StreamPick.audio(listOf(sound(140, "mp4a.40.2", 129_000), sound(249, "opus", 50_000)))?.itag)
    }

    @Test
    fun googlevideosPiecesNameTheirNumberAndBytes() {
        val url = "https://r3---sn-x.googlevideo.com/videoplayback?expire=1&itag=248&clen=80911999&dur=213.0"
        assertEquals(80_911_999L, GoogleVideoUrl.contentLength(url))
        assertNull(GoogleVideoUrl.contentLength("https://r3.googlevideo.com/videoplayback?itag=248"))
        assertEquals("$url&rn=1", GoogleVideoUrl.piece(url, 1, 0, -1))
        assertEquals("$url&rn=2&range=0-4194303", GoogleVideoUrl.piece(url, 2, 0, 4_194_303))
        assertEquals("$url&rn=3&range=100000-", GoogleVideoUrl.piece(url, 3, 100_000, -1))
    }

    @Test
    fun tmdbsVideosAsRead() {
        val body = """{"id":1,"results":[
            {"iso_639_1":"es","iso_3166_1":"ES","name":"Tráiler oficial","key":"trailerES01","site":"YouTube","size":1080,
             "type":"Trailer","official":true,"published_at":"2026-03-02T16:00:00.000Z"},
            {"iso_639_1":"en","iso_3166_1":"US","name":"Teaser","key":"teaserEN001","site":"YouTube","size":2160,
             "type":"Teaser","official":false,"published_at":"2025-11-20T16:00:00.000Z"},
            {"iso_639_1":null,"iso_3166_1":null,"name":"No key","key":"","site":"YouTube","type":"Trailer"}]}"""
        val videos = TmdbRead.videos(body)!!
        assertEquals(2, videos.size)
        assertEquals(TmdbVideo("trailerES01", "YouTube", "Trailer", "es", "ES", true, 1080, "2026-03-02T16:00:00.000Z",
            "Tráiler oficial"), videos[0])
        assertEquals(false, videos[1].official)
        assertNull(TmdbRead.videos("not json"))
    }

    // ----- the Guard: YouTube's reads, never a write to an account ----------------------------------------

    @Test
    fun theGuardLetsYouTubesReadsAndStreamsThroughAndNothingThatWrites() {
        for (path in listOf("/youtubei/v1/player", "/youtubei/v1/next", "/youtubei/v1/browse", "/youtubei/v1/search",
                "/youtubei/v1/visitor_id")) {
            assertNull(path, Guard.verdict("POST", path, host = "www.youtube.com"))
        }
        assertNull(Guard.verdict("POST", "/youtubei/v1/player", host = "youtubei.googleapis.com"))
        assertNull(Guard.verdict("POST", "/youtubei/v1/browse", host = "music.youtube.com"))
        assertNull(Guard.verdict("POST", "/youtubei/v1/music/get_search_suggestions", host = "music.youtube.com"))
        // The account menu, read for the account's name alone (Música leaves it out of its lines)
        assertNull(Guard.verdict("POST", "/youtubei/v1/account/account_menu", host = "music.youtube.com"))
        assertNull(Guard.verdict("POST", "/videoplayback", host = "rr3---sn-abc.googlevideo.com"))
        // Writes to the account, other routes, other hosts (a song's like alone goes, on YouTube Music's host: MusicLikesTest)
        for (path in listOf("/youtubei/v1/like/dislike", "/youtubei/v1/browse/edit_playlist",
                "/youtubei/v1/playlist/create", "/youtubei/v1/subscription/subscribe", "/youtubei/v1/feedback",
                "/youtubei/v1/account/set_setting", "/youtubei/v1/notification/record_interactions")) {
            assertNotNull(path, Guard.verdict("POST", path, host = "music.youtube.com"))
        }
        for (path in listOf("/youtubei/v1/like/like", "/youtubei/v1/like/removelike")) {
            assertNotNull(path, Guard.verdict("POST", path, host = "www.youtube.com"))
            assertNotNull(path, Guard.verdict("POST", path, host = "youtubei.googleapis.com"))
        }
        assertNotNull(Guard.verdict("POST", "/youtubei/v1/player", host = "music.example.org"))
        assertNotNull(Guard.verdict("POST", "/videoplayback", host = "googlevideo.com.example.org"))
        assertNotNull(Guard.verdict("DELETE", "/youtubei/v1/browse", host = "music.youtube.com"))
        // Reads are reads: history's ping and the lyrics' GETs
        assertNull(Guard.verdict("GET", "/api/stats/playback", host = "music.youtube.com"))
    }

    // ----- where Ver tráiler is offered -----------------------------------------------------------------------

    @Test
    fun aCardsMenuOffersTheTrailerAfterItsPageOrItsServiceNeverOnAnEpisode() {
        val film = Title(UUID(0L, 1L), Kind.MOVIE, "Polvo de cometa")
        val series = Title(UUID(0L, 2L), Kind.SERIES, "Bruma")
        val episode = Title(UUID(0L, 3L), Kind.EPISODE, "Bruma", episodeName = "El puente", seriesId = UUID(0L, 2L))
        val ref = TmdbRef(Kind.MOVIE, 990_002)
        val outside = Title(elsewhereId(ref), Kind.MOVIE, "Los años de Ébano", elsewhere = ElsewhereMark(ref, "filmin", "Filmin", null))
        fun of(title: Title, at: MenuAt = MenuAt.ROW) = CardChoices.of(title, at, false, false, false, false, trailer = true)
        assertEquals(listOf(Choice.PLAY, Choice.PAGE, Choice.TRAILER, Choice.ADD_TO_LIST, Choice.MARK_WATCHED), of(film))
        assertEquals(listOf(Choice.PAGE, Choice.TRAILER, Choice.ADD_TO_LIST, Choice.MARK_WATCHED), of(series))
        assertEquals(listOf(Choice.PLAY, Choice.SERIES, Choice.MARK_WATCHED), of(episode))
        assertEquals(listOf(Choice.WATCH_ON, Choice.TRAILER, Choice.ADD_TO_LIST, Choice.SEEN_IT, Choice.NOT_INTERESTED), of(outside))
        assertEquals(listOf(Choice.CONTINUE_ON, Choice.HIDE_SERVICE_CARD), of(outside, MenuAt.CONTINUE))
        // A service's title asks TMDb by its own id; Jellyfin's by the title's
        assertEquals(ref, TrailerAsk.of(outside).tmdb)
        assertNull(TrailerAsk.of(outside).titleId)
        assertEquals(TmdbRef(Kind.SERIES, 42), TrailerAsk.of(series, TrailerInfo(tmdb = 42)).tmdb)
    }
}
