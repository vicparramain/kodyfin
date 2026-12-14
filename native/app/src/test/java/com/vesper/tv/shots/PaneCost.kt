package com.vesper.tv.shots

import android.view.KeyEvent
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Theme
import org.junit.Test

/**
 * What composing costs, piece by piece (python native/tools/shots.py --cost <screen> --keys "..."): the keys are
 * played [ROUNDS] times, the first ones to warm the JVM, and Compose's own trace marks (every composable's start and
 * end) are timed frame by frame for [FRAMES] frames after each key: the key's own frame, the worst one (a stop on the TV)
 * and all of it. The PC's times are not the TV's (about a 33rd of them for Ajustes' panes), but what costs most here is
 * what costs most there.
 */
@OptIn(InternalComposeTracingApi::class)
class PaneCost : ShotTest() {
    private class Stat {
        var calls = 0
        var inclusive = 0L
        var exclusive = 0L
    }

    private class Tracer : CompositionTracer {
        var on = false
        val stats = HashMap<String, Stat>()
        private val names = ArrayList<String>()
        private val starts = LongArray(8192)
        private val inner = LongArray(8192)
        private var depth = 0
        var total = 0L

        override fun isTraceInProgress() = on

        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            if (depth >= starts.size) return
            names.add(info)
            starts[depth] = System.nanoTime()
            inner[depth] = 0
            depth++
        }

        override fun traceEventEnd() {
            if (depth == 0) return
            depth--
            val took = System.nanoTime() - starts[depth]
            val name = names.removeAt(names.size - 1)
            val stat = stats.getOrPut(name) { Stat() }
            stat.calls++
            stat.inclusive += took
            stat.exclusive += took - inner[depth]
            if (depth > 0) inner[depth - 1] += took else total += took
        }
    }

    @Test
    fun cost() {
        val screen = Screens.named(System.getProperty("vesper.shots.screen") ?: "ajustes")
        val keys = (System.getProperty("vesper.shots.keys") ?: "down*12 up*12").split(' ').filter { it.isNotBlank() }
            .flatMap { token ->
                val (name, times) = token.split('*').let { it[0] to (it.getOrNull(1)?.toInt() ?: 1) }
                List(times) { name }
            }
        val tracer = Tracer()
        Composer.setTracer(tracer)
        val look = mutableStateOf<Look?>(null)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val shown = look.value ?: return@setContent
            key(shown.theme) { Stage(shown, screen.place) { screen.content() } }
        }
        compose.activity.window.decorView.requestFocusFromTouch()
        look.value = Look(Theme.MONO)
        pass(1500)
        settle()
        val perKey = LinkedHashMap<String, MutableList<LongArray>>()
        for (round in 0 until ROUNDS) {
            val measured = round >= WARM
            if (round == WARM) tracer.stats.clear()
            for (name in keys) {
                val code = when (name) {
                    "up" -> KeyEvent.KEYCODE_DPAD_UP
                    "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                    "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                    "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                    "back" -> KeyEvent.KEYCODE_BACK
                    else -> error("No key $name")
                }
                tracer.total = 0
                tracer.on = measured
                press(code)
                // Frame by frame: what the key's own frame composed, the most any frame did, and all of it
                var first = -1L
                var worst = 0L
                var all = 0L
                repeat(FRAMES) {
                    pass(16)
                    val took = tracer.total
                    tracer.total = 0
                    if (first < 0) first = took
                    worst = maxOf(worst, took)
                    all += took
                }
                tracer.on = false
                val at = focus().substringBefore(" at ")
                if (measured) perKey.getOrPut("$name -> $at") { mutableListOf() }.add(longArrayOf(first, worst, all))
            }
        }
        Composer.setTracer(null)
        val rounds = ROUNDS - WARM
        println("cost: composition after each key, ms (median of $rounds rounds): its own frame, the worst frame, all of it")
        for ((step, times) in perKey) {
            fun median(index: Int) = times.map { it[index] }.sorted()[times.size / 2] / 1e6
            println("cost %7.2f %7.2f %7.2f  %s".format(median(0), median(1), median(2), step))
        }
        val presses = keys.size * rounds
        println("cost: by composable, per key, ms: exclusive (own work, its modifiers and layouts) / inclusive / calls")
        tracer.stats.entries.sortedByDescending { it.value.exclusive }.take(TOP).forEach { (name, s) ->
            println("cost %7.3f %7.3f %6.1f  %s".format(s.exclusive / 1e6 / presses, s.inclusive / 1e6 / presses,
                s.calls.toDouble() / presses, name))
        }
    }

    private companion object {
        const val ROUNDS = 6
        const val WARM = 2
        const val TOP = 60
        /** The frames watched after each key: its moves, and a pane composed ahead. */
        const val FRAMES = 40
    }
}
