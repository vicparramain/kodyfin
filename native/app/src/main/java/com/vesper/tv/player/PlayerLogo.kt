package com.vesper.tv.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import com.vesper.tv.ui.look.LogoTone
import com.vesper.tv.jellyfin.Server
import com.vesper.tv.ui.look.PlayerStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a title's logo shows as over the player's dark layers. */
enum class LogoShown { PICTURE, NAME, WAIT }

/**
 * Which clear logos are dark (the screensaver's rule, [LogoTone]): a black logo all but vanished on the
 * player's dark layers (the TV, 8 December 2026). Each picture is read once and its verdict kept for the
 * app's life, the newest [KEEP], so a logo seen before shows at once.
 */
object LogoVerdicts {
    const val KEEP = 64

    private val known = object : LinkedHashMap<String, Boolean>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > KEEP
    }

    /** Whether [url]'s picture is dark; null while it has not been read. */
    @Synchronized
    fun verdict(url: String): Boolean? = known[url]

    @Synchronized
    fun note(url: String, dark: Boolean) {
        known[url] = dark
    }

    /**
     * A logo shows only once it is known not to be dark, so a dark one never flashes first; no logo, or a
     * dark one, is the title's name.
     */
    fun shown(url: String?, dark: Boolean?): LogoShown = when {
        url == null || dark == true -> LogoShown.NAME
        dark == null -> LogoShown.WAIT
        else -> LogoShown.PICTURE
    }
}

/**
 * Reads whether [url]'s logo is dark, off the main thread: decoded in software (its pixels can be read) at
 * the size the player draws it, so the picture the player then asks for is the one decoded here. Null when
 * it cannot be loaded.
 */
suspend fun readLogoTone(context: PlatformContext, url: String): Boolean? = withContext(Dispatchers.Default) {
    LogoVerdicts.verdict(url)?.let { return@withContext it }
    val result = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url)
        .size(Server.LOGO_W, Server.LOGO_H).scale(Scale.FIT).allowHardware(false).build())
    val bitmap = (result as? SuccessResult)?.image?.toBitmap() ?: return@withContext null
    val dark = runCatching {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        LogoTone.dark(pixels)
    }.getOrDefault(false)
    LogoVerdicts.note(url, dark)
    dark
}

/**
 * A title's clear logo over the player, kept whole from the left within [width]x[height] (in its middle when
 * [centered]); its name, in [nameWidth], where it has none or a dark one ([LogoVerdicts]). Nothing shows while the
 * logo is read. The controls, the Info panel, the pause screen, Ponme al día, the end panel and the wait's cover draw it.
 */
@Composable
internal fun PlayerLogo(logo: String?, name: String, width: Int, height: Int, modifier: Modifier = Modifier,
                        nameWidth: Int = 1100, centered: Boolean = false) {
    val context = LocalPlatformContext.current
    var shown by remember(logo) { mutableStateOf(LogoVerdicts.shown(logo, logo?.let { LogoVerdicts.verdict(it) })) }
    LaunchedEffect(logo) {
        if (shown != LogoShown.WAIT || logo == null) return@LaunchedEffect
        shown = readLogoTone(context, logo)?.let { LogoVerdicts.shown(logo, it) } ?: LogoShown.NAME
    }
    val alignment = if (centered) Alignment.Center else Alignment.CenterStart
    when (shown) {
        LogoShown.NAME -> Box(modifier.height(height.dp), contentAlignment = alignment) {
            BasicText(name, style = if (centered) PlayerStyles.name.copy(textAlign = TextAlign.Center) else PlayerStyles.name,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(nameWidth.dp))
        }
        LogoShown.WAIT -> Box(modifier.width(width.dp).height(height.dp))
        LogoShown.PICTURE -> {
            val request = remember(logo) {
                ImageRequest.Builder(context).data(logo).size(Server.LOGO_W, Server.LOGO_H).scale(Scale.FIT).build()
            }
            AsyncImage(model = request, contentDescription = name, contentScale = ContentScale.Fit,
                alignment = alignment, modifier = modifier.width(width.dp).height(height.dp))
        }
    }
}
