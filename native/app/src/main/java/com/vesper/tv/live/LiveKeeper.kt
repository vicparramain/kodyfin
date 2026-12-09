package com.vesper.tv.live

import android.content.Context
import android.os.Process
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.player.Pluto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel as Signal
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.Reader
import java.net.InetAddress
import java.util.zip.GZIPInputStream

/**
 * En directo's channels and guide, kept in the app's files and asked for in the background (Kodyfin's dailyrows'
 * rules, as DailyKeeper's): once a day the lineup (the broadcasters' streams from TDTChannels' list, Samsung TV
 * Plus's free channels, Pluto TV's and Rakuten TV's by category) and the guide (TDTChannels' XMLTV, dobleM's for
 * Atresmedia while atresplayer is on the TV, Samsung's, Pluto's and Rakuten's own), each kept for a day and a half;
 * Samsung's, Pluto's and Rakuten's again within the day when what is kept ends within three hours. One request at a
 * time, each after a pause, only while nobody presses a key and nothing plays ([Quiet]); never as Inicio loads. Directo,
 * the guide and the player only read what is kept, but for the first lineup, made as Directo first opens ([ensure]).
 * Logs carry counts and times alone; Pluto's session and boot's answer are never kept or logged.
 */
object LiveKeeper {
    /** After Inicio's own requests, the weather's and the daily pass's start. */
    private const val START_AFTER_MS = 120_000L
    private const val LOOK_EVERY_MS = 3_600_000L
    private const val PAUSE_MS = 1_500L
    private const val LINEUP_FILE = "live-lineup.json"
    private const val GUIDE_FILE = "live-guide.json"
    /** What the guide keeps: from an hour ago to a day and a half ahead. */
    private const val BEHIND_S = 3_600L
    private const val AHEAD_S = 36 * 3_600L
    /** A lineup or a source read longer ago than this is read again (the hourly look finds it the next day). */
    private const val DAY_S = GuideDue.DAY_S
    /** Samsung's and Pluto's are asked again when what is kept of them ends within this. */
    private const val SHORT_S = 3 * 3_600L
    /** Pluto's timelines: channels a request, and how far ahead (its schedule is asked again as it runs short). */
    private const val PLUTO_CHUNK = 10
    private const val PLUTO_MINUTES = 13 * 60
    /** How far ahead Rakuten's programmes are asked for (its listing answers up to a day and a half). */
    private const val RAKUTEN_AHEAD_S = 12 * 3_600L
    /** The requests' user agent: a plain client name. */
    private const val AGENT = "Vesper"

    /** The lineup and the guide as the sources gave them (the files'): the library's channels are not theirs. */
    private var sourced by mutableStateOf<Lineup?>(null)
    private var fetched by mutableStateOf(Guide.EMPTY)

    /** The channels Vesper plays itself: the sources' lineup, then the channels made of the library (LibraryKeeper). */
    val lineup: Lineup? by derivedStateOf {
        val library = LibraryKeeper.channels
        sourced?.let { if (library.isEmpty()) it else Lineup(it.made, it.channels + library) }
            ?: library.takeIf { it.isNotEmpty() }?.let { Lineup(0, it) }
    }

    /** What is on every channel: the sources' guide, and the library channels' days. */
    val guide: Guide by derivedStateOf {
        val library = LibraryKeeper.guide
        if (library.channels.isEmpty()) fetched else Guide(fetched.made, fetched.channels + library.channels)
    }

    /** The first lineup is being made, as Directo opened with none kept. */
    var preparing by mutableStateOf(false)
        private set

    @Volatile
    private var sources: Map<String, Long> = emptyMap()
    /** The channels each source was last read for ([GuideDue]). */
    @Volatile
    private var asked: Map<String, Set<String>> = emptyMap()
    @Volatile
    private var loaded = false
    private val kick = Signal<Unit>(Signal.CONFLATED)
    private val busy = Mutex()

    private fun epoch() = System.currentTimeMillis() / 1000

    /** What is kept, read once into memory (Directo and the player read [lineup] and [guide]). */
    suspend fun load(context: Context) {
        if (loaded) return
        withContext(Dispatchers.IO) {
            if (loaded) return@withContext
            val started = System.nanoTime()
            Lineup.read(read(context, LINEUP_FILE))?.let { sourced = it }
            GuideFile.read(read(context, GUIDE_FILE))?.let {
                fetched = it.guide
                sources = it.sources
                asked = it.asked
            }
            loaded = true
            Out.i("live: kept ${sourced?.channels?.size ?: 0} channels, ${fetched.channels.values.sumOf { it.size }} programmes " +
                "read in ${(System.nanoTime() - started) / 1_000_000} ms")
        }
        // The library's channels with them: their days as kept, those missing made
        LibraryKeeper.load(context)
    }

    /**
     * Directo opens: what is kept shows at once. With no lineup kept (the first time, or one over two days old), one is
     * made now, the household waiting for it; the guide follows at the next quiet moment.
     */
    suspend fun ensure(context: Context) {
        load(context)
        val kept = sourced
        if (kept != null && epoch() - kept.made < 2 * DAY_S) return
        // Not behind the background pass, which may be waiting for a quiet moment that the household's keys put off
        if (preparing) return
        preparing = true
        try {
            makeLineup(context, quiet = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("live: the lineup failed", failed)
        } finally {
            preparing = false
        }
        kick.trySend(Unit)
    }

    /** MainActivity runs this while it is started: the lineup and the guide kept fresh, never while the TV sleeps. */
    suspend fun run(context: Context) {
        withTimeoutOrNull(START_AFTER_MS) { kick.receive() }
        while (true) {
            try {
                busy.withLock { step(context) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("live: failed", failed)
            }
            withTimeoutOrNull(LOOK_EVERY_MS) { kick.receive() }
        }
    }

    private suspend fun step(context: Context) {
        load(context)
        sources(context)
        // The library's channels (LibraryKeeper): their days rolled on, and once a day what they air made again
        try {
            LibraryKeeper.step(context) { quiet() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.failure("live: the library's channels failed", failed)
        }
    }

    /** The lineup and the guide's sources, each when it is due. */
    private suspend fun sources(context: Context) {
        if (sourced.let { it == null || epoch() - it.made > DAY_S }) makeLineup(context, quiet = true)
        val kept = sourced ?: return
        val now = epoch()
        val app = VesperApp.of(context)
        // Each source again once a day, and within the hour for a channel it was never read for and has nothing kept now
        val offered = LiveChannels.guided(kept)
        fun due(source: String, wanted: Set<String>) = GuideDue.due(sources[source], asked[source].orEmpty(), wanted, fetched, now)
        // TDTChannels' guide: the broadcasters' and most apps' channels
        val tdt = LiveCatalog.guideIds(GuideSource.TDT).values.filter { it in offered }.toSet()
        if (due(GuideFile.TDT, tdt)) source(context, GuideFile.TDT, tdt) {
            readGuide(app.http, TDT_GUIDE, LiveCatalog.guideIds(GuideSource.TDT), stopEarly = false, art = false)
        }
        // dobleM's, for Atresmedia's channels alone: only while atresplayer is on the TV
        val atres = LiveCatalog.APPS.filter { it.guide?.first == GuideSource.DOBLEM }
        val installed = withContext(Dispatchers.IO) { AppCatalog.installed(context).mapValues { it.value.label } }
        val doblem = LiveCatalog.guideIds(GuideSource.DOBLEM).values.filter { it in offered }.toSet()
        if (atres.any { LiveCatalog.appOnTv(it, installed) != null } && due(GuideFile.DOBLEM, doblem)) {
            source(context, GuideFile.DOBLEM, doblem) {
                readGuide(app.http, DOBLEM_GUIDE, LiveCatalog.guideIds(GuideSource.DOBLEM), stopEarly = true, art = false)
            }
        }
        // Samsung's, a few hours long: again as it runs short
        val samsung = kept.channels.filter { it.origin == Origin.SAMSUNG }
        val samsungKeys = samsung.map { it.key }.toSet()
        if (samsung.isNotEmpty() && (runsShort(GuideFile.SAMSUNG, samsung, now) || due(GuideFile.SAMSUNG, samsungKeys))) {
            source(context, GuideFile.SAMSUNG, samsungKeys) {
                readGuide(app.http, Samsung.GUIDE, samsung.associate { it.key.removePrefix("samsung:") to it.key }, stopEarly = false,
                    art = true)
            }
        }
        // Pluto's, a few channels a request
        val pluto = kept.channels.filter { it.origin == Origin.PLUTO }
        val plutoKeys = pluto.map { it.key }.toSet()
        if (pluto.isNotEmpty() && (runsShort(GuideFile.PLUTO, pluto, now) || due(GuideFile.PLUTO, plutoKeys))) {
            source(context, GuideFile.PLUTO, plutoKeys) {
                val session = Pluto.session(app.http)
                val out = LinkedHashMap<String, List<Programme>>()
                for (chunk in pluto.mapNotNull { PlutoGuide.idOf(it.key) }.chunked(PLUTO_CHUNK)) {
                    quiet()
                    out.putAll(PlutoGuide.programmes(Pluto.timelines(app.http, session, chunk, now - BEHIND_S, PLUTO_MINUTES)))
                }
                out
            }
        }
        // Rakuten's, its listing's pages with half a day of programmes (about 700 KB each), again as it runs short
        val rakuten = kept.channels.filter { it.origin == Origin.RAKUTEN }
        val rakutenKeys = rakuten.map { it.key }.toSet()
        if (rakuten.isNotEmpty() && (runsShort(GuideFile.RAKUTEN, rakuten, now) || due(GuideFile.RAKUTEN, rakutenKeys))) {
            source(context, GuideFile.RAKUTEN, rakutenKeys) {
                val pages = RakutenTv.listing(app.http, now - BEHIND_S, now + RAKUTEN_AHEAD_S) { quiet() }
                Rakuten.programmes(pages, rakutenKeys)
            }
        }
    }

    /** Whether a source was read over a day ago, or what is kept of its channels ends within [SHORT_S]. */
    private fun runsShort(source: String, channels: List<Channel>, now: Long): Boolean {
        if (now - (sources[source] ?: 0L) > DAY_S) return true
        val ends = channels.mapNotNull { channel -> fetched.channels[channel.key]?.let { Schedule.until(it) } }
        return ends.isEmpty() || ends.min() - now < SHORT_S
    }

    /**
     * One source of the guide read (after a quiet moment) for the channels [wanted] from it, and merged into what is kept,
     * the file written at once with when it was read and for which channels.
     */
    private suspend fun source(context: Context, name: String, wanted: Set<String>, fetch: suspend () -> Map<String, List<Programme>>) {
        quiet()
        val started = System.nanoTime()
        val fresh = try {
            fetch()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            // The failure's type alone: an address may be in its message
            Out.failure("live: the $name guide failed", failed)
            return
        }
        val now = epoch()
        val merged = GuideFile.merged(fetched, fresh, now - BEHIND_S, now + AHEAD_S, LiveChannels.guided(sourced), now)
        val kept = sources + (name to now)
        val readFor = asked + (name to wanted)
        withContext(Dispatchers.IO) { write(context, GUIDE_FILE, GuideFile.write(GuideFile.Kept(merged, kept, readFor))) }
        fetched = merged
        sources = kept
        asked = readFor
        Out.i("live: $name guide, ${fresh.size} channels, ${fresh.values.sumOf { it.size }} programmes " +
            "in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    /**
     * Today's lineup: the curated broadcasters' streams as TDTChannels lists them, Samsung's channels while its
     * redirect host resolves to a public address (quietly none when the household's DNS blocks it), Pluto's by its
     * categories. Each part shows as it comes; one failing leaves the others.
     */
    private suspend fun makeLineup(context: Context, quiet: Boolean) {
        val http = VesperApp.of(context).http
        val started = System.nanoTime()
        val now = epoch()
        val old = sourced
        if (quiet) quiet()
        val streams = runPart("tdt") { withContext(Dispatchers.IO) { TdtList.streams(JSONObject(text(http, TdtList.URL))) } }
            ?: return
        var made = Lineup.of(now, streams, old?.channels.orEmpty().filter { it.origin == Origin.SAMSUNG },
            old?.channels.orEmpty().filter { it.origin == Origin.PLUTO }, old?.channels.orEmpty().filter { it.origin == Origin.RAKUTEN })
        sourced = made
        if (quiet) quiet()
        val samsung = runPart("samsung") {
            withContext(Dispatchers.IO) {
                val addresses = runCatching { InetAddress.getAllByName(Samsung.REDIRECT_HOST).toList() }.getOrDefault(emptyList())
                if (!Samsung.reachable(addresses)) {
                    Out.i("live: Samsung TV Plus's redirect host does not resolve here: its channels are not offered")
                    emptyList()
                } else Samsung.channels(JSONObject(text(http, Samsung.CHANNELS)))
            }
        }
        if (samsung != null) {
            made = Lineup.of(now, streams, samsung, made.channels.filter { it.origin == Origin.PLUTO },
                made.channels.filter { it.origin == Origin.RAKUTEN })
            sourced = made
        }
        if (quiet) quiet()
        val pluto = runPart("pluto") {
            val session = Pluto.session(http)
            PlutoGuide.lineup(Pluto.channelsJson(http, session), Pluto.categories(http, session))
        }
        if (pluto != null) made = Lineup.of(now, streams, made.channels.filter { it.origin == Origin.SAMSUNG }, pluto,
            made.channels.filter { it.origin == Origin.RAKUTEN })
        sourced = made
        if (quiet) quiet()
        val rakuten = runPart("rakuten") { Rakuten.lineup(RakutenTv.listing(http) { if (quiet) quiet() }) }
        if (rakuten != null) made = Lineup.of(now, streams, made.channels.filter { it.origin == Origin.SAMSUNG },
            made.channels.filter { it.origin == Origin.PLUTO }, rakuten)
        sourced = made
        withContext(Dispatchers.IO) { write(context, LINEUP_FILE, made.write()) }
        val counts = made.channels.groupingBy { it.origin }.eachCount()
        Out.i("live: lineup of ${made.channels.size} channels (${counts[Origin.BROADCASTER] ?: 0} broadcasters, " +
            "${counts[Origin.SAMSUNG] ?: 0} Samsung, ${counts[Origin.PLUTO] ?: 0} Pluto, ${counts[Origin.RAKUTEN] ?: 0} Rakuten) " +
            "in ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    /** A part of the lineup, or null when it failed (its type logged alone). */
    private suspend fun <T> runPart(name: String, part: suspend () -> T): T? = try {
        part()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Out.failure("live: the lineup's $name part failed", failed)
        null
    }

    /** A channel of the lineup or of the apps' by its key (the player's). */
    /** A channel the player can put on: the lineup's, or a broadcaster's on YouTube live (La Séptima), which needs none. */
    fun find(key: String): Channel? = lineup?.find(key) ?: LiveCatalog.onYouTube().firstOrNull { it.key == key }

    /** The guide's XMLTV from [url], gzipped or not, read as a stream at a low priority: the wanted channels alone. */
    private suspend fun readGuide(http: OkHttpClient, url: String, wanted: Map<String, String>, stopEarly: Boolean,
                                  art: Boolean): Map<String, List<Programme>> = withContext(Dispatchers.IO) {
        val now = epoch()
        stream(http, url) { reader ->
            Xmltv.read(reader, wanted, now - BEHIND_S, now + AHEAD_S, stopEarly, art)
        }
    }

    private fun <T> stream(http: OkHttpClient, url: String, read: (Reader) -> T): T {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("answered ${response.code}")
            val input = BufferedInputStream(response.body?.byteStream() ?: throw IOException("no body"), 65_536)
            input.mark(2)
            val gzipped = input.read() == 0x1f && input.read() == 0x8b
            input.reset()
            val raw = if (gzipped) GZIPInputStream(input, 65_536) else input
            val priority = Process.getThreadPriority(Process.myTid())
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                return InputStreamReader(raw, Charsets.UTF_8).use { read(it) }
            } finally {
                Process.setThreadPriority(priority)
            }
        }
    }

    /** A JSON file, gzipped or not, whole: TDTChannels' list (half a megabyte) and Samsung's line-up (two). */
    private fun text(http: OkHttpClient, url: String): String = stream(http, url) { it.readText() }

    private suspend fun quiet() {
        Quiet.await()
        delay(PAUSE_MS)
        Quiet.await()
    }

    private fun read(context: Context, name: String): String? =
        File(context.filesDir, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    private fun write(context: Context, name: String, text: String) {
        val target = File(context.filesDir, name)
        val incoming = File(context.filesDir, "$name.new")
        incoming.writeText(text)
        if (!incoming.renameTo(target)) {
            target.delete()
            incoming.renameTo(target)
        }
    }

    /** The shots' household: a lineup and a guide set by hand, never written. */
    fun standIn(lineup: Lineup, guide: Guide) {
        sourced = lineup
        fetched = guide
        loaded = true
    }

    private const val TDT_GUIDE = "https://www.tdtchannels.com/epg/TV.xml.gz"
    private const val DOBLEM_GUIDE = "https://raw.githubusercontent.com/davidmuma/EPG_dobleM/master/guiatv.xml.gz"
}
