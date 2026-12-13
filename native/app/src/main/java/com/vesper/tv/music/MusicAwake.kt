package com.vesper.tv.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.media3.common.Player
import com.vesper.tv.Out
import com.vesper.tv.apps.SecureSettings

/**
 * What music does to the TV's sleep (the household, 10 December 2026: "la música para cuando la tele se apaga después
 * de un rato de inactividad"): Google TV's own sleep (Settings.Secure's sleep_timeout, Ahorro de energía's "Apagar la
 * pantalla", 30 minutes on the TV) ends the screensaver and puts the TV to sleep that long after the last key, music
 * or not, and the music with it. So while music plays Vesper sets it to never (-1), keeping the household's value in its
 * own prefs first, and puts that back once the music has stopped, ended or stayed paused a minute ([GRACE_MS]). The
 * screensaver still starts at its time (Vesper's own, Sonando ahora on it), and the inactivity check Android asks after
 * hours without a key (attentive_timeout, 4 h on the TV) is left as it is.
 *
 * The household's own changes win: a value put back only where the setting still holds Vesper's -1; one they set
 * meanwhile stays, and it is the one kept the next time music plays. A value never written to (Android's default) or
 * already never is not held at all. Writing takes WRITE_SECURE_SETTINGS (SecureSettings), which the computer granted the
 * TV; without it (the PC's emulator) Vesper only says so in the log. A value kept by a run that ended mid-song (Vesper
 * stopped, the process gone) is put back as Vesper starts ([recover]), when no music can be playing yet. The logs say
 * the states alone, never a value.
 *
 * Ajustes › Reposo's Apagar la tele tras ([choose], 13 December 2026) is the household's own value: chosen while the hold
 * is on, it becomes the value kept, the setting staying at Vesper's -1, and the hold puts it back once the music is quiet;
 * chosen while music plays with no hold yet, the hold starts with it.
 */
object MusicAwake {
    /** Settings.Secure's sleep after the last key, in ms (hidden from the SDK, readable by any app; -1 never). */
    const val SLEEP_TIMEOUT = "sleep_timeout"
    /** How long music may stay paused, or the queue stopped, before the TV's own sleep comes back. */
    const val GRACE_MS = 60_000L
    private const val PREFS = "music-awake"
    private const val KEPT = "kept"

    /** Whether Música's player plays now (its [Keeper]'s word): a sleep chosen in Ajustes meanwhile is held off too. */
    @Volatile
    private var plays = false

    /** Vesper's start: a value a run that ended mid-song kept goes back (no music plays yet). */
    fun recover(context: Context) {
        val app = context.applicationContext
        val kept = kept(app) ?: return
        apply(app, AwakeSteps.whenQuiet(read(app), kept), started = true)
    }

    /**
     * The TV's sleep as the household set it, in ms: the value Vesper keeps while music holds it off, else the setting;
     * null where it was never written (Android's own default, never).
     */
    fun sleep(context: Context): Long? {
        val app = context.applicationContext
        return AwakeSteps.theirs(read(app), kept(app))
    }

    /**
     * The household's choice in Ajustes › Reposo (Apagar la tele tras): [value] in ms, [AwakeSteps.NEVER] for never. With
     * the hold on it is the value kept, put back once the music is quiet; with music playing and no hold yet, the hold
     * starts with it; else it is written. False when Vesper may not write the TV's settings, or Android refused.
     */
    fun choose(context: Context, value: Long): Boolean {
        val app = context.applicationContext
        if (!SecureSettings.mayWrite(app)) return false
        return when (val step = AwakeSteps.whenChosen(read(app), kept(app), value, plays)) {
            is AwakeSteps.Chosen.Keep -> {
                prefs(app).edit().putLong(KEPT, step.value).commit()
                Out.i("awake: the TV's sleep chosen while music holds it off, kept for after")
                true
            }
            is AwakeSteps.Chosen.Hold -> {
                prefs(app).edit().putLong(KEPT, step.value).commit()
                val held = runCatching {
                    Settings.Secure.putString(app.contentResolver, SLEEP_TIMEOUT, AwakeSteps.NEVER.toString())
                }.getOrDefault(false)
                if (held) Out.i("awake: the TV's sleep chosen while music plays, held off until it is quiet")
                else prefs(app).edit().remove(KEPT).commit()
                held
            }
            is AwakeSteps.Chosen.Write -> {
                val written = runCatching {
                    Settings.Secure.putString(app.contentResolver, SLEEP_TIMEOUT, step.value.toString())
                }.getOrDefault(false)
                // A value kept from a hold the household broke meanwhile goes: theirs is the one written
                if (written) prefs(app).edit().remove(KEPT).commit()
                written
            }
        }
    }

    /** Music's own player in the service ([MusicService]): it holds the TV awake while it plays, and lets it sleep after. */
    class Keeper(context: Context) : Player.Listener {
        private val app = context.applicationContext
        private val handler = Handler(Looper.getMainLooper())
        private var playing = false
        private val settle = Runnable { quiet() }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) return
            val now = player.playWhenReady &&
                (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
            if (now == playing) return
            playing = now
            plays = now
            if (now) {
                handler.removeCallbacks(settle)
                apply(app, AwakeSteps.whilePlaying(read(app)))
            } else {
                handler.removeCallbacks(settle)
                handler.postDelayed(settle, GRACE_MS)
            }
        }

        /** The service ends: the TV's own sleep back at once. */
        fun end() {
            handler.removeCallbacks(settle)
            playing = false
            plays = false
            quiet()
        }

        private fun quiet() {
            val kept = kept(app) ?: return
            apply(app, AwakeSteps.whenQuiet(read(app), kept))
        }
    }

    /**
     * The setting as it is now; null where it was never written, or where Android does not let Vesper read it (said
     * once).
     */
    private fun read(context: Context): Long? = try {
        Settings.Secure.getString(context.contentResolver, SLEEP_TIMEOUT)?.trim()?.toLongOrNull()
    } catch (e: Exception) {
        if (!unreadableSaid) Out.i("awake: the TV's sleep could not be read (${e.javaClass.simpleName})")
        unreadableSaid = true
        null
    }

    /** Said once a run: Android would not let Vesper read the setting. */
    private var unreadableSaid = false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun kept(context: Context): Long? = prefs(context).takeIf { it.contains(KEPT) }?.getLong(KEPT, 0L)

    /** Said once a run: Vesper may not write the TV's settings. */
    private var refusedSaid = false

    private fun apply(context: Context, step: AwakeSteps.Step, started: Boolean = false) {
        when (step) {
            AwakeSteps.Step.None -> Unit
            is AwakeSteps.Step.Hold -> {
                if (!SecureSettings.mayWrite(context)) {
                    if (!refusedSaid) Out.i("awake: Vesper may not write the TV's settings, so it sleeps as it is set")
                    refusedSaid = true
                    return
                }
                // The household's value first, on disk, so a run that ends mid-song leaves it to put back
                prefs(context).edit().putLong(KEPT, step.value).commit()
                val written = runCatching {
                    Settings.Secure.putString(context.contentResolver, SLEEP_TIMEOUT, AwakeSteps.NEVER.toString())
                }.getOrDefault(false)
                if (written) Out.i("awake: music plays, the TV's sleep held off")
                else {
                    prefs(context).edit().remove(KEPT).commit()
                    Out.i("awake: the TV's sleep could not be held off")
                }
            }
            is AwakeSteps.Step.PutBack -> {
                val written = SecureSettings.mayWrite(context) && runCatching {
                    Settings.Secure.putString(context.contentResolver, SLEEP_TIMEOUT, step.value.toString())
                }.getOrDefault(false)
                if (written) {
                    prefs(context).edit().remove(KEPT).commit()
                    Out.i(if (started) "awake: the TV's own sleep back, left held by Vesper's last run"
                        else "awake: the music is quiet, the TV's own sleep back")
                } else Out.i("awake: the TV's own sleep could not be put back yet")
            }
            AwakeSteps.Step.Forget -> {
                prefs(context).edit().remove(KEPT).commit()
                Out.i("awake: the TV's sleep was changed meanwhile, left as it is")
            }
        }
    }
}

/**
 * [MusicAwake]'s decisions, pure and tested: what to do with the TV's sleep (Settings.Secure's sleep_timeout, in ms) as
 * music starts playing and once it has gone quiet.
 */
object AwakeSteps {
    /** The setting's never: the TV does not sleep by it. */
    const val NEVER = -1L

    /** What to do with the TV's sleep. */
    sealed interface Step {
        /** Nothing: the setting is as it should be. */
        data object None : Step
        /** Keep [value] (the household's) in the prefs, then set the setting to never. */
        data class Hold(val value: Long) : Step
        /** Put [value] back, then forget it. */
        data class PutBack(val value: Long) : Step
        /** Forget the value kept: the household changed the setting meanwhile, and theirs stays. */
        data object Forget : Step
    }

    /**
     * As music starts playing (or plays again after a pause), by the setting [current] (null where never written): a
     * sleep the TV has is held off, its value kept (the household's latest: theirs if they changed it since Vesper last
     * held it); a TV that never sleeps by it, or Vesper's own -1 still there, is left.
     */
    fun whilePlaying(current: Long?): Step = if (current != null && current > 0) Step.Hold(current) else Step.None

    /**
     * Once the music has been quiet its grace (or its service ends, or Vesper starts), by the setting [current] and the
     * value [kept]: the household's back where Vesper's never still holds; theirs stays where they changed it meanwhile.
     */
    fun whenQuiet(current: Long?, kept: Long?): Step = when {
        kept == null -> Step.None
        current == NEVER -> Step.PutBack(kept)
        else -> Step.Forget
    }

    /**
     * The household's sleep, by the setting [current] and the value [kept]: the value kept while the hold is on (Vesper's
     * never over it), else the setting; a value kept from a hold they broke meanwhile is not theirs any more.
     */
    fun theirs(current: Long?, kept: Long?): Long? = if (kept != null && current == NEVER) kept else current

    /** What a choice in Ajustes › Reposo (Apagar la tele tras) does to the TV's sleep. */
    sealed interface Chosen {
        /** The hold is on: [value] becomes the value kept, put back once the music is quiet; the setting stays never. */
        data class Keep(val value: Long) : Chosen
        /** Music plays with no hold yet: [value] kept, and the setting held off at never, as the music's own hold does. */
        data class Hold(val value: Long) : Chosen
        /** No music: [value] written to the setting, and a value kept from a hold the household broke forgotten. */
        data class Write(val value: Long) : Chosen
    }

    /**
     * The household chose [value] (ms, or [NEVER]) in Ajustes, by the setting [current] (null where never written), the
     * value [kept] and whether music plays ([playing]): with the hold on (Vesper's never over a value kept), the choice is
     * the value kept; music playing with no hold, a sleep is held off at once; else the setting takes it.
     */
    fun whenChosen(current: Long?, kept: Long?, value: Long, playing: Boolean): Chosen = when {
        kept != null && current == NEVER -> Chosen.Keep(value)
        playing && value > 0 -> Chosen.Hold(value)
        else -> Chosen.Write(value)
    }
}
