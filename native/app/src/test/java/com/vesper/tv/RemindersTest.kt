package com.vesper.tv

import com.vesper.tv.live.EpisodeReminder
import com.vesper.tv.live.ProgrammeReminder
import com.vesper.tv.live.ReminderFile
import com.vesper.tv.live.ReminderRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Avísame cuando empiece (live/Reminders.kt): when each reminder is due, when it goes, the next alarm, the file. */
class RemindersTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 8)
    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(madrid).toEpochSecond()

    /** «Islas» on La 2 tonight, 22:00 to 23:30 (invented). */
    private val islas = ProgrammeReminder("tdt:la2", "La 2", at(today, 22), at(today, 23, 30), "Islas", "Arrecifes")

    /** What comes of an invented series: T2 · E4 on the 10th, set on the 8th at noon. */
    private val bruma = EpisodeReminder("00000000-0000-0000-0000-000000000042", "Bruma", 2, 4, today.plusDays(2).toEpochDay(),
        set = at(today, 12))

    @Test
    fun aProgrammeIsToldAsItStartsAndGoesAsItEnds() {
        val list = listOf(islas)
        assertTrue(ReminderRules.due(list, at(today, 21, 59), madrid).isEmpty())
        assertEquals(list, ReminderRules.due(list, at(today, 22), madrid))
        assertEquals(list, ReminderRules.due(list, at(today, 22, 40), madrid))
        assertFalse(ReminderRules.passed(islas, at(today, 23, 29), madrid))
        assertTrue(ReminderRules.passed(islas, at(today, 23, 30), madrid))
        // Its alarm at its start; once Android told it, at its end, to take it away
        assertEquals(islas.start, ReminderRules.nextAlarm(list, at(today, 18), madrid))
        assertEquals(islas.stop, ReminderRules.nextAlarm(listOf(islas.copy(told = true)), at(today, 22, 1), madrid))
        // Told by Android, it is not due again; Vesper says it again while it is on
        assertTrue(ReminderRules.due(listOf(islas.copy(told = true)), at(today, 22, 5), madrid).isEmpty())
        assertEquals(1, ReminderRules.again(listOf(islas.copy(told = true)), at(today, 22, 5)).size)
        assertTrue(ReminderRules.again(listOf(islas.copy(told = true)), at(today, 23, 31)).isEmpty())
        assertTrue(ReminderRules.again(list, at(today, 22, 5)).isEmpty())
    }

    @Test
    fun anEpisodeIsAskedForFromItsDayEveryThreeHours() {
        val day = today.plusDays(2)
        assertEquals(at(day, 8), ReminderRules.nextCheck(bruma, madrid))
        assertTrue(ReminderRules.due(listOf(bruma), at(day, 7, 59), madrid).isEmpty())
        assertEquals(1, ReminderRules.due(listOf(bruma), at(day, 8), madrid).size)
        val looked = bruma.copy(checked = at(day, 8, 1))
        assertEquals(at(day, 11, 1), ReminderRules.nextCheck(looked, madrid))
        assertTrue(ReminderRules.due(listOf(looked), at(day, 10), madrid).isEmpty())
        // Set on its very day, past 8:00: asked for at once
        val late = bruma.copy(set = at(day, 15))
        assertEquals(1, ReminderRules.due(listOf(late), at(day, 15), madrid).size)
        // Looked for two weeks; then it goes
        assertFalse(ReminderRules.passed(looked, at(day.plusDays(13), 23), madrid))
        assertTrue(ReminderRules.passed(looked, at(day.plusDays(14), 0), madrid))
    }

    @Test
    fun anEpisodeWithNoDayIsAskedForEachMorning() {
        val undated = bruma.copy(day = null)
        assertEquals(at(today.plusDays(1), 10), ReminderRules.nextCheck(undated, madrid))
        val early = undated.copy(set = at(today, 9))
        assertEquals(at(today, 10), ReminderRules.nextCheck(early, madrid))
        assertEquals(at(today.plusDays(2), 10), ReminderRules.nextCheck(undated.copy(checked = at(today.plusDays(1), 10)), madrid))
        assertFalse(ReminderRules.passed(undated, at(today.plusDays(100), 12), madrid))
        assertTrue(ReminderRules.passed(undated, at(today.plusDays(181), 12), madrid))
    }

    @Test
    fun anEpisodeFoundIsToldThenGoes() {
        val found = bruma.copy(found = "00000000-0000-0000-0000-000000000043", checked = at(today.plusDays(2), 11))
        // Told in Vesper at once it goes; told by Android it waits for Vesper three days
        assertTrue(ReminderRules.passed(found, at(today.plusDays(2), 11), madrid))
        val told = found.copy(told = true)
        assertFalse(ReminderRules.passed(told, at(today.plusDays(4), 11), madrid))
        assertTrue(ReminderRules.passed(told, at(today.plusDays(5), 11), madrid))
        assertEquals(1, ReminderRules.again(listOf(told), at(today.plusDays(3), 9)).size)
        assertTrue(ReminderRules.due(listOf(told), at(today.plusDays(3), 9), madrid).isEmpty())
    }

    @Test
    fun theNextAlarmIsTheEarliestNeverPast() {
        val now = at(today, 18)
        assertEquals(islas.start, ReminderRules.nextAlarm(listOf(bruma, islas), now, madrid))
        assertEquals(at(today.plusDays(2), 8), ReminderRules.nextAlarm(listOf(bruma), now, madrid))
        // Something already due: now
        assertEquals(at(today, 22, 10), ReminderRules.nextAlarm(listOf(islas), at(today, 22, 10), madrid))
        assertNull(ReminderRules.nextAlarm(emptyList(), now, madrid))
    }

    @Test
    fun theFileKeepsThemAsTheyWere() {
        val list = listOf(islas, bruma.copy(art = "https://shots.invalid/backdrop/1"), bruma.copy(episode = 5, day = null, told = true,
            found = "00000000-0000-0000-0000-000000000044", checked = 99L))
        assertEquals(list, ReminderFile.read(ReminderFile.write(list)))
        assertEquals(emptyList<Any>(), ReminderFile.read("not json"))
        assertEquals(emptyList<Any>(), ReminderFile.read(null))
        // Twice the same: one
        assertEquals(1, ReminderFile.read(ReminderFile.write(listOf(islas, islas))).size)
    }
}
