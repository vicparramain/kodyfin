package com.vesper.tv.ai

import android.content.Context
import android.os.SystemClock
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.daily.Outside
import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.SearchResults
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.OneEach
import com.vesper.tv.services.CareerKeeper
import com.vesper.tv.services.OutsideSearch
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.tmdb.TmdbRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** A card of Buscar's AI row: a library title or one of the household's services' ([Title.elsewhere]), with its reason ("" for none). */
data class AskCard(val title: Title, val reason: String)

/**
 * Buscar's AI row for [query]: the library's cards first, then the household's services' (a third of the row
 * at most, half as many as the library's at most: never a row of theirs alone); [picked] every title the
 * answers picked (Más ideas asks without them), [refs] the services' ones on show; [more] whether Más ideas
 * may ask again, [few] when fewer than a dozen are left to offer; [rounds] the times Más ideas asked, [fresh]
 * the first title the latest answer added (the focus goes there after Más ideas).
 */
data class AskRow(val query: String, val library: List<AskCard>, val services: List<AskCard>, val picked: Set<String>,
                  val refs: Set<TmdbRef>, val more: Boolean, val few: Boolean, val rounds: Int = 0, val fresh: UUID? = null) {
    val cards: List<AskCard> get() = library + services
}

/** One answer as kept: the library's ids with their reasons, the services' cards with theirs, the keys of all it picked. */
class AskKept(val mine: List<Pair<UUID, String>>, val theirs: List<Pair<OutsideCard, String>>, val picked: Set<String>)

/**
 * Buscar's AI row on the TV ([Ask]): whether a query goes to Gemini, the request with the household's key,
 * cancelled when a newer query makes it stale, the answer kept a while by query, and its cards as the library
 * and the household's services have them now. Nothing shows without a key, a pool or an answer: no error is
 * ever said. The log counts; it never holds a query or a title.
 */
object BuscarAsk {
    private val gate = AskGate { SystemClock.elapsedRealtime() }
    private val kept = AskCache<AskKept>({ SystemClock.elapsedRealtime() })

    /** Whether Buscar may ask Gemini at all: with a key only (the row's note shows only then). */
    fun available(context: Context): Boolean = VesperApp.of(context).recaps.key() != null

    private fun today(): Long = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
    private fun year(): Int = LocalDate.now(ZoneId.systemDefault()).year

    /**
     * The AI row for [query], or null when nothing is to show: no key, not a request, a title or a person of
     * the library ([library]: what Jellyfin found for the same words) or a title TMDb knows well, no pool yet,
     * nothing that fits, no answer, or a failure. [onAsking] is told once the request is to go (the row's
     * places while Gemini answers).
     */
    suspend fun first(context: Context, query: String, library: SearchResults?, onAsking: () -> Unit): AskRow? = try {
        firstRow(context, query, library, onAsking)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Out.failure("buscar: the AI row failed", failed)
        null
    }

    /**
     * Más ideas: the same request once more without the titles picked so far; its titles join the row, the
     * library's after the library's and the services' after theirs. The row without Más ideas when nothing
     * new came; null when the request found no answer.
     */
    suspend fun more(context: Context, row: AskRow): AskRow? = try {
        moreRow(context, row)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Out.failure("buscar: Más ideas failed", failed)
        null
    }

    private suspend fun firstRow(context: Context, query: String, library: SearchResults?, onAsking: () -> Unit): AskRow? {
        val app = VesperApp.of(context)
        val key = app.recaps.key() ?: return null
        val server = app.server() ?: return null
        if (!Ask.wantsAi(query)) return null
        val started = SystemClock.uptimeMillis()
        kept.get(query)?.let { answer ->
            val pool = withContext(Dispatchers.IO) { DailyKeeper.searchPool(context) } ?: return null
            onAsking()
            val row = build(context, server, pool, query, answer, null) ?: return null
            Out.i("buscar: the AI row kept, ${row.library.size} of the library and ${row.services.size} of the services in " +
                "${SystemClock.uptimeMillis() - started} ms")
            return row
        }
        val names = library?.let { found -> (found.movies + found.series).map { it.name } + found.people.map { it.name } }.orEmpty()
        if (Ask.knownTitle(query, names)) return skipped("a title or a name of the library")
        val tmdbKey = server.config.tmdbKey
        val found = if (tmdbKey == null) null else try {
            OutsideSearch.search(Tmdb(app.http, tmdbKey), query)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            null
        }
        if (found == null && !Ask.opens(query)) return skipped("TMDb cannot tell it from a title")
        if (found != null && Ask.famousTitle(found, query)) return skipped("a title TMDb knows well")
        val pool = withContext(Dispatchers.IO) { DailyKeeper.searchPool(context) } ?: return skipped("no pool yet")
        if (gate.stopped(key, today())) return skipped("Gemini said no more today")
        val input = withContext(Dispatchers.Default) { input(context, pool, query, emptySet(), emptySet()) }
            ?: return skipped("nothing fits")
        onAsking()
        val answer = ask(app, key, input, started) ?: return null
        kept.put(query, answer)
        val row = build(context, server, pool, query, answer, null)
        Out.i("buscar: the AI row, ${row?.library?.size ?: 0} of the library and ${row?.services?.size ?: 0} of the services, " +
            "${row?.cards?.count { it.reason.isNotEmpty() } ?: 0} with a reason, in ${SystemClock.uptimeMillis() - started} ms")
        return row
    }

    private suspend fun moreRow(context: Context, row: AskRow): AskRow? {
        val app = VesperApp.of(context)
        val key = app.recaps.key() ?: return null
        val server = app.server() ?: return null
        val started = SystemClock.uptimeMillis()
        val pool = withContext(Dispatchers.IO) { DailyKeeper.searchPool(context) } ?: return null
        if (gate.stopped(key, today())) return row.copy(more = false, fresh = null)
        val input = withContext(Dispatchers.Default) { input(context, pool, row.query, row.picked, row.refs) }
            ?: return row.copy(more = false, fresh = null)
        val answer = ask(app, key, input, started) ?: return null
        val added = build(context, server, pool, row.query, answer, row) ?: return row.copy(more = false, fresh = null)
        Out.i("buscar: Más ideas, ${added.library.size - row.library.size} more of the library and " +
            "${added.services.size - row.services.size} of the services in ${SystemClock.uptimeMillis() - started} ms")
        return added
    }

    private fun skipped(why: String): AskRow? {
        Out.i("buscar: the AI row not asked ($why)")
        return null
    }

    /** What a request sends: the pool's titles that fit, and the services' after them; null when none of the library's fits. */
    private fun input(context: Context, pool: AskPool, query: String, picked: Set<String>, refs: Set<TmdbRef>): AskInput? {
        val year = year()
        val wish = pool.wish(query, year)
        val mine = pool.candidates(wish, year, exclude = picked)
        if (mine.isEmpty()) return null
        val wanted = pool.wanted(wish)
        val index = DailyKeeper.index(context)
        val theirs = AskPool.theirs(DailyKeeper.serviceCards(context), wish, wanted, pool.kinds(wish), pool.seen,
            { ref -> index?.find(ref) != null }, refs, year)
        val first = wanted.keys
        return AskInput(query, wish, pool.history, pool.watching, mine.map { Ask.entry(it, first) }, theirs.map { Ask.entry(it, first) })
    }

    /** The request, cancelled with the coroutine that asks (a newer query); null when Gemini gave no answer. */
    private suspend fun ask(app: VesperApp, key: String, input: AskInput, started: Long): AskKept? {
        val wait = gate.waitMs()
        if (wait > 0) delay(wait)
        gate.sent()
        val picks: AskPicks
        val answer: Answer
        try {
            val result = abortable(app, key) { client -> Ask.ask(client, input) }
            picks = result.first
            answer = result.second
        } catch (error: AiError) {
            gate.failed(error, key, today())
            Out.i("buscar: the AI row, no answer (${error.kind}${error.status?.let { " $it" } ?: ""}) after " +
                "${SystemClock.uptimeMillis() - started} ms")
            return null
        }
        Out.i("buscar: Gemini picked ${picks.mine.size} of ${input.mine.size} and ${picks.theirs.size} of the services' " +
            "${input.theirs.size} (${input.history.size} of the history, ${input.watching.size} under way): " +
            "${answer.usage.prompt} tokens in, ${answer.usage.output} out, ${answer.usage.thoughts} thinking; " +
            "${answer.tries} tries, ${"%.1f".format(answer.seconds)} s")
        return AskKept(picks.mine.mapNotNull { (entry, reason) -> entry.id?.let { it to reason } },
            picks.theirs.mapNotNull { (entry, reason) -> entry.card?.let { it to reason } },
            (picks.mine + picks.theirs).mapTo(HashSet()) { it.first.key })
    }

    /** [block] with a client whose call in flight is cancelled as soon as the asking coroutine is. */
    private suspend fun <T> abortable(app: VesperApp, key: String, block: suspend (Gemini) -> T): T = coroutineScope {
        val call = AtomicReference<okhttp3.Call?>()
        val aborted = AtomicBoolean(false)
        val transport = Gemini.okhttp(app.http, Ask.TIMEOUT_MS) { started ->
            call.set(started)
            if (aborted.get()) started.cancel()
        }
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                aborted.set(true)
                call.get()?.cancel()
            }
        }
        try {
            block(Gemini(key, transport))
        } finally {
            watcher.cancel()
        }
    }

    /**
     * The row of an answer as the library and the household's services have it now: a library title begun or
     * rated since the pool was made goes (one request for the cards and one for their state, at once), a
     * service no longer theirs takes its titles away. With [before], the answer of Más ideas joins its row.
     * Null when none of the library's is left: never a row of the services' alone.
     */
    private suspend fun build(context: Context, server: Server, pool: AskPool, query: String, answer: AskKept,
                              before: AskRow?): AskRow? {
        val ids = answer.mine.map { it.first }
        val (titles, states) = coroutineScope {
            val titles = async(Dispatchers.IO) { server.titles(ids) }
            val states = async(Dispatchers.IO) { server.aiTitles(ids) }
            titles.await() to states.await()
        }
        val away = states.filter { it.begun || it.likes != null }.mapTo(HashSet()) { it.id }
        val byId = titles.associateBy { it.id }
        val shownBefore = before?.cards?.map { it.title.id }?.toSet().orEmpty()
        val library = answer.mine.mapNotNull { (id, reason) ->
            byId[id]?.takeIf { id !in away && id !in shownBefore }?.let { AskCard(it, reason) }
        }
        val (chosen, _) = withContext(Dispatchers.IO) { CareerKeeper.mine(context) }
        val logos = withContext(Dispatchers.IO) { ProviderLogos.kept(context) }
        // A title the library has is the library's, by its name and year or its TMDb id too (one entry, Jellyfin's)
        val index = withContext(Dispatchers.IO) { DailyKeeper.index(context) }
        val seen = OneEach { ServerIndex.tmdbKey(index, it) }.apply { (before?.library.orEmpty() + library).forEach { add(it.title) } }
        val services = answer.theirs.mapNotNull { (card, reason) ->
            Services.of(card.service)?.takeIf { service -> chosen.any { it.key == service.key } }
                ?.let { AskCard(Outside.title(card, it, logos), reason) }
        }.filter { it.title.id !in shownBefore && seen.add(it.title) }
        // Each answer's share: the household's services never more than a third, nor more than half the library's
        val (fromLibrary, fromServices) = Outside.share(library.size, services.size, library.size + services.size, ranked = false)
        val allLibrary = before?.library.orEmpty() + library.take(fromLibrary)
        if (allLibrary.isEmpty()) return null
        val allServices = before?.services.orEmpty() + services.take(fromServices)
        val picked = before?.picked.orEmpty() + answer.picked
        val refs = allServices.mapNotNull { it.title.elsewhere?.ref }.toSet()
        val rounds = if (before == null) 0 else before.rounds + 1
        val year = year()
        val left = withContext(Dispatchers.Default) { pool.candidates(pool.wish(query, year), year, exclude = picked).size }
        val fresh = library.firstOrNull()?.title?.id ?: services.take(fromServices).firstOrNull()?.title?.id
        return AskRow(query, allLibrary, allServices, picked, refs, more = library.isNotEmpty() && left > 0 && rounds < Ask.ROUNDS,
            few = left < Ask.LIMIT, rounds = rounds, fresh = fresh)
    }
}
