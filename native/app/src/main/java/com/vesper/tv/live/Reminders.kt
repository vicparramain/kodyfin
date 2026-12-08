package com.vesper.tv.live

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Avísame cuando empiece (the user's wish, 8 December 2026): a programme still to come on any channel (the guide), or
 * what comes next of a series the household follows (Inicio's Próximamente). Kept on the device only; Vesper tells it
 * when its time comes (live/ReminderAlarms.kt) and lets it go. [told]: Android's notification said it while another app
 * was in front, and Vesper says it once more as it comes back while it still holds.
 */
sealed interface Reminder {
    val id: String
    val told: Boolean
}

/** A programme of a channel ([channel], its key), from [start] to [stop] (seconds since 1970). */
data class ProgrammeReminder(
    val channel: String,
    val channelName: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val subtitle: String? = null,
    val art: String? = null,
    override val told: Boolean = false,
) : Reminder {
    override val id get() = programmeId(channel, start)
}

/**
 * The next episode of a series of the library ([series], its id): season [season], episode [episode], on TMDb's [day]
 * (local days since 1970) or with none known. Asked of Jellyfin from that day on; [found], its item once Jellyfin has
 * it; [checked], when it was last asked (seconds since 1970); [set], when the household asked for it.
 */
data class EpisodeReminder(
    val series: String,
    val name: String,
    val season: Int,
    val episode: Int,
    val day: Long?,
    val set: Long,
    val art: String? = null,
    val checked: Long = 0L,
    val found: String? = null,
    override val told: Boolean = false,
) : Reminder {
    override val id get() = episodeId(series, season, episode)
}

fun programmeId(channel: String, start: Long) = "p|$channel|$start"
fun episodeId(series: String, season: Int, episode: Int) = "e|$series|$season|$episode"

/** When each reminder is due and when it goes (pure: the tests run it). Times are seconds since 1970. */
object ReminderRules {
    /** An episode is asked for from its day's 8:00, every three hours, for two weeks; one with no day, at 10:00 daily. */
    const val CHECK_FROM_HOUR = 8
    const val CHECK_EVERY_S = 3 * 3600L
    const val UNDATED_HOUR = 10
    const val DATED_DAYS = 14L
    const val UNDATED_DAYS = 180L
    /** An episode found and told by Android's notification waits this long for Vesper to say it again. */
    const val TOLD_KEEP_S = 3 * 86_400L

    /** When [reminder] next asks Jellyfin whether its episode has come. */
    fun nextCheck(reminder: EpisodeReminder, zone: ZoneId): Long {
        reminder.day?.let { day ->
            val first = LocalDate.ofEpochDay(day).atTime(CHECK_FROM_HOUR, 0).atZone(zone).toEpochSecond()
            return if (reminder.checked < first) first else reminder.checked + CHECK_EVERY_S
        }
        val after = Instant.ofEpochSecond(maxOf(reminder.checked, reminder.set)).atZone(zone)
        val same = after.toLocalDate().atTime(UNDATED_HOUR, 0).atZone(zone)
        return (if (same.isAfter(after)) same else after.toLocalDate().plusDays(1).atTime(UNDATED_HOUR, 0).atZone(zone)).toEpochSecond()
    }

    /** What is due at [now]: the programmes that have started and are on, the episodes to ask for. */
    fun due(list: List<Reminder>, now: Long, zone: ZoneId): List<Reminder> = list.filter { reminder ->
        when (reminder) {
            is ProgrammeReminder -> !reminder.told && reminder.start <= now && now < reminder.stop
            is EpisodeReminder -> reminder.found == null && nextCheck(reminder, zone) <= now
        }
    }

    /** Whether [reminder] has passed: its programme over, its episode told long ago, or looked for past its time. */
    fun passed(reminder: Reminder, now: Long, zone: ZoneId): Boolean = when (reminder) {
        is ProgrammeReminder -> now >= reminder.stop
        is EpisodeReminder -> when {
            reminder.found != null -> !reminder.told || now - reminder.checked >= TOLD_KEEP_S
            reminder.day != null -> now >= LocalDate.ofEpochDay(reminder.day).plusDays(DATED_DAYS).atStartOfDay(zone).toEpochSecond()
            else -> now - reminder.set >= UNDATED_DAYS * 86_400L
        }
    }

    /** What Vesper says again as it comes back in front: the programmes Android told that are still on, the episodes found. */
    fun again(list: List<Reminder>, now: Long): List<Reminder> = list.filter { reminder ->
        reminder.told && when (reminder) {
            is ProgrammeReminder -> reminder.start <= now && now < reminder.stop
            is EpisodeReminder -> reminder.found != null
        }
    }

    /**
     * The next moment something is due: a programme's start (its end, once Android told it, to take it away), an
     * episode's next look; never before [now]. Null with nothing waiting.
     */
    fun nextAlarm(list: List<Reminder>, now: Long, zone: ZoneId): Long? = list.mapNotNull { reminder ->
        when (reminder) {
            is ProgrammeReminder -> if (reminder.told) reminder.stop else reminder.start
            is EpisodeReminder -> if (reminder.found == null) nextCheck(reminder, zone)
                else if (reminder.told) reminder.checked + TOLD_KEEP_S else null
        }
    }.minOrNull()?.let { maxOf(it, now) }
}

/** The reminders as kept in the app's files. */
object ReminderFile {
    fun write(list: List<Reminder>): String = JSONArray().apply {
        for (reminder in list) put(when (reminder) {
            is ProgrammeReminder -> JSONObject().put("kind", "programme").put("channel", reminder.channel)
                .put("channelName", reminder.channelName).put("start", reminder.start).put("stop", reminder.stop)
                .put("title", reminder.title).put("subtitle", reminder.subtitle ?: "").put("art", reminder.art ?: "")
                .put("told", reminder.told)
            is EpisodeReminder -> JSONObject().put("kind", "episode").put("series", reminder.series).put("name", reminder.name)
                .put("season", reminder.season).put("episode", reminder.episode).put("day", reminder.day ?: -1L)
                .put("set", reminder.set).put("art", reminder.art ?: "").put("checked", reminder.checked)
                .put("found", reminder.found ?: "").put("told", reminder.told)
        })
    }.toString()

    /** As [write] wrote them; nothing for anything else, and a reminder it cannot read is left out. */
    fun read(text: String?): List<Reminder> {
        val array = runCatching { JSONArray(text ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val o = array.optJSONObject(index) ?: return@mapNotNull null
            when (o.optString("kind")) {
                "programme" -> ProgrammeReminder(o.optString("channel").takeIf { ':' in it } ?: return@mapNotNull null,
                    o.optString("channelName"), o.optLong("start"), o.optLong("stop"), o.optString("title"),
                    o.optString("subtitle").ifEmpty { null }, o.optString("art").ifEmpty { null }, o.optBoolean("told"))
                    .takeIf { it.stop > it.start }
                "episode" -> EpisodeReminder(o.optString("series").takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                    o.optString("name"), o.optInt("season"), o.optInt("episode"), o.optLong("day", -1L).takeIf { it >= 0 },
                    o.optLong("set"), o.optString("art").ifEmpty { null }, o.optLong("checked"),
                    o.optString("found").ifEmpty { null }, o.optBoolean("told"))
                else -> null
            }
        }.distinctBy { it.id }
    }
}
