package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.apps.AppCatalog
import com.vesper.tv.apps.InstalledApp
import com.vesper.tv.services.MyServices
import com.vesper.tv.services.ProviderLogos
import com.vesper.tv.services.Service
import com.vesper.tv.services.Services
import com.vesper.tv.tmdb.Tmdb
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.BOARD_WIDTH
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.rememberKeepRoom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Mis servicios' rows (docs/redesign: Ajustes, .svc): 560 wide in two columns 40 apart, 84 tall, 12 apart. */
private const val SERVICE_W = 560
private const val SERVICE_H = 84
private const val SERVICE_GAP = 12
private const val COLUMN_GAP = 40
/** Six rows show at once (the board's twelve); more move up under the focus. */
private const val ROWS_SHOWN = 6
/** Room for a focused row's growth (1.03) at the top and bottom of the list. */
private const val GROWTH = 8
/** An app installed this recently is "nueva". */
private const val NEW_FOR_MS = 7 * 86_400_000L
/** A service's logo, square (docs/redesign: .svc img). */
private const val LOGO = 48

/**
 * What Mis servicios shows, read off the main thread: the TV's apps, the services in their order, the logos kept and their
 * pictures, by the logo's path, and the app's own icon for a service TMDb lists no provider of (Mediaset Infinity), by its key.
 */
private class ServicesData(val installed: Map<String, InstalledApp>, val order: List<Service>, val logos: Map<Int, String>,
                           val pictures: Map<String, ImageBitmap>, val icons: Map<String, ImageBitmap> = emptyMap())

/**
 * What Mis servicios read last, its logos' pictures with it: Ajustes reads it as it opens ([prefetchServices]) and shows the
 * section only once it is there, so its rows and logos come in the first frame, however often the focus passes it, in an
 * order that holds for the visit (the TV, 8 December 2026: «Mis servicios se sigue cargando mal, como un trozo de pantalla
 * hasta que está el resto»: the heading came at once, the rows after reading the TV's apps and their own fade, and each
 * logo as it loaded).
 */
private object ServicesKept {
    var data by mutableStateOf<ServicesData?>(null)
}

/** Reads the TV's apps, the logos kept and their pictures: the services with their app on the TV first. */
private suspend fun readServices(context: Context): ServicesData = withContext(Dispatchers.IO) {
    val installed = AppCatalog.installed(context)
    val labels = installed.mapValues { it.value.label }
    val onTv = Services.ALL.filter { Services.packageOnTv(it, labels) != null }
    val logos = ProviderLogos.kept(context)
    val icons = Services.ALL.filter { it.providers.isEmpty() }.mapNotNull { service ->
        Services.packageOnTv(service, labels)?.let { AppCatalog.icon(context, it, ICON_PX) }?.let { service.key to it }
    }.toMap()
    ServicesData(installed, onTv + (Services.ALL - onTv.toSet()), logos, logoPictures(context, logos), icons)
}

/** An app's icon as a service's mark: 48 board pixels, twice that for a 4K picture. */
private const val ICON_PX = 96

/** The services' logos as pictures, from Coil's caches (TMDb's the first time), all asked at once. */
private suspend fun logoPictures(context: Context, logos: Map<Int, String>): Map<String, ImageBitmap> = coroutineScope {
    val loader = SingletonImageLoader.get(context)
    // Twice the size they are drawn at on the TV's 1080p, so the focused row's growth keeps them sharp
    val side = (2 * LOGO * context.resources.displayMetrics.widthPixels / BOARD_WIDTH).roundToInt()
    Services.ALL.mapNotNull { Services.logoOf(it, logos) }.distinct().map { path ->
        async {
            val request = ImageRequest.Builder(context).data(Services.logoUrl(path)).size(side).build()
            (loader.execute(request) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()?.let { path to it }
        }
    }.awaitAll().filterNotNull().toMap()
}

/**
 * Mis servicios read ahead, as Ajustes opens: the TV's apps and the logos' pictures; then TMDb's logos, asked again only once
 * those kept are a month old, their pictures read before they show.
 */
internal suspend fun prefetchServices(context: Context) {
    ServicesKept.data = readServices(context)
    val app = VesperApp.of(context)
    val tmdb = app.server()?.config?.tmdbKey?.let { Tmdb(app.http, it) }
    val logos = ProviderLogos.fresh(context, tmdb)
    val kept = ServicesKept.data ?: return
    if (kept.logos != logos) ServicesKept.data = ServicesData(kept.installed, kept.order, logos, logoPictures(context, logos),
        kept.icons)
}

/** Whether Mis servicios has what it shows: Ajustes shows the section only then, whole. */
internal fun servicesReady(): Boolean = ServicesKept.data != null

/**
 * Mis servicios (docs/redesign: Ajustes): every service Vesper knows with TMDb's logo, whether its app is on
 * the TV and its switch, on by itself while its app is there; Mostrar alquiler y compra; JustWatch credited.
 * OK flips a switch, and the device keeps it ([MyServices]). The services with their app on the TV come
 * first, the order fixed for the visit so nothing moves under the focus. [first] takes the focus as the
 * section is entered; Left from the first column, and Back, go to [section].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ServicesPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    val my = remember { MyServices(context) }
    // Read as Ajustes opened ([prefetchServices]): Ajustes shows the section once it is there
    val shown = ServicesKept.data ?: return
    // The switches as the device keeps them, read as the section shows (a switch flipped last time stays flipped)
    var choices by remember { mutableStateOf(my.choices()) }
    var rentals by remember { mutableStateOf(my.rentals) }
    val labels = remember(shown.installed) { shown.installed.mapValues { it.value.label } }
    val now = remember { System.currentTimeMillis() }

    Box(Modifier
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup()) {
        val listHeight = ROWS_SHOWN * SERVICE_H + (ROWS_SHOWN - 1) * SERVICE_GAP
        // The focused row keeps its growth's room from the list's edges as it scrolls
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(GROWTH.dp)) {
            Column(Modifier
                .offset(640.dp, (244 - GROWTH).dp)
                .width((2 * SERVICE_W + COLUMN_GAP).dp)
                .height((listHeight + 2 * GROWTH).dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = GROWTH.dp),
                verticalArrangement = Arrangement.spacedBy(SERVICE_GAP.dp)) {
                shown.order.chunked(2).forEachIndexed { line, pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP.dp)) {
                        pair.forEachIndexed { column, service ->
                            val pkg = Services.packageOnTv(service, labels)
                            val app = pkg?.let { shown.installed[it] }
                            val on = choices[service.key] ?: (pkg != null)
                            val modifier = Modifier
                                .then(if (line == 0 && column == 0) Modifier.focusRequester(first) else Modifier)
                                .focusProperties {
                                    if (column == 0) left = section
                                    // Up from the first line would find the sections
                                    if (line == 0) up = FocusRequester.Cancel
                                }
                            ServiceRow(service, Services.logoOf(service, shown.logos)?.let { shown.pictures[it] },
                                shown.icons[service.key], on, app,
                                fresh = app != null && now - app.installedAt in 0 until NEW_FOR_MS, modifier) {
                                my.choose(service.key, !on)
                                choices = choices + (service.key to !on)
                            }
                        }
                    }
                }
            }
        }
        RentalsRow(rentals, Modifier.offset(640.dp, 828.dp).focusProperties {
            left = section
            down = FocusRequester.Cancel
        }) {
            rentals = !rentals
            my.rentals = rentals
        }
        BasicText(stringResource(R.string.services_source), style = styles.caption, modifier = Modifier.offset(640.dp, 938.dp))
    }
}

/**
 * A service: its logo, its name, whether its app is on the TV, its switch; lifted and filled with the focus. One TMDb lists
 * no provider of ([icon] its app's own mark) says that only its live channels come to Vesper.
 */
@Composable
private fun ServiceRow(service: Service, logo: ImageBitmap?, icon: ImageBitmap?, on: Boolean, app: InstalledApp?,
                       fresh: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val where = when {
        app == null -> stringResource(R.string.service_no_app)
        fresh -> stringResource(R.string.service_app_new)
        else -> stringResource(R.string.service_app)
    }.let { if (service.providers.isEmpty()) stringResource(R.string.service_channels_only, it) else it }
    // One with no titles to find has no use for its switch's hint: its line stays whole
    val note = if (focused && !on && service.providers.isNotEmpty()) stringResource(R.string.service_turn_on, where) else where
    LiftedRow(lift, modifier.width(SERVICE_W.dp), onFocused = { focused = it }, onClick = onClick) {
        ServiceLogo(service, logo, icon)
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            BasicText(service.name, style = styles.serviceName.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            BasicText(note, style = styles.serviceNote.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(18.dp))
        Switch(on, lift.value)
    }
}

/** Mostrar alquiler y compra, the whole width of the two columns. */
@Composable
private fun RentalsRow(on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    LiftedRow(lift, modifier.width((2 * SERVICE_W + COLUMN_GAP).dp), onFocused = { focused = it }, onClick = onClick) {
        Icon(Icons.eye, lerp(look.text, look.ink, lift.value))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.services_rentals),
                style = styles.serviceName.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1)
            Spacer(Modifier.height(3.dp))
            BasicText(stringResource(R.string.services_rentals_note),
                style = styles.serviceNote.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)), maxLines = 1)
        }
        Spacer(Modifier.width(18.dp))
        Switch(on, lift.value)
    }
}

/** A row of glass (docs/redesign: .svc), filled and 3 % larger with the focus. */
@Composable
private fun LiftedRow(lift: State<Float>, modifier: Modifier, onFocused: (Boolean) -> Unit, onClick: () -> Unit,
                      content: @Composable RowScope.() -> Unit) {
    val look = LocalLook.current
    Row(modifier
        .height(SERVICE_H.dp)
        .onFocusChanged { onFocused(it.isFocused) }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            val radius = 22.dp.toPx()
            if (lift.value < .99f) glass(look, radius)
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = CornerRadius(radius))
        }
        .padding(start = 18.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/**
 * The service's mark from TMDb (48, rounded, a hairline round it), its picture read with the section's data so it shows in
 * the row's first frame; its app's own icon where TMDb has no logo of it (Mediaset Infinity); its initial where neither
 * could be had.
 */
@Composable
private fun ServiceLogo(service: Service, logo: ImageBitmap?, icon: ImageBitmap? = null) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.size(LOGO.dp).clip(shape).drawBehind { drawRect(look.surface) }.border(1.dp, look.hair, shape),
        contentAlignment = Alignment.Center) {
        if (logo != null) {
            Image(logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(LOGO.dp))
        } else if (icon != null) {
            Image(icon, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(LOGO.dp))
        } else {
            BasicText(service.name.take(1).uppercase(), style = styles.serviceName.copy(textAlign = TextAlign.Center))
        }
    }
}

/**
 * A switch (docs/redesign: .sw): the accent when on, a faint track when off; in a focused row the board's
 * ink (Claro's focused rows are dark: the accent's bright shade there) and a grey. The knob slides in 200 ms.
 */
@Composable
internal fun Switch(on: Boolean, lift: Float) {
    val look = LocalLook.current
    val claro = look.mode == Mode.CLARO
    val slide by animateFloatAsState(if (on) 1f else 0f, tween(200, easing = FastOutSlowInEasing), label = "switch")
    val offTrack = if (claro) Color(0x2E111318) else Color(0x38FFFFFF)
    val focusedOn = if (claro) look.accentOnArt else look.ink
    val track = lerp(lerp(offTrack, look.accent, slide), lerp(FOCUSED_OFF, focusedOn, slide), lift)
    Spacer(Modifier.size(52.dp, 30.dp).drawBehind {
        drawRoundRect(track, cornerRadius = CornerRadius(15.dp.toPx()))
        val knob = 11.dp.toPx()
        val center = Offset(4.dp.toPx() + knob + 22.dp.toPx() * slide, size.height / 2)
        drawCircle(Color(0x2E000000), radius = knob + 1.dp.toPx(), center = center + Offset(0f, 2.dp.toPx()))
        drawCircle(Color.White, radius = knob, center = center)
    })
}

private val FOCUSED_OFF = Color(0x597F7F7F)
