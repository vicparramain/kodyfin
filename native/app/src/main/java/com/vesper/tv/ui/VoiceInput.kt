package com.vesper.tv.ui

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vesper.tv.Out
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Speech for Buscar's mic, ¿Qué vemos?, Música's Buscar and Buscar una escena.
 *
 * Vesper listens itself ([rememberEar]; the household, 13 December 2026: Google's window «luce muy fuera de lugar», with
 * its notice always at the foot): Google's speech service without its window, the words shown as they come and the
 * voice's level in Vesper's look. It needs the microphone, which Android asks for once (tvspike.py's install grants it).
 *
 * Without the microphone, or without a service, Google's window as before. On the Streamer two apps answer
 * RecognizerIntent: the Google app, whose answer fails without Google TV's launcher, and Google's speech recognition and
 * synthesis, which works; Android asked which every time (the user, 9 December 2026), so the intent names the working one
 * when it takes it ([aimed]), else Android chooses.
 */
internal object VoiceInput {
    /** Google's speech recognition and synthesis (Reconocimiento y síntesis de voz de Google). */
    private const val GOOGLE_SPEECH = "com.google.android.tts"
    /** Its recognition service, the TV's own for apps (Secure voice_recognition_service), which Vesper listens through. */
    private val GOOGLE_SERVICE = ComponentName(GOOGLE_SPEECH,
        "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService")

    /** What the shots' listening hears, and how loud: shown still, no microphone. */
    class Heard(val words: String, val level: Float)

    /** The shots' listening ([Heard]); null on the TV. */
    @Volatile
    var standIn: Heard? = null

    /** The listening now, wherever it is: Back on a page ends it first ([cancelNow]). */
    @Volatile
    internal var now: Ear? = null

    fun aimed(context: Context, intent: Intent): Intent {
        val speech = Intent(intent).setPackage(GOOGLE_SPEECH)
        return if (speech.resolveActivity(context.packageManager) != null) speech else intent
    }

    /** Google's window asking [prompt] in [language]: the way back where Vesper cannot listen itself. */
    fun window(context: Context, language: String, prompt: String?): Intent =
        aimed(context, Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .apply { if (prompt != null) putExtra(RecognizerIntent.EXTRA_PROMPT, prompt) })

    /** The recogniser Vesper listens through: Google's speech service where the TV has it, else the TV's own; null: none. */
    fun recognizer(context: Context): SpeechRecognizer? = runCatching {
        val google = Intent(RecognitionService.SERVICE_INTERFACE).setComponent(GOOGLE_SERVICE)
        when {
            context.packageManager.resolveService(google, 0) != null -> SpeechRecognizer.createSpeechRecognizer(context, GOOGLE_SERVICE)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
    }.onFailure { Out.i("voice: no service (${it.javaClass.simpleName})") }.getOrNull()

    /** What Vesper asks it: free speech in [language], the words as they come, one answer. */
    fun request(context: Context, language: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)

    /** The voice's level, 0 to 1, from the service's decibels: about -2 in silence, 10 said aloud. */
    fun level(rmsDb: Float): Float = ((rmsDb - QUIET_DB) / (LOUD_DB - QUIET_DB)).coerceIn(0f, 1f)

    /** Back while Vesper listens: the listening ends, nothing taken; true when there was one. */
    fun cancelNow(): Boolean {
        val ear = now?.takeIf { it.on } ?: return false
        ear.cancel()
        return true
    }

    private const val QUIET_DB = -2f
    private const val LOUD_DB = 10f
}

/**
 * Vesper's own listening ([rememberEar]): what shows while it listens, read where it draws, and its three moves. [on]:
 * listening, from the press until the words are known; [words]: the words heard so far; [level]: the voice, 0 to 1 (read
 * by [com.vesper.tv.ui.look.VoiceBars] as it draws); [prompt]: what it asks, in place of the field's hint (null: Te
 * escucho).
 */
@Stable
internal class Ear {
    var on by mutableStateOf(false)
        internal set
    var words by mutableStateOf("")
        internal set
    var level by mutableFloatStateOf(0f)
        internal set
    var prompt by mutableStateOf<String?>(null)
        internal set

    internal var begin: (String?) -> Boolean = { false }
    internal var enough: () -> Unit = {}
    internal var end: (Boolean) -> Unit = {}

    /** Listens, asking [prompt]; false where the TV has no recogniser at all. */
    fun listen(prompt: String? = null): Boolean = begin(prompt)

    /** Enough: what was said so far is taken (OK on Parar). */
    fun stop() = enough()

    /** Nothing taken: Back ([tell]: its page hears that nothing was said), or a key typed (quietly). */
    fun cancel(tell: Boolean = true) = end(tell)
}

/**
 * Vesper's own listening for a page: [onHeard] with the words once said, [onNothing] when nothing was (silence, Back,
 * Google's window closed). [language]: the speech's, the TV's own if not said. Vesper out of sight (another app, the TV
 * asleep), the microphone closes and nothing is taken; any error but silence opens Google's window once, so the voice
 * never stops working.
 */
@Composable
internal fun rememberEar(onHeard: (String) -> Unit, onNothing: () -> Unit = {}, language: String? = null): Ear {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ear = remember { Ear() }
    val heard by rememberUpdatedState(onHeard)
    val nothing by rememberUpdatedState(onNothing)
    val speech by rememberUpdatedState(language ?: Locale.getDefault().toLanguageTag())
    // Google's window, where Vesper may not use the microphone or the TV has no service for it
    val window = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = if (result.resultCode != Activity.RESULT_OK) null
        else result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        if (words != null) heard(words) else nothing()
    }
    /** The recogniser listening now, and the prompt kept while Android asks for the microphone. */
    val held = remember { arrayOfNulls<SpeechRecognizer>(1) }
    val asked = remember { arrayOfNulls<String>(1) }

    fun openWindow(prompt: String?): Boolean = runCatching { window.launch(VoiceInput.window(context, speech, prompt)) }
        .onFailure { Out.i("voice: no recogniser (${it.javaClass.simpleName})") }.isSuccess

    fun close() {
        held[0]?.let { runCatching { it.destroy() } }
        held[0] = null
        ear.on = false
        ear.level = 0f
        ear.words = ""
        if (VoiceInput.now === ear) VoiceInput.now = null
    }

    fun own(prompt: String?): Boolean {
        val recognizer = VoiceInput.recognizer(context) ?: return false
        held[0] = recognizer
        ear.prompt = prompt
        ear.words = ""
        ear.level = 0f
        ear.on = true
        VoiceInput.now = ear
        recognizer.setRecognitionListener(object : RecognitionListener {
            /** Whether this recogniser is still the one listening: a cancelled one's last calls change nothing. */
            fun current() = held[0] === recognizer

            override fun onReadyForSpeech(params: Bundle?) = Out.i("voice: listening")
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                if (current()) ear.level = VoiceInput.level(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (current()) ear.level = 0f
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (!current()) return
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    ?.takeIf { it.isNotEmpty() }?.let { ear.words = it }
            }
            override fun onResults(results: Bundle?) {
                if (!current()) return
                val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: ear.words.takeIf { it.isNotEmpty() }
                Out.i("voice: heard ${if (words == null) "nothing" else "${words.length} letters"}")
                close()
                if (words != null) heard(words) else nothing()
            }
            override fun onError(error: Int) {
                if (!current()) return
                Out.i("voice: error $error")
                val said = ear.words.takeIf { it.isNotEmpty() }
                close()
                when {
                    said != null -> heard(said)
                    // Silence, or nothing it understood: nothing was said
                    error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> nothing()
                    // Anything else (the microphone refused, the service busy or away, no network): Google's window, once
                    !openWindow(prompt) -> nothing()
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        return runCatching { recognizer.startListening(VoiceInput.request(context, speech)) }
            .onFailure {
                Out.i("voice: not started (${it.javaClass.simpleName})")
                close()
            }.isSuccess
    }

    // Android's question for the microphone, once: refused, Google's window
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val prompt = asked[0]
        asked[0] = null
        Out.i("voice: microphone ${if (granted) "allowed" else "refused"}")
        if (!(granted && own(prompt)) && !openWindow(prompt)) nothing()
    }

    ear.begin = begin@{ prompt ->
        if (ear.on) return@begin true
        val still = VoiceInput.standIn
        if (still != null) {
            // The shots: listening shown still, the words coming a moment after
            ear.prompt = prompt
            ear.words = ""
            ear.level = still.level
            ear.on = true
            scope.launch {
                delay(STAND_IN_WORDS_MS)
                if (ear.on) ear.words = still.words
            }
            return@begin true
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            own(prompt) || openWindow(prompt)
        } else {
            asked[0] = prompt
            runCatching { ask.launch(Manifest.permission.RECORD_AUDIO) }.isSuccess || openWindow(prompt)
        }
    }
    ear.enough = enough@{
        if (!ear.on) return@enough
        val recognizer = held[0]
        if (recognizer != null) {
            runCatching { recognizer.stopListening() }
            return@enough
        }
        // The shots' listening: what it heard, at once
        val said = ear.words.takeIf { it.isNotEmpty() }
        close()
        if (said != null) heard(said) else nothing()
    }
    ear.end = { tell ->
        if (ear.on) {
            held[0]?.let { runCatching { it.cancel() } }
            close()
            if (tell) nothing()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) ear.cancel(tell = false) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            ear.cancel(tell = false)
        }
    }
    return ear
}

/** The shots' listening: how long before its words come, after Te escucho alone. */
private const val STAND_IN_WORDS_MS = 700L
