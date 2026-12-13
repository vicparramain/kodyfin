package com.vesper.tv.dream

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.vesper.tv.Out
import com.vesper.tv.apps.SecureSettings
import com.vesper.tv.music.AwakeSteps
import com.vesper.tv.music.MusicAwake

/**
 * When the TV dims and when it sleeps after a while without a key (the household, 13 December 2026: «me gustaría poder
 * gestionar cuándo se apaga la tele después de inactividad»), as Android keeps it and Ajustes › Reposo chooses it.
 * Android's PowerManagerService (14) reads three settings:
 * - Settings.System's screen_off_timeout, Atenuar tras: the time without a key after which the screen's own time ends and
 *   Android starts the screensaver, Inicio en reposo (the TV's since 10 December 2026). Android floors it at a few
 *   seconds, so its never is the longest an int holds ([RestTimes.DIM_NEVER_SETTING]), never -1.
 * - Settings.Secure's sleep_timeout, Apagar la tele tras: the time without a key after which the screensaver ends and the
 *   TV sleeps; -1 never. Shorter than the screensaver's, the TV sleeps then without dimming first. Music holds it off
 *   while it plays (MusicAwake), and a choice made meanwhile is the value the hold puts back.
 * - Settings.Secure's attentive_timeout (4 h on the TV), read only: past it without a key Android asks whether anyone is
 *   there and sleeps without an answer, even with a video playing; neither the screensaver nor the sleep outlast it.
 *
 * The screensaver's time counts while the screensaver is on and starts as the screen's time ends (screensaver_enabled,
 * screensaver_activate_on_sleep); off, the TV sleeps at the screen's time instead. Writing takes WRITE_SECURE_SETTINGS,
 * which the computer granted the TV (tvspike.py home pairing): Android's SettingsProvider lets its holders write System's
 * public settings, screen_off_timeout among them, without WRITE_SETTINGS' app-op.
 */
object RestTimes {
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
    /** A choice's never: the screen does not dim, or the TV does not sleep, by its time. Secure sleep_timeout's own never. */
    const val NEVER = AwakeSteps.NEVER
    /** screen_off_timeout's never: the longest an int holds (Android reads it as an int, and takes -1 as a few seconds). */
    const val DIM_NEVER_SETTING = Int.MAX_VALUE.toLong()
    /** A screen's time this long or longer reads as never: no TV starts a screensaver after more than a day. */
    const val DIM_NEVER_FROM = 24 * HOUR

    /** Atenuar tras: 5, 10, 15 and 30 minutes, and never. */
    val DIM = listOf(5 * MINUTE, 10 * MINUTE, 15 * MINUTE, 30 * MINUTE, NEVER)
    /** Apagar la tele tras: 15 and 30 minutes, 1, 2 and 4 hours, and never. */
    val OFF = listOf(15 * MINUTE, 30 * MINUTE, HOUR, 2 * HOUR, 4 * HOUR, NEVER)

    /** screen_off_timeout's value for a choice of Atenuar tras. */
    fun dimSetting(choice: Long): Long = if (choice <= 0) DIM_NEVER_SETTING else choice

    /** sleep_timeout's value for a choice of Apagar la tele tras. */
    fun offSetting(choice: Long): Long = if (choice <= 0) NEVER else choice

    /** A screen's time as a choice: never past a day, null where unknown (never written, or nonsense). */
    private fun screenTime(value: Long?): Long? = when {
        value == null || value <= 0 -> null
        value >= DIM_NEVER_FROM -> NEVER
        else -> value
    }

    /** When the screen dims now: never with the screensaver off, else at the screen's time; null where unknown. */
    fun dimOf(state: RestState): Long? = if (!state.dreams) NEVER else screenTime(state.screenOff)

    /**
     * When the TV sleeps now: with the screensaver off at the screen's time; else at its sleep's, never where it has none
     * (never written: Android's own default is never).
     */
    fun offOf(state: RestState): Long? = when {
        !state.dreams -> screenTime(state.screenOff)
        state.sleep == null || state.sleep <= 0 -> NEVER
        else -> state.sleep
    }

    /** When Android asks whether anyone is there (attentive_timeout), where it does. */
    fun asksAt(state: RestState): Long? = state.attentive?.takeIf { it > 0 }

    /** Whether the TV sleeps before the screen dims (or as it would), so Inicio en reposo never comes: both are times. */
    fun sleepsFirst(dim: Long?, off: Long?): Boolean = dim != null && off != null && dim > 0 && off > 0 && dim >= off

    /** Whether the screensaver is on and starts as the screen's time ends; a TV's own default is on where never written. */
    fun dreamsOn(enabled: Int?, onSleep: Int?): Boolean = (enabled ?: 1) != 0 && (onSleep ?: 1) != 0

    /** Whether Settings.Secure's screensaver_components (a comma's list) names [ours]. */
    fun isOurs(components: String?, ours: String): Boolean =
        components.orEmpty().split(',').map { it.trim() }.any { it.isNotEmpty() && SecureSettings.normal(it) == SecureSettings.normal(ours) }

    /**
     * What a choice writes: the screen's time ([screenOff]) and the sleep ([sleep]) where they change, null where they are
     * left; and whether the screensaver is turned on as Vesper's ([dreams]).
     */
    data class Writes(val screenOff: Long?, val sleep: Long?, val dreams: Boolean)

    /**
     * Atenuar tras [choice]: the screen's time. A time is Inicio en reposo's, so the screensaver is turned on as Vesper's
     * where it is off or another's. Off, the TV slept at the screen's time: its sleep keeps that time, now its own.
     */
    fun forDim(state: RestState, choice: Long): Writes = Writes(
        screenOff = dimSetting(choice),
        sleep = if (state.dreams) null else offOf(state)?.let(::offSetting),
        dreams = !state.dreams || (choice > 0 && !state.ours))

    /**
     * Apagar la tele tras [choice]: the sleep. With the screensaver off (the TV slept at the screen's time) it is turned on
     * as Vesper's, and the screen's time goes to never, as Atenuar tras showed it.
     */
    fun forOff(state: RestState, choice: Long): Writes = Writes(
        screenOff = if (state.dreams) null else DIM_NEVER_SETTING,
        sleep = offSetting(choice),
        dreams = !state.dreams)

    /** A time's hours, minutes and seconds, for its words ("1 h", "30 min", "1 h 30 min"). */
    fun parts(ms: Long): Triple<Long, Long, Long> {
        val seconds = ms / 1000
        return Triple(seconds / 3600, seconds % 3600 / 60, seconds % 60)
    }
}

/**
 * The TV's settings as Ajustes › Reposo reads them, in ms, null where never written or unreadable: the screen's time
 * ([screenOff]), the household's sleep ([sleep]: while music holds it off, the value kept), the question after hours
 * ([attentive]); whether the screensaver is on and starts as the screen's time ends ([dreams]), and whether it is Vesper's
 * ([ours]).
 */
data class RestState(val screenOff: Long?, val sleep: Long?, val attentive: Long?, val dreams: Boolean, val ours: Boolean) {
    /** Atenuar tras as the TV has it: a time, [RestTimes.NEVER], or null where unknown. */
    val dim: Long? get() = RestTimes.dimOf(this)
    /** Apagar la tele tras as the TV has it. */
    val off: Long? get() = RestTimes.offOf(this)
}

/** [RestTimes] on the TV: its settings read, and a choice written. The log says the choices, never anything of the household. */
object TvRest {
    private const val ATTENTIVE = "attentive_timeout"
    private const val DREAMS_ON = "screensaver_enabled"
    private const val DREAMS_ON_SLEEP = "screensaver_activate_on_sleep"
    private const val DREAMS = "screensaver_components"

    fun read(context: Context): RestState {
        val resolver = context.contentResolver
        fun secure(name: String): String? = runCatching { Settings.Secure.getString(resolver, name) }.getOrNull()?.trim()
        val screenOff = runCatching { Settings.System.getString(resolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrNull()
        return RestState(
            screenOff = screenOff?.trim()?.toLongOrNull(),
            sleep = runCatching { MusicAwake.sleep(context) }.getOrNull(),
            attentive = secure(ATTENTIVE)?.toLongOrNull(),
            dreams = RestTimes.dreamsOn(secure(DREAMS_ON)?.toIntOrNull(), secure(DREAMS_ON_SLEEP)?.toIntOrNull()),
            ours = RestTimes.isOurs(secure(DREAMS), ours(context)))
    }

    /** Whether Vesper may change them: WRITE_SECURE_SETTINGS, which covers System's screen_off_timeout too. */
    fun mayWrite(context: Context): Boolean = SecureSettings.mayWrite(context)

    /** Atenuar tras [choice] (ms, or [RestTimes.NEVER]); false when Android refused it. */
    fun chooseDim(context: Context, choice: Long): Boolean =
        write(context, RestTimes.forDim(read(context), choice), "rest: Atenuar tras ${minutes(choice)}")

    /** Apagar la tele tras [choice]; false when Android refused it. */
    fun chooseOff(context: Context, choice: Long): Boolean =
        write(context, RestTimes.forOff(read(context), choice), "rest: Apagar la tele tras ${minutes(choice)}")

    private fun minutes(choice: Long) = if (choice <= 0) "never" else "${choice / RestTimes.MINUTE} min"

    private fun write(context: Context, writes: RestTimes.Writes, said: String): Boolean {
        if (!mayWrite(context)) return false
        val resolver = context.contentResolver
        return try {
            if (writes.dreams) {
                Settings.Secure.putString(resolver, DREAMS, ours(context))
                Settings.Secure.putInt(resolver, DREAMS_ON, 1)
                Settings.Secure.putInt(resolver, DREAMS_ON_SLEEP, 1)
                Out.i("rest: Inicio en reposo made the TV's screensaver")
            }
            val screen = writes.screenOff?.let { Settings.System.putString(resolver, Settings.System.SCREEN_OFF_TIMEOUT, it.toString()) } ?: true
            // The sleep through the music's hold, which keeps the choice while music plays
            val sleep = writes.sleep?.let { MusicAwake.choose(context, it) } ?: true
            (screen && sleep).also { written -> Out.i(if (written) said else "rest: the TV's settings refused the change") }
        } catch (failed: Exception) {
            Out.i("rest: the TV's settings refused the change (${failed.javaClass.simpleName})")
            false
        }
    }

    /** Vesper's screensaver as Settings.Secure names it ("com.vesper.tv/.dream.VesperDream"). */
    private fun ours(context: Context): String = ComponentName(context, VesperDream::class.java).flattenToShortString()
}
