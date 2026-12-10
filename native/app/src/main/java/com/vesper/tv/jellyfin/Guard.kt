package com.vesper.tv.jellyfin

import com.vesper.tv.dev.DryRun
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import com.vesper.tv.Out
import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.Lan
import com.vesper.tv.sonos.Sonos
import com.vesper.tv.sonos.SpeakerName
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy

/**
 * What may leave Vesper through its OkHttp client (Jellyfin's API, its pictures, its streams; Pluto TV's boot and HLS;
 * TMDb; Gemini; Trakt). Reads, GET and HEAD, anywhere but the routes that mark titles, set favourites or user data, or
 * open a session's socket. And an allowlist of writes, each to one host alone ([WRITES]):
 * - Jellyfin's writes the household approved on 8 December 2026, to the configured server's host and port, under its
 *   path, with no query but the rating's likes and a watched mark's date: the playback reports (player/PlayReports.kt:
 *   POST /Sessions/Playing, /Sessions/Playing/Progress, /Sessions/Playing/Stopped), so Seguir viendo, the resume points
 *   and the watched state follow what is watched in Vesper; and the marks a page and its menu set (jellyfin/Marks.kt): a
 *   favourite (POST and DELETE /UserFavoriteItems/{itemId}, Mi lista), a watched mark (POST and DELETE
 *   /UserPlayedItems/{itemId}; with datePlayed, a play brought from Trakt at Trakt's date, trakt/TraktKeeper.kt) and the
 *   like or dislike (POST /UserItems/{itemId}/Rating?likes=, DELETE to take it back).
 * - Trakt's (trakt/; the household's choice of 9 December 2026), by POST on its two hosts alone, with no query
 *   ([TRAKT_WRITES]): on auth.trakt.tv the device sign-in, the token's renewal and Desconectar's revoke; on api.trakt.tv
 *   the scrobbles (start, pause, stop), plays for its history (the catch-up, Ya la he visto) and the ratings, added or
 *   taken back. Its reads (the account's name, its activities, watched lists, history and ratings) are GETs.
 * - A question to Gemini (Ponme al día, ¿Qué me he perdido?): a POST to Google's generateContent route alone, which
 *   holds no Jellyfin address, token or id.
 * - YouTube's reads, which its internal API (InnerTube) asks by POST (youtube/, trailer/, music/; the household's choice
 *   of 8 December 2026): a video's player answer, what comes next, a page, a search, a visitor's id, the account menu
 *   (its name, which Música leaves out of YouTube Music's lines), on YouTube's and
 *   YouTube Music's hosts alone; and the streams' own requests to googlevideo (POST /videoplayback, as YouTube's apps
 *   ask for their bytes). What plays counts in YouTube Music's history through its GET ping, as the household wants.
 * - YouTube Music's one write to the account (music/MusicLikes.kt; the household's wish of 9 December 2026, "un botón
 *   de me gusta en las canciones"): a song's Me gusta and its undoing (like/like, like/removelike), by POST on YouTube
 *   Music's host alone, with no query but the one InnerTube sends every call ([youtubeLike]). No dislike, playlist,
 *   subscription, feedback or setting.
 * - The household's Sonos soundbar (sonos/; Kodyfin's, the household's wish of 2 December 2026, brought to Vesper on 9
 *   December): Modo noche and Mejora de diálogos are the speaker's own local control, plain HTTP on port 1400 of its
 *   private address on the home network (RFC 1918), asked by its name (sonos/SpeakerName: 10.0.0.5 is
 *   "10-0-0-5.soundbar.invalid", a name that never resolves anywhere; Android's network security config lets plain HTTP
 *   reach that domain alone). There only ([speakerVerdict]): its description by GET, and by POST to RenderingControl's
 *   control path, with no query, GetEQ and SetEQ (0 or 1) of NightMode and DialogLevel at InstanceID 0, the SOAPACTION
 *   header and the envelope saying the same. Nothing else reaches a speaker's name, nor a private address's port 1400.
 *   A SetEQ changes the household's sound: Vesper sends it for the household's switches and the night's hours, from the
 *   TV alone, as the PC's dry run keeps it. Besides OkHttp, only the search for the speaker leaves Vesper (sonos/Ssdp.kt,
 *   UDP): an SSDP M-SEARCH for Sonos players to the home network's multicast group, which names no one, and the
 *   players' replies to it.
 * - The first-run wizard's sign-in (setup/; 9 December 2026), to the Jellyfin it is signing into alone ([SIGN_IN]).
 * - OpenSubtitles.com (subs/; the player's Buscar subtítulos, 9 December 2026), by POST with no query on its documented
 *   servers alone ([OPENSUBTITLES_WRITES]): the login, which makes a token for the household's account, and a subtitle's
 *   download link, which counts against that account's daily quota. Its search and the file itself are GETs.
 * - The skips' segment databases (player/SegmentSources.kt; 10 December 2026): TheIntroDB, IntroDB and AniSkip, by GET
 *   alone, each on its one route with the query names Vesper sends ([SEGMENT_READS]); nothing else reaches their hosts.
 *
 * Everything else fails here, whatever the code above it does: user data, /Sessions/Capabilities, the socket, the
 * legacy /Users/{userId}/... routes, any other POST, PUT or DELETE, a write to another host.
 *
 * Música's pódcasts (music/Podcasts.kt; 9 December 2026) read the open web through a client of their own whose rule is
 * [OutsideReads]: GET alone, by HTTPS alone, as nobody, to public addresses alone. Apple's directory by its documented
 * routes alone (the iTunes Search API's /search and /lookup on itunes.apple.com, the RSS feed generator's top podcasts on
 * rss.marketingtools.apple.com) and its artwork (is1-ssl to is5-ssl.mzstatic.com); then hosts no one can list, as each
 * feed names its own: the feed's, its pictures' and its episodes' sound's (and the counting redirects some feeds put
 * before the sound). The music session's pictures go through that client too.
 *
 * The PC's dry run ([DryRun]) answers here, unsent, every write to Jellyfin, every Trakt write that changes the account
 * (the scrobbles, the history, the ratings, the revoke), a song's like or its undoing on YouTube Music, a speaker's SetEQ
 * and an OpenSubtitles download, which would spend
 * the household's quota (its login goes, as it changes nothing): the sign-in's own requests change nothing
 * and go, Trakt's and Jellyfin's ([SIGN_IN]) alike, as do a speaker's description and GetEQ, so the switches show the
 * speaker's own values.
 */
class Guard(
    /**
     * The Jellyfin the first-run wizard is signing into (setup/SignInTarget), null while it is not: its sign-in goes to
     * that one alone. First, so that a trailing lambda (Guard { ... }) stays the configured server's.
     */
    private val signIn: () -> String? = { null },
    /** The configured Jellyfin server's address (Config.server), null while none is: the reports go to its host only. */
    private val jellyfin: () -> String? = { null },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val write = request.method != "GET" && request.method != "HEAD"
        val home = if (write) Home.of(jellyfin()) else null
        val target = if (write) Home.of(signIn()) else null
        // A speaker's call says what it asks in its SOAPACTION header and its envelope: both are read before it goes
        val speaker = SpeakerName.address(url.host) != null
        val soapAction = if (speaker) request.header("SOAPACTION") else null
        val envelope = if (speaker) envelopeOf(request) else null
        verdict(request.method, url.encodedPath, url.host, url.port, url.encodedQuery, home, soapAction, envelope,
            signIn = target)?.let { why ->
            Out.w("guard refused ${request.method} ${masked(url.encodedPath)}: $why")
            throw IOException("Vesper never sends this: $why")
        }
        // The PC's dry run: a speaker's SetEQ is logged and answered here, never sent; its GetEQ goes
        if (DryRun.on && speaker && speakerWrite(soapAction)) {
            val call = envelope?.let(Sonos::eqCall)
            Out.i("dry run: not sent a speaker's SetEQ ${call?.type} ${call?.desired}")
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(204).message(DRY_RUN)
                .body(ByteArray(0).toResponseBody(null)).build()
        }
        // The PC's emulator (DryRun): a write to Jellyfin, or one to the Trakt or YouTube Music account, is logged and
        // answered here, never sent; the sign-in changes nothing and goes, as Trakt's does
        val signingIn = target != null && allowed(SIGN_IN, request.method, url.encodedPath, url.host, url.port,
            url.encodedQuery, target)
        val jellyfinWrite = !signingIn && home != null && url.host == home.host && url.port == home.port
        val subtitleDownload = openSubtitlesDownload(request.method, url.host, url.encodedPath)
        val like = youtubeLike(request.method, url.host, url.encodedPath, url.encodedQuery)
        if (DryRun.on && (jellyfinWrite || subtitleDownload || like ||
                traktAccountWrite(request.method, url.host, url.encodedPath))) {
            Out.i("dry run: not sent ${request.method} ${masked(url.encodedPath)}" +
                if (jellyfinWrite) "" else if (subtitleDownload) " (OpenSubtitles)" else if (like) " (YouTube Music)" else " (Trakt)")
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(204).message(DRY_RUN)
                .body(ByteArray(0).toResponseBody(null)).build()
        }
        return chain.proceed(request)
    }

    /** A speaker's envelope, as text; "" for one too long or of no known length, which the Guard then refuses. */
    private fun envelopeOf(request: Request): String? {
        val body = request.body ?: return null
        if (body.contentLength() !in 0..ENVELOPE_LARGEST) return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    /** The configured Jellyfin server: its host, its port and the path its routes start under ("" at the root). */
    data class Home(val host: String, val port: Int, val base: String) {
        companion object {
            fun of(address: String?): Home? =
                address?.toHttpUrlOrNull()?.let { Home(it.host, it.port, it.encodedPath.trimEnd('/')) }
        }
    }

    /** A write Jellyfin may hear: its method, its route under the server's base path, and the query names it may carry. */
    class Write(val method: String, val route: String, val query: Set<String> = emptySet()) {
        val pattern = Regex(Regex.escape(route).replace("{itemId}", "\\E[0-9a-fA-F-]{32,36}\\Q"), RegexOption.IGNORE_CASE)
    }

    companion object {
        /** The message of the dry run's answers, which a speaker's client reads as "kept, unsent" (sonos/SonosLink.kt). */
        const val DRY_RUN = "dry run"

        /** A speaker's envelope is a few hundred bytes. */
        private const val ENVELOPE_LARGEST = 4096L

        private val NEVER = listOf(
            "/sessions/playing", // playback start, progress, stopped: writes alone, and only as WRITES says
            "/sessions/capabilities",
            "/playeditems", "/userplayeditems", // watched marks
            "/userfavoriteitems", "/userdata", // favourites, user data
            "/socket", // the session's web socket
        )

        /** The writes Jellyfin may hear, on its configured host alone (Server.kt; check_routes.py checks each). */
        val WRITES = listOf(
            // The playback reports (player/PlayReports.kt)
            Write("POST", "/Sessions/Playing"),
            Write("POST", "/Sessions/Playing/Progress"),
            Write("POST", "/Sessions/Playing/Stopped"),
            // Mi lista's heart and Me encanta's favourite
            Write("POST", "/UserFavoriteItems/{itemId}"),
            Write("DELETE", "/UserFavoriteItems/{itemId}"),
            // Marcar como vista, and taken back; a play brought from Trakt, at its date (datePlayed)
            Write("POST", "/UserPlayedItems/{itemId}", setOf("datePlayed")),
            Write("DELETE", "/UserPlayedItems/{itemId}"),
            // Valorar: No me gusta and Me gusta (likes false or true), and taken back
            Write("POST", "/UserItems/{itemId}/Rating", setOf("likes")),
            Write("DELETE", "/UserItems/{itemId}/Rating"),
        )

        /**
         * The first-run wizard's sign-in (setup/; 9 December 2026), by POST with no query, to the Jellyfin it is signing
         * into alone (the Guard's signIn: set while the wizard waits on that server, null otherwise): Quick Connect's
         * request for a code, the token once the household approved that code on the phone, and the user name and password
         * where Quick Connect is off. They sign in; they change none of the household's data. Approving a code
         * (/QuickConnect/Authorize) is a signed-in user's, on the phone: never Vesper's. Its reads (GET /System/Info/Public,
         * /QuickConnect/Enabled, /QuickConnect/Connect) go as reads do. check_routes.py checks each against the server.
         */
        val SIGN_IN = listOf(
            Write("POST", "/QuickConnect/Initiate"),
            Write("POST", "/Users/AuthenticateWithQuickConnect"),
            Write("POST", "/Users/AuthenticateByName"),
        )

        /** Gemini's host and the one route a question takes there (ai/Gemini.kt). */
        const val GEMINI_HOST = "generativelanguage.googleapis.com"
        private val GEMINI_ASK = Regex("/v1beta/models/[a-z0-9.-]+:generateContent")

        /** YouTube's InnerTube hosts (NewPipe Extractor's and music/InnerTube.kt's) and the reads asked there. */
        val YOUTUBE_HOSTS = setOf("www.youtube.com", "youtubei.googleapis.com", "music.youtube.com")
        private val YOUTUBE_READS =
            Regex("/youtubei/v1/(player|next|browse|search|visitor_id|guide|music/get_search_suggestions|account/account_menu)")

        /** YouTube Music's host, where its one write goes (music/InnerTube.kt asks every call there). */
        const val YOUTUBE_MUSIC_HOST = "music.youtube.com"
        /** A song's Me gusta and its undoing: never a dislike, nor any other of the account's routes. */
        private val YOUTUBE_LIKES = Regex("/youtubei/v1/like/(like|removelike)")
        /** The one query InnerTube sends with every call (music/InnerTube.kt), and so with a like. */
        private const val YOUTUBE_LIKE_QUERY = "prettyPrint=false"

        /**
         * Whether a request likes a song or takes its like back: by POST on YouTube Music's host, with no query but
         * InnerTube's own. The Guard lets it through, and the PC's dry run keeps it unsent.
         */
        fun youtubeLike(method: String, host: String, path: String, query: String?): Boolean =
            method == "POST" && host == YOUTUBE_MUSIC_HOST && YOUTUBE_LIKES.matches(path) &&
                (query.isNullOrEmpty() || query == YOUTUBE_LIKE_QUERY)
        /** Where a video's bytes come from: its stream hosts' one route. */
        private const val STREAM_HOST = ".googlevideo.com"

        /** Trakt's API and its OAuth host (trakt/TraktApi.kt). */
        const val TRAKT_API = "api.trakt.tv"
        const val TRAKT_AUTH = "auth.trakt.tv"

        /**
         * The writes Trakt may hear, by POST with no query, each on its host (check_routes.py checks them against Trakt's
         * API document): the device sign-in, its polling, the token's renewal and Desconectar's revoke; the scrobbles, plays
         * for the history and the ratings.
         */
        val TRAKT_WRITES = mapOf(
            TRAKT_AUTH to Regex("/oauth/(device/code|device/token|token|revoke)"),
            TRAKT_API to Regex("/scrobble/(start|pause|stop)|/sync/history|/sync/ratings(/remove)?"),
        )

        /** Of those, what changes the account, which the dry run keeps: all but the sign-in's and the renewal's. */
        private val TRAKT_ACCOUNT = Regex("/scrobble/(start|pause|stop)|/sync/history|/sync/ratings(/remove)?|/oauth/revoke")

        /** Whether a request writes to the Trakt account (a scrobble, a play, a rating, the revoke). */
        fun traktAccountWrite(method: String, host: String, path: String): Boolean =
            method == "POST" && (host == TRAKT_API || host == TRAKT_AUTH) && TRAKT_ACCOUNT.matches(path)

        /** OpenSubtitles.com's two documented servers (its OpenAPI document): the default one, and the VIP one a login may name. */
        const val OPENSUBTITLES_API = "api.opensubtitles.com"
        const val OPENSUBTITLES_VIP = "vip-api.opensubtitles.com"

        /**
         * The writes OpenSubtitles may hear (subs/OpenSubtitles.kt; native/tools/check_opensubtitles.py checks them against
         * its OpenAPI document), by POST on port 443 with no query: the login on the default server alone, and a subtitle's
         * download link on the server the login names (its base_url, one of the two).
         */
        val OPENSUBTITLES_WRITES = mapOf(
            "/api/v1/login" to setOf(OPENSUBTITLES_API),
            "/api/v1/download" to setOf(OPENSUBTITLES_API, OPENSUBTITLES_VIP),
        )

        /** Whether a request asks for a subtitle's download, which spends the household's daily quota (the dry run keeps it). */
        fun openSubtitlesDownload(method: String, host: String, path: String): Boolean =
            method == "POST" && path == "/api/v1/download" && host in OPENSUBTITLES_WRITES.getValue("/api/v1/download")

        /** One route of a segment database: its path and the query names Vesper sends there. */
        class SegmentRead(val path: Regex, val query: Set<String>)

        /**
         * The skips' segment databases (player/SegmentSources.kt; check_routes.py checks each route against its API
         * document): on their hosts, GET alone, on port 443, each on its one route with the query names Vesper sends.
         * Nothing else reaches those hosts.
         */
        val SEGMENT_READS = mapOf(
            "api.theintrodb.org" to SegmentRead(Regex("/v4/media"),
                setOf("tvdb_id", "tmdb_id", "imdb_id", "season", "episode", "tvdb_episode_id", "duration_ms", "details")),
            "api.introdb.app" to SegmentRead(Regex("/segments"), setOf("imdb_id", "season", "episode", "is_movie")),
            "api.aniskip.com" to SegmentRead(Regex("/v2/skip-times/[0-9]+/[0-9]+"), setOf("types", "episodeLength")),
        )

        /** A request to a segment database's host: null when it is the one read Vesper makes there. */
        fun segmentVerdict(read: SegmentRead, method: String, path: String, port: Int, query: String?): String? {
            val names = query?.takeIf { it.isNotEmpty() }?.split('&')?.map { it.substringBefore('=') }.orEmpty()
            return if (method == "GET" && port == 443 && read.path.matches(path) && read.query.containsAll(names)) null
            else "a segment database hears its one read, by GET alone"
        }

        private val ID = Regex("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}")

        /** A path for the log: ids out. */
        fun masked(path: String): String = ID.replace(path, "{id}")

        /**
         * Null when the request may go; else why not. [host], [port] and [query]: the request's; [home]: the configured
         * Jellyfin server, for its writes (none without one); [soapAction] and [envelope]: a speaker's call
         * ([speakerVerdict]); [signIn]: the one the wizard signs into, for [SIGN_IN].
         */
        fun verdict(method: String, path: String, host: String = "", port: Int = -1, query: String? = null,
                    home: Home? = null, soapAction: String? = null, envelope: String? = null,
                    signIn: Home? = null): String? {
            // The soundbar: by its name alone, and there only what [speakerVerdict] lets through
            if (host.endsWith("." + SpeakerName.DOMAIN, ignoreCase = true)) {
                return if (SpeakerName.address(host) == null) "not a speaker's name: a private address alone"
                else speakerVerdict(method, path, port, query, soapAction, envelope)
            }
            if (port == Sonos.PORT && Lan.privateBytes(host) != null) return "a speaker is asked by its name alone"
            SEGMENT_READS[host.lowercase()]?.let { return segmentVerdict(it, method, path, port, query) }
            if (signIn != null && allowed(SIGN_IN, method, path, host, port, query, signIn)) return null
            if (method == "POST" && host == GEMINI_HOST && GEMINI_ASK.matches(path)) return null
            if (method == "POST" && host in YOUTUBE_HOSTS && YOUTUBE_READS.matches(path)) return null
            if (youtubeLike(method, host, path, query)) return null
            if (method == "POST" && host.endsWith(STREAM_HOST) && path == "/videoplayback") return null
            if (method == "POST" && query.isNullOrEmpty() && TRAKT_WRITES[host]?.matches(path) == true) return null
            if (method == "POST" && query.isNullOrEmpty() && port == 443 && OPENSUBTITLES_WRITES[path]?.contains(host) == true) return null
            if (home != null && allowed(WRITES, method, path, host, port, query, home)) return null
            if (method != "GET" && method != "HEAD") {
                return "only reads, Jellyfin's approved writes, Gemini's question, YouTube's reads, a song's like, Trakt's " +
                    "few writes and OpenSubtitles' login and download leave Vesper ($method)"
            }
            val lower = path.lowercase()
            return NEVER.firstOrNull { lower.contains(it) }?.let { "no marks, favourites, user data, capabilities or sockets ($it)" }
        }

        /**
         * A request to a speaker's name (sonos/SpeakerName): null when it may go. On Sonos's port with no query alone: its
         * description by GET, or a RenderingControl call by POST to its control path whose SOAPACTION and envelope agree,
         * GetEQ or SetEQ (0 or 1) of NightMode or DialogLevel at InstanceID 0 (Sonos.eqCall reads the envelope).
         */
        fun speakerVerdict(method: String, path: String, port: Int, query: String?, soapAction: String?,
                           envelope: String?): String? {
            val refused = "a speaker hears its description, and GetEQ or SetEQ of Modo noche and Mejora de diálogos, alone"
            if (port != Sonos.PORT || !query.isNullOrEmpty()) return refused
            if (method == "GET" && path == Sonos.DESCRIPTION) return null
            if (method != "POST" || path != Sonos.CONTROL) return refused
            val call = envelope?.let(Sonos::eqCall) ?: return refused
            val asked = soapAction?.trim()?.removeSurrounding("\"") ?: return refused
            if (asked != "${Sonos.RENDERING}#${call.action}" || call.instance != "0" || Eq.ofType(call.type) == null) return refused
            return when (call.action) {
                Sonos.GET_EQ -> if (call.desired == null) null else refused
                Sonos.SET_EQ -> if (call.desired == "0" || call.desired == "1") null else refused
                else -> refused
            }
        }

        /** Whether a speaker's call is a SetEQ (its SOAPACTION, which [speakerVerdict] found to agree with its envelope). */
        fun speakerWrite(soapAction: String?): Boolean =
            soapAction?.trim()?.removeSurrounding("\"") == "${Sonos.RENDERING}#${Sonos.SET_EQ}"

        /** Whether [writes] has this request, sent to [home]'s host and port, under its path, with only its query names. */
        private fun allowed(writes: List<Write>, method: String, path: String, host: String, port: Int, query: String?,
                            home: Home): Boolean {
            if (!host.equals(home.host, ignoreCase = true) || port != home.port) return false
            if (!path.startsWith(home.base)) return false
            val route = path.substring(home.base.length)
            val names = query?.takeIf { it.isNotEmpty() }?.split('&')?.map { it.substringBefore('=') }.orEmpty()
            return writes.any { write -> write.method == method && write.pattern.matches(route) && write.query.containsAll(names) }
        }
    }

    /**
     * Plain http within the home network alone: a second fence behind Android's policy (res/xml/network_security_config.xml),
     * which lets plain http reach the soundbar's names alone, Jellyfin going by https (the household's server is https; 9
     * December 2026: a Jellyfin at home over http, as its discovery gives it, would need the policy's cleartext again).
     * Whatever the policy, this keeps plain http to the home network whatever the name: the connection's own address must
     * be private (RFC 1918, IPv6's unique local), link-local or the device itself, reached directly. Anything else over http
     * fails here before a byte of the request leaves, a token or a password with it. A network interceptor, after the
     * connection is made: it sees each one, a redirect's too.
     */
    object HomeNetworkOnly : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (!request.url.isHttps) {
                val route = chain.connection()?.route()
                if (route == null || route.proxy.type() != Proxy.Type.DIRECT || !homeNetwork(route.socketAddress.address)) {
                    Out.w("guard refused plain http outside the home network")
                    throw CleartextRefused()
                }
            }
            return chain.proceed(request)
        }

        /** Whether [address] lies on the home network: private, link-local or this device. */
        fun homeNetwork(address: InetAddress?): Boolean = when (address) {
            is Inet4Address -> address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress
            // fc00::/7, the unique local addresses, besides link-local and loopback
            is Inet6Address -> address.isLinkLocalAddress || address.isLoopbackAddress ||
                (address.address[0].toInt() and 0xFE) == 0xFC
            else -> false
        }
    }

    /** Plain http outside the home network: never sent ([HomeNetworkOnly]). */
    class CleartextRefused : IOException("Vesper sends plain http only within the home network")

    /**
     * What Música's pódcasts read from the open web (music/Podcasts.kt, 9 December 2026): Apple's podcast directory by its
     * documented routes alone ([documented]), each podcast's own feed, its pictures and its episodes' sound, on whatever
     * hosts the feeds name; and the music session's pictures (the notification's, Google TV's media card: music/
     * MusicService.kt), a podcast's artwork among them. Their client (VesperApp.outside, no cookie jar) reads there as
     * nobody: GET alone, by HTTPS alone, with no name or password in the address and no Authorization, Cookie or Jellyfin
     * header; and only from a public address: a feed that names the home network (the router, the soundbar, a server at
     * home), this device, the shared range a VPN takes (the PC's 100.64/10) or a reserved one fails here, whatever name it
     * is reached by. Added twice to that client: before the connection (no lookup for a request that may not go) and on it
     * (each hop of a redirect, and the address the connection really reached, a name that resolves to the home network
     * included).
     */
    object OutsideReads : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val why = verdict(request.method, request.url, request.headers.names())
                ?: chain.connection()?.route()?.let { reach(it.proxy, it.socketAddress.address) }
            if (why != null) {
                Out.w("guard refused an outside read: $why")
                throw OutsideRefused(why)
            }
            return chain.proceed(request)
        }

        /** Headers that would say who asks. */
        private val CREDENTIALS = setOf("authorization", "proxy-authorization", "cookie", "x-emby-authorization",
            "x-emby-token", "x-mediabrowser-token")

        /** Null when the request may go, as far as the request itself tells; else why not. */
        fun verdict(method: String, url: HttpUrl, headers: Set<String>): String? = when {
            method != "GET" -> "an outside read only reads, by GET ($method)"
            !url.isHttps -> "an outside read goes by https alone"
            url.username.isNotEmpty() || url.password.isNotEmpty() -> "no name or password in an outside address"
            headers.any { it.lowercase() in CREDENTIALS } -> "an outside read carries no credentials"
            !documented(url.host, url.encodedPath) -> "Apple's directory is read by its documented routes alone"
            else -> null
        }

        /**
         * Apple's own hosts by their documented routes alone: the iTunes Search API's search and lookup on
         * itunes.apple.com, and the RSS feed generator's top podcasts of a country on rss.marketingtools.apple.com (its
         * older name too, should it send there). Any other host (a feed's, its sound's, its pictures', Apple's artwork on
         * mzstatic.com) by any path: the feeds name them.
         */
        fun documented(host: String, path: String): Boolean = when (host.lowercase()) {
            "itunes.apple.com" -> path == "/search" || path == "/lookup"
            "rss.marketingtools.apple.com", "rss.applemarketingtools.com" -> CHART.matches(path)
            else -> true
        }

        private val CHART = Regex("/api/v2/[a-z]{2}/podcasts/top/[0-9]{1,3}/podcasts\\.json")

        /** Null when the connection reached a public [address] directly (no [proxy]); else why not. */
        fun reach(proxy: Proxy, address: InetAddress?): String? = when {
            proxy.type() != Proxy.Type.DIRECT -> "an outside read goes directly"
            !public(address) -> "an outside read reaches public addresses alone"
            else -> null
        }

        /**
         * Whether [address] is on the public internet: not this device, not the home network (private, link-local, IPv6's
         * unique local), not the shared address space (100.64/10), multicast, "this network" or a reserved range.
         */
        fun public(address: InetAddress?): Boolean {
            if (address == null || address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress) return false
            val bytes = address.address
            return when (address) {
                is Inet4Address -> {
                    val a = bytes[0].toInt() and 0xFF
                    val b = bytes[1].toInt() and 0xFF
                    !(a == 0 || a >= 240 || (a == 100 && b in 64..127) || (a == 192 && b == 0 && bytes[2].toInt() == 0) ||
                        (a == 198 && (b == 18 || b == 19)))
                }
                // fc00::/7, the unique local addresses
                is Inet6Address -> (bytes[0].toInt() and 0xFE) != 0xFC
                else -> false
            }
        }
    }

    /** An outside read that may not go ([OutsideReads]). */
    class OutsideRefused(why: String) : IOException("Vesper never reads this from outside: $why")
}
