package com.vesper.tv.shots

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import coil3.SingletonImageLoader
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.vesper.tv.ui.look.Theme
import com.vesper.tv.ui.look.FaceFinder
import com.vesper.tv.ui.look.Look
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.time.Duration

/** What the command line asked for (native/tools/shots.py passes them as -Pshots.<name>). */
internal object Options {
    val dir: File = File(System.getProperty("vesper.shots.dir") ?: "build/shots").apply { mkdirs() }
    /** The themes to shoot in: Mono, the household's default, unless named (-Pshots.themes=ember,mono, or all). */
    val themes: List<Theme> = (System.getProperty("vesper.shots.themes") ?: "mono").let { names ->
        if (names.trim() == "all") Theme.entries else names.split(',').map { name ->
            Theme.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
                ?: error("No theme \"$name\": ${Theme.entries.joinToString { it.name.lowercase() }}")
        }
    }
    /** What a key lets pass before the next step: the longest of the app's moves and fades, and the hero's rest. */
    val settle: Long = System.getProperty("vesper.shots.settle")?.let(::duration) ?: 900L
}

/** "1500", "1500ms" or "15s", in milliseconds. */
internal fun duration(text: String): Long = when {
    text.endsWith("ms") -> text.dropLast(2).toLong()
    text.endsWith("s") -> (text.dropLast(1).toDouble() * 1000).toLong()
    else -> text.toLong()
}

/**
 * Seeing Vesper on the PC (docs/pc-shots.md). A screen is composed as the app composes it, at the TV's
 * 1920 x 1080 with Vesper's own scale (1 dp is 1 px), and drawn by Robolectric's native graphics (Skia, as
 * Android draws). The clock moves only as a plan says, so a shot is taken at a known moment of an animation.
 *
 * A plan is words separated by spaces, played in each mode asked for:
 * - up, down, left, right, ok, back, menu: a key, then [Options.settle] ms; right*3 three times;
 *   right@0,60,120 shots 0, 60 and 120 ms after the key, and a strip of them
 * - shot or shot:name: a shot now
 * - wait:15s: the clock runs on, no key pressed
 * - frames:name@0,150,300: shots 0, 150 and 300 ms from now, and a strip of them
 * - settle:400: what each key lets pass from here on
 * A shot is captures/shots/<screen>-<name>-<mode>.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Robolectric installs Conscrypt as the screens' TLS provider, and the app's own Conscrypt for Android (Cast's keeper,
// apps/AdbTls.kt) comes first on the classpath, whose native library only Android has: every shot failed so
// (UnsatisfiedLinkError, no conscrypt_jni). The shots ask nothing over TLS: the JVM's own provider will do
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "es-rES-w960dp-h540dp-land-television-xhdpi")
abstract class ShotTest {
    @get:Rule(order = 0)
    val setup = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            // The compose rule's activity, which the app's manifest does not declare
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            SingletonImageLoader.setUnsafe(Pictures.loader(app))
            // The painted portraits' faces where the TV's detector would find them
            FaceFinder.standIn = Pictures::face
            // No atmosphere over Inicio unless a shot stands one in (AtmosphereShots): the weather's sky stays from an earlier test
            com.vesper.tv.ui.look.Atmosphere.forget()
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Plays [plan] on [screen] in each mode; [every] takes a shot at the start and after every key as well. */
    internal fun play(screen: Screen, plan: String, every: Boolean = false) {
        val look = mutableStateOf<Look?>(null)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val shown = look.value ?: return@setContent
            key(shown.theme) { Stage(shown, screen.place) { screen.content() } }
        }
        // Out of touch mode, as a TV always is: Robolectric's window starts in it, and there Compose lets no key
        // reach a card (clickable's focus is the system's: none while touching)
        val window = compose.activity.window.decorView
        window.requestFocusFromTouch()
        check(!window.isInTouchMode) { "The window is still in touch mode" }
        for (theme in Options.themes) {
            look.value = Look(theme)
            pass(OPEN_MS)
            settle()
            println("open ${screen.name}-${theme.name.lowercase()}: ${focus()} (${real()})")
            Run(screen.name, theme.name.lowercase(), every).play(plan)
            // Inicio's rows on show once it filled its own, by their kinds (its log line on the TV)
            ShadowLog.getLogsForTag(com.vesper.tv.Out.TAG).filter { "rows on show" in it.msg }.forEach { println("log ${it.msg}") }
            ShadowLog.clear()
        }
    }

    /**
     * Kotlin's background threads (Dispatchers.IO and Default: Ajustes reading the device, a page's files) work
     * on the PC's time, not the plan's, so a screen at rest waits for them, a frame at a time, up to 5 s of the
     * PC's, and then lets [AFTER_WORK_MS] of the plan's pass since one was last seen working (pass() looks every
     * frame), for what they bring to come in: Mis servicios' rows came after a key's 900 ms and were shot
     * halfway through their fade. With none of them running lately the clock stays where it is; a key's frames
     * (right@0,60) wait for nothing, so their times stay exact.
     */
    fun settle() {
        val from = System.nanoTime()
        val until = from + 5_000_000_000L
        var doing: String? = null
        while (System.nanoTime() < until) {
            val busy = busyWorker()
            if (busy != null) {
                // What it was doing, the app's own frame first: told when the wait was long
                val stack = busy.stackTrace
                doing = stack.firstOrNull { it.className.startsWith("com.vesper") }?.toString() ?: stack.firstOrNull()?.toString()
                Thread.sleep(5)
            } else if (compose.mainClock.currentTime >= lastBusy + AFTER_WORK_MS) {
                break
            }
            pass(FRAME_MS)
        }
        val waited = (System.nanoTime() - from) / 1_000_000
        if (waited > 1000) println("waited ${waited} ms for background work: $doing")
    }

    /** The plan's time when a background thread was last seen working. */
    private var lastBusy = -AFTER_WORK_MS

    /** A background thread of Kotlin's at work now, if any (only the threads, no stacks: pass() asks every frame). */
    private fun busyWorker(): Thread? {
        var group = Thread.currentThread().threadGroup
        while (group.parent != null) group = group.parent
        val threads = arrayOfNulls<Thread>(group.activeCount() + 16)
        val count = group.enumerate(threads, true)
        return (0 until count).firstNotNullOfOrNull { index ->
            threads[index]?.takeIf { it.name.startsWith("DefaultDispatcher-worker") && it.state == Thread.State.RUNNABLE }
        }
    }

    private val started = System.nanoTime()

    /** The PC's time since the test began: what each step costs here (the shots' clock is the plan's). */
    fun real(): String = "%.1f s".format((System.nanoTime() - started) / 1e9)

    /**
     * The clock on by [ms]: Compose's frames and Android's looper together, a frame at a time. Each frame first
     * tells Compose what changed outside a composition (a screen's state set by the plan or by an effect), as
     * Android's main thread does on a TV: after a test whose last frame left that notice pending, Compose's own
     * (GlobalSnapshotManager on Android's main dispatcher) heard nothing until a key, and the next screen drew
     * nothing for its first seconds.
     */
    fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(FRAME_MS, left)
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeBy(step)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            if (busyWorker() != null) lastBusy = compose.mainClock.currentTime
            left -= step
        }
    }

    /** Where the focus is: the words of the focused element, or of the first inside it that has some, and its box. */
    fun focus(): String {
        val node = runCatching {
            compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        }.getOrDefault(emptyList()).lastOrNull() ?: return "nothing"
        val words = generateSequence(listOf(node)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }
            .flatten().firstNotNullOfOrNull(::words)
        val box = node.boundsInRoot
        return "${words ?: "(no words)"} at ${box.left.toInt()},${box.top.toInt()} ${box.width.toInt()}x${box.height.toInt()}"
    }

    private fun words(node: SemanticsNode): String? =
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
            ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
            ?: node.config.getOrNull(SemanticsProperties.EditableText)?.text

    /**
     * A key pressed and let go, as the remote sends it, through the activity as Android delivers it; false when
     * nothing took it.
     */
    fun press(code: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val taken = compose.activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0)) || navigate(code)
        compose.activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
        return taken
    }

    /**
     * OK held as the remote holds it (a card's menu): pressed, repeated every [REPEAT_EVERY_MS] from Android's
     * long-press time (the first repeat flagged long, as Android flags it) and let go after [HOLD_MS], the clock
     * running meanwhile; false when nothing took the press.
     */
    fun hold(code: Int = KeyEvent.KEYCODE_DPAD_CENTER): Boolean {
        val down = SystemClock.uptimeMillis()
        val taken = compose.activity.dispatchKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0))
        var held = 0L
        var repeats = 0
        while (held < HOLD_MS) {
            pass(FRAME_MS)
            held += FRAME_MS
            if (held >= REPEAT_AFTER_MS + repeats * REPEAT_EVERY_MS) {
                repeats++
                val flags = if (repeats == 1) KeyEvent.FLAG_LONG_PRESS else 0
                compose.activity.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, repeats,
                    0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags))
            }
        }
        compose.activity.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
        return taken
    }

    /** What Android's window does with an arrow the app left (ViewRootImpl's performFocusNavigation). */
    private fun navigate(code: Int): Boolean {
        val direction = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return false
        }
        val root = compose.activity.window.decorView as ViewGroup
        val focused = root.findFocus() ?: return false
        val next = focused.focusSearch(direction)
        if (next != null && next !== focused) {
            val rect = Rect()
            focused.getFocusedRect(rect)
            root.offsetDescendantRectToMyCoords(focused, rect)
            root.offsetRectIntoDescendantCoords(next, rect)
            if (next.requestFocus(direction, rect)) return true
        }
        return root.dispatchUnhandledMove(focused, direction)
    }

    private inner class Run(val screen: String, val mode: String, val every: Boolean) {
        var presses = 0
        var last = "start"
        var settle = Options.settle

        fun play(plan: String) {
            if (every) settled("00-start")
            plan.split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach(::step)
        }

        private fun step(token: String) {
            val word = token.lowercase().takeWhile { it.isLetter() }
            val argument = token.substringAfter(':', "").substringBefore('@')
            val offsets = token.substringAfter('@', "").split(',').filter { it.isNotEmpty() }.map(::duration).sorted()
            when (word) {
                "shot" -> settled(argument.ifEmpty { "%02d-%s".format(presses, last) })
                "wait" -> pass(duration(argument))
                "settle" -> settle = duration(argument)
                "frames" -> frames(argument.ifEmpty { "%02d-frames".format(presses) }, offsets)
                "hold" -> {
                    val taken = hold()
                    presses++
                    last = word
                    val label = "%02d-hold".format(presses)
                    pass(settle)
                    if (every) settled(label)
                    println("focus $screen-$label-$mode: ${focus()}${if (taken) "" else " (the key went nowhere)"} (${real()})")
                }
                in KEYS -> {
                    val times = token.substringAfter('*', "1").substringBefore('@').toInt()
                    repeat(times) { time ->
                        val taken = press(KEYS.getValue(word))
                        presses++
                        last = word
                        val label = "%02d-%s".format(presses, word)
                        if (offsets.isNotEmpty() && time == times - 1) {
                            frames(label, offsets)
                            pass(settle - offsets.last())
                        } else {
                            pass(settle)
                            if (every) settled(label)
                        }
                        println("focus $screen-$label-$mode: ${focus()}${if (taken) "" else " (the key went nowhere)"} (${real()})")
                    }
                }
                else -> error("Unknown step \"$token\": keys ${KEYS.keys.joinToString()}, hold, shot, wait, frames, settle")
            }
        }

        /** A shot of a screen at rest: what its background work brings is in it. */
        fun settled(label: String): File {
            settle()
            return capture(label)
        }

        fun capture(label: String): File {
            shadowOf(Looper.getMainLooper()).idle()
            val file = File(Options.dir, "$screen-$label-$mode.png")
            @OptIn(ExperimentalRoborazziApi::class)
            captureScreenRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
            println("shot ${file.name} (${real()})")
            return file
        }

        /** Shots at [offsets] ms from now, and the strip that puts them side by side. */
        private fun frames(label: String, offsets: List<Long>) {
            var at = 0L
            val shots = offsets.map { offset ->
                pass(offset - at)
                at = offset
                capture("$label-${offset}ms")
            }
            strip(File(Options.dir, "$screen-$label-strip-$mode.png"), shots, offsets)
        }
    }

    companion object {
        const val FRAME_MS = 16L
        /** What a screen gets to compose, paint its pictures and take its focus before the plan starts. */
        const val OPEN_MS = 1500L
        /** OK held: let go after this, past Android's long-press time (400 ms), its repeats every 50 ms from there. */
        const val HOLD_MS = 700L
        const val REPEAT_AFTER_MS = 400L
        const val REPEAT_EVERY_MS = 50L
        /** What background work's results get before a shot: their fades and moves (Mis servicios' rows: 200 ms). */
        const val AFTER_WORK_MS = 600L
        val KEYS = mapOf("up" to KeyEvent.KEYCODE_DPAD_UP, "down" to KeyEvent.KEYCODE_DPAD_DOWN,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT, "right" to KeyEvent.KEYCODE_DPAD_RIGHT, "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
            "back" to KeyEvent.KEYCODE_BACK, "menu" to KeyEvent.KEYCODE_MENU)

        /** Frames a quarter of their size, four to a line, each with its time under it. */
        fun strip(file: File, shots: List<File>, offsets: List<Long>) {
            val w = 480
            val h = 270
            val label = 34
            val gap = 8
            val columns = minOf(4, shots.size)
            val lines = (shots.size + columns - 1) / columns
            val out = Bitmap.createBitmap(columns * w + (columns - 1) * gap, lines * (h + label), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(0xFF202226.toInt())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = 0xFFE8EAED.toInt()
                textSize = 22f
            }
            shots.forEachIndexed { index, shot ->
                val x = (index % columns) * (w + gap)
                val y = (index / columns) * (h + label)
                BitmapFactory.decodeFile(shot.path)?.let { canvas.drawBitmap(it, null, Rect(x, y, x + w, y + h), paint) }
                canvas.drawText("${offsets[index]} ms", x + 8f, y + h + 25f, paint)
            }
            file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("strip ${file.name}")
        }
    }
}
