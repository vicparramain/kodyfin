package com.vesper.tv.player

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Ajustes › Reproducción's Audio: the file's own (Original), or a language first where the file has it. */
enum class AudioPref(val language: String?) { ORIGINAL(null), SPANISH("es"), ENGLISH("en"), JAPANESE("ja") }

/**
 * Ajustes › Reproducción's Subtítulos: Kodyfin's rule (Spanish when the audio is another language, with
 * Spanish audio only the forced ones), the forced ones alone, Spanish always, or none.
 */
enum class SubtitleMode { RULE, FORCED, ALWAYS, NONE }

/** Intro: ask, and by itself once skipped in the series for six hours (the binge rule); ask always; by itself; nothing. */
enum class IntroMode { BINGE, ASK, ALONE, QUIET }

/** Resumen: by itself right after the episode before (under 12 hours), else ask; ask always; by itself; nothing. */
enum class RecapMode { RECENT, ASK, ALONE, QUIET }

/** Siguiente episodio: the card's countdown in seconds of playback; 0 is none, and nothing starts by itself. */
enum class NextCountdown(val seconds: Int) { FIVE(5), TEN(10), FIFTEEN(15), NONE(0) }

/** Aspecto de los subtítulos' Tamaño: the lines' size on a 1080p screen (Normal is Kodyfin's 44 px). */
enum class SubtitleSize(val px: Int) { SMALL(36), NORMAL(44), LARGE(52), HUGE(60) }

/** Aspecto de los subtítulos' Color. */
enum class SubtitleColor { WHITE, YELLOW }

/**
 * Aspecto de los subtítulos' Estilo: Kodyfin's thin outline over a light shadow (Contorno y sombra), a darker shadow
 * alone (Sombra), a translucent band behind the text (Fondo), or a thick outline (Contorno grueso).
 */
enum class SubtitleEdge { OUTLINE, SHADOW, BAND, THICK }

/** Aspecto de los subtítulos' Posición: the lines' foot over the picture's, Media3's 8 % of its height, or twice that. */
enum class SubtitlePlace(val bottom: Float) { NORMAL(.08f), HIGHER(.16f) }

/**
 * How the subtitles look (Ajustes › Reproducción › Aspecto de los subtítulos): by default as Kodyfin's, white Inter at
 * 44 px for 1080p with a thin outline and a light shadow, where Media3 puts them. The player's text lines and the
 * translation's take all of it; pictures (PGS, VobSub) only the height; libass's lines, which carry their own fonts,
 * colours and places (an anime's signs), only the size. Pure: the tests run it.
 */
data class SubtitleLook(
    val size: SubtitleSize = SubtitleSize.NORMAL,
    val color: SubtitleColor = SubtitleColor.WHITE,
    val edge: SubtitleEdge = SubtitleEdge.OUTLINE,
    val place: SubtitlePlace = SubtitlePlace.NORMAL,
) {
    /** The lines' size in pixels on a screen [height] pixels tall. */
    fun px(height: Int): Float = size.px * height / 1080f

    /** libass's font scale: the file's own sizes, grown or shrunk as Normal's 44 px would be. */
    val assScale: Float get() = size.px / SubtitleSize.NORMAL.px.toFloat()

    /**
     * A picture's top ([line], a fraction of the picture's height; [height], its own) where Más alta puts it: raised as
     * far as the text's foot rises, for a picture whose foot is in the lower half (dialogue: a sign at the top stays),
     * never above the picture's top.
     */
    fun raised(line: Float, height: Float): Float {
        val by = place.bottom - SubtitlePlace.NORMAL.bottom
        if (by <= 0f || line + height <= .5f) return line
        return (line - by).coerceAtLeast(0f)
    }
}

/**
 * Ajustes › Reproducción (docs/redesign: AjustesDetalle), kept on the device with Kodyfin's defaults: the
 * file's audio, the rule's subtitles, choices remembered per series, the translation where Spanish is
 * missing, the binge rule for intros, recaps skipped right after the episode before, 10 s to the next
 * episode, the end panel over a film's credits, and ¿Sigues ahí?.
 */
class PlaySettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var audio: AudioPref
        get() = read(AUDIO, AudioPref.ORIGINAL)
        set(value) = write(AUDIO, value)
    var subtitles: SubtitleMode
        get() = read(SUBTITLES, SubtitleMode.RULE)
        set(value) = write(SUBTITLES, value)
    var rememberSeries: Boolean
        get() = prefs.getBoolean(REMEMBER, true)
        set(value) = prefs.edit().putBoolean(REMEMBER, value).apply()
    var aiSubtitles: Boolean
        get() = prefs.getBoolean(AI, true)
        set(value) = prefs.edit().putBoolean(AI, value).apply()
    var intro: IntroMode
        get() = read(INTRO, IntroMode.BINGE)
        set(value) = write(INTRO, value)
    var recap: RecapMode
        get() = read(RECAP, RecapMode.RECENT)
        set(value) = write(RECAP, value)
    var countdown: NextCountdown
        get() = read(COUNTDOWN, NextCountdown.TEN)
        set(value) = write(COUNTDOWN, value)
    var stillThere: Boolean
        get() = prefs.getBoolean(STILL_THERE, true)
        set(value) = prefs.edit().putBoolean(STILL_THERE, value).apply()
    /**
     * Saltar episodios de relleno (Kodyfin's filler_skip): the next episode past a run of filler and recaps of an anime.
     * Off by default: it changes what plays, so the chips inform and the switch acts.
     */
    var fillerSkip: Boolean
        get() = prefs.getBoolean(FILLER, false)
        set(value) = prefs.edit().putBoolean(FILLER, value).apply()
    /** Al acabar una película: the end panel over a film's credits and a series' last episode's (Mostrar), or not. */
    var filmEnd: Boolean
        get() = prefs.getBoolean(FILM_END, true)
        set(value) = prefs.edit().putBoolean(FILM_END, value).apply()
    /** Aspecto de los subtítulos: Kodyfin's look until chosen. The player reads it as each title starts. */
    var subtitleLook: SubtitleLook
        get() = SubtitleLook(read(SUB_SIZE, SubtitleSize.NORMAL), read(SUB_COLOR, SubtitleColor.WHITE), read(SUB_EDGE, SubtitleEdge.OUTLINE),
            read(SUB_PLACE, SubtitlePlace.NORMAL))
        set(value) = prefs.edit().putString(SUB_SIZE, value.size.name).putString(SUB_COLOR, value.color.name)
            .putString(SUB_EDGE, value.edge.name).putString(SUB_PLACE, value.place.name).apply()

    private inline fun <reified E : Enum<E>> read(key: String, default: E): E =
        prefs.getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

    private fun write(key: String, value: Enum<*>) = prefs.edit().putString(key, value.name).apply()

    private companion object {
        const val FILE = "playback"
        const val AUDIO = "audio"
        const val SUBTITLES = "subtitles"
        const val REMEMBER = "remember_series"
        const val AI = "ai_subtitles"
        const val INTRO = "intro_skip"
        const val RECAP = "recap_skip"
        const val COUNTDOWN = "next_countdown"
        const val STILL_THERE = "still_there"
        const val FILM_END = "film_end"
        const val FILLER = "filler_skip"
        const val SUB_SIZE = "subtitle_size"
        const val SUB_COLOR = "subtitle_color"
        const val SUB_EDGE = "subtitle_edge"
        const val SUB_PLACE = "subtitle_place"
    }
}

/** An audio track as a series remembers it: enough to find its like in the next episode. */
data class AudioMark(val language: String?, val label: String?, val channels: Int, val mime: String?, val place: Int, val count: Int)

/** Subtitles as a series remembers them: off, a language and kind, or the translation (Spanish, full). */
data class SubtitleMark(val off: Boolean, val language: String?, val forced: Boolean, val ai: Boolean = false)

/**
 * What a series was last watched with; either track may be unknown (only the audio was picked, say), and
 * Sincronización's delays in ms.
 */
data class SeriesChoice(val audio: AudioMark?, val subtitles: SubtitleMark?, val savedMs: Long, val audioDelayMs: Int = 0,
                        val subtitleDelayMs: Int = 0)

/** What a series' remembered subtitles find in a file. */
sealed interface SubtitlePick {
    data object Off : SubtitlePick
    data class Track(val index: Int) : SubtitlePick
    /** Spanish was the translation, and the file has no full Spanish track: the translation again. */
    data object Ai : SubtitlePick
}

/**
 * What a series was watched with (Kodyfin's remember_series, Recordar audio y subtítulos por serie): the
 * tracks picked in the panel come back as its next episodes start. An audio track is found by language,
 * then title, layout and format; one without a language by its place when the episode has as many
 * tracks. Subtitles by language and kind (forced or full), or off; the translation as Spanish, a full
 * Spanish track first. Kept for the newest [KEEP] series.
 */
object SeriesMemory {
    const val KEEP = 300

    fun audioIn(mark: AudioMark, audios: List<TrackInfo>): Int? {
        if (mark.language == null) {
            return mark.place.takeIf { audios.size == mark.count && it in audios.indices && TrackRules.language(audios[it]) == null }
        }
        val same = audios.indices.filter { TrackRules.language(audios[it]) == mark.language }
        return same.firstOrNull { audios[it].label == mark.label && mark.label != null }
            ?: same.firstOrNull { audios[it].channels == mark.channels && audios[it].mime == mark.mime }
            ?: same.firstOrNull { audios[it].channels == mark.channels }
            ?: same.firstOrNull()
    }

    /** The subtitles the mark finds in [texts]; null when the file has none like them (the settings decide). */
    fun subtitleIn(mark: SubtitleMark, texts: List<TrackInfo>): SubtitlePick? {
        if (mark.off) return SubtitlePick.Off
        val same = texts.indices.filter { TrackRules.language(texts[it]) == mark.language && TrackRules.forced(texts[it]) == mark.forced }
        same.firstOrNull()?.let { return SubtitlePick.Track(it) }
        return if (mark.ai) SubtitlePick.Ai else null
    }

    fun mark(track: TrackInfo, place: Int, count: Int) =
        AudioMark(TrackRules.language(track), track.label, track.channels, track.mime, place, count)

    fun read(text: String): Map<String, SeriesChoice> {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        val series = root.optJSONObject("series") ?: return emptyMap()
        return series.keys().asSequence().mapNotNull { id ->
            val item = series.optJSONObject(id) ?: return@mapNotNull null
            val audio = item.optJSONObject("audio")?.let { a ->
                AudioMark(a.text("language"), a.text("label"), a.optInt("channels"), a.text("mime"), a.optInt("place"), a.optInt("count"))
            }
            val subtitles = item.optJSONObject("subtitles")?.let { s ->
                SubtitleMark(s.optBoolean("off"), s.text("language"), s.optBoolean("forced"), s.optBoolean("ai"))
            }
            id to SeriesChoice(audio, subtitles, item.optLong("saved"), item.optInt("audio_delay"), item.optInt("subtitle_delay"))
        }.toMap()
    }

    fun write(choices: Map<String, SeriesChoice>): String {
        val series = JSONObject()
        for ((id, choice) in choices) {
            val item = JSONObject().put("saved", choice.savedMs)
            if (choice.audioDelayMs != 0) item.put("audio_delay", choice.audioDelayMs)
            if (choice.subtitleDelayMs != 0) item.put("subtitle_delay", choice.subtitleDelayMs)
            choice.audio?.let { a ->
                item.put("audio", JSONObject().put("language", a.language ?: JSONObject.NULL).put("label", a.label ?: JSONObject.NULL)
                    .put("channels", a.channels).put("mime", a.mime ?: JSONObject.NULL).put("place", a.place).put("count", a.count))
            }
            choice.subtitles?.let { s ->
                item.put("subtitles", JSONObject().put("off", s.off).put("language", s.language ?: JSONObject.NULL)
                    .put("forced", s.forced).put("ai", s.ai))
            }
            series.put(id, item)
        }
        return JSONObject().put("version", 1).put("series", series).toString()
    }

    /** [choices] with [id]'s choice changed by [change], the newest [KEEP] kept. */
    fun put(choices: Map<String, SeriesChoice>, id: String, change: (SeriesChoice?) -> SeriesChoice): Map<String, SeriesChoice> {
        val all = choices + (id to change(choices[id]))
        if (all.size <= KEEP) return all
        return all.entries.sortedByDescending { it.value.savedMs }.take(KEEP).associate { it.key to it.value }
    }

    // optString gives "null" for a JSON null
    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }
}

/** The series' choices on the device (filesDir/series_tracks.json): read once, written whole as a pick comes. */
class SeriesTracks(private val file: File) {
    private var choices: Map<String, SeriesChoice>? = null

    /** Read ahead, off the main thread, before a file's tracks are known. */
    @Synchronized
    fun load() {
        all()
    }

    @Synchronized
    fun get(id: String): SeriesChoice? = all()[id]

    @Synchronized
    fun change(id: String, change: (SeriesChoice?) -> SeriesChoice) {
        val next = SeriesMemory.put(all(), id, change)
        choices = next
        runCatching {
            val part = File(file.path + ".part")
            part.writeText(SeriesMemory.write(next))
            if (!part.renameTo(file)) {
                file.delete()
                part.renameTo(file)
            }
        }
    }

    private fun all(): Map<String, SeriesChoice> = choices ?: (runCatching { file.readText() }.getOrNull()
        ?.let { SeriesMemory.read(it) } ?: emptyMap()).also { choices = it }
}

/**
 * Sincronización (Kodyfin's): Retraso del audio and Retraso de los subtítulos in Kodi's steps (25 ms and
 * 100 ms) within ±10 s, said as "+0,2 s", "−0,075 s" or "0 s". Positive, they come later than the picture.
 */
object Delays {
    const val AUDIO_STEP_MS = 25
    const val SUBTITLE_STEP_MS = 100
    const val MAX_MS = 10_000

    fun step(ms: Int, by: Int): Int = (ms + by).coerceIn(-MAX_MS, MAX_MS)

    fun spoken(ms: Int, decimal: Char): String {
        if (ms == 0) return "0 s"
        val number = java.math.BigDecimal(kotlin.math.abs(ms)).movePointLeft(3).stripTrailingZeros().toPlainString()
        return (if (ms > 0) "+" else "\u2212") + number.replace('.', decimal) + " s"
    }
}

/** How a skippable part goes: by itself as playback reaches it, with its button, or not at all. */
enum class SkipWay { ALONE, ASK, NONE }

/** The series' last episode that ended (its credits, its end, or 90 %): when, and which. */
data class EndedEpisode(val season: Int, val number: Int, val atMs: Long)

/**
 * Kodyfin's skips (Ajustes › Reproducción › Saltos): Intro's binge rule (once Saltar intro is pressed in a
 * series, its intros skip by themselves for six hours) and Resumen's (skipped by itself when the series'
 * episode before this one ended under 12 hours ago). A part reached by a seek, or skipped by itself once
 * already, only offers its button.
 */
object SkipRules {
    const val BINGE_MS = 6 * 3_600_000L
    const val RECENT_MS = 12 * 3_600_000L
    /** Playback this near a part's start reaches it, rather than a seek into it. */
    const val REACHED_MS = 2_000L
    /** A seek back into an intro this soon after Saltar intro takes the binge back. */
    const val REGRET_MS = 30_000L
    /** After a skip by itself, "Intro saltada" stays this long of playback. */
    const val UNDO_MS = 5_000L

    /**
     * How a part is skipped. Only a [sure] mark skips by itself (player/SkipPlans.kt): a probable one offers its button,
     * but for the binge rule, where a probable intro from the very source Saltar intro [confirmed] skips too (Kodyfin's).
     */
    fun way(kind: SegmentKind, intro: IntroMode, recap: RecapMode, binge: Boolean, afterRecent: Boolean, sure: Boolean = true,
            confirmed: Boolean = false): SkipWay = when (kind) {
        SegmentKind.INTRO -> when (intro) {
            IntroMode.BINGE -> if (binge && (sure || confirmed)) SkipWay.ALONE else SkipWay.ASK
            IntroMode.ASK -> SkipWay.ASK
            IntroMode.ALONE -> if (sure) SkipWay.ALONE else SkipWay.ASK
            IntroMode.QUIET -> SkipWay.NONE
        }
        SegmentKind.RECAP -> when (recap) {
            RecapMode.RECENT -> if (afterRecent && sure) SkipWay.ALONE else SkipWay.ASK
            RecapMode.ASK -> SkipWay.ASK
            RecapMode.ALONE -> if (sure) SkipWay.ALONE else SkipWay.ASK
            RecapMode.QUIET -> SkipWay.NONE
        }
        else -> SkipWay.NONE
    }

    fun binge(pressedMs: Long?, nowMs: Long) = pressedMs != null && nowMs - pressedMs in 0 until BINGE_MS

    /**
     * Whether [season]x[number] comes right after [before], which ended under 12 hours ago; or, [overRun], it came past a
     * run of filler right after it (Saltar episodios de relleno).
     */
    fun afterRecent(before: EndedEpisode?, season: Int?, number: Int?, nowMs: Long, overRun: Boolean = false): Boolean {
        if (before == null || season == null || number == null) return false
        if (nowMs - before.atMs !in 0 until RECENT_MS) return false
        if (overRun) return true
        return (before.season == season && before.number == number - 1) || (before.season == season - 1 && number == 1)
    }

    /**
     * The parts one jump skips from [first]: what follows at once (within a second) and would skip by itself
     * too goes with it (a recap, then the intro).
     */
    fun chain(first: Segment, segments: List<Segment>, alone: (Segment) -> Boolean): List<Segment> {
        val parts = mutableListOf(first)
        while (true) {
            val end = parts.last().endMs
            val next = segments.firstOrNull { it !in parts && it.startMs in (end - 1_000L)..(end + 1_000L) && alone(it) } ?: break
            parts += next
        }
        return parts
    }
}

/** The skips' memory on the device (Kodyfin's skips.json): each series' binge and last episode ended, a day at most. */
class SkipMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun bingeSince(series: String): Long? = prefs.getLong(BINGE + series, 0L).takeIf { it > 0L }

    /** Saltar intro pressed at [atMs] on a mark of [source] (SegmentSource's name): that source's probable intros skip too. */
    fun binge(series: String, atMs: Long, source: String? = null) = edit {
        putLong(BINGE + series, atMs)
        if (source != null) putString(FROM + series, "$source:$atMs") else remove(FROM + series)
    }

    /** The source of the intro Saltar intro last confirmed in the series. */
    fun bingeSource(series: String): String? = prefs.getString(FROM + series, null)?.substringBefore(':')?.takeIf { it.isNotEmpty() }

    fun endBinge(series: String) = edit {
        remove(BINGE + series)
        remove(FROM + series)
    }

    fun lastEnded(series: String): EndedEpisode? = prefs.getString(ENDED + series, null)?.split(':')?.let { parts ->
        val season = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val number = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val at = parts.getOrNull(2)?.toLongOrNull() ?: return null
        EndedEpisode(season, number, at)
    }

    fun ended(series: String, episode: EndedEpisode) = edit { putString(ENDED + series, "${episode.season}:${episode.number}:${episode.atMs}") }

    /** Each write drops what is a day old: nothing of it counts any more. */
    private fun edit(change: android.content.SharedPreferences.Editor.() -> Unit) {
        val now = System.currentTimeMillis()
        val editor = prefs.edit()
        for ((key, value) in prefs.all) {
            val at = when {
                key.startsWith(BINGE) -> value as? Long
                key.startsWith(ENDED) -> (value as? String)?.substringAfterLast(':')?.toLongOrNull()
                key.startsWith(FROM) -> (value as? String)?.substringAfterLast(':')?.toLongOrNull()
                else -> null
            } ?: continue
            if (now - at > DAY_MS) editor.remove(key)
        }
        editor.change()
        editor.apply()
    }

    private companion object {
        const val FILE = "skips"
        const val BINGE = "binge."
        const val ENDED = "ended."
        const val FROM = "bingefrom."
        const val DAY_MS = 86_400_000L
    }
}
