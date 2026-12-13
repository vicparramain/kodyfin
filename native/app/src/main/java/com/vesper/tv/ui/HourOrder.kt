package com.vesper.tv.ui

import com.vesper.tv.daily.AiRows
import com.vesper.tv.jellyfin.InicioRows
import java.time.DayOfWeek
import java.time.LocalDateTime

/** The time of day and the week's rhythm as Inicio según la hora reads them. */
enum class Moment {
    /** From midnight to six: Seguir viendo and short things first. */
    LATE,
    /** Saturday and Sunday from seven to two: the household's anime and family titles. */
    WEEKEND_MORNING,
    /** From seven in the evening: the film suggestions. */
    EVENING,
    /** The rest of the day: the household's order, Top 10 right after Seguir viendo. */
    DAY,
}

/**
 * Inicio según la hora (the household's wish, 8 December 2026; a switch in Ajustes › Inicio, on by default): the same rows,
 * reordered by the time of day and the week's rhythm, never hiding any. The household's own order is the base: the rows
 * of the moment rise to the first places, the others keep their order after them, and a row the household placed by hand
 * ([arrange]'s pinned, Ajustes' Mover) stays exactly where they put it. Inicio applies it as it builds its rows, and moves
 * nothing while the focus is in them. Pure.
 *
 * - By day and in the evening Top 10 comes right after Seguir viendo (the household, 13 December 2026: Top 10 «accesible,
 *   bonito y destacado como en netflix»), and in the evening the film suggestions after it: Elegidas para ti, Recomendado
 *   para ti.
 * - On weekend mornings, the rows of the household's anime and children's libraries.
 * - Late at night, Seguir viendo and the new episodes, short things.
 * - While music plays, Seguir escuchando comes first of all.
 */
object HourOrder {
    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    fun moment(at: LocalDateTime): Moment = when {
        at.hour < 6 -> Moment.LATE
        at.hour >= 19 -> Moment.EVENING
        at.dayOfWeek in WEEKEND && at.hour in 7..13 -> Moment.WEEKEND_MORNING
        else -> Moment.DAY
    }

    /** The rows that rise at [moment], by their keys' stems, in the order they take. */
    fun rising(moment: Moment, listening: Boolean): List<String> = (if (listening) listOf(InicioRows.LISTENING) else emptyList()) +
        when (moment) {
            Moment.EVENING -> listOf(InicioRows.CONTINUE, InicioRows.TOP10, AiRows.CHOSEN_KEY, InicioRows.RECOMMENDED)
            Moment.LATE -> listOf(InicioRows.CONTINUE, InicioRows.SERIES)
            Moment.WEEKEND_MORNING -> listOf(InicioRows.CONTINUE, FAMILY)
            Moment.DAY -> listOf(InicioRows.CONTINUE, InicioRows.TOP10)
        }

    /** Stands, in [rising], for the rows of the household's anime and children's libraries ([arrange]'s family). */
    const val FAMILY = "family"

    /**
     * [rows], in the household's order, as the moment wants them: those of [rising] in its order first among the places
     * not [pinned] (by their keys' stems), then the rest in their order; a pinned row keeps its place. [family]: whether
     * a row is one of the household's anime or children's libraries.
     */
    fun <T> arrange(rows: List<T>, key: (T) -> String, pinned: Set<String>, moment: Moment, listening: Boolean,
                    family: (T) -> Boolean = { false }): List<T> {
        val risers = rising(moment, listening)
        if (risers.isEmpty()) return rows
        fun stem(row: T) = key(row).substringBefore(':')
        val movable = rows.filter { stem(it) !in pinned }
        val risen = LinkedHashSet<T>()
        for (riser in risers) {
            movable.filter { if (riser == FAMILY) family(it) else stem(it) == riser }.forEach { risen += it }
        }
        val order = (risen + movable.filter { it !in risen }).iterator()
        return rows.map { if (stem(it) in pinned) it else order.next() }
    }
}
