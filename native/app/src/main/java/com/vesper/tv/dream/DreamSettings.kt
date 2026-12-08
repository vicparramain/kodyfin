package com.vesper.tv.dream

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Ajustes › Salvapantallas as the device keeps it: the scenes switched off (every scene is on until switched off;
 * Tus fotos shows once the folder has photos), how often they change, whether Chimenea and Naturaleza tranquila
 * play their sound (off until chosen), the night version's hour, and the room the videos may take.
 */
object DreamSettings {
    private const val FILE = "dream_settings"
    private const val OFF = "off"
    private const val EVERY = "every_min"
    private const val SOUND = "sound"
    private const val NIGHT = "night_from"
    private const val CAP = "clips_cap_mb"

    /** The room the videos may take, in MB (Espacio para vídeos). */
    val CAPS = listOf(1024, 2048, 4096)
    const val DEFAULT_CAP = 2048
    private const val NEVER = -1

    private var loaded = false
    private var off by mutableStateOf(emptySet<Scene>())
    private var every by mutableIntStateOf(DreamPace.DEFAULT)
    private var sound by mutableStateOf(false)
    private var nightFrom by mutableIntStateOf(NightHours.DEFAULT)
    private var cap by mutableIntStateOf(DEFAULT_CAP)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(context: Context) = synchronized(this) {
        if (loaded) return@synchronized
        val prefs = prefs(context)
        off = prefs.getString(OFF, null).orEmpty().split(',').mapNotNull(Scene::of).toSet()
        every = prefs.getInt(EVERY, DreamPace.DEFAULT).takeIf { it in DreamPace.CHOICES } ?: DreamPace.DEFAULT
        sound = prefs.getBoolean(SOUND, false)
        nightFrom = prefs.getInt(NIGHT, NightHours.DEFAULT).takeIf { it == NEVER || it in NightHours.CHOICES } ?: NightHours.DEFAULT
        cap = prefs.getInt(CAP, DEFAULT_CAP).takeIf { it in CAPS } ?: DEFAULT_CAP
        loaded = true
    }

    /** Whether [scene] is switched on (Tus fotos also needs photos to show: [DreamScenes.ready] asks). */
    fun on(context: Context, scene: Scene): Boolean {
        load(context)
        return scene !in off
    }

    fun setOn(context: Context, scene: Scene, on: Boolean) {
        load(context)
        val next = if (on) off - scene else off + scene
        if (next == off) return
        off = next
        prefs(context).edit().putString(OFF, Scene.entries.filter { it in next }.joinToString(",") { it.key }).apply()
    }

    fun everyMinutes(context: Context): Int {
        load(context)
        return every
    }

    fun setEveryMinutes(context: Context, minutes: Int) {
        load(context)
        if (minutes !in DreamPace.CHOICES) return
        every = minutes
        prefs(context).edit().putInt(EVERY, minutes).apply()
    }

    fun sound(context: Context): Boolean {
        load(context)
        return sound
    }

    fun setSound(context: Context, on: Boolean) {
        load(context)
        sound = on
        prefs(context).edit().putBoolean(SOUND, on).apply()
    }

    /** The hour the night version starts at, or null: never. */
    fun nightFrom(context: Context): Int? {
        load(context)
        return nightFrom.takeIf { it != NEVER }
    }

    fun setNightFrom(context: Context, hour: Int?) {
        load(context)
        val value = hour?.takeIf { it in NightHours.CHOICES } ?: NEVER
        nightFrom = value
        prefs(context).edit().putInt(NIGHT, value).apply()
    }

    /** The videos' room in bytes. */
    fun capBytes(context: Context): Long {
        load(context)
        return cap * 1024L * 1024L
    }

    fun capMb(context: Context): Int {
        load(context)
        return cap
    }

    fun setCapMb(context: Context, mb: Int) {
        load(context)
        if (mb !in CAPS) return
        cap = mb
        prefs(context).edit().putInt(CAP, mb).apply()
    }
}
