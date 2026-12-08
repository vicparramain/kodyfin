package com.vesper.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import com.vesper.tv.jellyfin.Server
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Live TV's streams in one player, a library channel's files among them (live/Library.kt): Jellyfin's token rides only on
 * the requests to the configured server, added to each as it is made, so another channel's host never sees it, even one
 * tuned right after (a header set for the whole player would have gone to the broadcaster's next request too).
 */
@OptIn(UnstableApi::class)
internal object LibraryStreams {
    fun withJellyfin(upstream: DataSource.Factory, server: () -> Server?): DataSource.Factory =
        ResolvingDataSource.Factory(upstream) { spec ->
            val jellyfin = server()
            if (jellyfin != null && sameServer(spec.uri.toString(), jellyfin.config.server)) {
                spec.withAdditionalHeaders(mapOf("Authorization" to jellyfin.authorization))
            } else spec
        }

    /** Whether [url] is on the server at [address]: the same scheme, host and port, under its path. */
    fun sameServer(url: String, address: String): Boolean {
        val asked = url.toHttpUrlOrNull() ?: return false
        val home = address.toHttpUrlOrNull() ?: return false
        return asked.scheme == home.scheme && asked.host.equals(home.host, ignoreCase = true) && asked.port == home.port &&
            asked.encodedPath.startsWith(home.encodedPath.trimEnd('/'))
    }
}
