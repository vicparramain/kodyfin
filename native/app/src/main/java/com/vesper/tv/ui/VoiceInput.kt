package com.vesper.tv.ui

import android.content.Context
import android.content.Intent

/**
 * Speech for Buscar's mic and Buscar una escena. On the Streamer two apps answer RecognizerIntent: the Google app, whose
 * answer fails without Google TV's launcher, and Google's speech recognition and synthesis, which works; Android asked
 * which every time (the user, 9 December 2026). The intent names the working one when it takes it, else Android
 * chooses as before.
 */
internal object VoiceInput {
    /** Google's speech recognition and synthesis (Reconocimiento y síntesis de voz de Google). */
    private const val GOOGLE_SPEECH = "com.google.android.tts"

    fun aimed(context: Context, intent: Intent): Intent {
        val speech = Intent(intent).setPackage(GOOGLE_SPEECH)
        return if (speech.resolveActivity(context.packageManager) != null) speech else intent
    }
}
