package com.vesper.tv

import com.vesper.tv.music.AccountWords
import com.vesper.tv.music.Artist
import com.vesper.tv.music.Collection
import com.vesper.tv.music.CollectionKind
import com.vesper.tv.music.InnerTube
import com.vesper.tv.music.Lrc
import com.vesper.tv.music.LrcLibRead
import com.vesper.tv.music.LyricLine
import com.vesper.tv.music.MusicAuth
import com.vesper.tv.music.MusicHome
import com.vesper.tv.music.MusicParse
import com.vesper.tv.music.MusicRecent
import com.vesper.tv.music.RecentMusic
import com.vesper.tv.music.Sealed
import com.vesper.tv.music.Shelf
import com.vesper.tv.music.Song
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

/**
 * YouTube Music in Vesper (music/): InnerTube's answers as read, in the shapes YouTube Music gave on 8 December 2026
 * (Para ti's rows, a search, an album, an artist, a queue, lyrics timed and plain), the session's hash, LRC and LRCLIB,
 * the sealing of the account, its name left out of the lines, and the recent listens. Every answer, id, name and cookie
 * here is invented.
 */
class MusicTest {
    private fun runs(vararg parts: Pair<String, JSONObject?>) = JSONObject().put("runs", JSONArray().apply {
        parts.forEach { (text, endpoint) -> put(JSONObject().put("text", text).apply { endpoint?.let { put("navigationEndpoint", it) } }) }
    })

    private fun browse(id: String, type: String) = JSONObject().put("browseEndpoint", JSONObject().put("browseId", id)
        .put("browseEndpointContextSupportedConfigs", JSONObject().put("browseEndpointContextMusicConfig", JSONObject().put("pageType", type))))

    private fun thumbs(base: String) = JSONObject().put("musicThumbnailRenderer", JSONObject().put("thumbnail", JSONObject()
        .put("thumbnails", JSONArray().put(JSONObject().put("url", "$base=w60-h60-l90-rj").put("width", 60))
            .put(JSONObject().put("url", "$base=w544-h544-l90-rj").put("width", 544)))))

    private fun flex(text: JSONObject) = JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", text))

    /** A song row as Para ti, a search and a playlist give it. */
    private fun songRow(id: String, title: String, line: JSONObject, extra: JSONObject? = null, fixed: String? = null) =
        JSONObject().put("musicResponsiveListItemRenderer", JSONObject()
            .put("thumbnail", thumbs("https://lh3.googleusercontent.com/cover$id"))
            .put("flexColumns", JSONArray().put(flex(runs(title to null))).put(flex(line)).apply { extra?.let { put(flex(it)) } })
            .apply { fixed?.let { put("fixedColumns", JSONArray().put(JSONObject().put("musicResponsiveListItemFixedColumnRenderer",
                JSONObject().put("text", runs(it to null))))) } }
            .put("playlistItemData", JSONObject().put("videoId", id)))

    private fun card(title: String, subtitle: String, endpoint: JSONObject, playlist: String? = null) =
        JSONObject().put("musicTwoRowItemRenderer", JSONObject()
            .put("thumbnailRenderer", thumbs("https://lh3.googleusercontent.com/card${title.length}"))
            .put("title", runs(title to null)).put("subtitle", runs(subtitle to null)).put("navigationEndpoint", endpoint)
            .apply {
                playlist?.let {
                    put("thumbnailOverlay", JSONObject().put("musicItemThumbnailOverlayRenderer", JSONObject().put("content",
                        JSONObject().put("musicPlayButtonRenderer", JSONObject().put("playNavigationEndpoint",
                            JSONObject().put("watchPlaylistEndpoint", JSONObject().put("playlistId", it)))))))
                }
            })

    private fun carousel(title: String, vararg items: JSONObject) = JSONObject().put("musicCarouselShelfRenderer", JSONObject()
        .put("header", JSONObject().put("musicCarouselShelfBasicHeaderRenderer", JSONObject().put("title", runs(title to null))))
        .put("contents", JSONArray().apply { items.forEach { put(it) } }))

    private val artistLaria = browse("UCinventadoLaria000000000", "MUSIC_PAGE_TYPE_ARTIST")
    private val albumFaro = browse("MPREb_inventadoFaro", "MUSIC_PAGE_TYPE_ALBUM")

    @Test
    fun paraTisRowsSongsAlbumsAndPlaylistsAndTheTokenForMore() {
        val answer = JSONObject().put("contents", JSONObject().put("singleColumnBrowseResultsRenderer", JSONObject().put("tabs",
            JSONArray().put(JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject().put("sectionListRenderer",
                JSONObject().put("contents", JSONArray()
                    .put(carousel("Selección rápida",
                        songRow("vidA0000001", "Mareas", runs("Laria" to artistLaria, " • 1,2 M reproducciones" to null),
                            runs("El faro" to albumFaro))))
                    .put(carousel("Escuchar de nuevo",
                        card("El faro", "Álbum • Laria", albumFaro, "OLAK5uy_inventado01"),
                        card("Noches de agosto", "Lista • 40 canciones", browse("VLPLinventado000002", "MUSIC_PAGE_TYPE_PLAYLIST")),
                        card("Mi mix 1", "Laria, Brisa y más", browse("VLRDTMAKinventado03", "MUSIC_PAGE_TYPE_PLAYLIST")),
                        card("Laria", "Artista", artistLaria))))
                .put("continuations", JSONArray().put(JSONObject().put("nextContinuationData", JSONObject().put("continuation", "TOKEN1")))))))))))
        val home = MusicParse.home(answer)
        assertEquals(listOf("Selección rápida", "Escuchar de nuevo"), home.shelves.map { it.title })
        assertEquals("TOKEN1", home.more)
        val song = home.shelves[0].items.single() as Song
        assertEquals("vidA0000001", song.id)
        assertEquals("Mareas", song.title)
        assertEquals(listOf("Laria"), song.artists.map { it.name })
        assertEquals("UCinventadoLaria000000000", song.artists.single().id)
        assertEquals("El faro", song.album?.name)
        assertEquals("https://lh3.googleusercontent.com/covervidA0000001=w544-h544-l90-rj", song.cover)
        val (album, list, mix, artist) = home.shelves[1].items
        assertEquals(CollectionKind.ALBUM, (album as Collection).kind)
        assertEquals("OLAK5uy_inventado01", album.playlistId)
        assertEquals(CollectionKind.PLAYLIST, (list as Collection).kind)
        assertEquals("PLinventado000002", list.playlistId)
        assertEquals(CollectionKind.MIX, (mix as Collection).kind)
        assertTrue(artist is Artist)
        // The recent listens: Escuchar de nuevo's albums, lists and mixes, never an artist
        assertEquals(listOf("El faro", "Noches de agosto", "Mi mix 1"), MusicRecent.listenAgain(home).map { it.title })
    }

    @Test
    fun aSearchsSongsWithArtistAlbumAndLength() {
        val shelf = JSONObject().put("musicShelfRenderer", JSONObject().put("title", runs("Canciones" to null)).put("contents", JSONArray()
            .put(songRow("vidB0000002", "Brisa", runs("Laria" to artistLaria, " y " to null, "Coral" to browse("UCinventadoCoral000000000",
                "MUSIC_PAGE_TYPE_ARTIST"), " • " to null, "El faro" to albumFaro, " • " to null, "3:16" to null),
                runs("26 M reproducciones" to null)))
            .put(songRow("vidC0000003", "Sin enlace", runs("Canción" to null, " • " to null, "Nadie" to null, " • " to null, "4:05" to null)))))
        val found = MusicParse.search(JSONObject().put("contents", JSONObject().put("tabbedSearchResultsRenderer", JSONObject().put("tabs",
            JSONArray().put(JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject().put("sectionListRenderer",
                JSONObject().put("contents", JSONArray().put(shelf)))))))))).filterIsInstance<Song>()
        assertEquals(2, found.size)
        assertEquals(listOf("Laria", "Coral"), found[0].artists.map { it.name })
        assertEquals("Laria, Coral", found[0].byline)
        assertEquals("MPREb_inventadoFaro", found[0].album?.id)
        assertEquals(196, found[0].seconds)
        // No links: the line's first part that is no kind of item
        assertEquals(245, found[1].seconds)
        assertEquals(listOf("Nadie"), found[1].artists.map { it.name })
    }

    @Test
    fun anAlbumsPageItsHeaderAndSongsWithItsCoverAndArtist() {
        val header = JSONObject().put("musicResponsiveHeaderRenderer", JSONObject()
            .put("title", runs("El faro" to null)).put("subtitle", runs("Álbum" to null, " • " to null, "2025" to null))
            .put("secondSubtitle", runs("2 canciones" to null, " • " to null, "7 minutos" to null))
            .put("straplineTextOne", runs("Laria" to artistLaria))
            .put("thumbnail", thumbs("https://lh3.googleusercontent.com/faro"))
            .put("buttons", JSONArray().put(JSONObject().put("musicPlayButtonRenderer", JSONObject().put("playNavigationEndpoint",
                JSONObject().put("watchEndpoint", JSONObject().put("videoId", "vidD0000004").put("playlistId", "OLAK5uy_inventado01")))))))
        val tracks = JSONObject().put("musicShelfRenderer", JSONObject().put("contents", JSONArray()
            .put(JSONObject().put("musicResponsiveListItemRenderer", JSONObject()
                .put("flexColumns", JSONArray().put(flex(runs("Mareas" to null))).put(flex(runs("" to null))))
                .put("fixedColumns", JSONArray().put(JSONObject().put("musicResponsiveListItemFixedColumnRenderer",
                    JSONObject().put("text", runs("3:51" to null)))))
                .put("playlistItemData", JSONObject().put("videoId", "vidD0000004"))))
            .put(songRow("vidE0000005", "Coral", runs("Laria" to artistLaria, " y " to null, "Coral" to null), fixed = "3:09"))))
        val answer = JSONObject().put("contents", JSONObject().put("twoColumnBrowseResultsRenderer", JSONObject()
            .put("tabs", JSONArray().put(JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject().put("sectionListRenderer",
                JSONObject().put("contents", JSONArray().put(header)))))))
            .put("secondaryContents", JSONObject().put("sectionListRenderer", JSONObject().put("contents", JSONArray().put(tracks))
                .put("continuations", related())))))
        val page = MusicParse.collection("MPREb_inventadoFaro", answer)!!
        assertEquals("El faro", page.title)
        assertEquals("Álbum • 2025", page.subtitle)
        assertEquals("2 canciones • 7 minutos", page.detail)
        assertEquals("Laria", page.by?.name)
        assertEquals("OLAK5uy_inventado01", page.playlistId)
        assertEquals(listOf("vidD0000004", "vidE0000005"), page.songs.map { it.id })
        // A track with no cover nor artist of its own takes the album's
        assertEquals("https://lh3.googleusercontent.com/faro=w544-h544-l90-rj", page.songs[0].cover)
        assertEquals(listOf("Laria"), page.songs[0].artists.map { it.name })
        assertEquals(231, page.songs[0].seconds)
        assertEquals("El faro", page.songs[0].album?.name)
        assertEquals(189, page.songs[1].seconds)
        // The page's own token brings its related lists, not more songs: an album of two songs has no more
        assertNull(page.more)
    }

    private fun related() = JSONArray().put(JSONObject().put("nextContinuationData", JSONObject().put("continuation", "RELATED1")))

    @Test
    fun aLongPlaylistGoesOnByItsShelfsTokenNotItsPages() {
        val shelf = JSONObject().put("musicPlaylistShelfRenderer", JSONObject().put("playlistId", "PLinventada0001").put("contents", JSONArray()
            .put(songRow("vidJ0000010", "Bajamar", runs("Laria" to artistLaria), fixed = "3:51"))
            .put(JSONObject().put("continuationItemRenderer", JSONObject().put("continuationEndpoint",
                JSONObject().put("continuationCommand", JSONObject().put("token", "SONGS1")))))))
        val header = JSONObject().put("musicResponsiveHeaderRenderer", JSONObject().put("title", runs("Faros del norte" to null)))
        // The page's token first, as a map with no order may give it
        val answer = JSONObject().put("contents", JSONObject().put("twoColumnBrowseResultsRenderer", JSONObject()
            .put("tabs", JSONArray().put(JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject().put("sectionListRenderer",
                JSONObject().put("contents", JSONArray().put(header)))))))
            .put("secondaryContents", JSONObject().put("sectionListRenderer", JSONObject().put("continuations", related())
                .put("contents", JSONArray().put(shelf))))))
        val page = MusicParse.collection("VLPLinventada0001", answer)!!
        assertEquals(listOf("vidJ0000010"), page.songs.map { it.id })
        assertEquals("SONGS1", page.more)
        assertEquals("PLinventada0001", page.playlistId)
    }

    @Test
    fun anArtistsPageItsBannerButtonsAndRows() {
        fun button(videoId: String, playlistId: String) = JSONObject().put("buttonRenderer", JSONObject().put("navigationEndpoint",
            JSONObject().put("watchEndpoint", JSONObject().put("videoId", videoId).put("playlistId", playlistId).put("params", "wAEB"))))
        val answer = JSONObject()
            .put("header", JSONObject().put("musicImmersiveHeaderRenderer", JSONObject()
                .put("title", runs("Laria" to null)).put("monthlyListenerCount", runs("1,2 M usuarios mensuales" to null))
                .put("thumbnail", JSONObject().put("musicThumbnailRenderer", JSONObject().put("thumbnail", JSONObject().put("thumbnails",
                    JSONArray().put(JSONObject().put("url", "https://lh3.googleusercontent.com/banner=w1440-h600-p-l90-rj").put("width", 1440))))))
                .put("playButton", button("vidF0000006", "RDAOinventado"))
                .put("startRadioButton", button("vidG0000007", "RDEMinventado"))))
            .put("contents", JSONObject().put("singleColumnBrowseResultsRenderer", JSONObject().put("tabs", JSONArray().put(JSONObject()
                .put("tabRenderer", JSONObject().put("content", JSONObject().put("sectionListRenderer", JSONObject().put("contents",
                    JSONArray().put(carousel("Álbumes", card("El faro", "2025", albumFaro)))))))))))
        val page = MusicParse.artist("UCinventadoLaria000000000", answer)!!
        assertEquals("Laria", page.name)
        assertEquals("1,2 M usuarios mensuales", page.subtitle)
        assertEquals("RDAOinventado", page.shuffle?.playlistId)
        assertEquals("vidG0000007", page.radio?.videoId)
        assertEquals("https://lh3.googleusercontent.com/banner=w1920-h800-p-l90-rj", MusicParse.sizedWide(page.banner, 1920, 800))
        assertEquals(listOf("Álbumes"), page.shelves.map { it.title })
    }

    @Test
    fun aQueueItsSongsTheTokenForMoreAndTheLyricsPage() {
        val panel = JSONObject().put("playlistPanelRenderer", JSONObject().put("playlistId", "RDAMVMvidA0000001").put("contents", JSONArray()
            .put(JSONObject().put("playlistPanelVideoRenderer", JSONObject().put("videoId", "vidA0000001").put("title", runs("Mareas" to null))
                .put("longBylineText", runs("Laria" to artistLaria, " • " to null, "El faro" to albumFaro, " • " to null, "2025" to null))
                .put("lengthText", runs("3:51" to null))))
            .put(JSONObject().put("automixPreviewVideoRenderer", JSONObject())))
            .put("continuations", JSONArray().put(JSONObject().put("nextRadioContinuationData", JSONObject().put("continuation", "MORE1")))))
        val answer = JSONObject().put("contents", JSONObject().put("singleColumnMusicWatchNextResultsRenderer", JSONObject()
            .put("tabbedRenderer", JSONObject().put("watchNextTabbedResultsRenderer", JSONObject().put("tabs", JSONArray()
                .put(JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject().put("musicQueueRenderer",
                    JSONObject().put("content", panel)))))
                .put(JSONObject().put("tabRenderer", JSONObject().put("endpoint", JSONObject().put("browseEndpoint",
                    JSONObject().put("browseId", "MPLYt_inventado-1"))))))))))
        val queue = MusicParse.queue(answer)
        assertEquals(listOf("vidA0000001"), queue.songs.map { it.id })
        assertEquals(231, queue.songs[0].seconds)
        assertEquals("El faro", queue.songs[0].album?.name)
        assertEquals("MORE1", queue.more)
        assertEquals("MPLYt_inventado-1", queue.lyrics)
        assertEquals("RDAMVMvidA0000001", queue.playlistId)
    }

    @Test
    fun lyricsTimedLineByLineOrPlainByLines() {
        val timed = JSONObject().put("contents", JSONObject().put("elementRenderer", JSONObject().put("newElement", JSONObject()
            .put("type", JSONObject().put("componentType", JSONObject().put("model", JSONObject().put("timedLyricsModel", JSONObject()
                .put("lyricsData", JSONObject().put("sourceMessage", "Fuente: Inventada").put("timedLyricsData", JSONArray()
                    .put(JSONObject().put("lyricLine", "♪").put("cueRange", JSONObject().put("startTimeMilliseconds", "0")))
                    .put(JSONObject().put("lyricLine", "Por la orilla del faro").put("cueRange",
                        JSONObject().put("startTimeMilliseconds", "18000"))))))))))))
        val read = MusicParse.lyrics(timed)!!
        assertTrue(read.synced)
        assertEquals(listOf(LyricLine(0, ""), LyricLine(18_000, "Por la orilla del faro")), read.lines)
        assertEquals("Fuente: Inventada", read.source)
        val plain = JSONObject().put("contents", JSONObject().put("sectionListRenderer", JSONObject().put("contents", JSONArray()
            .put(JSONObject().put("musicDescriptionShelfRenderer", JSONObject()
                .put("description", runs("Primera línea\r\nSegunda línea" to null)).put("footer", runs("Fuente: Inventada" to null)))))))
        val words = MusicParse.lyrics(plain)!!
        assertFalse(words.synced)
        assertEquals(listOf("Primera línea", "Segunda línea"), words.lines.map { it.text })
        assertNull(MusicParse.lyrics(JSONObject()))
    }

    @Test
    fun aPlaylistsMoreAndTheHistorysPing() {
        val more = JSONObject().put("onResponseReceivedActions", JSONArray().put(JSONObject().put("appendContinuationItemsAction",
            JSONObject().put("continuationItems", JSONArray()
                .put(songRow("vidH0000008", "Coral", runs("Laria" to artistLaria), fixed = "2:00"))
                .put(JSONObject().put("continuationItemRenderer", JSONObject().put("continuationEndpoint",
                    JSONObject().put("continuationCommand", JSONObject().put("token", "MORE2")))))))))
        val (items, token) = MusicParse.continued(more)
        assertEquals(listOf("vidH0000008"), items.map { (it as Song).id })
        assertEquals("MORE2", token)
        val player = JSONObject().put("playbackTracking", JSONObject().put("videostatsPlaybackUrl",
            JSONObject().put("baseUrl", "https://s.youtube.com/api/stats/playback?docid=vidH0000008")))
        assertEquals("https://s.youtube.com/api/stats/playback?docid=vidH0000008", MusicParse.playbackPing(player))
        assertNull(MusicParse.playbackPing(JSONObject()))
    }

    @Test
    fun theSessionsHashAsYouTubesWebAppsSendIt() {
        val cookie = "PREF=f6=40000000; SID=inventado; __Secure-3PSID=inventado3; SAPISID=sapisidInventado/AbC; HSID=x"
        assertEquals("sapisidInventado/AbC", MusicAuth.sapisid(cookie))
        assertEquals("SAPISIDHASH 1700000000_9024600e02afd764ba347b72a80e377b80aaa84a",
            MusicAuth.authorization(cookie, "https://music.youtube.com", 1_700_000_000L))
        assertTrue(MusicAuth.signedIn(cookie))
        assertFalse(MusicAuth.signedIn("PREF=f6=40000000; VISITOR_INFO1_LIVE=x"))
        assertNull(MusicAuth.authorization("PREF=x", "https://music.youtube.com", 1L))
        assertEquals("sapisid3", MusicAuth.sapisid("__Secure-3PAPISID=sapisid3; __Secure-1PSID=y"))
        val cpn = InnerTube.cpn(java.util.Random(7))
        assertEquals(16, cpn.length)
        assertTrue(cpn.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test
    fun lrcsLinesAndTheOnePlaying() {
        val lines = Lrc.parse("[ar:Laria]\n[00:18.00]Por la orilla\n[00:23.72][01:10.5]Del faro\n[00:05]Antes\nsin hora")
        assertEquals(listOf(5_000L, 18_000L, 23_720L, 70_500L), lines.map { it.ms })
        assertEquals("Del faro", lines[2].text)
        assertEquals(-1, Lrc.at(lines, 1_000))
        assertEquals(1, Lrc.at(lines, 20_000))
        assertEquals(3, Lrc.at(lines, 600_000))
    }

    @Test
    fun lrclibsSyncedFirstNearestInLength() {
        val entry = JSONObject().put("instrumental", false).put("syncedLyrics", "[00:01.00]Uno\n[00:02.00]Dos").put("plainLyrics", "Uno\nDos")
        val one = LrcLibRead.one(entry)!!
        assertTrue(one.synced)
        assertEquals(2, one.lines.size)
        assertNull(LrcLibRead.one(JSONObject().put("instrumental", true)))
        val plainOnly = LrcLibRead.one(JSONObject().put("syncedLyrics", JSONObject.NULL).put("plainLyrics", "Solo\ntexto"))!!
        assertFalse(plainOnly.synced)
        val entries = JSONArray()
            .put(JSONObject().put("duration", 300.0).put("syncedLyrics", "[00:01.00]Lejos").put("plainLyrics", "Lejos"))
            .put(JSONObject().put("duration", 196.0).put("syncedLyrics", JSONObject.NULL).put("plainLyrics", "Cerca"))
            .put(JSONObject().put("duration", 197.0).put("syncedLyrics", "[00:01.00]Cerca y a tiempo").put("plainLyrics", "Cerca"))
        assertEquals("Cerca y a tiempo", LrcLibRead.best(entries, 196)!!.lines.single().text)
    }

    @Test
    fun theAccountIsSealedAndAChangedSealOpensToNothing() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = Sealed.seal("""{"cookie":"SID=inventado"}""", key)
        assertFalse(sealed.contains("inventado"))
        assertEquals("""{"cookie":"SID=inventado"}""", Sealed.open(sealed, key))
        assertNull(Sealed.open(sealed, other))
        val changed = sealed.dropLast(4) + if (sealed.endsWith("AAAA")) "BBBB" else "AAAA"
        assertNull(Sealed.open(changed, key))
    }

    @Test
    fun recentListensVespersFirstThenYouTubeMusicsOneEntryEach() {
        val ours = listOf(RecentMusic("MPREb_a", "A", "", null, "OLAK_a", CollectionKind.ALBUM, 100L),
            RecentMusic("VLPLb", "B", "", null, "PLb", CollectionKind.PLAYLIST, 300L))
        val theirs = listOf(RecentMusic("VLPLb", "B", "", null, "PLb", CollectionKind.PLAYLIST, 0L),
            RecentMusic("VLRDTMAKc", "C", "", null, "RDTMAKc", CollectionKind.MIX, 0L))
        assertEquals(listOf("VLPLb", "MPREb_a", "VLRDTMAKc"), MusicRecent.merge(ours, theirs).map { it.id })
        // Para ti with no row of collections gives none
        assertTrue(MusicRecent.listenAgain(MusicHome(listOf(Shelf("Selección rápida", listOf(Song("vidZ0000009", "Z")))), null)).isEmpty())
    }

    @Test
    fun theAccountsNameFromItsMenu() {
        // account/account_menu's shape (ytmusicapi's get_account_info): an invented name, wherever its header sits
        val answer = JSONObject().put("actions", JSONArray().put(JSONObject().put("openPopupAction", JSONObject().put("popup",
            JSONObject().put("multiPageMenuRenderer", JSONObject().put("header", JSONObject().put("activeAccountHeaderRenderer",
                JSONObject().put("accountName", runs("Ana Ejemplo Ruiz" to null))
                    .put("channelHandle", runs("@anaejemplo" to null)))))))))
        assertEquals("Ana Ejemplo Ruiz", MusicParse.accountName(answer))
        assertNull(MusicParse.accountName(JSONObject().put("actions", JSONArray())))
    }

    @Test
    fun linesLeaveOutTheAccountsOwnName() {
        val name = "Ana Ejemplo Ruiz"
        // A row's strapline is only the name, in YouTube Music's capitals and without its accent
        assertNull(AccountWords.note("ANA EJEMPLO RUIZ", name))
        assertNull(AccountWords.note("Ána Ejemplo Ruiz", name))
        assertEquals("Basado en lo que escuchas", AccountWords.note("Basado en lo que escuchas", name))
        // A list of theirs, with and without its kind
        assertEquals("29 canciones", AccountWords.line("Ana Ejemplo Ruiz • 29 canciones", name))
        assertEquals("Lista • 12 canciones", AccountWords.line("Lista • Ana Ejemplo Ruiz • 12 canciones", name))
        // Made for them: as Vesper says it
        assertEquals("Creado para ti", AccountWords.line("Creado para Ana Ejemplo Ruiz", name))
        assertEquals("Lista • Creado para ti", AccountWords.line("Lista • Creado para Ana Ejemplo Ruiz", name))
        // Any other part naming them goes; someone else's name stays
        assertEquals("Mix", AccountWords.line("Mix • Lo mejor de Ana Ejemplo Ruiz", name))
        assertEquals("Álbum • Laria • 2025", AccountWords.line("Álbum • Laria • 2025", name))
        assertEquals("Anabel Ejemplos • 4 canciones", AccountWords.line("Anabel Ejemplos • 4 canciones", name))
        // The song page's own separator
        assertEquals("El faro", AccountWords.line("Ana Ejemplo Ruiz · El faro", name))
        // A name of one word goes only where it is a part on its own
        assertEquals("Canciones de Ana • 8 canciones", AccountWords.line("Canciones de Ana • 8 canciones", "Ana"))
        assertEquals("8 canciones", AccountWords.line("Ana • 8 canciones", "Ana"))
        // Signed out, or a name not known yet: the line as it came
        assertEquals("Ana Ejemplo Ruiz • 29 canciones", AccountWords.line("Ana Ejemplo Ruiz • 29 canciones", null))
        assertEquals("", AccountWords.line("Ana Ejemplo Ruiz", name))
    }

    @Test
    fun coversAtTheSizesTheScreensAsk() {
        assertEquals("https://lh3.googleusercontent.com/x=w240-h240-l90-rj", MusicParse.sized("https://lh3.googleusercontent.com/x=w60-h60-l90-rj", 240))
        assertEquals("https://i.ytimg.com/vi/x/hq.jpg", MusicParse.sized("https://i.ytimg.com/vi/x/hq.jpg", 240))
        assertNull(MusicParse.sized(null, 240))
        assertNotNull(MusicParse.sizedWide("https://yt3.ggpht.com/y=w1440-h600-p-l90-rj", 1920, 800))
    }
}
