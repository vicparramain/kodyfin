package com.vesper.tv.youtube

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import okhttp3.OkHttpClient

/** A YouTube video's chosen streams as one Media3 source: its picture and its sound merged, or the sound alone. */
@UnstableApi
object YouTubeMedia {
    fun source(http: OkHttpClient, chosen: Chosen, tag: String? = null): MediaSource {
        val factory = ProgressiveMediaSource.Factory(GoogleVideoSource.Factory(http))
        val audio = factory.createMediaSource(MediaItem.Builder().setUri(chosen.audio.url).setMediaId(tag ?: "").build())
        val video = chosen.video ?: return audio
        return MergingMediaSource(factory.createMediaSource(MediaItem.Builder().setUri(video.url).setMediaId(tag ?: "").build()), audio)
    }
}
