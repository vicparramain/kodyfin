package com.vesper.tv.resumen

import com.vesper.tv.resumen.Resumen.Summary

/**
 * Tu resumen told as a story, one card at a time (the user, 9 December 2026: "me parece extraño con todo a la izquierda,
 * y me gustaría un auto scroll"; their exception to nothing moving by itself, for this screen alone): which card shows,
 * how long it has shown, and whether it waits. While it plays, the card's time runs ([times], ms each) and at its end
 * the next card comes; the last one stays once its time has run, every bar full, and the story ends there (no loop).
 * Right and Left step a card and the story plays on from that card's start, as a tap does in Spotify's and Instagram's
 * stories; OK pauses and plays on, and after the end starts again from the first card. Pure and immutable: the screen
 * feeds it the frames' times and the keys, the tests feed it numbers.
 */
data class Story(
    val times: List<Long>,
    val card: Int = 0,
    /** How long the card on show has shown, in ms: up to its time. */
    val elapsed: Long = 0L,
    val paused: Boolean = false,
) {
    init {
        require(times.isNotEmpty() && times.all { it > 0 }) { "A story needs cards, each with a time" }
        require(card in times.indices) { "No card $card of ${times.size}" }
    }

    val last: Int get() = times.lastIndex

    /** The last card's time has run: the story stands on it, every bar full. */
    val ended: Boolean get() = card == last && elapsed >= times[last]

    /** Whether its time runs: neither paused nor ended. */
    val running: Boolean get() = !paused && !ended

    /** How full card [index]'s bar is, 0 to 1: those before the card on show full, those after it empty. */
    fun fill(index: Int): Float = when {
        index < card -> 1f
        index > card -> 0f
        else -> (elapsed.toFloat() / times[card]).coerceIn(0f, 1f)
    }

    /** [ms] more of the card on show; at the end of its time the next card from its start (what is left over is dropped). */
    fun tick(ms: Long): Story {
        if (!running || ms <= 0) return this
        val now = elapsed + ms
        return when {
            now < times[card] -> copy(elapsed = now)
            card < last -> copy(card = card + 1, elapsed = 0L)
            else -> copy(elapsed = times[last])
        }
    }

    /** Right: the next card from its start, playing; on the last one, the end (its bar full). */
    fun next(): Story = if (card < last) copy(card = card + 1, elapsed = 0L, paused = false)
        else copy(elapsed = times[last], paused = false)

    /** Left: the card before from its start, playing; on the first, its start again. */
    fun previous(): Story = copy(card = (card - 1).coerceAtLeast(0), elapsed = 0L, paused = false)

    /** OK (and play/pause): pause, or play on; after the end, the story again from its first card. */
    fun toggle(): Story = if (ended) Story(times) else copy(paused = !paused)

    /** Any other key: it waits where it is (nothing to wait for once ended). */
    fun pause(): Story = if (ended) this else copy(paused = true)

    /** The remote's play: plays on, or from the first card after the end. */
    fun play(): Story = if (ended) Story(times) else copy(paused = false)

    companion object {
        /** A card's time: about what the household reads in it (the lead's 6 to 7 s, a little more with more to read). */
        const val BASE_MS = 6_500L
        /** More for Gemini's line under a card (up to two lines, 90 characters). */
        const val LINE_MS = 1_000L
        /** More for a card of titles to read: Tu top 5, Tus favoritos. */
        const val TITLES_MS = 1_000L

        fun timeOf(card: String, summary: Summary): Long {
            var time = BASE_MS
            if (!summary.texts[card].isNullOrEmpty()) time += LINE_MS
            if (card == Resumen.TOP || card == Resumen.FAVOURITES) time += TITLES_MS
            return time
        }

        /** The times of [summary]'s cards, in their order ([Resumen.cards]). */
        fun timesOf(summary: Summary): List<Long> = Resumen.cards(summary).map { timeOf(it, summary) }
    }
}
