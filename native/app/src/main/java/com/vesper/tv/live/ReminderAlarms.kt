package com.vesper.tv.live

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vesper.tv.MainActivity
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.jellyfin.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.model.api.LocationType
import org.jellyfin.sdk.model.serializer.toUUID
import java.io.File
import java.time.ZoneId

/**
 * The household's reminders (Avísame cuando empiece; live/Reminders.kt), kept on the device and told when their time
 * comes. An exact alarm wakes [ReminderReceiver] at a programme's start, or when an episode is next asked for: Android TV
 * lets an app hold exact alarms (USE_EXACT_ALARM, granted as it installs from Android 13; SCHEDULE_EXACT_ALARM below), and
 * an alarm, unlike WorkManager (not in the app either: no dependency comes while the PC is offline), fires at its minute
 * even while the device dozes; a programme's notice ten minutes late would be no notice. One alarm stands at a time, for
 * the earliest due, set again after each wake, at boot, after an update and when the clock or the zone changes.
 *
 * Told: with Vesper in front, its own notice over whatever shows ([notices], ui/Reminder.kt's), Ver ahora putting the
 * channel on or playing the series; with another app in front, Android's notification, and Vesper says it again as it
 * comes back while the programme is still on. An episode is told once its day has come and Jellyfin has it, which a read
 * of its season says (GET /Shows/{seriesId}/Episodes, missing ones left out). A reminder that passed goes.
 */
object Reminders {
    private const val FILE = "reminders.json"
    private const val PREFS = "reminders"
    private const val ASKED = "notifications_asked"
    /** The receiver's budget is ten seconds: a look at Jellyfin gets this long. */
    private const val LOOK_MS = 6_000L

    /** Every reminder kept, for the screens' marks (the guide's bell, the menus' Quitar aviso). */
    var current by mutableStateOf<List<Reminder>>(emptyList())
        private set

    /** What Vesper tells now, the first on show (ui/Reminder.kt's ReminderHost). */
    var notices by mutableStateOf<List<Reminder>>(emptyList())
        private set

    /** Vesper is in front (its activity started): told in Vesper, not by Android's notification. */
    @Volatile
    var front = false
        private set

    @Volatile
    private var loaded = false
    private val lock = Any()
    private val waking = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun epoch() = System.currentTimeMillis() / 1000

    fun load(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            current = ReminderFile.read(File(context.filesDir, FILE).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() })
            loaded = true
        }
    }

    fun has(id: String): Boolean = current.any { it.id == id }

    /** Avísame on a programme still to come, or Quitar aviso: true when it is now set. */
    fun toggleProgramme(context: Context, channel: Channel, programme: Programme): Boolean {
        val app = context.applicationContext
        load(app)
        val id = programmeId(channel.key, programme.start)
        val on = !has(id)
        if (on && programme.start <= epoch()) return false
        change(app) { list ->
            if (on) list + ProgrammeReminder(channel.key, channel.name, programme.start, programme.stop, programme.title,
                programme.subtitle, programme.art)
            else list.filter { it.id != id }
        }
        if (!on) ReminderNotifications.cancel(app, id)
        if (on) askToNotify(context)
        Out.i("reminders: a programme's ${if (on) "set" else "taken off"}, ${current.size} kept")
        return on
    }

    /** Avísame on what comes next of a followed series (Próximamente's card), or Quitar aviso: true when it is now set. */
    fun toggleEpisode(context: Context, title: Title): Boolean {
        val coming = title.coming ?: return false
        val app = context.applicationContext
        load(app)
        val id = episodeId(title.id.toString(), coming.season, coming.episode)
        val on = !has(id)
        change(app) { list ->
            if (on) list + EpisodeReminder(title.id.toString(), title.name, coming.season, coming.episode, coming.day, epoch(),
                art = title.backdrop ?: title.art)
            else list.filter { it.id != id }
        }
        if (!on) ReminderNotifications.cancel(app, id)
        if (on) askToNotify(context)
        Out.i("reminders: an episode's ${if (on) "set" else "taken off"}, ${current.size} kept")
        return on
    }

    /**
     * What is due now (the alarm's work, and Vesper coming back in front): what passed goes, the programmes starting are
     * told, the episodes due asked of Jellyfin and told once it has them; then the next alarm.
     */
    suspend fun wake(context: Context) {
        val app = context.applicationContext
        waking.withLock {
            load(app)
            val zone = ZoneId.systemDefault()
            val now = epoch()
            val gone = current.filter { ReminderRules.passed(it, now, zone) }
            if (gone.isNotEmpty()) {
                change(app) { list -> list.filter { kept -> gone.none { it.id == kept.id } } }
                gone.forEach { ReminderNotifications.cancel(app, it.id) }
            }
            val due = ReminderRules.due(current, now, zone)
            due.filterIsInstance<ProgrammeReminder>().forEach { tell(app, it) }
            val looking = due.filterIsInstance<EpisodeReminder>()
            if (looking.isNotEmpty()) {
                val server = VesperApp.of(app).server()
                for (reminder in looking) {
                    val found = server?.let { found(it, reminder) }
                    if (found != null) tell(app, reminder.copy(found = found, checked = now))
                    else change(app) { list -> list.map { if (it.id == reminder.id) reminder.copy(checked = now) else it } }
                }
                Out.i("reminders: ${looking.size} episodes looked for")
            }
            arm(app)
        }
    }

    /** The episode in Jellyfin, by its season's episodes (a read; a missing one, a placeholder, is not it); null meanwhile. */
    private suspend fun found(server: Server, reminder: EpisodeReminder): String? = try {
        withTimeoutOrNull(LOOK_MS) {
            server.api.showApi.getEpisodes(seriesId = reminder.series.toUUID(), userId = server.userId(), season = reminder.season,
                isMissing = false, enableImages = false, enableUserData = false).content.items
                .firstOrNull { it.indexNumber == reminder.episode && it.locationType != LocationType.VIRTUAL }?.id?.toString()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        Out.failure("reminders: the episode not looked for", failed)
        null
    }

    /** Vesper says it now if it is in front (and the reminder goes), else Android's notification does (and Vesper again later). */
    private fun tell(context: Context, reminder: Reminder) {
        if (front) {
            show(listOf(reminder))
            change(context) { list -> list.filter { it.id != reminder.id } }
        } else {
            ReminderNotifications.post(context, reminder)
            val told = when (reminder) {
                is ProgrammeReminder -> reminder.copy(told = true)
                is EpisodeReminder -> reminder.copy(told = true)
            }
            change(context) { list -> list.filter { it.id != reminder.id } + told }
        }
        Out.i("reminders: ${if (reminder is ProgrammeReminder) "a programme" else "an episode"} told ${if (front) "in Vesper" else "by Android"}")
    }

    private fun show(list: List<Reminder>) {
        synchronized(lock) { notices = (notices + list).distinctBy { it.id } }
    }

    /**
     * Vesper came in front ([on]) or left it. Coming back it says again what Android told and still holds, and looks at
     * what fell due meanwhile (an alarm missed while the device was off).
     */
    fun inFront(context: Context, on: Boolean) {
        front = on
        if (!on) return
        val app = context.applicationContext
        scope.launch {
            load(app)
            val again = ReminderRules.again(current, epoch())
            if (again.isNotEmpty()) {
                show(again)
                again.forEach { ReminderNotifications.cancel(app, it.id) }
                change(app) { list -> list.filter { kept -> again.none { it.id == kept.id } } }
            }
            try {
                wake(app)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("reminders: not looked at", failed)
            }
        }
    }

    /** A notice gone (Ver ahora, Ahora no, Back or its time). */
    fun dismissed(reminder: Reminder) {
        synchronized(lock) { notices = notices.filter { it.id != reminder.id } }
    }

    private fun change(context: Context, block: (List<Reminder>) -> List<Reminder>) {
        synchronized(lock) {
            val next = block(current)
            current = next
            runCatching {
                val target = File(context.filesDir, FILE)
                val incoming = File(context.filesDir, "$FILE.new")
                incoming.writeText(ReminderFile.write(next))
                if (!incoming.renameTo(target)) {
                    target.delete()
                    incoming.renameTo(target)
                }
            }.onFailure { Out.failure("reminders: not written", it) }
        }
        arm(context)
    }

    /** The one alarm, at the earliest moment anything is due; none with nothing waiting. */
    fun arm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ALARM)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val at = ReminderRules.nextAlarm(current, epoch(), ZoneId.systemDefault())
        if (at == null) {
            alarms.cancel(pending)
            return
        }
        try {
            if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at * 1000, pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at * 1000, pending)
        } catch (refused: SecurityException) {
            Out.failure("reminders: no exact alarm", refused)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at * 1000, pending)
        }
    }

    /**
     * Android 13 and later ask before an app's notifications show: asked once, as the first reminder is set, on the screen
     * where it was set. Refused, Vesper still tells it in front.
     */
    private fun askToNotify(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val activity = context as? Activity ?: return
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(ASKED, false)) return
        prefs.edit().putBoolean(ASKED, true).apply()
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFY)
    }

    private const val REQUEST_NOTIFY = 7301

    /** The shots' household: reminders and a notice set by hand, never written. */
    fun standIn(list: List<Reminder>, shown: List<Reminder> = emptyList()) {
        synchronized(lock) {
            current = list
            notices = shown
            loaded = true
        }
    }
}

/** Android's notification of a reminder, when Vesper is not in front: its words, and Ver ahora into Vesper. */
object ReminderNotifications {
    private const val CHANNEL = "reminders"

    fun post(context: Context, reminder: Reminder) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.reminders_channel))
            .setDescription(context.getString(R.string.reminders_channel_about)).build())
        val open = PendingIntent.getActivity(context, reminder.id.hashCode(), ReminderTargets.intent(context, reminder),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(ReminderTexts.title(context, reminder))
            .setContentText(ReminderTexts.line(context, reminder))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.live_watch), open)
            .build()
        try {
            manager.notify(reminder.id.hashCode(), notification)
        } catch (refused: SecurityException) {
            Out.failure("reminders: no notification", refused)
        }
    }

    fun cancel(context: Context, id: String) {
        NotificationManagerCompat.from(context).cancel(id.hashCode())
    }
}

/** What a reminder says, in Vesper's notice and Android's notification alike. */
object ReminderTexts {
    /** "«Islas» empieza ahora", "«Los Mendieta» T2 · E4 ya está en Vesper". */
    fun title(context: Context, reminder: Reminder): String = when (reminder) {
        is ProgrammeReminder -> context.getString(R.string.reminder_starts, reminder.title)
        is EpisodeReminder -> context.getString(R.string.reminder_arrived, reminder.name)
    }

    /** "En La 2 · 22:00 – 23:30", "T2 · E4 · Nuevo episodio" (Próximamente's words: Estreno, Nueva temporada). */
    fun line(context: Context, reminder: Reminder): String = when (reminder) {
        is ProgrammeReminder -> context.getString(R.string.reminder_on, reminder.channelName, times(reminder.start, reminder.stop))
        is EpisodeReminder -> context.getString(R.string.season_episode, reminder.season, reminder.episode) + " · " +
            context.getString(when {
                reminder.episode == 1 && reminder.season == 1 -> R.string.upcoming_premiere
                reminder.episode == 1 -> R.string.upcoming_season
                else -> R.string.upcoming_episode
            })
    }

    fun times(start: Long, stop: Long): String {
        val zone = ZoneId.systemDefault()
        fun clock(at: Long) = java.time.Instant.ofEpochSecond(at).atZone(zone).let { "%d:%02d".format(it.hour, it.minute) }
        return clock(start) + " – " + clock(stop)
    }
}

/** Ver ahora from Android's notification: Vesper opened on the reminder's channel or series (MainActivity reads it). */
object ReminderTargets {
    const val ACTION = "com.vesper.tv.REMINDER"
    private const val CHANNEL = "channel"
    private const val SERIES = "series"

    /** What Ver ahora asks for. */
    sealed interface Target {
        data class Watch(val channel: String) : Target
        data class Series(val id: String, val name: String) : Target
    }

    fun of(reminder: Reminder): Target = when (reminder) {
        is ProgrammeReminder -> Target.Watch(reminder.channel)
        is EpisodeReminder -> Target.Series(reminder.series, reminder.name)
    }

    fun intent(context: Context, reminder: Reminder): Intent = Intent(context, MainActivity::class.java).setAction(ACTION)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            when (val target = of(reminder)) {
                is Target.Watch -> putExtra(CHANNEL, target.channel)
                is Target.Series -> putExtra(SERIES, target.id).putExtra("name", target.name)
            }
        }

    /** The target of an intent Android's notification sent; null for any other. */
    fun of(intent: Intent?): Target? {
        if (intent?.action != ACTION) return null
        intent.getStringExtra(CHANNEL)?.let { return Target.Watch(it) }
        intent.getStringExtra(SERIES)?.let { return Target.Series(it, intent.getStringExtra("name").orEmpty()) }
        return null
    }
}

/**
 * The reminders' alarm, and Android's moments to set it again: boot, an update of Vesper, the clock or the zone changed.
 * Exported for Android's own broadcasts (only the system sends those); the alarm comes by its explicit intent.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(BUDGET_MS) { Reminders.wake(app) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("reminders: the alarm failed", failed)
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ALARM = "com.vesper.tv.REMINDER_ALARM"
        /** Under Android's ten seconds for a receiver's work. */
        private const val BUDGET_MS = 8_500L
    }
}
