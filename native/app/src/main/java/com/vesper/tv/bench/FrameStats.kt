package com.vesper.tv.bench

import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import org.json.JSONObject
import kotlin.math.ceil

/** One frame as HWUI timed it (FrameMetrics), in nanoseconds. */
class FrameSample(
    val intendedVsync: Long,
    val total: Long,
    val deadline: Long,
    val ui: Long,
    val renderThread: Long,
    val gpu: Long,
)

/**
 * A run's frames, summed up the way tools/tvspike.py prints them. Pure: the unit tests feed it
 * made-up frames.
 */
class FrameSummary(frames: List<FrameSample>, private val vsyncNs: Long) {
    val count = frames.size
    private val totals = frames.map { it.total }.sorted()
    private val ui = frames.map { it.ui }.sorted()
    private val gpu = frames.map { it.gpu }.filter { it > 0 }.sorted()
    val janky = frames.count { it.deadline > 0 && it.total > it.deadline }
    val spanMs: Double = if (frames.size < 2) 0.0 else (frames.last().intendedVsync - frames.first().intendedVsync) / 1e6

    /** Frames that started more than 1.5 periods after the one before: missed vsyncs while moving. */
    val gaps: List<Double> = frames.zipWithNext { a, b -> (b.intendedVsync - a.intendedVsync) / 1e6 }
        .filter { vsyncNs > 0 && it > 1.5 * vsyncNs / 1e6 }

    fun over(ms: Double) = totals.count { it / 1e6 > ms }

    fun toJson(): JSONObject = JSONObject()
        .put("frames", count)
        .put("span_ms", round(spanMs))
        .put("fps", if (spanMs > 0) round(count * 1000.0 / spanMs) else 0.0)
        .put("vsync_ms", round(vsyncNs / 1e6))
        .put("total_p50", ms(percentile(totals, 50.0)))
        .put("total_p90", ms(percentile(totals, 90.0)))
        .put("total_p95", ms(percentile(totals, 95.0)))
        .put("total_p99", ms(percentile(totals, 99.0)))
        .put("total_max", ms(totals.lastOrNull() ?: 0))
        .put("ui_p50", ms(percentile(ui, 50.0)))
        .put("ui_p95", ms(percentile(ui, 95.0)))
        .put("gpu_p50", ms(percentile(gpu, 50.0)))
        .put("gpu_p95", ms(percentile(gpu, 95.0)))
        .put("janky", janky)
        .put("janky_pct", if (count > 0) round(100.0 * janky / count) else 0.0)
        .put("over_16", over(16.7))
        .put("over_25", over(25.0))
        .put("over_33", over(33.4))
        .put("over_50", over(50.0))
        .put("gaps", gaps.size)
        .put("gaps_over_50", gaps.count { it > 50.0 })
        .put("gap_max", round(gaps.maxOrNull() ?: 0.0))

    companion object {
        /** Nearest-rank percentile of sorted values (0 when empty). */
        fun percentile(sorted: List<Long>, p: Double): Long {
            if (sorted.isEmpty()) return 0
            val rank = ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }

        private fun ms(ns: Long) = round(ns / 1e6)
        private fun round(value: Double) = Math.round(value * 100.0) / 100.0
    }
}

/**
 * Every frame of the window while it records, from FrameMetrics (HWUI's own timings: what the UI
 * thread, the render thread and the GPU took, and the frame's deadline). Listened on a thread of its
 * own, so recording costs the UI thread nothing.
 */
class FrameRecorder(private val window: Window) {
    private val thread = HandlerThread("vesper-frames").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Any()
    private val frames = ArrayList<FrameSample>(4096)
    private var listening = false

    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
        val ui = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + metrics.getMetric(FrameMetrics.ANIMATION_DURATION) +
            metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + metrics.getMetric(FrameMetrics.DRAW_DURATION)
        val render = metrics.getMetric(FrameMetrics.SYNC_DURATION) + metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
            metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
        val sample = FrameSample(
            intendedVsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
            total = metrics.getMetric(FrameMetrics.TOTAL_DURATION),
            deadline = metrics.getMetric(FrameMetrics.DEADLINE),
            ui = ui,
            renderThread = render,
            gpu = metrics.getMetric(FrameMetrics.GPU_DURATION),
        )
        synchronized(lock) { frames.add(sample) }
    }

    fun start() {
        synchronized(lock) { frames.clear() }
        if (!listening) {
            window.addOnFrameMetricsAvailableListener(listener, handler)
            listening = true
        }
    }

    fun stop(vsyncNs: Long): FrameSummary {
        if (listening) {
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            listening = false
        }
        val copy = synchronized(lock) { ArrayList(frames) }
        return FrameSummary(copy, vsyncNs)
    }

    fun release() {
        if (listening) runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
        thread.quitSafely()
    }
}
