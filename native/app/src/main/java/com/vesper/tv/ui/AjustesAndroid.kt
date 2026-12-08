package com.vesper.tv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.apps.CastKeeper
import com.vesper.tv.apps.CastWatch

/**
 * Android's own pages the household reaches for, by the actions this TV's settings answer. As Android's home
 * Vesper stands in for Google TV's settings panel (hold Home), which only launcherx answers (docs/launcher.md).
 * The Streamer answers no standard action for Bluetooth, the display alone or the screensaver (checked on the
 * TV, 8 December 2026): the remotes' pairing and Energía take Google TV's own, and Pantalla y sonido is one page
 * there. A page this device does not answer is left out. Each opens in Vesper's own task, so Back there comes
 * back here: in a task of its own it joined Android's settings as they were last left (Back from Red e
 * Internet went to Todas las aplicaciones, on the TV), and as Android's home, Home clears it.
 */
internal object SystemPages {
    /** Google TV's pairing of a remote or an accessory (its settings' AddAccessoryActivity). */
    const val CONNECT_INPUT = "com.google.android.intent.action.CONNECT_INPUT"
    /** Google TV's Energía: when the TV goes to sleep. */
    const val ENERGY_MODES = "com.google.android.tv.settings.energymodes"

    class Page(val label: Int, val actions: List<String>)

    val PAGES = listOf(
        Page(R.string.android_network, listOf(Settings.ACTION_WIFI_SETTINGS)),
        Page(R.string.android_display_sound, listOf(Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS)),
        Page(R.string.android_remotes, listOf(CONNECT_INPUT, Settings.ACTION_BLUETOOTH_SETTINGS)),
        Page(R.string.android_energy, listOf(ENERGY_MODES)),
        Page(R.string.android_apps, listOf(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)),
        Page(R.string.android_date, listOf(Settings.ACTION_DATE_SETTINGS)),
        Page(R.string.android_about, listOf(Settings.ACTION_DEVICE_INFO_SETTINGS)),
        Page(R.string.android_all, listOf(Settings.ACTION_SETTINGS)),
    )

    /** The page's first action this device answers, else null. */
    fun intent(context: Context, page: Page): Intent? = page.actions.asSequence()
        .map { Intent(it) }
        .firstOrNull { context.packageManager.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY) != null }

    /** Opens [intent] over Vesper, in its task when [context] leads to the activity (a task of its own else). */
    fun open(context: Context, intent: Intent) {
        var at: Context? = context
        while (at is ContextWrapper && at !is Activity) at = at.baseContext
        if (at is Activity) at.startActivity(intent)
        else context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** As Reproducción's rows (AjustesReproduccion.kt). */
private const val PANEL_ROWS_W = 1160
private const val PANEL_ROW_GAP = 10

/**
 * Ajustes de Android: Chromecast first while Vesper is Android's home (AjustesCast.kt), then a row for each of
 * Android's pages, which OK opens; Back there comes back here.
 */
@Composable
internal fun AndroidPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit) {
    val context = LocalContext.current
    val pages = remember {
        val started = SystemClock.uptimeMillis()
        SystemPages.PAGES.mapNotNull { page -> SystemPages.intent(context, page)?.let { page to it } }.also {
            Out.i("ajustes: ${it.size} of Android's ${SystemPages.PAGES.size} pages answer (${SystemClock.uptimeMillis() - started} ms)")
        }
    }
    // Cast's keeper as it stands, read at once (the record and the packages), then followed
    remember { CastKeeper.peek(context) }
    val cast by CastKeeper.view.collectAsState()
    val castShown = cast.phase != CastWatch.Phase.HIDDEN
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    Column(Modifier
        .offset(640.dp, 228.dp)
        .width(PANEL_ROWS_W.dp)
        .graphicsLayer { alpha = appear.value }
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(PANEL_ROW_GAP.dp)) {
        if (castShown) CastSettings(cast, first, section)
        pages.forEachIndexed { index, (page, intent) ->
            val top = index == 0 && !castShown
            LinkRow(stringResource(page.label), Modifier
                .then(if (top) Modifier.focusRequester(first) else Modifier)
                .focusProperties {
                    left = section
                    if (top) up = FocusRequester.Cancel
                    if (index == pages.lastIndex) down = FocusRequester.Cancel
                }) {
                runCatching { SystemPages.open(context, intent) }
                    .onFailure { Out.i("ajustes: Android's page did not open (${it.javaClass.simpleName})") }
            }
        }
    }
}
