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
 */
object MusicAwake {
    /** Settings.Secure's sleep after the last key, in ms (hidden from the SDK, readable by any app; -1 never). */
    const val SLEEP_TIMEOUT = "sleep_timeout"
    /** How long music may stay paused, or the queue stopped, before the TV's own sleep comes back. */
    const val GRACE_MS = 60_000L
    private const val PREFS = "music-awake"
    private const val KEPT = "kept"

    /** Vesper's start: a value a run that ended mid-song kept goes back (no music plays yet). */
    fun recover(context: Context) {
        val app = context.applicationContext
        val kept = kept(app) ?: return
        apply(app, AwakeSteps.whenQuiet(read(app), kept), started = true)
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
}
