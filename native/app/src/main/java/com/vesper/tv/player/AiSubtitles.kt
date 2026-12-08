package com.vesper.tv.player

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.ai.AiError
import com.vesper.tv.ai.AiKind
import com.vesper.tv.ai.AiPacer
import com.vesper.tv.ai.AiSubs
import com.vesper.tv.ai.AiSubsRecord
import com.vesper.tv.ai.AiSubsWhy
import com.vesper.tv.ai.Cue
import com.vesper.tv.ai.FullTrack
import com.vesper.tv.ai.Gemini
import com.vesper.tv.ai.SubtitleText
import com.vesper.tv.ai.Translation
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.NowPlaying
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What the Audio y subtítulos panel's row says of the translation. */
enum class AiPhase {
    /** Offered, not picked, or picked and stopped: "Del inglés, con Gemini". */
    IDLE,
    /** The source being read, or the lines where playback is not back yet: "Preparando la traducción…". */
    PREPARING,
    /** "Se van traduciendo mientras ves". */
    TRANSLATING,
    /** All of it translated: "Del inglés, con Gemini". */
    DONE,
    /** The source reads in Spanish already, shown as it is: "Ya estaban en español". */
    ORIGINAL,
    /** "Traducción en pausa: …", the lines already there still shown. */
    PAUSED,
}

/**
 * The panel's row (docs/redesign: ReproductorAudio's "Español · traducidos con IA"): whether it shows,
 * whether it is the subtitles on screen, the source's language (two letters, null unknown) and its line.
 */
data class AiSubsRow(
    val offered: Boolean = false,
    val on: Boolean = false,
    val source: String? = null,
    val phase: AiPhase = AiPhase.IDLE,
    val why: AiSubsWhy? = null,
)

/**
 * Subtítulos traducidos con IA on the device (Kodyfin's service aisubs.py, kept): offered after Desactivados
 * for a film or an episode with no full Spanish subtitles and a text track in another language, with a
 * Gemini key; started by itself where the subtitles that set themselves want Spanish (the audio in another
 * language). Picked, the player's own subtitles go and these show over the video ([cues] and [shown], which
 * the player reads at its position): the source read (the recaps' kept files), then translated in runs
 * ahead of playback, one request at a time ([AiPacer]); playback never waits for Gemini, and the lines stop
 * where the translation reached. Kept per item, track and file length: a title translated once shows at
 * once. Logs name counts, tokens and times only, never a line or a title.
 */
class AiSubtitles(
    private val app: VesperApp,
    private val scope: CoroutineScope,
    /** Where playback is, in seconds (read on the player's thread); null without a player. */
    private val position: () -> Double?,
    /** The rule's start: the player's own subtitles go and these show. */
    private val turnOn: () -> Unit,
) {
    var row by mutableStateOf(AiSubsRow())
        private set

    /** The source's cues and a copy of what is translated of them: the player shows them, each replaced whole. */
    @Volatile
    var cues: List<Cue> = emptyList()
        private set
    @Volatile
    var shown: Map<Int, String> = emptyMap()
        private set

    private var now: NowPlaying? = null
    private var title = ""
    private var audio: String? = null
    /** The rule may still start it: the subtitles set themselves and nothing was picked since. */
    private var auto = false
    private val fullness = HashMap<Int, Boolean>()
    private var checking: Job? = null
    private var worker: Job? = null
    private var translation: Translation? = null
    private var file: String? = null
    private val pacer = AiPacer { SystemClock.elapsedRealtime() }
    private val folder = File(app.filesDir, FOLDER)

    private fun key(): String? = app.recaps.key()

    /** A new title plays (or none): what was of the last one goes; a request under way is dropped. */
    fun reset(next: NowPlaying?) {
        checking?.cancel()
        worker?.cancel()
        checking = null
        worker = null
        now = next
        title = next?.title?.let { AiSubs.titleOf(it.name, it.year, it.kind == Kind.EPISODE, it.season, it.episode, it.episodeName) }.orEmpty()
        audio = null
        auto = false
        fullness.clear()
        translation = null
        file = null
        cues = emptyList()
        shown = emptyMap()
        row = AiSubsRow()
    }

    /**
     * The tracks are known, with the audio's language: whether to offer the row and, with the subtitles that
     * set themselves ([rule]), whether to start by itself. A lone Spanish text track that may hold only the
     * signs is read first, only when that can change the outcome.
     */
    fun tracksKnown(audioLanguage: String?, rule: Boolean) {
        val now = now ?: return
        audio = audioLanguage
        auto = rule && AiSubs.startsByItself(audioLanguage)
        decide()
        if (!auto || key() == null || AiSubs.hasSpanish(now.texts, now.imageLanguages, fullness) != null) return
        if (AiSubs.sources(now.texts, audio).isEmpty()) return
        val server = app.server() ?: return
        val sourceId = now.sourceId ?: return
        if (checking?.isActive == true) return
        checking = scope.launch {
            try {
                for (track in AiSubs.toCheck(now.texts, fullness)) {
                    val read = app.recaps.track(server, now.title.id, sourceId, track) ?: emptyList()
                    fullness[track.index] = SubtitleText.full(read, now.runtimeSeconds / 60.0)
                }
                Out.i("aisubs: ${fullness.size} Spanish tracks read, ${fullness.count { it.value }} whole")
                decide()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Out.i("aisubs: the Spanish tracks could not be read (${e.javaClass.simpleName})")
            }
        }
    }

    /** Whether the row shows, and the rule's start when it is due. */
    private fun decide() {
        val now = now ?: return
        val sources = AiSubs.sources(now.texts, audio)
        val missing = AiSubs.hasSpanish(now.texts, now.imageLanguages, fullness) == false
        val offered = row.on || (key() != null && missing && sources.isNotEmpty())
        row = row.copy(offered = offered, source = translation?.language ?: sources.firstOrNull()?.language)
        if (offered && auto && missing && !row.on) {
            auto = false
            Out.i("aisubs: started by the rule")
            turnOn()
        }
    }

    /** The panel picked another track, or none: the translation asks nothing more, and the rule no longer starts it. */
    fun stop() {
        auto = false
        if (!row.on) return
        val done = translation?.complete() == true
        row = row.copy(on = false, phase = when {
            done && translation?.language == AiSubs.LANGUAGE -> AiPhase.ORIGINAL
            done -> AiPhase.DONE
            else -> AiPhase.IDLE
        }, why = null)
    }

    /** The row picked, or the rule's start: what is done shows at once, the rest is translated ahead of playback. */
    fun start() {
        auto = false
        if (key() == null || now == null) return
        row = row.copy(on = true, offered = true)
        if (worker?.isActive == true) return
        worker = scope.launch { work() }
    }

    private suspend fun work() {
        try {
            val found = translation ?: prepare() ?: return
            translation = found
            publish(found)
            translate(found)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Out.failure("aisubs: failed", e)
            paused(AiSubsWhy.REFUSED)
        }
    }

    private fun paused(why: AiSubsWhy): Translation? {
        row = row.copy(phase = AiPhase.PAUSED, why = why)
        return null
    }

    /** The source: the first whole text track in [AiSubs.sources]' order, its language, and what was kept of it. */
    private suspend fun prepare(): Translation? {
        val now = now ?: return null
        val server = app.server() ?: return paused(AiSubsWhy.SOURCE)
        val sourceId = now.sourceId ?: return paused(AiSubsWhy.SOURCE)
        row = row.copy(phase = AiPhase.PREPARING, why = null)
        val found = app.recaps.firstFull(server, now.title.id, sourceId, AiSubs.sources(now.texts, audio), now.runtimeSeconds / 60.0)
        if (found !is FullTrack.Found) return paused(if ((found as FullTrack.None).thin) AiSubsWhy.THIN else AiSubsWhy.SOURCE)
        val language = found.track.language ?: withContext(Dispatchers.Default) { SubtitleText.detectLanguage(found.cues) }
        row = row.copy(source = language)
        if (language == AiSubs.LANGUAGE) {
            Out.i("aisubs: the source reads in Spanish, shown as it is")
            return Translation.original(found.cues, now.runtimeSeconds)
        }
        val name = "${now.title.id}_${sourceId}_${found.track.index}".replace(Regex("[^A-Za-z0-9_-]"), "")
        file = name
        val kept = withContext(Dispatchers.IO) { runCatching { File(folder, "$name.json").readText() }.getOrNull() }
        val made = withContext(Dispatchers.Default) { AiSubsRecord.read(kept, found.cues, now.runtimeSeconds, language) }
        Out.i("aisubs: source of ${found.cues.size} cues, ${made.done.size} kept")
        return made
    }

    /** Runs ahead of playback while the row is on, until all of it is done. */
    private suspend fun translate(translation: Translation) {
        val gemini = Gemini(key() ?: return, Gemini.okhttp(app.http, AiSubs.TIMEOUT_MS))
        while (row.on && !translation.complete()) {
            val wait = pacer.waitMs()
            if (wait == null) {
                paused(pacer.stopped ?: AiSubsWhy.REFUSED)
                return
            }
            if (wait > 0) {
                pacer.paused?.let { row = row.copy(phase = AiPhase.PAUSED, why = it) }
                // A look now and then: the row turned off ends it
                delay(minOf(wait, LOOK_AGAIN_MS))
                continue
            }
            val at = position() ?: return
            val run = translation.run(at)
            if (run == null) {
                row = row.copy(phase = AiPhase.TRANSLATING, why = null)
                delay(LOOK_AGAIN_MS)
                continue
            }
            row = row.copy(phase = if (translation.reach(at) > 0) AiPhase.TRANSLATING else AiPhase.PREPARING, why = null)
            val (system, prompt, schema) = translation.prompt(run, title)
            try {
                val (missing, answer) = withContext(Dispatchers.Default) {
                    val answer = gemini.generate(system, prompt, schema, translation.maxOutput(run), AiSubs.BUDGET_MS, AiSubs.TEMPERATURE)
                    translation.take(answer.data, run) to answer
                }
                pacer.went()
                publish(translation)
                save(translation, answer.model)
                Out.i("aisubs: run of ${run.count} from cue ${run.first + 1}, ${run.count - missing.size} back, " +
                    "${answer.usage.prompt}+${answer.usage.output} tokens, ${"%.1f".format(answer.seconds)} s, ${answer.tries} tries")
            } catch (e: AiError) {
                if (e.kind == AiKind.ANSWER || e.kind == AiKind.BLOCKED) translation.broke(run)
                pacer.failed(e)
                publish(translation)
                Out.i("aisubs: run of ${run.count} from cue ${run.first + 1} failed (${e.kind}${e.status?.let { " $it" } ?: ""})")
            }
        }
        if (translation.complete() && row.on) {
            row = row.copy(phase = if (translation.language == AiSubs.LANGUAGE) AiPhase.ORIGINAL else AiPhase.DONE, why = null)
        }
    }

    private fun publish(translation: Translation) {
        cues = translation.cues
        shown = HashMap(translation.done)
    }

    /** The record written whole before it replaces the last, the newest [AiSubs.KEEP] kept. */
    private suspend fun save(translation: Translation, model: String) {
        val name = file ?: return
        val text = withContext(Dispatchers.Default) { AiSubsRecord.write(translation, model, System.currentTimeMillis()) }
        withContext(Dispatchers.IO) {
            runCatching {
                folder.mkdirs()
                val target = File(folder, "$name.json")
                val part = File(folder, "$name.json.part")
                part.writeText(text)
                if (!part.renameTo(target)) {
                    target.delete()
                    part.renameTo(target)
                }
                val files = folder.listFiles { found -> found.isFile && found.name.endsWith(".json") }?.toList().orEmpty()
                if (files.size > AiSubs.KEEP) files.sortedBy { it.lastModified() }.take(files.size - AiSubs.KEEP).forEach { it.delete() }
            }.onFailure { Out.i("aisubs: not kept (${it.javaClass.simpleName})") }
        }
    }

    companion object {
        const val FOLDER = "aisubs"
        /** While what is ahead is done to the lead, or a wait runs: how often it looks again. */
        const val LOOK_AGAIN_MS = 5_000L
    }
}
