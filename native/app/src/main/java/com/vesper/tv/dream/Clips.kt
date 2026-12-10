package com.vesper.tv.dream

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONObject
import java.io.File

/** A clip of a video scene, or a scene's sound, as the manifest lists it (assets/dream/clips.json). */
data class Clip(
    val id: String,
    val scene: Scene,
    val sound: Boolean,
    /** The sound a video plays with when Ajustes lets it ([Clip.id] of a sound). */
    val soundId: String?,
    val captionEs: String?,
    val captionEn: String?,
    val source: String,
    val page: String,
    val licence: String,
    val author: String?,
    val url: String,
    val bytes: Long,
    val codec: String,
    val width: Int,
    val height: Int,
    val fps: Double,
    val seconds: Double,
    /** Played from its address as it plays and never downloaded: a film far longer than the room (NASA's Earth in 4K). */
    val stream: Boolean = false,
    /** A film's renditions share a group: the first the device decodes plays, the others never. */
    val group: String? = null,
    /** Where a film's footage runs, in seconds (its titles and credits left out); 0 and 0: all of it. */
    val from: Double = 0.0,
    val to: Double = 0.0,
) {
    /** The file's name in the clips' folder: its id and its own extension. */
    val fileName: String get() = id + "." + url.substringAfterLast('.').substringBefore('?').lowercase()

    fun caption(spanish: Boolean): String? = if (spanish) captionEs ?: captionEn else captionEn ?: captionEs
}

/**
 * The manifest of the screensaver's clips and sounds, and what to download next (pure: ClipsTest). The household's
 * rules (8 December 2026): downloaded on the TV in the background, never offered before they are whole, under the
 * room Ajustes allows (2 GB until changed); licences that allow this use (Pexels', NASA's public domain, CC0, the
 * public domain), crediting where a licence asks.
 */
object Clips {
    /** The licences a clip may carry: none of them asks for credit, so Acerca de names the sources alone. */
    val LICENCES = setOf("Pexels License", "Public domain (NASA)", "CC0 1.0", "Public domain")
    /** Where a clip may come from (their pages and their files). */
    val HOSTS = setOf("videos.pexels.com", "svs.gsfc.nasa.gov", "images-assets.nasa.gov", "cdn.freesound.org",
        "upload.wikimedia.org")
    /** The scenes' order of turns when downloading: each scene's first clip before any scene's second. */
    val SCENES = listOf(Scene.FIRE, Scene.AERIAL, Scene.NATURE)

    fun read(text: String): List<Clip> {
        val json = JSONObject(text)
        val clips = json.getJSONArray("clips")
        return (0 until clips.length()).map { index ->
            val item = clips.getJSONObject(index)
            val caption = item.optJSONObject("caption")
            Clip(
                id = item.getString("id"),
                scene = Scene.of(item.getString("scene")) ?: error("no scene ${item.getString("scene")}"),
                sound = item.getString("kind") == "sound",
                soundId = item.optString("sound").takeIf { it.isNotEmpty() },
                captionEs = caption?.optString("es")?.takeIf { it.isNotEmpty() },
                captionEn = caption?.optString("en")?.takeIf { it.isNotEmpty() },
                source = item.getString("source"),
                page = item.getString("page"),
                licence = item.getString("licence"),
                author = item.optString("author").takeIf { it.isNotEmpty() && it != "null" },
                url = item.getString("url"),
                bytes = item.getLong("bytes"),
                codec = item.getString("codec"),
                width = item.optInt("width"),
                height = item.optInt("height"),
                fps = item.optDouble("fps", 0.0),
                seconds = item.optDouble("seconds", 0.0),
                stream = item.optBoolean("stream", false),
                group = item.optString("group").takeIf { it.isNotEmpty() },
                from = item.optDouble("from", 0.0),
                to = item.optDouble("to", 0.0),
            )
        }
    }

    /**
     * The order downloads go in: the scene Ajustes chose ([prefer]) whole first, each video with its sound; then each
     * scene's first video and its sound, then each scene's second video, and so on, so every video scene can show as soon
     * as possible and gains variety after. Films are never downloaded ([Clip.stream]).
     */
    fun order(clips: List<Clip>, prefer: Scene? = null): List<Clip> {
        val kept = clips.filter { !it.stream }
        val ordered = LinkedHashSet<Clip>()
        // A video's sound right after the first video that needs it
        fun withSound(video: Clip) {
            ordered += video
            video.soundId?.let { sound -> kept.firstOrNull { it.id == sound } }?.let { ordered += it }
        }
        if (prefer != null) kept.filter { it.scene == prefer && !it.sound }.forEach(::withSound)
        val videos = SCENES.map { scene -> kept.filter { it.scene == scene && !it.sound } }
        val rounds = videos.maxOfOrNull { it.size } ?: 0
        for (round in 0 until rounds) {
            for (list in videos) list.getOrNull(round)?.let(::withSound)
        }
        // Anything else (a sound no video names) last
        ordered += kept
        return ordered.toList()
    }

    /**
     * The next clip to download: the first in [order] not yet whole ([have]: ids and their sizes on the device), not
     * [skipped] (the device cannot decode it, or it failed today), that fits under [cap] with what is kept.
     */
    fun next(clips: List<Clip>, have: Map<String, Long>, skipped: Set<String>, cap: Long, prefer: Scene? = null): Clip? {
        var used = have.values.sum()
        for (clip in order(clips, prefer)) {
            if (clip.id in have || clip.id in skipped) continue
            if (used + clip.bytes > cap) continue
            return clip
        }
        return null
    }

    /**
     * What to delete when the room shrank (Ajustes) or the manifest dropped a clip: those kept that no longer appear, and
     * then the last ones in [order] until what is kept fits under [cap].
     */
    fun over(clips: List<Clip>, have: Map<String, Long>, cap: Long, prefer: Scene? = null): List<String> {
        val known = clips.map { it.id }.toSet()
        val gone = have.keys.filter { it !in known }
        var used = have.filterKeys { it in known }.values.sum()
        val drop = ArrayList(gone)
        for (clip in order(clips, prefer).asReversed()) {
            if (used <= cap) break
            val size = have[clip.id] ?: continue
            drop += clip.id
            used -= size
        }
        return drop
    }

    /** The videos of [scene] that are whole on the device, in the manifest's order. */
    fun ready(clips: List<Clip>, scene: Scene, have: Set<String>): List<Clip> =
        clips.filter { it.scene == scene && !it.sound && !it.stream && it.id in have }

    /**
     * What [scene] can play now, in the manifest's order (the household's wish of 10 December 2026: a scene chosen shows
     * at once, not once its clips came): its videos whole on the device and, [online], the others from their addresses as
     * they play (a film too long to keep, a clip not downloaded yet); of a film's renditions the first not [skipped]
     * (broken, or one this device cannot decode).
     */
    fun playable(clips: List<Clip>, scene: Scene, have: Set<String>, skipped: Set<String>, online: Boolean): List<Clip> {
        val groups = HashSet<String>()
        return clips.filter { clip ->
            if (clip.scene != scene || clip.sound || clip.id in skipped) return@filter false
            if (clip.id !in have && !online) return@filter false
            clip.group?.let { groups.add(it) } ?: true
        }
    }
}

/**
 * The clips on the device: the app's own files (filesDir/dream/clips), each whole file named by its id, a download under
 * way as .part beside it. What failed to play here, and what this device cannot decode, are kept apart so they are
 * never offered or asked for again.
 */
object ClipStore {
    private const val PREFS = "dream_clips"
    private const val BROKEN = "broken"
    @Volatile
    private var manifest: List<Clip>? = null

    fun folder(context: Context): File = File(context.filesDir, "dream/clips").apply { mkdirs() }

    fun manifest(context: Context): List<Clip> = manifest ?: runCatching {
        Clips.read(context.assets.open("dream/clips.json").bufferedReader().use { it.readText() })
    }.getOrDefault(emptyList()).also { manifest = it }

    /** The whole clips on the device: their ids and sizes. */
    fun have(context: Context): Map<String, Long> {
        val clips = manifest(context).filter { !it.stream }.associateBy { it.fileName }
        return folder(context).listFiles().orEmpty().mapNotNull { file ->
            clips[file.name]?.let { it.id to file.length() }
        }.toMap()
    }

    fun file(context: Context, clip: Clip) = File(folder(context), clip.fileName)

    /** [clip]'s file when it is whole on the device; null: it plays from its address. */
    fun local(context: Context, clip: Clip): File? =
        if (clip.stream) null else file(context, clip).takeIf { it.isFile && it.length() == clip.bytes }

    @Volatile
    private var undecodable: Set<String>? = null

    /** The clips this device has no decoder for (its picture's codec at its size and frame rate), worked out once. */
    fun undecodable(context: Context): Set<String> = undecodable
        ?: manifest(context).filterNot(::decodable).map { it.id }.toSet().also { undecodable = it }

    /** Whether the device is on a network that reaches the internet now (a clip can play from its address). */
    fun online(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** What [scene] can play now: whole on the device, or from its address while online ([Clips.playable]). */
    fun playable(context: Context, scene: Scene): List<Clip> = Clips.playable(manifest(context), scene,
        have(context).keys, broken(context) + undecodable(context), online(context))

    /** The clips that failed to play here, or that the device cannot decode. */
    fun broken(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(BROKEN, emptySet()).orEmpty()

    /**
     * A clip that failed to play: after its [FAILS]th failure (one alone may be a decoder busy elsewhere) it is kept apart
     * and its file let go, so it is neither offered nor asked for again. One played from its address counts only when its
     * picture failed ([decoder]): a network that dropped says nothing of the clip.
     */
    fun failed(context: Context, clip: Clip, decoder: Boolean) {
        val file = local(context, clip)
        if (file == null && !decoder) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fails = prefs.getInt("fails_" + clip.id, 0) + 1
        prefs.edit().putInt("fails_" + clip.id, fails).apply()
        if (fails < FAILS) return
        markBroken(context, clip.id)
        file?.delete()
    }

    /** Failures to play before a clip is set apart. */
    private const val FAILS = 3

    fun markBroken(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(BROKEN, broken(context) + id).apply()
    }

    /** The videos of [scene] ready to play, and the files of their sounds when they are whole too. */
    fun ready(context: Context, scene: Scene): List<Clip> {
        val have = have(context).keys - broken(context)
        return Clips.ready(manifest(context), scene, have)
    }

    fun soundFile(context: Context, clip: Clip): File? {
        val sound = clip.soundId?.let { id -> manifest(context).firstOrNull { it.id == id } } ?: return null
        val file = file(context, sound)
        return file.takeIf { it.isFile && it.length() == sound.bytes }
    }

    /** Whether the device has a decoder for [clip]'s picture at its size and frame rate (sounds always). */
    fun decodable(clip: Clip): Boolean {
        if (clip.sound) return true
        val mime = when (clip.codec) {
            "avc1", "avc3" -> MediaFormat.MIMETYPE_VIDEO_AVC
            "hvc1", "hev1" -> MediaFormat.MIMETYPE_VIDEO_HEVC
            "vp09" -> MediaFormat.MIMETYPE_VIDEO_VP9
            "av01" -> MediaFormat.MIMETYPE_VIDEO_AV1
            else -> return false
        }
        return runCatching {
            val format = MediaFormat.createVideoFormat(mime, clip.width, clip.height)
            if (clip.fps > 0) format.setFloat(MediaFormat.KEY_FRAME_RATE, clip.fps.toFloat())
            MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format) != null
        }.getOrDefault(false)
    }
}
