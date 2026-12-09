package com.vesper.tv.dev

import android.content.Context

/**
 * The test mode for a device that is not the household's TV (the PC's Android TV emulator): every write Vesper would
 * send to Jellyfin (the playback reports, Mi lista, the watched marks, the ratings) and to the Trakt account (the
 * scrobbles, plays for its history, Ya la he visto, the ratings, Desconectar's revoke), to the YouTube Music account (a
 * song's Me gusta and its undoing) and to the Sonos soundbar (its SetEQ; GetEQ still reads) is logged and answered by the
 * Guard, never sent, as Kodyfin's dry run did. Off unless the computer turns it on (DevProvider's "dryrun"); the TV
 * turns it on only for a check (spike.md: Trakt).
 */
object DryRun {
    private const val PREFS = "dev-dryrun"
    private const val KEY = "on"

    @Volatile
    var on: Boolean = false
        private set

    fun load(context: Context) {
        on = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun set(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).commit()
        on = value
    }

    /** The tests' own, with no device to keep it. */
    internal fun standIn(value: Boolean) {
        on = value
    }
}
