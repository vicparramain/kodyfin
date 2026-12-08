package com.vesper.tv.jellyfin

import com.vesper.tv.player.PlayReport
import com.vesper.tv.player.ReportKind
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackOrder
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.RepeatMode

/**
 * The bodies of Vesper's playback reports, as the SDK sends them (its serializer leaves nulls out, and the server's
 * schemas take no other field: native/tools/check_routes.py checks each name against its document). Vesper plays the
 * file as it is (GET /Videos/{itemId}/stream with static=true: no remux, no transcode), so it says DirectPlay. It can
 * always seek, never mutes, repeats nothing and plays in order.
 */
object PlayState {
    /**
     * One report through the SDK's playstate calls (POST /Sessions/Playing, /Sessions/Playing/Progress,
     * /Sessions/Playing/Stopped), the writes the Guard lets reach the server. Throws when the server does not take it.
     */
    suspend fun send(api: ApiClient, report: PlayReport) {
        val sessions = api.sessionApi
        when (report.kind) {
            ReportKind.START -> sessions.reportPlaybackStart(start(report))
            ReportKind.PROGRESS -> sessions.reportPlaybackProgress(progress(report))
            ReportKind.STOPPED -> sessions.reportPlaybackStopped(stopped(report))
        }
    }

    fun start(report: PlayReport) = PlaybackStartInfo(
        canSeek = true,
        itemId = report.itemId,
        mediaSourceId = report.mediaSourceId,
        audioStreamIndex = report.audioStreamIndex,
        subtitleStreamIndex = report.subtitleStreamIndex,
        isPaused = report.paused,
        isMuted = false,
        positionTicks = report.positionTicks,
        playMethod = PlayMethod.DIRECT_PLAY,
        playSessionId = report.playSessionId,
        repeatMode = RepeatMode.REPEAT_NONE,
        playbackOrder = PlaybackOrder.DEFAULT,
    )

    fun progress(report: PlayReport) = PlaybackProgressInfo(
        canSeek = true,
        itemId = report.itemId,
        mediaSourceId = report.mediaSourceId,
        audioStreamIndex = report.audioStreamIndex,
        subtitleStreamIndex = report.subtitleStreamIndex,
        isPaused = report.paused,
        isMuted = false,
        positionTicks = report.positionTicks,
        playMethod = PlayMethod.DIRECT_PLAY,
        playSessionId = report.playSessionId,
        repeatMode = RepeatMode.REPEAT_NONE,
        playbackOrder = PlaybackOrder.DEFAULT,
    )

    /** Always with its position: a Stopped report without one has Jellyfin count the title as played to its end. */
    fun stopped(report: PlayReport) = PlaybackStopInfo(
        itemId = report.itemId,
        mediaSourceId = report.mediaSourceId,
        positionTicks = report.positionTicks,
        playSessionId = report.playSessionId,
        failed = report.failed,
    )
}
