package com.vesper.tv.daily

import android.content.Context
import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.FreeCatalog
import com.vesper.tv.services.FreeTitles
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.PutAside
import com.vesper.tv.tmdb.DiscoveredTitle
import com.vesper.tv.tmdb.Tmdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * The free titles of the household's services for the grids' second block ([FreeTitles]), made in DailyKeeper's turn
 * (Kodyfin's dailyrows' rules): one request at a time, each after DailyKeeper's pause, so only while nobody presses a key
 * and nothing plays, [FreeTitles.REQUESTS_A_TURN] a turn at most, never as a grid opens. Each service and kind is read
 * again every [FreeTitles.REFRESH_DAYS] days, one switched on since within the hour; then the looks at the titles
 * discover cannot tell, [FreeTitles.CHECKS_A_DAY] a day. Kept in [FILE] (a few hundred kilobytes); a grid reads what it
 * holds. The log counts and never names a title.
 */
object FreeKeeper {
    const val FILE = "free-titles.json"

    /** One turn of the work: what is due, within the turn's requests. */
    suspend fun step(context: Context, tmdb: Tmdb, pause: suspend () -> Unit) {
        val started = SystemClock.uptimeMillis()
        val today = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
        val (chosen, _) = withContext(Dispatchers.IO) { CareerKeeper.mine(context) }
        val services = FreeTitles.services(chosen)
        if (services.isEmpty()) return
        var catalog = withContext(Dispatchers.IO) { load(context) } ?: FreeCatalog()
        var requests = 0
        var read = 0
        try {
            for ((service, kind) in FreeTitles.due(catalog, services, today)) {
                // A part is read whole in one turn: one that may not fit waits for the next, and the looks with it
                if (requests > 0 && requests + FreeTitles.pages(kind) > FreeTitles.REQUESTS_A_TURN) return
                val found = ArrayList<DiscoveredTitle>()
                var page = 1
                var pages = 1
                while (page <= minOf(pages, FreeTitles.pages(kind))) {
                    pause()
                    requests++
                    // TMDb not answering: the rest of this part at the next turn, within the hour
                    val (titles, total) = tmdb.freeTitles(kind, service.free, page) ?: return
                    found += titles
                    pages = total
                    page++
                }
                catalog = FreeTitles.merged(catalog, FreeTitles.part(service, kind, found, catalog, today))
                read++
            }
            val toCheck = FreeTitles.toCheck(catalog, services, today)
            for (ref in toCheck.take(minOf(FreeTitles.checksLeft(catalog, today), FreeTitles.REQUESTS_A_TURN - requests))) {
                pause()
                requests++
                val offers = tmdb.offers(ref) ?: return
                catalog = FreeTitles.checked(catalog, ref, FreeTitles.freeOn(offers), today)
            }
        } finally {
            if (requests > 0) {
                val made = catalog
                withContext(Dispatchers.IO) { save(context, made) }
                Out.i("daily: the free titles, $read parts read, ${made.parts.sumOf { it.titles.size }} titles of " +
                    "${made.parts.map { it.service }.distinct().size} services, ${made.checks.size} looked at; $requests requests in " +
                    "${(SystemClock.uptimeMillis() - started) / 1000} s")
            }
        }
    }

    /**
     * A grid's free block as the catalogue and Mis servicios are now (off the main thread): [library], the grid's own cards,
     * which are Jellyfin's; empty for a grid that takes none, or before the first catalogue.
     */
    fun block(context: Context, shelf: Shelf, library: List<ShelfTitle>): List<ShelfTitle> {
        if (shelf is Shelf.Library || shelf is Shelf.Genre) return emptyList()
        val catalog = load(context) ?: return emptyList()
        val (chosen, _) = CareerKeeper.mine(context)
        // What the household put aside (No me interesa, a card's menu) is not offered here either
        val putAside = PutAside.refs(context)
        val titles = FreeTitles.shown(catalog, FreeTitles.services(chosen)).filter { it.ref !in putAside }
        if (titles.isEmpty()) return emptyList()
        val index = DailyKeeper.index(context)
        return FreeTitles.block(titles, shelf, library, chosen, ProviderLogos.kept(context),
            inLibrary = { ref -> index?.find(ref) != null }, tmdbOf = { ServerIndex.tmdbKey(index, it) })
    }

    @Volatile
    private var held: Pair<Long, FreeCatalog>? = null

    /** The catalogue as kept, read from its file once and again only when the file changes; null before the first. */
    private fun load(context: Context): FreeCatalog? {
        val file = File(context.filesDir, FILE)
        val stamp = if (file.isFile) file.lastModified() else return null
        held?.let { (seen, catalog) -> if (seen == stamp) return catalog }
        val catalog = runCatching { FreeTitles.read(file.readText()) }.getOrNull() ?: return null
        held = stamp to catalog
        return catalog
    }

    /** Whole or not at all: the new file takes the old one's place only once written. */
    private fun save(context: Context, catalog: FreeCatalog) {
        val target = File(context.filesDir, FILE)
        val incoming = File(context.filesDir, "$FILE.new")
        incoming.writeText(FreeTitles.write(catalog))
        if (!incoming.renameTo(target)) {
            target.delete()
            incoming.renameTo(target)
        }
        held = target.lastModified() to catalog
    }
}
