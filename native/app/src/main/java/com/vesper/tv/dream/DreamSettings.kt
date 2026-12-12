package com.vesper.tv.dream

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Ajustes › Salvapantallas as the device keeps it: the scene chosen (Cielo Vesper until chosen; or all of them by turns),
 * whether Sonando ahora comes while music plays (yes until switched off), how often the scenes change by turns, whether
 * Chimenea and Naturaleza tranquila play their sound (yes until switched off: the household missed it on 12 December
 * 2026, «no hay sonidos»), the night version's hour, and the room the videos may take.
 */
object DreamSettings {
    private const val FILE = "dream_settings"
    private const val CHOICE = "choice"
    private const val PLAYING = "playing_first"
    private const val EVERY = "every_min"
    private const val SOUND = "sound"
    private const val NIGHT = "night_from"
    private const val CAP = "clips_cap_mb"

    /** All the scenes by turns, as Ajustes keeps that choice. */
    const val TURNS = "turns"

    /** The scenes Ajustes offers, in its order: the household's favourite, then the videos, then the rest. */
    val CHOICES = listOf(Scene.SKY, Scene.AERIAL, Scene.NATURE, Scene.FIRE, Scene.LIBRARY, Scene.ART, Scene.PHOTOS,
        Scene.MOSAIC, Scene.AGENDA)

    /** The room the videos may take, in MB (Espacio para vídeos). */
    val CAPS = listOf(1024, 2048, 4096)
    const val DEFAULT_CAP = 2048
    private const val NEVER = -1

    private var loaded = false
    private var choice by mutableStateOf(Scene.SKY.key)
    private var playingFirst by mutableStateOf(true)
    private var every by mutableIntStateOf(DreamPace.DEFAULT)
    private var sound by mutableStateOf(true)
    private var nightFrom by mutableIntStateOf(NightHours.DEFAULT)
    private var cap by mutableIntStateOf(DEFAULT_CAP)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(context: Context) = synchronized(this) {
        if (loaded) return@synchronized
        val prefs = prefs(context)
        choice = prefs.getString(CHOICE, null)?.takeIf { it == TURNS || Scene.of(it) in CHOICES } ?: Scene.SKY.key
        playingFirst = prefs.getBoolean(PLAYING, true)
        every = prefs.getInt(EVERY, DreamPace.DEFAULT).takeIf { it in DreamPace.CHOICES } ?: DreamPace.DEFAULT
        sound = prefs.getBoolean(SOUND, true)
        nightFrom = prefs.getInt(NIGHT, NightHours.DEFAULT).takeIf { it == NEVER || it in NightHours.CHOICES } ?: NightHours.DEFAULT
        cap = prefs.getInt(CAP, DEFAULT_CAP).takeIf { it in CAPS } ?: DEFAULT_CAP
        loaded = true
    }

    /**
     * Whether [scene] may show: Sonando ahora while Ajustes lets it, every other scene always (each also needs what it
     * shows: [DreamScenes.shown] asks).
     */
    fun on(context: Context, scene: Scene): Boolean {
        load(context)
        return scene != Scene.NOW_PLAYING || playingFirst
    }

    /** The scene the screensaver shows; null: all of them by turns. */
    fun chosen(context: Context): Scene? {
        load(context)
        return if (choice == TURNS) null else Scene.of(choice) ?: Scene.SKY
    }

    fun setChosen(context: Context, scene: Scene?) {
        load(context)
        val value = scene?.takeIf { it in CHOICES }?.key ?: TURNS
        choice = value
        prefs(context).edit().putString(CHOICE, value).apply()
    }

    /** Whether Sonando ahora takes the screen while Vesper's music plays. */
    fun playingFirst(context: Context): Boolean {
        load(context)
        return playingFirst
    }

    fun setPlayingFirst(context: Context, on: Boolean) {
        load(context)
        playingFirst = on
        prefs(context).edit().putBoolean(PLAYING, on).apply()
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
