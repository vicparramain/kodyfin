package com.vesper.tv

import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.vesper.tv.bench.Autopilot
import com.vesper.tv.bench.FrameRecorder
import com.vesper.tv.bench.Plan
import com.vesper.tv.player.PlayerArgs
import com.vesper.tv.player.PlayerScreen
import com.vesper.tv.player.Playback
import com.vesper.tv.ui.GlassScreen
import com.vesper.tv.ui.InicioScreen
import com.vesper.tv.ui.VesperTheme
import com.vesper.tv.ui.look.Board
import org.json.JSONObject

/** What the activity shows, from its intent: Inicio, a glass bench or a player run. */
sealed interface Route {
    val name: String

    data object Inicio : Route {
        override val name = "inicio"
    }

    data class Glass(val variant: String) : Route {
        override val name get() = "glass/$variant"
    }

    data class Player(val args: PlayerArgs) : Route {
        override val name get() = "player/${args.case}"
    }

    companion object {
        fun of(intent: Intent?): Route = when (intent?.getStringExtra("screen")) {
            "glass" -> Glass(intent.getStringExtra("variant") ?: "plain")
            "player", "video", "live" -> Player(PlayerArgs.from(intent))
            else -> Inicio
        }
    }
}

/**
 * Vesper's one activity in the spike. tools/tvspike.py opens it with extras (screen, variant, item,
 * case...), waits for its VESPER_READY line, then runs a bench through DevProvider ("run"), which this
 * activity answers as the screen on show ([BenchHost]).
 */
class MainActivity : ComponentActivity(), BenchHost {
    private var route by mutableStateOf<Route>(Route.Inicio)
    /** One more for every start that names a screen: the screen is made anew even when it is the same one,
     *  so it loads and says ready again (a bench's start while Inicio showed waited for nothing). */
    private var opening by mutableIntStateOf(0)
    private var openedAsHome = false
    private lateinit var recorder: FrameRecorder
    private val autopilot by lazy { Autopilot(this) }
    private val focusStart = FocusRequester()
    private val handler = Handler(Looper.getMainLooper())
    private var playback: Playback? = null
    private var rows = 5
    private val notes = JSONObject()
    private var benchStarted = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recorder = FrameRecorder(window)
        take(intent)
        setContent {
            VesperTheme {
                key(opening) {
                when (val shown = route) {
                    Route.Inicio -> {
                        // As Android's home, Back stays on Inicio; opened from the apps list it leaves
                        BackHandler(enabled = openedAsHome) {}
                        Board {
                            InicioScreen(focusStart, onPlay = { id, start -> route = Route.Player(PlayerArgs.play(id, start)) },
                                onReady = { Out.ready("inicio") })
                        }
                    }
                    is Route.Glass -> GlassScreen(shown.variant, focusStart,
                        onNote = { key, value -> notes.put(key, value) }, onReady = { Out.ready(it) })
                    is Route.Player -> PlayerScreen(this, shown.args, focusStart,
                        onPlayback = { playback = it },
                        onBack = { route = Route.Inicio },
                        onReady = { Out.ready(it) })
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        openedAsHome = intent?.hasCategory(Intent.CATEGORY_HOME) == true
        autopilot.cancel()
        notes.keys().asSequence().toList().forEach { notes.remove(it) }
        Tuning.take(intent?.getStringExtra("off"))
        route = Route.of(intent)
        if (intent?.hasExtra("screen") == true) opening++
        intent?.getIntExtra("rows", 0)?.takeIf { it > 0 }?.let { rows = it }
        Out.i("screen: ${route.name}${if (openedAsHome) " (home)" else ""}" +
            if (Tuning.off.isEmpty()) "" else " without ${Tuning.off.sorted().joinToString(",")}")
    }

    override fun onResume() {
        super.onResume()
        VesperApp.of(this).bench.host = this
    }

    override fun onPause() {
        val bench = VesperApp.of(this).bench
        if (bench.host === this) bench.host = null
        super.onPause()
    }

    override fun onDestroy() {
        autopilot.cancel()
        recorder.release()
        super.onDestroy()
    }

    private fun vsyncNs(): Long = (1e9 / (display?.refreshRate ?: 60f)).toLong()

    /** "walk:<plan>:<ms>:<tap|hold>": the walk from the screen's first focusable item, frames recorded. */
    override fun run(plan: String): Boolean {
        if (autopilot.running) return false
        val parsed = Plan.parse(plan, rows) ?: return false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { focusStart.requestFocus() }
        handler.postDelayed({
            val video = playback?.player?.videoDecoderCounters?.also { it.ensureUpdated() }
            val renderedBefore = video?.renderedOutputBufferCount ?: 0
            val droppedBefore = video?.droppedBufferCount ?: 0
            recorder.start()
            benchStarted = System.currentTimeMillis()
            Out.i("bench: ${route.name} $plan started")
            autopilot.run(parsed) { keys, ms ->
                val frames = recorder.stop(vsyncNs())
                val result = JSONObject()
                    .put("screen", route.name).put("plan", parsed.name).put("interval_ms", parsed.intervalMs)
                    .put("hold", parsed.hold).put("keys", keys).put("ms", ms)
                    .put("frames", frames.toJson())
                    .put("refresh_hz", (display?.refreshRate ?: 0f).toDouble())
                    .put("pss_kb", Debug.getPss())
                    .put("notes", JSONObject(notes.toString()))
                playback?.player?.videoDecoderCounters?.let { counters ->
                    counters.ensureUpdated()
                    result.put("video", JSONObject()
                        .put("rendered", counters.renderedOutputBufferCount - renderedBefore)
                        .put("dropped", counters.droppedBufferCount - droppedBefore))
                }
                Out.result(this, "bench", result)
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }, 700)
        return true
    }

    /** A manual window: the user walks with the real remote between "start" and "stop". */
    override fun mark(action: String): String = when (action) {
        "start" -> {
            recorder.start()
            benchStarted = System.currentTimeMillis()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            "recording"
        }
        "stop" -> {
            val frames = recorder.stop(vsyncNs())
            val result = JSONObject().put("screen", route.name).put("plan", "remote")
                .put("ms", System.currentTimeMillis() - benchStarted).put("frames", frames.toJson())
                .put("refresh_hz", (display?.refreshRate ?: 0f).toDouble()).put("pss_kb", Debug.getPss())
            Out.result(this, "bench", result)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            "frames ${frames.count}"
        }
        else -> "unknown"
    }
}
