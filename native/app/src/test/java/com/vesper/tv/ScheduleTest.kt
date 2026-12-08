package com.vesper.tv

import com.vesper.tv.live.GuideGrid
import com.vesper.tv.live.Programme
import com.vesper.tv.live.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** What is on now, how long is left, what comes after, and the guide's grid. */
class ScheduleTest {
    /** 8 December 2026, 21:00 in Spain (20:00 UTC). */
    private val nine = 1796760000L
    private val min = 60L

    private val day = listOf(
        Programme(nine - 60 * min, nine, "Telediario 2"),
        Programme(nine, nine + 90 * min, "Islas", subtitle = "Planeta en directo"),
        Programme(nine + 90 * min, nine + 150 * min, "Nuestro bosque"),
        // A gap, then the night
        Programme(nine + 180 * min, nine + 240 * min, "La noche"),
    )

    @Test
    fun whatIsOnAndWhatComesAfter() {
        assertEquals("Islas", Schedule.now(day, nine + 58 * min)?.title)
        // A programme starts on its minute and ends on the next one's
        assertEquals("Islas", Schedule.now(day, nine)?.title)
        assertEquals("Telediario 2", Schedule.now(day, nine - 1)?.title)
        assertEquals("Nuestro bosque", Schedule.after(day, nine + 58 * min)?.title)
        // In the gap nothing is on, and the night comes after
        assertNull(Schedule.now(day, nine + 160 * min))
        assertEquals("La noche", Schedule.after(day, nine + 160 * min)?.title)
        assertNull(Schedule.after(day, nine + 200 * min))
        assertNull(Schedule.now(emptyList(), nine))
    }

    @Test
    fun minutesLeftAndProgress() {
        val islas = day[1]
        // "quedan 32 min": 58 of 90 gone
        assertEquals(32, Schedule.minutesLeft(islas, nine + 58 * min))
        // Rounded up: 30 seconds left is a minute
        assertEquals(1, Schedule.minutesLeft(islas, nine + 90 * min - 30))
        assertEquals(0, Schedule.minutesLeft(islas, nine + 95 * min))
        assertEquals(58f / 90f, Schedule.progress(islas, nine + 58 * min), 0.001f)
        assertEquals(0f, Schedule.progress(islas, nine - 10), 0f)
        assertEquals(1f, Schedule.progress(islas, nine + 200 * min), 0f)
    }

    @Test
    fun aGuideMadeTidy() {
        val messy = listOf(
            Programme(nine + 60 * min, nine + 120 * min, "Segundo"),
            Programme(nine, nine + 70 * min, "Primero"),
            Programme(nine, nine + 30 * min, "Primero corto"),
            Programme(nine + 130 * min, nine + 130 * min, "Vacío"),
        )
        val tidy = Schedule.tidy(messy)
        assertEquals(listOf("Primero", "Segundo"), tidy.map { it.title })
        // The first ends where the second starts
        assertEquals(nine + 60 * min, tidy[0].stop)
    }

    @Test
    fun freshProgrammesOverTheKeptOnes() {
        val fresh = listOf(Programme(nine + 90 * min, nine + 120 * min, "Nuevo"), Programme(nine + 120 * min, nine + 300 * min, "Después"))
        val merged = Schedule.merge(day, fresh, from = nine + 10 * min)
        // What ended before the window went; the kept ones before the fresh ones stay
        assertEquals(listOf("Islas", "Nuevo", "Después"), merged.map { it.title })
        assertEquals(nine + 240 * min, Schedule.until(day))
        assertEquals(0L, Schedule.until(emptyList()))
        assertEquals(listOf("Islas", "Nuestro bosque"), Schedule.window(day, nine + 10 * min, nine + 100 * min).map { it.title })
    }

    @Test
    fun theGridsRulerAndFocus() {
        val spain = 3600L
        // 21:10 local: the ruler starts at 21:00
        assertEquals(nine, GuideGrid.halfHour(nine + 10 * min, spain))
        assertEquals(nine + 30 * min, GuideGrid.halfHour(nine + 30 * min, spain))
        // A programme starting in the ruler's last half hour moves it on, half an hour at a time
        assertEquals(nine + 30 * min, GuideGrid.follow(nine, nine + 125 * min, nine, spain))
        assertEquals(nine, GuideGrid.follow(nine, nine + 90 * min, nine, spain))
        // Back to a programme's half hour, never before the earliest
        assertEquals(nine, GuideGrid.follow(nine + 60 * min, nine + 10 * min, nine, spain))
        assertEquals(nine, GuideGrid.follow(nine + 60 * min, nine - 50 * min, nine, spain))
        // The focus takes what is on at a time, else what comes next, else the last
        assertEquals(1, GuideGrid.indexAt(day, nine + 5 * min))
        assertEquals(3, GuideGrid.indexAt(day, nine + 160 * min))
        assertEquals(3, GuideGrid.indexAt(day, nine + 600 * min))
        assertEquals(-1, GuideGrid.indexAt(emptyList(), nine))
        assertSame(day[1], day[GuideGrid.indexAt(day, nine)])
    }
}
