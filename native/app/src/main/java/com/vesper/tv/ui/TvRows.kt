package com.vesper.tv.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.PreviewProgram
import com.vesper.tv.apps.TvChannel
import com.vesper.tv.apps.TvListings
import com.vesper.tv.apps.WatchNextRow
import com.vesper.tv.jellyfin.AppCard
import com.vesper.tv.jellyfin.ContinueOrder
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.VideoMark
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.Service
import com.vesper.tv.services.Services
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * The cards Inicio makes of what the TV's apps publish (apps/TvListings), pure: the household's services' cards in Seguir
 * viendo (Kodyfin's rule 10) and Recomendado en YouTube's videos (Kodyfin's board L20).
 */
object TvCards {
    /** At most this many of the services' cards (Seguir viendo holds [ContinueOrder.MOST] in all). */
    const val SERVICES_MOST = 12
    /** At most this many of YouTube's videos (its channel holds about seven to ten). */
    const val VIDEOS_MOST = 12
    /** A card the app has not dated for this long is history, not something to go on with (rows linger for months). */
    const val MAX_AGE_DAYS = 120L
    private const val DAY_MS = 86_400_000L
    /** YouTube's provider on TMDb, whose logo the YouTube row's hero carries. */
    const val YOUTUBE_PROVIDER = 192

    /**
     * Never these apps' cards in Seguir viendo: Jellyfin's apps' (the same server's titles, Vesper's own Seguir viendo),
     * YouTube's and Plex's (Kodyfin's rule 10), and Vesper's.
     */
    val LEFT_OUT = setOf(
        "org.jellyfin.androidtv", "org.jellyfin.mobile", "org.moonfin.androidtv", "org.moonfin.mobile",
        "dev.jdtech.jellyfin", "com.github.damontecres.wholphin",
        TvListings.YOUTUBE, "com.google.android.youtube.tvkids", "com.google.android.youtube.tvmusic",
        "com.plexapp.android", "com.vesper.tv",
    )

    /** YouTube's channel to show: its recommended one, by its name in either language, else its first with videos. */
    private val RECOMMENDED = Regex("(?i)recomend|recommend|para ti|for you|personaliz")

    /** YouTube's own pictures of a video, whatever their size: its id. */
    private val YTIMG = Regex("""^https?://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]+)/[\w-]+\.(?:jpg|webp)(?:\?.*)?$""",
        RegexOption.IGNORE_CASE)

    /**
     * The household's services by their apps' packages: each service of Mis servicios that is on ([chosen]), by its own
     * packages and by the app found as it on the TV ([installed]: package to label), as Mis servicios finds it.
     */
    fun servicesByPackage(chosen: List<Service>, installed: Map<String, String>): Map<String, Service> = buildMap {
        chosen.forEach { service ->
            service.packages.forEach { put(it, service) }
            Services.packageOnTv(service, installed)?.let { put(it, service) }
        }
    }

    /**
     * Seguir viendo's cards of the household's services from Watch Next's [rows] (Kodyfin's apps.service_cards and the
     * companion's continueWatching): in progress and next only, from the apps of the services that are on ([byPackage]),
     * with a way back to the title, not finished (95 %), dated in the last [MAX_AGE_DAYS]; one card a title (its latest,
     * whichever app), the latest first, [SERVICES_MOST] at most. [logos]: TMDb's logos by provider. Never [LEFT_OUT]'s.
     */
    fun services(rows: List<WatchNextRow>, byPackage: Map<String, Service>, logos: Map<Int, String>, nowMs: Long): List<Title> =
        rows.asSequence()
            .filter { it.type == TvListings.CONTINUE || it.type == TvListings.NEXT }
            .filter { it.packageName !in LEFT_OUT && it.title.isNotBlank() && !it.intent.isNullOrBlank() }
            .filter { it.durationMs <= 0 || it.positionMs < it.durationMs * 95 / 100 }
            .filter { it.engagedMs <= 0 || nowMs - it.engagedMs <= MAX_AGE_DAYS * DAY_MS }
            .mapNotNull { row -> byPackage[row.packageName]?.let { row to it } }
            .sortedByDescending { (row, _) -> row.engagedMs }
            .distinctBy { (row, _) -> ContinueOrder.sameName(row.title) }
            .take(SERVICES_MOST)
            .map { (row, service) -> serviceCard(row, service, logos) }
            .toList()

    /** A service's card: its title, its episode, its picture, how far along, when it was dated and its way back. */
    fun serviceCard(row: WatchNextRow, service: Service, logos: Map<Int, String>): Title {
        val progress = if (row.type == TvListings.CONTINUE && row.durationMs > 0 && row.positionMs > 0) {
            (row.positionMs.toFloat() / row.durationMs).coerceIn(0f, 1f)
        } else null
        val remaining = if (progress != null) ((row.durationMs - row.positionMs) / 60_000L).toInt().takeIf { it > 0 } else null
        val name = row.title.trim()
        return Title(
            id = UUID.nameUUIDFromBytes("app:${row.packageName}:${ContinueOrder.sameName(name)}".toByteArray()),
            kind = Kind.OTHER, name = name, episodeName = row.episodeTitle?.trim()?.takeIf { it.isNotEmpty() },
            season = number(row.season), episode = number(row.episode), art = picture(row.thumbnail, row.poster),
            progress = progress, remainingMinutes = remaining, nextUp = row.type == TvListings.NEXT,
            activity = row.engagedMs.takeIf { it > 0 }?.div(1000),
            special = AppCard(service.key, service.name, Services.logoOf(service, logos), row.packageName, row.intent, row.engagedMs))
    }

    /**
     * Recomendado en YouTube's videos (Kodyfin's apps.read_youtube, the companion's channelPrograms): YouTube's recommended
     * channel's programs, in YouTube's order (its weight, then as it wrote them), each with a way to its video and a title,
     * one card a video, [most] at most. Every channel counts, browsable or not: with Google TV's home out of the way nothing
     * marks one browsable. [logos]: TMDb's, for YouTube's in the hero.
     */
    fun videos(channels: List<TvChannel>, programs: List<PreviewProgram>, logos: Map<Int, String> = emptyMap(),
               most: Int = VIDEOS_MOST): List<Title> {
        val byChannel = programs.filter { it.packageName == TvListings.YOUTUBE && !it.intent.isNullOrBlank() && it.title.isNotBlank() }
            .groupBy { it.channelId }
        val own = channels.filter { it.packageName == TvListings.YOUTUBE && byChannel[it.id].orEmpty().isNotEmpty() }
        val chosen = own.firstOrNull { RECOMMENDED.containsMatchIn(it.name) } ?: own.firstOrNull() ?: return emptyList()
        return byChannel.getValue(chosen.id)
            .sortedWith(compareByDescending<PreviewProgram> { it.weight }.thenBy { it.id })
            .map { video(it, logos[YOUTUBE_PROVIDER]) }
            .distinctBy { it.id }
            .take(most)
    }

    /**
     * A video's card: its title, YouTube's own picture at hqdefault (480x360, the 16:9 frame between bars the card's crop
     * takes away: every public video has one with no signature, where maxresdefault is missing on many), its channel and
     * length.
     */
    fun video(program: PreviewProgram, logo: String? = null): Title {
        val picture = picture(program.thumbnail, program.poster)
        val id = picture?.let { YTIMG.matchEntire(it)?.groupValues?.get(1) }
        return Title(
            id = UUID.nameUUIDFromBytes("youtube:${id ?: program.id}".toByteArray()),
            kind = Kind.OTHER, name = program.title.trim(),
            art = id?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" } ?: picture,
            special = VideoMark(program.author?.trim()?.takeIf { it.isNotEmpty() }, program.durationMs.coerceAtLeast(0L), logo,
                program.packageName, program.intent))
    }

    /** A card's picture as Vesper loads it: an https address (Android's content:// ones open only to their own apps). */
    fun picture(vararg candidates: String?): String? = candidates.firstOrNull { it != null && it.startsWith("https://", ignoreCase = true) }

    /** "3", " 03 " to 3; nothing else is a number here. */
    private fun number(text: String?): Int? = text?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
}

/**
 * What Inicio shows of the TV's apps' own rows, as they stand ([TvCards]): the household's services' cards for Seguir viendo
 * ([services]) and YouTube's recommended videos ([youtube]). Read again, off the main thread, each time Inicio comes to the
 * front (back from Netflix, the card moved on) and as Ajustes › Inicio's switches change; Inicio's rows change in place
 * when they differ, no listing again. Both need READ_TV_LISTINGS: without it they are empty, as they are while switched off.
 */
object TvRows {
    private const val FILE = "tv-rows"
    private const val SERVICES = "services"

    var services by mutableStateOf<List<Title>>(emptyList())
        private set
    var youtube by mutableStateOf<List<Title>>(emptyList())
        private set
    /** Whether the log has said what the listings gave since Vesper started: the first read is said, empty or not. */
    private var told = false

    /** Ajustes › Inicio's Tus servicios en Seguir viendo (Kodyfin's Otros servicios en Seguir viendo): on unless switched off. */
    fun servicesWanted(context: Context): Boolean = prefs(context).getBoolean(SERVICES, true)

    fun setServicesWanted(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(SERVICES, on).apply()
        if (!on) services = emptyList()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Watch Next and YouTube's channel read again; the rows change only where something did. */
    suspend fun refresh(context: Context) {
        val app = context.applicationContext
        val granted = TvListings.granted(app)
        val (cards, videos) = withContext(Dispatchers.IO) {
            if (!granted) return@withContext emptyList<Title>() to emptyList()
            val logos = ProviderLogos.kept(app)
            val cards = if (!servicesWanted(app)) emptyList() else {
                val chosen = CareerKeeper.mine(app).first
                val installed = AppCatalog.installed(app).mapValues { it.value.label }
                TvCards.services(TvListings.watchNext(app), TvCards.servicesByPackage(chosen, installed), logos,
                    System.currentTimeMillis())
            }
            // Read whether its row shows or not: Ajustes' switch brings it back at once, the row's place Inicio's listing's
            val videos = TvCards.videos(TvListings.channels(app), TvListings.previewPrograms(app), logos)
            cards to videos
        }
        if (!told || cards != services || videos != youtube) {
            Out.i(if (granted) "tv rows: ${cards.size} cards of the services for Seguir viendo, ${videos.size} videos of YouTube's"
                else "tv rows: Android has not let Vesper read the TV's listings")
            told = true
        }
        if (cards != services) services = cards
        if (videos != youtube) youtube = videos
    }

    /** The shots' household: invented cards, never the TV's. */
    fun standIn(cards: List<Title>, videos: List<Title>) {
        services = cards
        youtube = videos
    }
}
