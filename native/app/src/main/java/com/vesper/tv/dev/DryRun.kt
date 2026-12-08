package com.vesper.tv.dev

import android.content.Context

/**
 * The test mode for a device that is not the household's TV (the PC's Android TV emulator): every write Vesper would
 * send to Jellyfin (the playback reports, Mi lista, the watched marks, the ratings) is logged and answered by the Guard,
 * never sent, as Kodyfin's dry run did. Off unless the computer turns it on (DevProvider's "dryrun"); the TV never has it.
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
}
