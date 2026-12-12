package com.vesper.tv.phone

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioManager
import android.media.ExifInterface
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asImageBitmap
import com.vesper.tv.MainActivity
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.dream.VesperDream
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.games.Names
import com.vesper.tv.games.Scan
import com.vesper.tv.games.Systems
import com.vesper.tv.games.Unpack
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.keys.KeyService
import com.vesper.tv.music.MusicHub
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * What the phone's page does on the TV (phone/PhoneServer.kt's [PhoneHost]):
 * - a key: with Vesper in front, the same key event the remote sends, through Vesper's own window, so every screen takes
 *   it as the remote's (the player's media keys too); with another app in front, Android's own moves of an accessibility
 *   service (KeyService: the D-pad from Android 13, Back and Home) and its media keys to the app that plays; the
 *   screensaver ends on it, as on the remote's first key; nothing with the screen off (the TV asleep is not woken);
 * - Escribir's words and a shared video go to Vesper's screen ([PhoneBridge.ask]), which comes in front for them, never
 *   over a video playing; a YouTube link's name is YouTube's oEmbed answer, the link alone sent (Kodyfin's ASK_YOUTUBE);
 * - En la tele reads Vesper's player and music, and drives them as their own buttons do;
 * - a photo is decoded in memory, turned as its EXIF says, and shown over everything until a key; it is never written;
 * - a game goes into Juegos' folder (Almacenamiento interno › Juegos) when its name says its console, as Juegos reads a
 *   loose file there.
 */
class PhoneHostAndroid(context: Context) : PhoneHost {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    override val words: PhoneWords by lazy { wordsOf(app) }

    /** When this Vesper was installed or updated, which an update changes. */
    override val build: String by lazy {
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString() }.getOrDefault("")
    }

    override fun key(key: PhoneKey): PhoneDone {
        if (!awake()) return PhoneDone.ASLEEP
        // The screensaver ends on the first key, as on the remote's, and the key does nothing else
        VesperDream.current?.let { dream ->
            onMain { dream.finish() }
            return PhoneDone.DONE
        }
        val activity = PhoneBridge.front()
        if (activity != null && key != PhoneKey.HOME) {
            val taken = onMain { press(activity, codeOf(key)) } ?: false
            if (taken) return PhoneDone.DONE
            if (key == PhoneKey.BACK) {
                // A screen that takes Back as Android's back (its BackHandler), with predictive back on
                onMain { activity.onBackPressedDispatcher.onBackPressed() }
                return PhoneDone.DONE
            }
            if (!key.media) return PhoneDone.DONE
        }
        if (key.media) {
            app.getSystemService(AudioManager::class.java)?.let { audio ->
                val now = SystemClock.uptimeMillis()
                audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, codeOf(key), 0))
                audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, codeOf(key), 0))
                return PhoneDone.DONE
            }
            return PhoneDone.MISSING
        }
        // Android's own D-pad moves came with Android 13; the TV has 14
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && key != PhoneKey.BACK && key != PhoneKey.HOME) {
            return PhoneDone.MISSING
        }
        val service = KeyService.current ?: return PhoneDone.MISSING
        return if (onMain { service.performGlobalAction(globalOf(key)) } == true) PhoneDone.DONE else PhoneDone.MISSING
    }

    override fun search(words: String): PhoneDone = toScreen(PhoneAsk.Search(words))

    override fun watch(videoId: String, title: String): PhoneDone = toScreen(PhoneAsk.Watch(videoId, title))

    private fun toScreen(ask: PhoneAsk): PhoneDone {
        if (!awake()) return PhoneDone.ASLEEP
        if (PhoneBridge.busy) return PhoneDone.BUSY
        onMain { PhoneBridge.ask = ask }
        comeForward()
        return PhoneDone.DONE
    }

    override fun read(shared: String): PhoneShared {
        PhoneLinks.videoIn(shared)?.let { id -> return PhoneShared.Video(id, titleOf(id)) }
        val words = PhoneLinks.words(shared)
        return if (words.isEmpty()) PhoneShared.Nothing else PhoneShared.Words(words)
    }

    /** A YouTube video's name, from YouTube's oEmbed (the link alone sent; public, no key), or null. */
    private fun titleOf(id: String): String? = runCatching {
        val url = "https://www.youtube.com/oembed".toHttpUrl().newBuilder().addQueryParameter("format", "json")
            .addQueryParameter("url", "https://www.youtube.com/watch?v=$id").build()
        val call = VesperApp.of(app).http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(url).header("Accept-Language", "es-ES,es;q=0.9").build())
        call.execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val body = response.body?.string() ?: return@runCatching null
            JSONObject(body).optString("title").takeIf { it.isNotBlank() }?.trim()
        }
    }.onFailure { Out.i("phone: a video's name not read (${it.javaClass.simpleName})") }.getOrNull()

    override fun now(): PhoneNow? = onMain {
        PhoneBridge.playback?.let { playback ->
            val player = playback.player ?: return@onMain null
            val title = playback.nowPlaying?.title
            val channel = playback.channel
            val name = title?.name ?: channel?.name ?: return@onMain null
            val line = when {
                title == null -> null
                title.kind == Kind.EPISODE && title.season != null && title.episode != null ->
                    app.getString(R.string.phone_episode_line, title.season, title.episode, title.episodeName.orEmpty()).trimEnd(' ', '·')
                else -> title.year?.toString()
            }
            val duration = player.duration.takeIf { it > 0 && channel == null } ?: 0L
            return@onMain PhoneNow("video", name, line, player.currentPosition.coerceAtLeast(0L), duration, player.isPlaying)
        }
        MusicHub.episode?.let { playing ->
            return@onMain PhoneNow("podcast", playing.episode.title, playing.podcast.title, MusicHub.position(), MusicHub.duration(),
                MusicHub.playing)
        }
        MusicHub.station?.let { station ->
            return@onMain PhoneNow("radio", station.title, MusicHub.onAir, 0L, 0L, MusicHub.playing)
        }
        MusicHub.current?.let { song ->
            PhoneNow("music", song.title, song.artists.joinToString(", ") { it.name }, MusicHub.position(), MusicHub.duration(),
                MusicHub.playing)
        }
    }

    override fun control(action: String): PhoneDone {
        if (!awake()) return PhoneDone.ASLEEP
        if (PhoneBridge.playback != null) {
            val activity = PhoneBridge.front() ?: return PhoneDone.MISSING
            val code = when (action) {
                "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                "back", "previous" -> KeyEvent.KEYCODE_MEDIA_REWIND
                else -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            }
            return if (onMain { press(activity, code) } == true) PhoneDone.DONE else PhoneDone.MISSING
        }
        val done = onMain {
            // A station and an episode play as songs of their own: queued too
            if (!MusicHub.active) return@onMain false
            when (action) {
                "toggle" -> MusicHub.toggle()
                "previous" -> MusicHub.previous()
                "next" -> MusicHub.next()
                "back" -> MusicHub.seekBy(-STEP_MS)
                "ahead" -> MusicHub.seekBy(STEP_MS)
            }
            true
        }
        return if (done == true) PhoneDone.DONE else PhoneDone.MISSING
    }

    override fun photo(bytes: ByteArray): PhoneDone {
        if (!awake()) return PhoneDone.ASLEEP
        // Over Vesper's player alone, which waits paused: a trailer, a pódcast's video or a game keeps the screen
        if (PhoneBridge.busy && PhoneBridge.playback == null) return PhoneDone.BUSY
        val picture = decode(bytes)?.asImageBitmap() ?: return PhoneDone.MISSING
        onMain {
            // A video playing waits paused under it, and plays again as the photo goes, as only the photo paused it
            val player = PhoneBridge.playback?.player
            if (player?.isPlaying == true) {
                player.pause()
                PhoneBridge.pausedVideo = true
            }
            PhoneBridge.show(picture)
        }
        comeForward()
        return PhoneDone.DONE
    }

    /** A photo at most twice the screen's size, turned upright: none is written anywhere. */
    private fun decode(bytes: ByteArray): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= SCREEN_W && bounds.outHeight / (sample * 2) >= SCREEN_H) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@runCatching null
        val degrees = when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) bitmap
        else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }.onFailure { Out.i("phone: a photo not decoded (${it.javaClass.simpleName})") }.getOrNull()

    override fun gameTarget(name: String, system: String?): GameTarget {
        if (!runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)) return GameTarget.NoAccess
        val ext = Names.extension(name)
        val archive = Unpack.archive(name)
        if (system == null) {
            // Juegos reads a loose file of its top folder by its extension (games/Library.kt); any other file goes into its
            // console's folder, which the household chooses: a disc's .cue, .chd or .bin, an archive (their PS1 .7z)
            if (!archive) Systems.UNIQUE[ext]?.let { return GameTarget.To(File(GamesKeeper.root(), name)) }
            val takers = Systems.PLAYABLE.filter { archive || Scan.takes(it, name) }
            return if (takers.isEmpty()) GameTarget.Unknown else GameTarget.Ask(takers.map { it.key to it.name })
        }
        val chosen = Systems.PLAYABLE.firstOrNull { it.key == system } ?: return GameTarget.Unknown
        // An archive its console reads as it is (an arcade set, a cartridge's zip) stays one; any other is opened
        val keeps = Scan.takes(chosen, name)
        if (!archive && !keeps) return GameTarget.Unknown
        return GameTarget.To(File(folderOf(chosen.key, chosen.name), name), unpack = archive && !keeps)
    }

    /** A console's folder in Juegos: the one the household has for it already (PSX, PS1...), else one named after it. */
    private fun folderOf(key: String, name: String): File {
        val root = GamesKeeper.root()
        return root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && Systems.ofFolder(it.name)?.key == key }
            ?.minByOrNull { it.name.lowercase() } ?: File(root, name)
    }

    override fun room(file: File): Long = Environment.getExternalStorageDirectory().usableSpace - KEEP_FREE

    override fun gameCame(file: File, name: String, unpack: Boolean): GameCame {
        val folder = file.parentFile ?: return GameCame.Refused("unknown")
        if (unpack) {
            val system = Systems.ofFolder(folder.name) ?: return GameCame.Refused("unknown")
            return when (val opened = Unpack.open(file, name, folder, room(file))) {
                is Unpack.Result.Failed -> GameCame.Refused(opened.why)
                is Unpack.Result.Done -> if (Unpack.holds(opened.made) { Scan.takes(system, it) && !Scan.isBios(it) }) {
                    onMain { GamesKeeper.scan() }
                    GameCame.Kept(opened.made.name)
                } else {
                    // Nothing that console plays: it would only fill the folder unseen
                    opened.made.deleteRecursively()
                    GameCame.Refused("nothing")
                }
            }
        }
        // A zip at the top with no game Juegos knows in it: kept, it would only fill the folder unseen
        if (folder == GamesKeeper.root() && Names.extension(file.name) == ".zip" && Scan.looseSystem(file) == null) {
            return GameCame.Refused("unknown")
        }
        onMain { GamesKeeper.scan() }
        return GameCame.Kept(file.name)
    }

    override fun asset(name: String): ByteArray? = runCatching { app.assets.open("phone/$name").use { it.readBytes() } }.getOrNull()

    /** Vesper in front, for what the phone asked of its screen: the screensaver ends first. */
    private fun comeForward() {
        VesperDream.current?.let { dream -> onMain { dream.finish() } }
        if (PhoneBridge.front() != null) return
        runCatching {
            app.startActivity(Intent(app, MainActivity::class.java).putExtra(MainActivity.PHONE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Out.i("phone: Vesper not brought in front (${it.javaClass.simpleName})") }
    }

    private fun awake(): Boolean = app.getSystemService(PowerManager::class.java)?.isInteractive != false

    /** A key's press and release through Vesper's window, as the remote's come: whether a screen took it. */
    private fun press(activity: ComponentActivity, code: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val source = if (code in DPAD) InputDevice.SOURCE_DPAD else InputDevice.SOURCE_KEYBOARD
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source)
        val up = KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source)
        val first = activity.dispatchKeyEvent(down)
        val second = activity.dispatchKeyEvent(up)
        return first || second
    }

    /** [block] on the main thread, its answer waited for 2 s at most (null past them). */
    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val answer = AtomicReference<T?>()
        val done = CountDownLatch(1)
        main.post {
            try {
                answer.set(block())
            } finally {
                done.countDown()
            }
        }
        return if (done.await(2, TimeUnit.SECONDS)) answer.get() else null
    }

    private val PhoneKey.media get() = this == PhoneKey.PLAY_PAUSE || this == PhoneKey.REWIND || this == PhoneKey.FORWARD

    private fun codeOf(key: PhoneKey) = when (key) {
        PhoneKey.UP -> KeyEvent.KEYCODE_DPAD_UP
        PhoneKey.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        PhoneKey.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        PhoneKey.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        PhoneKey.OK -> KeyEvent.KEYCODE_DPAD_CENTER
        PhoneKey.BACK -> KeyEvent.KEYCODE_BACK
        PhoneKey.HOME -> KeyEvent.KEYCODE_HOME
        PhoneKey.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        PhoneKey.REWIND -> KeyEvent.KEYCODE_MEDIA_REWIND
        PhoneKey.FORWARD -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
    }

    private fun globalOf(key: PhoneKey) = when (key) {
        PhoneKey.UP -> AccessibilityService.GLOBAL_ACTION_DPAD_UP
        PhoneKey.DOWN -> AccessibilityService.GLOBAL_ACTION_DPAD_DOWN
        PhoneKey.LEFT -> AccessibilityService.GLOBAL_ACTION_DPAD_LEFT
        PhoneKey.RIGHT -> AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT
        PhoneKey.OK -> AccessibilityService.GLOBAL_ACTION_DPAD_CENTER
        PhoneKey.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
        else -> AccessibilityService.GLOBAL_ACTION_HOME
    }

    private companion object {
        const val STEP_MS = 10_000L
        const val SCREEN_W = 1920
        const val SCREEN_H = 1080
        /** What the device keeps free whatever the phone sends (the screensaver's clips keep as much). */
        const val KEEP_FREE = 1_500L * 1_048_576
        val DPAD = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)

        fun wordsOf(context: Context): PhoneWords {
            fun s(id: Int) = context.getString(id)
            val script = mapOf(
                "asleep" to R.string.phone_web_asleep, "busy" to R.string.phone_web_busy, "missing" to R.string.phone_web_missing,
                "lost" to R.string.phone_web_lost, "unpaired" to R.string.phone_web_unpaired, "failed" to R.string.phone_web_failed,
                "searching" to R.string.phone_web_searching, "video" to R.string.phone_web_video, "watch" to R.string.phone_web_watch,
                "watching" to R.string.phone_web_watching, "searchFor" to R.string.phone_web_search_for,
                "nothing" to R.string.phone_web_nothing, "music" to R.string.phone_web_music, "videoKind" to R.string.phone_web_video_kind,
                "podcast" to R.string.phone_web_podcast, "radio" to R.string.phone_web_radio, "previous" to R.string.phone_web_previous,
                "next" to R.string.phone_web_next, "back10" to R.string.phone_web_rewind, "ahead10" to R.string.phone_web_forward,
                "sending" to R.string.phone_web_sending, "sentPhoto" to R.string.phone_web_sent_photo,
                "sendingGame" to R.string.phone_web_sending_game, "sentGame" to R.string.phone_web_sent_game,
                "access" to R.string.phone_web_access, "unknown" to R.string.phone_web_unknown, "room" to R.string.phone_web_room,
                "tooLong" to R.string.phone_web_too_long, "whichConsole" to R.string.phone_web_which_console,
                "cancel" to R.string.phone_web_cancel, "unpacking" to R.string.phone_web_unpacking,
                "sendingOf" to R.string.phone_web_sending_of, "sentGames" to R.string.phone_web_sent_games,
                "wrongConsole" to R.string.phone_web_wrong_console, "broken" to R.string.phone_web_broken,
                "memory" to R.string.phone_web_memory, "empty" to R.string.phone_web_empty,
                "nothingInside" to R.string.phone_web_nothing_inside, "updated" to R.string.phone_web_updated,
            ).mapValues { (_, id) -> s(id) }
            return PhoneWords(
                lang = context.resources.configuration.locales[0]?.language ?: "es",
                title = s(R.string.phone_web_title), pairTitle = s(R.string.phone_web_pair_title),
                pairText = s(R.string.phone_web_pair_text), code = s(R.string.phone_web_code),
                pairButton = s(R.string.phone_web_pair_button), wrongCode = s(R.string.phone_web_wrong_code),
                closed = s(R.string.phone_web_closed), remote = s(R.string.phone_web_remote), write = s(R.string.phone_web_write),
                now = s(R.string.phone_web_now), send = s(R.string.phone_web_send), back = s(R.string.phone_web_back),
                home = s(R.string.phone_web_home), playPause = s(R.string.phone_web_play_pause), rewind = s(R.string.phone_web_rewind),
                forward = s(R.string.phone_web_forward), up = s(R.string.phone_web_up), down = s(R.string.phone_web_down),
                left = s(R.string.phone_web_left), right = s(R.string.phone_web_right), ok = s(R.string.phone_web_ok),
                writeHint = s(R.string.phone_web_write_hint), writeButton = s(R.string.phone_web_write_button),
                nowNothing = s(R.string.phone_web_now_nothing), photos = s(R.string.phone_web_photos),
                photosNote = s(R.string.phone_web_photos_note), game = s(R.string.phone_web_game),
                gameNote = s(R.string.phone_web_game_note), script = script,
            )
        }
    }
}
