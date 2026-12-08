package com.vesper.tv

import com.vesper.tv.dream.AgendaPlan
import com.vesper.tv.dream.AgendaLine
import com.vesper.tv.dream.KeptComing
import com.vesper.tv.live.EpisodeReminder
import com.vesper.tv.live.Programme
import com.vesper.tv.live.ProgrammeReminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Reloj y agenda's day (dream/AgendaScene.kt), from invented series, channels and programmes. */
class AgendaTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 8).toEpochDay()

    private fun at(hour: Int, minute: Int = 0, day: Int = 8) = LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toEpochSecond()

    @Test
    fun todaysArrivalsAndTheWeeksNextOnes() {
        val upcoming = listOf(
            KeptComing("Paper Moons", 2, 5, today),
            KeptComing("Lantern Hill", 3, 1, today + 2),
            KeptComing("Night Ferry", 1, 4, today + 1),
            KeptComing("Saltmarsh", 4, 2, today + 30),
            KeptComing("Quiet Orchard", 2, 1, null),
        )
        val agenda = AgendaPlan.of(upcoming, today, emptyList(), at(19), zone)
        assertEquals(listOf("Paper Moons"), agenda.today.map { it.name })
        // The next week's, soonest first; a month away or with no day, not
        assertEquals(listOf("Night Ferry", "Lantern Hill"), agenda.soon.map { it.name })
    }

    private fun programme(title: String, from: Long, to: Long) = Programme(start = from, stop = to, title = title)

    @Test
    fun tonightIsWhatTheFavouriteChannelsPutOnAtTen() {
        val channels = listOf(
            "Canal Uno" to listOf(programme("Noticias", at(21), at(21, 45)), programme("Cine de noche", at(21, 45), at(23, 40))),
            "Canal Dos" to listOf(programme("Concurso", at(21, 30), at(22, 30))),
            "Canal Tres" to emptyList(),
        )
        val evening = AgendaPlan.tonight(channels, at(19), zone)
        assertEquals(listOf(AgendaLine.Live("Canal Uno", "Cine de noche", at(21, 45)), AgendaLine.Live("Canal Dos", "Concurso", at(21, 30))),
            evening)
        // Past ten, what is on now; in the small hours past one, nothing
        assertEquals(listOf("Cine de noche"), AgendaPlan.tonight(channels, at(23), zone).map { it.title })
        assertTrue(AgendaPlan.tonight(channels, at(3, day = 9), zone).isEmpty())
        assertTrue(AgendaPlan.of(emptyList(), today, emptyList(), at(12), zone).empty)
    }

    @Test
    fun theHouseholdsRemindersOfTodayComeFirstAndOnce() {
        val reminders = listOf(
            ProgrammeReminder("uno", "Canal Uno", at(22), at(23, 30), "Cine de noche"),
            ProgrammeReminder("dos", "Canal Dos", at(21, day = 9), at(22, day = 9), "Mañana no"),
            ProgrammeReminder("tres", "Canal Tres", at(12), at(13), "Ya pasó"),
            EpisodeReminder("series-1", "Paper Moons", 2, 5, today, set = at(9, day = 1)),
            EpisodeReminder("series-2", "Night Ferry", 1, 4, today + 1, set = at(9, day = 1)),
        )
        val upcoming = listOf(KeptComing("Paper Moons", 2, 5, today), KeptComing("Lantern Hill", 3, 1, today))
        val channels = listOf("Canal Uno" to listOf(programme("Cine de noche", at(22), at(23, 30))))
        val agenda = AgendaPlan.of(upcoming, today, channels, at(19), zone, reminders)
        // Today's programme still to end and today's episode; tomorrow's and one already over, not
        assertEquals(listOf("Paper Moons", "Cine de noche"), agenda.reminders.map {
            when (it) {
                is AgendaLine.Series -> it.name
                is AgendaLine.Live -> it.title
            }
        })
        // Each once: the reminded series leaves today's arrivals, the reminded programme tonight's channels
        assertEquals(listOf("Lantern Hill"), agenda.today.map { it.name })
        assertTrue(agenda.tonight.isEmpty())
    }
}
