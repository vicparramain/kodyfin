package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.Cinema
import com.vesper.tv.ui.look.GlassField
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.weather.City
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

/** Where a city's search stands in the dialog. */
private sealed interface CitySearch {
    /** Nothing asked yet: the city in use, if any, is offered. */
    data object Idle : CitySearch
    data object Asking : CitySearch
    data object TooShort : CitySearch
    data object Failed : CitySearch
    data class Found(val places: List<City>) : CitySearch
}

/**
 * A choice's height in the dialog and the gap between two (GlassDialog's), and how many places show under Automático
 * before they scroll: the card stays inside the screen with the keyboard's room above it.
 */
private const val CHOICE_ROW_H = 70
private const val CHOICE_ROW_GAP = 14
private const val PLACES_SHOWN = 4

/**
 * Ajustes › Inicio › Ciudad del tiempo: where the weather beside the clock is for (CLAUDE.md: the network's place, or the
 * city typed here, never one from anywhere else). Automático (por la red), or a city typed with the TV's keyboard: OK on
 * the field brings the keyboard up, its search key asks Open-Meteo's geocoding (in Spanish) for the places of that name,
 * each with its region and country to tell namesakes apart, and the first of them takes the focus; OK on one keeps it on
 * the device ([WeatherKeeper.choose]) and the clock's weather follows. Vesper Home's GlassMenu as every dialog is
 * ([GlassDialog]: its scrim, its card, its rows, its coming and going), its card high on the screen so the keyboard
 * leaves the field and the first places in sight. Back closes the keyboard first, then the dialog ([onClose]). Nothing
 * of the city reaches the log.
 */
@Composable
internal fun CityDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appear = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var search by remember { mutableStateOf<CitySearch>(CitySearch.Idle) }
    var asking by remember { mutableStateOf<Job?>(null) }
    var inField by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val firstPlace = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val chosen = WeatherKeeper.city

    fun leave() {
        if (leaving) return
        leaving = true
        asking?.cancel()
        scope.launch {
            appear.animateTo(0f, tween(130))
            onClose()
        }
    }

    fun find() {
        if (leaving) return
        val name = typed.trim()
        asking?.cancel()
        if (Weather.searchUrl(name) == null) {
            search = CitySearch.TooShort
            return
        }
        search = CitySearch.Asking
        asking = scope.launch {
            val places = WeatherKeeper.search(context, name)
            search = if (places == null) CitySearch.Failed else CitySearch.Found(places)
        }
    }

    fun pick(city: City?) {
        if (leaving) return
        WeatherKeeper.choose(context, city)
        leave()
    }

    LaunchedEffect(Unit) {
        launch { appear.animateTo(1f, tween(190, easing = MenuEasing)) }
        awaitFrame()
        runCatching { field.requestFocus() }
    }
    // Places found: the keyboard goes and the first takes the focus; none, the keyboard stays for another try
    LaunchedEffect(search) {
        val found = search as? CitySearch.Found ?: return@LaunchedEffect
        if (found.places.isEmpty()) return@LaunchedEffect
        keyboard?.hide()
        awaitFrame()
        runCatching { firstPlace.requestFocus() }
    }

    // Automático first, then the places found, or the city in use before any search
    val places = when (val now = search) {
        is CitySearch.Found -> now.places
        else -> listOfNotNull(chosen)
    }
    val choices = listOf(DialogChoice(stringResource(R.string.weather_city_auto), checked = chosen == null)) +
        places.map { city -> DialogChoice(city.name, checked = city == chosen, hint = Weather.cityLabel(city, withCity = false)) }
    val status = when (val now = search) {
        CitySearch.Idle -> ""
        CitySearch.Asking -> stringResource(R.string.weather_city_searching)
        CitySearch.TooShort -> stringResource(R.string.weather_city_short)
        CitySearch.Failed -> stringResource(R.string.weather_city_failed)
        is CitySearch.Found -> if (now.places.isEmpty()) stringResource(R.string.weather_city_none) else ""
    }

    Box(Modifier
        .fillMaxSize()
        .graphicsLayer { alpha = (appear.value * 190f / 160f).coerceAtMost(1f) }
        .background(MenuDim)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent leaving
            when {
                leaving -> true
                event.key == Key.Back -> {
                    leave()
                    true
                }
                // Left and Right move along the name in the field; elsewhere they would leave the dialog
                (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) && !inField -> true
                else -> false
            }
        }
        .focusGroup()) {
        Column(Modifier
            .align(Alignment.TopCenter)
            .offset(y = 96.dp)
            .width(820.dp)
            .graphicsLayer {
                val grow = 1f - Motion.zoom(.06f) * (1f - appear.value)
                scaleX = grow
                scaleY = grow
            }
            .menuCard()
            .padding(horizontal = 44.dp, vertical = 36.dp)) {
            Caps(stringResource(R.string.weather_city_eyebrow), 20, Cinema.text.copy(alpha = .62f), Modifier.padding(bottom = 10.dp))
            BasicText(stringResource(R.string.weather_city_title), style = manrope(29, 700, Cinema.text, line = 38), maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            BasicText(stringResource(R.string.weather_city_sub), style = manrope(23, 400, Cinema.text.copy(alpha = .76f), line = 33),
                modifier = Modifier.padding(top = 12.dp, bottom = 28.dp))
            CityField(typed, { typed = it }, field, onFocus = { inField = it }, onSearch = ::find)
            BasicText(status, style = manrope(21, 500, Cinema.text.copy(alpha = .62f), line = 29), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp, bottom = 14.dp))
            // Six places may come: those past the fourth scroll into view with the focus (6 dp kept for a row's growth)
            Column(Modifier
                .heightIn(max = ((PLACES_SHOWN + 1) * (CHOICE_ROW_H + CHOICE_ROW_GAP) - CHOICE_ROW_GAP + 12).dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(CHOICE_ROW_GAP.dp)) {
                choices.forEachIndexed { index, choice ->
                    val first = index == 1 && search is CitySearch.Found
                    ChoiceRow(choice, modifier = (if (first) Modifier.focusRequester(firstPlace) else Modifier).focusProperties {
                        if (index == choices.lastIndex) down = FocusRequester.Cancel
                    }) {
                        if (index == 0) pick(null) else places.getOrNull(index - 1)?.let(::pick)
                    }
                }
            }
            BasicText(stringResource(R.string.weather_city_note), style = manrope(21, 500, Cinema.text.copy(alpha = .62f), line = 29),
                modifier = Modifier.padding(top = 16.dp))
        }
    }
}

/**
 * The city's field: the kit's ([GlassField]), a dialog's row's height and words. OK brings the TV's keyboard up, whose
 * search key looks the name up ([onSearch]); Down leaves it for the choices.
 */
@Composable
private fun CityField(value: String, onValue: (String) -> Unit, focus: FocusRequester, onFocus: (Boolean) -> Unit,
                      onSearch: () -> Unit) {
    GlassField(value, onValue, stringResource(R.string.weather_city_hint), height = CHOICE_ROW_H, words = 25, longest = 80,
        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false,
            keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
        actions = KeyboardActions(onSearch = { onSearch() }, onDone = { onSearch() }),
        field = Modifier
            .focusRequester(focus)
            // Nothing of the dialog lies above it or beside it: Left and Right only move along the name
            .focusProperties {
                up = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            },
        onFocused = onFocus)
}
