package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.ui.look.LocalStyles

/**
 * Ajustes › Inicio as the device keeps it (Kodyfin's row_<name> switches and the carousel's 15 s): the rows
 * hidden, and whether the carousel moves on by itself. Inicio reads them as it lists its rows (a hidden row
 * asks for nothing) and loads its rows again when one changes ([version]); the carousel follows its switch
 * at once.
 */
object InicioPrefs {
    /** The rows a switch can hide, in Inicio's order: Seguir viendo always shows. */
    val ROWS = listOf("top10", "picks", "because", "themed", "movies", "series", "upcoming", "saga")

    private const val FILE = "inicio"
    private const val HIDDEN = "hidden"
    private const val ADVANCE = "carousel_advance"

    private var loaded = false
    private var hiddenRows by mutableStateOf(emptySet<String>())
    private var advance by mutableStateOf(true)
    /** Changes as a row is hidden or shown, so Inicio lists its rows again. */
    var version by mutableIntStateOf(0)
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(context: Context) = synchronized(this) {
        if (loaded) return@synchronized
        val prefs = prefs(context)
        hiddenRows = prefs.getString(HIDDEN, null).orEmpty().split(',').filter { it in ROWS }.toSet()
        advance = prefs.getBoolean(ADVANCE, true)
        loaded = true
    }

    /** The rows hidden. */
    fun hidden(context: Context): Set<String> {
        load(context)
        return hiddenRows
    }

    fun setHidden(context: Context, row: String, hidden: Boolean) {
        load(context)
        val rows = if (hidden) hiddenRows + row else hiddenRows - row
        if (rows == hiddenRows) return
        hiddenRows = rows
        prefs(context).edit().putString(HIDDEN, ROWS.filter { it in rows }.joinToString(",")).apply()
        version++
    }

    /** Whether the carousel moves on to the next pick after 15 s with no key (Kodyfin's one exception). */
    fun advances(context: Context): Boolean {
        load(context)
        return advance
    }

    fun setAdvances(context: Context, on: Boolean) {
        load(context)
        advance = on
        prefs(context).edit().putBoolean(ADVANCE, on).apply()
    }
}

/**
 * Ajustes › Inicio, in Reproducción's look (docs/redesign: AjustesDetalle's rows; no board draws this
 * section): Filas, a switch for each row but Seguir viendo, which always shows; Carrusel, whether it moves
 * on by itself. OK flips a switch. [first] takes the focus as the section is entered; Left from a row, and
 * Back, go to [section].
 */
@Composable
fun HomePanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    var hidden by remember { mutableStateOf(InicioPrefs.hidden(context)) }
    var advances by remember { mutableStateOf(InicioPrefs.advances(context)) }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
    val labels = mapOf(
        "top10" to stringResource(R.string.row_top10),
        "picks" to stringResource(R.string.row_chosen),
        "because" to stringResource(R.string.row_because, "…"),
        "themed" to stringResource(R.string.row_themed),
        "movies" to stringResource(R.string.row_new_movies),
        "series" to stringResource(R.string.row_new_episodes),
        "upcoming" to stringResource(R.string.row_upcoming),
        "saga" to stringResource(R.string.row_finish_saga),
    )

    fun edge(top: Boolean = false, bottom: Boolean = false) = Modifier.focusProperties {
        left = section
        if (top) up = FocusRequester.Cancel
        if (bottom) down = FocusRequester.Cancel
    }

    Column(Modifier
        .offset(640.dp, 228.dp)
        .width(1160.dp)
        .graphicsLayer { alpha = appear.value }
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(stringResource(R.string.home_rows).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
        InicioPrefs.ROWS.forEachIndexed { index, row ->
            val shown = row !in hidden
            SwitchRow(labels.getValue(row), shown,
                (if (index == 0) Modifier.focusRequester(first) else Modifier).then(edge(top = index == 0))) {
                InicioPrefs.setHidden(context, row, shown)
                hidden = InicioPrefs.hidden(context)
            }
        }
        BasicText(stringResource(R.string.home_carousel).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp))
        SwitchRow(stringResource(R.string.home_carousel_advance), advances, edge(bottom = true)) {
            advances = !advances
            InicioPrefs.setAdvances(context, advances)
        }
    }
}
