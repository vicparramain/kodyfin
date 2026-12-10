package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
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

/** A choice's height in the dialog (GlassDialog's), and how many places show under Automático before they scroll. */
private const val CHOICE_ROW_H = 64
private const val PLACES_SHOWN = 5

/**
 * Ajustes › Inicio › Ciudad del tiempo: where the weather beside the clock is for (CLAUDE.md: the network's place, or the
 * city typed here, never one from anywhere else). Automático (por la red), or a city typed with the TV's keyboard: OK on
 * the field brings the keyboard up, its search key asks Open-Meteo's geocoding (in Spanish) for the places of that name,
 * each with its region and country to tell namesakes apart, and the first of them takes the focus; OK on one keeps it on
 * the device ([WeatherKeeper.choose]) and the clock's weather follows. GlassDialog's look, its pane high on the screen so
 * the keyboard leaves the field and the first places in sight. Back closes the keyboard first, then the dialog
 * ([onClose]). Nothing of the city reaches the log.
 */
@Composable
internal fun CityDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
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
            appear.animateTo(0f, tween(160))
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
        launch { appear.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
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
        .graphicsLayer { alpha = appear.value }
        .background(look.ground.copy(alpha = .52f))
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
            .align(Alignment.TopStart)
            .offset(x = 600.dp, y = 96.dp)
            .width(760.dp)
            .graphicsLayer {
                val grow = .96f + .04f * appear.value
                scaleX = grow
                scaleY = grow
            }
            .drawBehind {
                drawRoundRect(look.ground, cornerRadius = CornerRadius(34.dp.toPx()))
                glass(look, 34.dp.toPx())
            }
            .padding(start = 36.dp, end = 36.dp, top = 40.dp, bottom = 34.dp)) {
            BasicText(stringResource(R.string.weather_city_eyebrow).uppercase(), style = styles.eyebrow, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
            BasicText(stringResource(R.string.weather_city_title), style = styles.dialogTitle, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp))
            BasicText(stringResource(R.string.weather_city_sub), style = styles.dialogSub,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 22.dp))
            CityField(typed, { typed = it }, field, onFocus = { inField = it }, onSearch = ::find)
            BasicText(status, style = styles.sheetNote, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp))
            // Six places may come: those past the fifth scroll into view with the focus (2 dp kept for its 3 % lift)
            Column(Modifier
                .heightIn(max = ((PLACES_SHOWN + 1) * (CHOICE_ROW_H + 8) - 8 + 4).dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEachIndexed { index, choice ->
                    val first = index == 1 && search is CitySearch.Found
                    ChoiceRow(choice, modifier = (if (first) Modifier.focusRequester(firstPlace) else Modifier).focusProperties {
                        if (index == choices.lastIndex) down = FocusRequester.Cancel
                    }) {
                        if (index == 0) pick(null) else places.getOrNull(index - 1)?.let(::pick)
                    }
                }
            }
            BasicText(stringResource(R.string.weather_city_note), style = styles.sheetNote,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp))
        }
    }
}

/**
 * The city's field, in the look of the wizard's (SetupField): glass at rest, its edge lit and a little larger with the
 * focus. OK brings the TV's keyboard up, whose search key looks the name up ([onSearch]); Down leaves it for the choices.
 */
@Composable
private fun CityField(value: String, onValue: (String) -> Unit, focus: FocusRequester, onFocus: (Boolean) -> Unit,
                      onSearch: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val text = styles.settingsRow
    Box(Modifier
        .fillMaxWidth()
        .height(CHOICE_ROW_H.dp)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.02f) * p
            scaleY = 1f + Motion.zoom(.02f) * p
        }
        .drawBehind {
            val radius = 20.dp.toPx()
            glass(look, radius, look.glassDense)
            val p = lift.value
            if (p > .01f) {
                val line = 2.dp.toPx()
                drawRoundRect(lerp(look.glassEdge, look.text, p), topLeft = Offset(line / 2, line / 2),
                    size = Size(size.width - line, size.height - line), cornerRadius = CornerRadius(radius - line / 2),
                    style = Stroke(line))
            }
        }
        .padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) BasicText(stringResource(R.string.weather_city_hint), style = text.copy(color = look.quiet), maxLines = 1)
        BasicTextField(value = value, onValueChange = { onValue(it.take(80)) }, singleLine = true, textStyle = text,
            cursorBrush = SolidColor(look.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false,
                keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }, onDone = { onSearch() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                // Nothing of the dialog lies above it or beside it: Left and Right only move along the name
                .focusProperties {
                    up = FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                .onFocusChanged {
                    focused = it.isFocused
                    onFocus(it.isFocused)
                })
    }
}
