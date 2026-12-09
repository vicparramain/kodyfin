package com.vesper.tv.ui

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Backdrops the hero may tell soon, into Coil's disk cache before the focus reaches their cards. The hero keeps the last
 * picture until the next is ready, and a backdrop from the server came a second or two after its title's text, which sat
 * over the last title's picture meanwhile (Código: Venganza over Suburbios del alma, the TV, 9 December 2026); read from
 * disk, the next one is there in a few frames. Only the file is wanted: each is decoded at a few dozen pixels, kept out
 * of the memory cache, and fetched once a run. One worker fetches them a file at a time, the latest asked first, so the
 * cards round the focus go before those a walk left behind; it outlives the focus that asked, so a download is never cut.
 */
object BackdropsAhead {
    /** The side of a backdrop fetched ahead, as decoded: the decode only proves the file whole. */
    private const val SIDE = 48
    /** Backdrops waiting at most: the oldest asked, far from the focus by now, go. */
    private const val MOST_WAITING = 24

    private val fetched: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val waiting = ArrayDeque<String>()
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var started = false

    /** [urls] ahead of those waiting, the first of them first. */
    fun ask(context: Context, urls: List<String>) {
        val fresh = urls.filter { it !in fetched }
        if (fresh.isEmpty()) return
        synchronized(waiting) {
            for (url in fresh.asReversed()) {
                waiting.remove(url)
                waiting.addFirst(url)
            }
            while (waiting.size > MOST_WAITING) waiting.removeLast()
        }
        start(context.applicationContext)
        signal.trySend(Unit)
    }

    private fun start(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        scope.launch {
            val loader = SingletonImageLoader.get(context)
            for (ignored in signal) {
                while (true) {
                    val url = synchronized(waiting) { waiting.removeFirstOrNull() } ?: break
                    if (url in fetched) continue
                    val request = ImageRequest.Builder(context).data(url).size(SIDE, SIDE)
                        .memoryCachePolicy(CachePolicy.DISABLED).build()
                    if (loader.execute(request) is SuccessResult) fetched += url
                }
            }
        }
    }
}
