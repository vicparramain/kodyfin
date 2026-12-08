package com.vesper.tv.dream

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.daily.ComingDay
import com.vesper.tv.daily.Upcoming
import com.vesper.tv.live.EpisodeReminder
import com.vesper.tv.live.LiveFavourites
import com.vesper.tv.live.LiveKeeper
import com.vesper.tv.live.Programme
import com.vesper.tv.live.ProgrammeReminder
import com.vesper.tv.live.Reminder
import com.vesper.tv.live.Reminders
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.weather.Sky
import com.vesper.tv.weather.SkyKind
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A line of the day's agenda: what comes of a followed series, or a programme of a favourite channel tonight. */
sealed interface AgendaLine {
    /** A series' episode (or a season's first, [season] alone) on [day] (days since 1970). */
    data class Series(val name: String, val season: Int, val episode: Int, val day: Long) : AgendaLine
    /** A programme on a favourite channel tonight, from [start] (epoch seconds). */
    data class Live(val channel: String, val title: String, val start: Long) : AgendaLine
}

/**
 * Reloj y agenda's parts: the household's reminders due today (Avísame cuando empiece), today's arrivals, the next days',
 * and tonight on the household's channels.
 */
data class Agenda(val today: List<AgendaLine.Series>, val soon: List<AgendaLine.Series>, val tonight: List<AgendaLine.Live>,
                  val reminders: List<AgendaLine> = emptyList()) {
    val empty get() = today.isEmpty() && soon.isEmpty() && tonight.isEmpty() && reminders.isEmpty()
}

/**
 * The day's agenda (pure: AgendaTest), from what Vesper already keeps, with no request of its own: the household's
 * reminders due today (Avísame cuando empiece: a programme they marked, an episode they wait for), Próximamente's series
 * (as Inicio last listed them) arriving today and in the next week, and what the household's favourite channels put on
 * tonight (En directo's guide, kept).
 */
object AgendaPlan {
    /** The next week's arrivals shown, at most. */
    const val SOON = 3
    const val CHANNELS = 3
    /** Tonight's programme: the one on at 22:00, while that hour is ahead; past it, the one on now until 1:00. */
    const val PRIME_HOUR = 22

    fun of(upcoming: List<KeptComing>, today: Long, channels: List<Pair<String, List<Programme>>>, now: Long, zone: ZoneId,
           reminders: List<Reminder> = emptyList()): Agenda {
        val marked = reminded(reminders, today, now, zone)
        val dated = upcoming.mapNotNull { coming -> coming.day?.let { AgendaLine.Series(coming.name, coming.season, coming.episode, it) } }
            .distinctBy { it.name }
        // A series the household asked to be told of shows once, among its reminders
        val todays = dated.filter { it.day == today && it !in marked }
        val soon = dated.filter { it.day in today + 1..today + 7 }.sortedBy { it.day }.take(SOON)
        val tonight = tonight(channels, now, zone).filter { live -> marked.none { it is AgendaLine.Live && it.title == live.title && it.start == live.start } }
        return Agenda(todays, soon, tonight, marked)
    }

    /** The reminders due today: a programme still to end today, an episode whose day is today; at most [REMINDERS]. */
    fun reminded(reminders: List<Reminder>, today: Long, now: Long, zone: ZoneId): List<AgendaLine> = reminders.mapNotNull { reminder ->
        when (reminder) {
            is ProgrammeReminder -> AgendaLine.Live(reminder.channelName, reminder.title, reminder.start).takeIf {
                reminder.stop > now && Instant.ofEpochSecond(reminder.start).atZone(zone).toLocalDate().toEpochDay() == today
            }
            is EpisodeReminder -> reminder.day?.takeIf { it == today }?.let { AgendaLine.Series(reminder.name, reminder.season, reminder.episode, it) }
            else -> null
        }
    }.sortedBy { if (it is AgendaLine.Live) it.start else 0L }.take(REMINDERS)

    const val REMINDERS = 3

    /** Each favourite channel's programme tonight (those with a guide), at most [CHANNELS]. */
    fun tonight(channels: List<Pair<String, List<Programme>>>, now: Long, zone: ZoneId): List<AgendaLine.Live> {
        val local = Instant.ofEpochSecond(now).atZone(zone)
        val prime = local.toLocalDate().atTime(PRIME_HOUR, 0).atZone(zone).toEpochSecond()
        val late = local.hour >= PRIME_HOUR || local.hour < 1
        val at = if (late) now else prime
        if (!late && now > prime) return emptyList()
        return channels.mapNotNull { (name, programmes) ->
            programmes.firstOrNull { at >= it.start && at < it.stop }?.let { AgendaLine.Live(name, it.title, it.start) }
        }.take(CHANNELS)
    }
}

/**
 * Reloj y agenda: a big clock with the date and the weather on Vesper's night colours, and the day's agenda beside it
 * ([AgendaPlan]): what comes tonight of the series followed, the next days', and the favourite channels' programmes tonight.
 * With nothing due, the clock alone and a quiet line.
 */
class AgendaScene(private val context: Context) : DreamScene {
    override val kind = Scene.AGENDA

    override fun ready() = true

    @Composable
    override fun Content(stage: SceneStage) {
        val now = LocalDreamNow.current
        var agenda by remember { mutableStateOf<Agenda?>(null) }
        LaunchedEffect(Unit) {
            agenda = withContext(Dispatchers.IO) {
                val zone = ZoneId.systemDefault()
                val epoch = now() / 1000
                val today = LocalDate.ofInstant(Instant.ofEpochSecond(epoch), zone).toEpochDay()
                LiveKeeper.load(context)
                Reminders.load(context)
                val favourites = LiveFavourites.load(context)
                val lineup = LiveKeeper.lineup
                val guide = LiveKeeper.guide
                val channels = lineup?.channels.orEmpty().filter { it.key in favourites }.map { it.name to guide[it.key] }
                AgendaPlan.of(DreamStore.read(context).upcoming, today, channels, epoch, zone, Reminders.current)
            }
            stage.ready()
        }
        AgendaContent(agenda ?: Agenda(emptyList(), emptyList(), emptyList()))
    }
}

/** Reloj y agenda's screen for [agenda]. */
@Composable
internal fun AgendaContent(agenda: Agenda) {
    val now = minute()
    val today = now.toLocalDate().toEpochDay()
    Box(Modifier.fillMaxSize().drawBehind {
        // Vesper's night: Noche to Índigo across, a breath of Malva low on the right
        drawRect(Brush.linearGradient(0f to DreamColors.ground, .55f to DreamColors.noche, 1f to DreamColors.indigo,
            start = Offset(0f, 0f), end = Offset(size.width, size.height)))
        drawRect(Brush.radialGradient(0f to DreamColors.malva.copy(alpha = .28f), 1f to DreamColors.malva.copy(alpha = 0f),
            center = Offset(size.width, size.height), radius = size.width * .5f))
    }) {
        GuardedClock(Alignment.TopStart, Modifier.padding(start = 120.dp, top = 210.dp)) {
            Column {
                BasicText(clockText(now), style = DreamStyles.agendaClock, maxLines = 1)
                Row(Modifier.padding(start = 10.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(dateLine(now, weather = false), style = DreamStyles.date, maxLines = 1)
                    WeatherNow()
                }
            }
        }
        Column(Modifier.offset(1110.dp, 230.dp).width(690.dp), verticalArrangement = Arrangement.spacedBy(34.dp)) {
            if (agenda.empty) {
                Part(stringResource(R.string.dream_agenda_today).uppercase()) {
                    BasicText(stringResource(R.string.dream_agenda_none), style = DreamStyles.agendaNote, maxLines = 1)
                }
            }
            if (agenda.reminders.isNotEmpty()) {
                Part(stringResource(R.string.dream_agenda_reminders).uppercase()) {
                    agenda.reminders.forEach { line ->
                        when (line) {
                            is AgendaLine.Series -> SeriesLine(line, null)
                            is AgendaLine.Live -> LiveLine(line)
                        }
                    }
                }
            }
            if (agenda.today.isNotEmpty()) {
                Part(stringResource(R.string.dream_agenda_today).uppercase()) {
                    agenda.today.forEach { SeriesLine(it, null) }
                }
            }
            if (agenda.soon.isNotEmpty()) {
                Part(stringResource(R.string.dream_agenda_soon).uppercase()) {
                    agenda.soon.forEach { SeriesLine(it, dayWord(Upcoming.spoken(it.day, today))) }
                }
            }
            if (agenda.tonight.isNotEmpty()) {
                Part(stringResource(R.string.dream_agenda_channels).uppercase()) {
                    agenda.tonight.forEach { LiveLine(it) }
                }
            }
        }
        Mark()
    }
}

@Composable
private fun Part(head: String, lines: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        BasicText(head, style = DreamStyles.agendaHead, maxLines = 1)
        lines()
    }
}

@Composable
private fun Line(title: String, note: String?) {
    Column {
        BasicText(title, style = DreamStyles.agendaLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
        note?.let { BasicText(it, style = DreamStyles.agendaNote, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** A programme: its title, and "21:45 · La 1". */
@Composable
private fun LiveLine(live: AgendaLine.Live) {
    val start = Instant.ofEpochSecond(live.start).atZone(ZoneId.systemDefault())
    Line(live.title, stringResource(R.string.dream_agenda_live, "%02d:%02d".format(start.hour, start.minute), live.channel))
}

@Composable
private fun SeriesLine(line: AgendaLine.Series, day: String?) {
    val what = if (line.episode == 1) stringResource(R.string.dream_agenda_season, line.name, line.season)
    else stringResource(R.string.dream_agenda_episode, line.name, line.season, line.episode)
    val kind = stringResource(if (line.episode == 1) R.string.upcoming_season else R.string.upcoming_episode)
    Line(what, listOfNotNull(kind, day).joinToString(" · "))
}

/** "mañana", "el viernes 11", "el 16 de enero", as Próximamente says a day. */
@Composable
private fun dayWord(spoken: ComingDay): String? {
    val weekdays = weekdayNames()
    return when (spoken) {
        ComingDay.Today -> stringResource(R.string.upcoming_today)
        ComingDay.Tomorrow -> stringResource(R.string.upcoming_tomorrow)
        is ComingDay.Weekday -> stringResource(R.string.upcoming_weekday, weekdays[spoken.date.dayOfWeek.value - 1], spoken.date.dayOfMonth)
        is ComingDay.Date -> stringResource(R.string.upcoming_date, spoken.date.dayOfMonth, monthName(spoken.date.monthValue))
        is ComingDay.Year -> stringResource(R.string.upcoming_year, spoken.year)
        ComingDay.Unknown -> null
    }
}

@Composable
private fun weekdayNames(): List<String> {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { java.time.DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.FULL, locale) } }
}

@Composable
private fun monthName(month: Int): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale, month) { java.time.Month.of(month).getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, locale) }
}

/** The sky's icon and the temperature, while a recent forecast is kept. */
@Composable
private fun WeatherNow() {
    val epoch = LocalDreamNow.current() / 1000
    val sky = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, epoch) ?: return
    Box(Modifier.width(28.dp))
    Image(rememberVectorPainter(skyIcon(sky, epoch)), contentDescription = null, colorFilter = ColorFilter.tint(DreamColors.body),
        modifier = Modifier.size(28.dp))
    Box(Modifier.width(10.dp))
    BasicText(Weather.degrees(sky.temperature), style = DreamStyles.date, maxLines = 1)
}

private fun skyIcon(sky: Sky, now: Long): ImageVector = when (Weather.kindOf(sky.code)) {
    SkyKind.CLEAR -> if (sky.day(now)) Icons.sun else Icons.moon
    SkyKind.PARTLY_CLOUDY -> if (sky.day(now)) Icons.cloudSun else Icons.cloudMoon
    SkyKind.CLOUDY -> Icons.cloud
    SkyKind.FOG -> Icons.fog
    SkyKind.DRIZZLE -> Icons.drizzle
    SkyKind.RAIN -> Icons.rain
    SkyKind.HEAVY_RAIN -> Icons.heavyRain
    SkyKind.SNOW -> Icons.snow
    SkyKind.THUNDERSTORM -> Icons.storm
}
