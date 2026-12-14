package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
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
import com.vesper.tv.ui.look.BOARD_WIDTH
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import com.vesper.tv.ui.look.RowValue
import com.vesper.tv.ui.look.Toggle
import com.vesper.tv.ui.look.cinemaFocus
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.helps
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.vesper.tv.ui.look.bumps

/** An app installed this recently is "nueva". */
private const val NEW_FOR_MS = 7 * 86_400_000L
/** A service's logo, square, in its row (Vesper Home's row height, 66). */
private const val LOGO = 40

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
    /** How many are on, for the rail's count: counted as Ajustes opens and as a switch flips. */
    var on by mutableStateOf<Int?>(null)
}

/** How many services are on: their app on the TV and not switched off, or switched on. */
private fun countOn(data: ServicesData, choices: Map<String, Boolean>): Int {
    val labels = data.installed.mapValues { it.value.label }
    return data.order.count { service -> choices[service.key] ?: (Services.packageOnTv(service, labels) != null) }
}

/** The services on, for Ajustes' rail, once read. */
internal fun servicesOn(): Int? = ServicesKept.on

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
    ServicesKept.data = readServices(context).also { ServicesKept.on = countOn(it, MyServices(context).choices()) }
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
 * Mis servicios as Vesper Home's pane: every service Vesper knows, each a row with TMDb's logo, its name, whether its app is
 * on the TV and its switch, on by itself while its app is there; Mostrar alquiler y compra; JustWatch credited at the
 * list's foot. OK flips a switch, and the device keeps it ([MyServices]). The services with their app on the TV come first,
 * the order fixed for the visit so nothing moves under the focus. [first] takes the focus as the section is entered.
 */
@Composable
fun ServicesPanel(first: FocusRequester) {
    val context = LocalContext.current
    val my = remember { MyServices(context) }
    // Read as Ajustes opened ([prefetchServices]): Ajustes shows the section once it is there
    val shown = ServicesKept.data ?: return
    // The switches as the device keeps them, read as the section shows (a switch flipped last time stays flipped)
    var choices by remember { mutableStateOf(my.choices()) }
    var rentals by remember { mutableStateOf(my.rentals) }
    val labels = remember(shown.installed) { shown.installed.mapValues { it.value.label } }
    val now = remember { System.currentTimeMillis() }
    val on = countOn(shown, choices)
    LaunchedEffect(on) { ServicesKept.on = on }
    val source = stringResource(R.string.services_source)
    PaneList {
        PaneSection(stringResource(R.string.settings_services_heading), pluralStringResource(R.plurals.settings_services_on, on, on),
            first = true)
        shown.order.forEachIndexed { index, service ->
            val pkg = Services.packageOnTv(service, labels)
            val app = pkg?.let { shown.installed[it] }
            val chosen = choices[service.key] ?: (pkg != null)
            ServiceRow(service, Services.logoOf(service, shown.logos)?.let { shown.pictures[it] }, shown.icons[service.key], chosen, app,
                fresh = app != null && now - app.installedAt in 0 until NEW_FOR_MS,
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier) {
                my.choose(service.key, !chosen)
                choices = choices + (service.key to !chosen)
            }
        }
        PaneSection(stringResource(R.string.settings_rentals_heading))
        SwitchSetting(stringResource(R.string.services_rentals), rentals, helpOf(stringResource(R.string.services_rentals_note), source)) {
            rentals = !rentals
            my.rentals = rentals
        }
        // Where each title is, credited where the list ends (CLAUDE.md: JustWatch credited)
        BasicText(source, Modifier.padding(start = 15.dp, top = 18.dp), style = manrope(20, 400, Cinema.text.copy(alpha = .56f), line = 28),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A service (Vesper Home's row): its logo and its name, whether its app is on the TV at its right, then its switch. One TMDb
 * lists no provider of ([icon] its app's own mark) says that only its live channels come to Vesper.
 */
@Composable
private fun ServiceRow(service: Service, logo: ImageBitmap?, icon: ImageBitmap?, on: Boolean, app: InstalledApp?,
                       fresh: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val p by cinemaFocus(focused)
    val where = when {
        app == null -> stringResource(R.string.service_no_app)
        fresh -> stringResource(R.string.service_app_new)
        else -> stringResource(R.string.service_app)
    }.let { if (service.providers.isEmpty()) stringResource(R.string.service_channels_only, it) else it }
    // Off, with titles to find: what OK does, in the bar
    val help = if (!on && service.providers.isNotEmpty()) stringResource(R.string.service_turn_on, where) else null
    Row(modifier
        .helps(help, stringResource(R.string.settings_hint_switch))
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .fillMaxWidth()
        .height(66.dp)
        .drawBehind { cinemaSurface(20.dp.toPx(), p) }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        ServiceLogo(service, logo, icon)
        BasicText(service.name, Modifier.weight(1f).padding(start = 18.dp), style = manrope(23, 500, Cinema.text), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        RowValue(where, p)
        Toggle(on)
    }
}

/**
 * The service's mark from TMDb (40, rounded, a hairline round it), its picture read with the section's data so it shows in
 * the row's first frame; its app's own icon where TMDb has no logo of it (Mediaset Infinity); its initial where neither
 * could be had.
 */
@Composable
private fun ServiceLogo(service: Service, logo: ImageBitmap?, icon: ImageBitmap? = null) {
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.size(LOGO.dp).clip(shape).background(Color(0x1AFFFFFF)).border(1.dp, Color(0x22FFFFFF), shape),
        contentAlignment = Alignment.Center) {
        if (logo != null) {
            Image(logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(LOGO.dp))
        } else if (icon != null) {
            Image(icon, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(LOGO.dp))
        } else {
            BasicText(service.name.take(1).uppercase(), style = manrope(20, 700, Cinema.text).copy(textAlign = TextAlign.Center))
        }
    }
}
