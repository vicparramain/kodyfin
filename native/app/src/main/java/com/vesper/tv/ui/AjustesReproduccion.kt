package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.player.AudioPref
import com.vesper.tv.player.IntroMode
import com.vesper.tv.player.NextCountdown
import com.vesper.tv.player.PlaySettings
import com.vesper.tv.player.RecapMode
import com.vesper.tv.player.SubtitleMode
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

/** Reproducción's rows (docs/redesign: AjustesDetalle, .srow glass): 1160 wide, 64 tall, 10 apart. */
private const val ROWS_W = 1160
private const val ROW_H = 64
private const val ROW_GAP = 10
/** The choices the dialog shows at once; more scroll. */
private const val CHOICES_SHOWN = 9

/**
 * The choice dialog a value opens (docs/redesign: AjustesDetalle): its title, what it decides, the choices
 * with the one in use checked, a line of help. [pick] takes the index chosen; the focus goes back to [from].
 * A [chosen] of -1 is a menu (Aplicaciones' Mover and Quitar): nothing checked, the first choice focused.
 */
class Asking(val title: String, val sub: String, val note: String?, val options: List<String>, val chosen: Int,
             val pick: (Int) -> Unit, val from: FocusRequester)

/**
 * Ajustes › Reproducción (docs/redesign: AjustesDetalle): Idiomas (Audio, Subtítulos, Recordar audio y
 * subtítulos por serie, and Traducir con IA si faltan with a Gemini key) and Saltos (Intro, Resumen,
 * Siguiente episodio, Al acabar una película, ¿Sigues ahí?), as Kodyfin's. A value opens the choice dialog
 * ([onAsk]); OK flips a switch; the device keeps them ([PlaySettings]) and the player reads them as each title
 * starts. [first] takes the focus as the section is entered; Left from a row, and Back, go to [section].
 * Saltar episodios de relleno comes with the filler marks.
 */
@Composable
fun PlaybackPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit, onAsk: (Asking) -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    val settings = remember { PlaySettings(context) }
    val hasKey = remember { VesperApp.of(context).recaps.key() != null }
    var audio by remember { mutableStateOf(settings.audio) }
    var subtitles by remember { mutableStateOf(settings.subtitles) }
    var keepSeries by remember { mutableStateOf(settings.rememberSeries) }
    var ai by remember { mutableStateOf(settings.aiSubtitles) }
    var intro by remember { mutableStateOf(settings.intro) }
    var recap by remember { mutableStateOf(settings.recap) }
    var countdown by remember { mutableStateOf(settings.countdown) }
    var filmEnd by remember { mutableStateOf(settings.filmEnd) }
    var fillerSkip by remember { mutableStateOf(settings.fillerSkip) }
    var stillThere by remember { mutableStateOf(settings.stillThere) }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }

    val audioOptions = listOf(AudioPref.ORIGINAL to R.string.audio_original, AudioPref.SPANISH to R.string.audio_spanish,
        AudioPref.ENGLISH to R.string.audio_english, AudioPref.JAPANESE to R.string.audio_japanese)
        .map { (value, label) -> value to stringResource(label) }
    val subtitleOptions = listOf(SubtitleMode.RULE to R.string.subs_rule, SubtitleMode.FORCED to R.string.subs_forced,
        SubtitleMode.ALWAYS to R.string.subs_always, SubtitleMode.NONE to R.string.subs_none)
        .map { (value, label) -> value to stringResource(label) }
    val introOptions = listOf(IntroMode.BINGE to R.string.intro_binge, IntroMode.ASK to R.string.skip_ask,
        IntroMode.ALONE to R.string.skip_alone, IntroMode.QUIET to R.string.skip_quiet)
        .map { (value, label) -> value to stringResource(label) }
    val recapOptions = listOf(RecapMode.RECENT to R.string.recap_recent, RecapMode.ASK to R.string.skip_ask,
        RecapMode.ALONE to R.string.skip_alone, RecapMode.QUIET to R.string.skip_quiet)
        .map { (value, label) -> value to stringResource(label) }
    val countdownOptions = NextCountdown.entries.map { value ->
        value to if (value.seconds > 0) stringResource(R.string.next_in_seconds, value.seconds) else stringResource(R.string.next_none)
    }
    val filmEndOptions = listOf(true to stringResource(R.string.film_end_show), false to stringResource(R.string.film_end_hide))

    // Left from any row goes to the section; Up from the first and Down from the last stay
    fun edge(top: Boolean = false, bottom: Boolean = false) = Modifier.focusProperties {
        left = section
        if (top) up = FocusRequester.Cancel
        if (bottom) down = FocusRequester.Cancel
    }

    Column(Modifier
        .offset(640.dp, 160.dp)
        .width(ROWS_W.dp)
        .graphicsLayer { alpha = appear.value }
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(ROW_GAP.dp)) {
        BasicText(stringResource(R.string.play_languages).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
        ChoiceRow(stringResource(R.string.play_audio), stringResource(R.string.play_audio_sub), stringResource(R.string.play_audio_note),
            audioOptions, audio, Modifier.focusRequester(first).then(edge(top = true)), onAsk) {
            audio = it
            settings.audio = it
        }
        ChoiceRow(stringResource(R.string.play_subtitles), stringResource(R.string.play_subtitles_sub),
            stringResource(R.string.play_subtitles_note), subtitleOptions, subtitles, edge(), onAsk) {
            subtitles = it
            settings.subtitles = it
        }
        SwitchRow(stringResource(R.string.play_remember), keepSeries, edge()) {
            keepSeries = !keepSeries
            settings.rememberSeries = keepSeries
        }
        if (hasKey) {
            SwitchRow(stringResource(R.string.play_ai), ai, edge()) {
                ai = !ai
                settings.aiSubtitles = ai
            }
        }
        BasicText(stringResource(R.string.play_skips).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp))
        ChoiceRow(stringResource(R.string.play_intro), stringResource(R.string.play_intro_sub), stringResource(R.string.play_intro_note),
            introOptions, intro, edge(), onAsk) {
            intro = it
            settings.intro = it
        }
        ChoiceRow(stringResource(R.string.play_recap), stringResource(R.string.play_recap_sub), stringResource(R.string.play_recap_note),
            recapOptions, recap, edge(), onAsk) {
            recap = it
            settings.recap = it
        }
        ChoiceRow(stringResource(R.string.player_next_episode), stringResource(R.string.play_next_sub),
            stringResource(R.string.play_next_note), countdownOptions, countdown, edge(), onAsk) {
            countdown = it
            settings.countdown = it
        }
        SwitchRow(stringResource(R.string.play_filler), fillerSkip, edge()) {
            fillerSkip = !fillerSkip
            settings.fillerSkip = fillerSkip
        }
        ChoiceRow(stringResource(R.string.play_film_end), stringResource(R.string.play_film_end_sub),
            stringResource(R.string.play_film_end_note), filmEndOptions, filmEnd, edge(), onAsk) {
            filmEnd = it
            settings.filmEnd = it
        }
        SwitchRow(stringResource(R.string.player_still_there), stillThere, edge(bottom = true)) {
            stillThere = !stillThere
            settings.stillThere = stillThere
        }
    }
}

/** A row whose value opens the choice dialog: its name, and the value in use at its right. */
@Composable
private fun <T> ChoiceRow(label: String, sub: String, note: String?, options: List<Pair<T, String>>, value: T, modifier: Modifier,
                          onAsk: (Asking) -> Unit, onPick: (T) -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val focus = remember { FocusRequester() }
    val chosen = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
    GlassRow(label, modifier.focusRequester(focus), onClick = {
        onAsk(Asking(label, sub, note, options.map { it.second }, chosen, pick = { onPick(options[it].first) }, from = focus))
    }) { lift ->
        BasicText(options[chosen].second, style = styles.settingsValue.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A row with a value at its right that OK does not change (Inicio's Seguir viendo: Siempre). */
@Composable
internal fun ValueRow(label: String, value: String, modifier: Modifier, onClick: () -> Unit = {}) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    GlassRow(label, modifier, onClick = onClick) { lift ->
        BasicText(value, style = styles.settingsValue.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A row that OK takes to another screen (Ajustes de Android's pages): its name, and a chevron at its right. */
@Composable
internal fun LinkRow(label: String, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    GlassRow(label, modifier, onClick = onClick) { lift ->
        Image(rememberVectorPainter(Icons.chevron), contentDescription = null,
            colorFilter = ColorFilter.tint(lerp(look.meta, look.ink.copy(alpha = .7f), lift)), modifier = Modifier.size(22.dp))
    }
}

/** A row with a switch at its right, flipped with OK. */
@Composable
internal fun SwitchRow(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    GlassRow(label, modifier, onClick = onClick) { lift -> Switch(on, lift) }
}

/** A row of glass (docs/redesign: .srow glass): filled and 3 % larger with the focus. */
@Composable
private fun GlassRow(label: String, modifier: Modifier, onClick: () -> Unit, trailing: @Composable RowScope.(Float) -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(ROW_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + .03f * p
            scaleY = 1f + .03f * p
        }
        .drawBehind {
            val radius = 20.dp.toPx()
            if (lift.value < .99f) glass(look, radius)
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = styles.settingsRow.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(18.dp))
        trailing(lift.value)
    }
}

/**
 * The choice dialog (docs/redesign: AjustesDetalle): the page dimmed, a pane of glass 760 wide, its title,
 * what it decides, the choices (the one in use checked and focused as it opens, else the first) and a line
 * of help. More than [CHOICES_SHOWN] choices scroll. OK picks and closes; Back closes. It fades and grows in
 * 240 ms, and fades out in 160.
 */
@Composable
fun ChoiceDialog(asking: Asking, onClose: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scope = rememberCoroutineScope()
    val chosen = remember { FocusRequester() }
    val appear = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            appear.animateTo(0f, tween(160))
            onClose()
        }
    }
    LaunchedEffect(Unit) {
        launch { appear.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
        awaitFrame()
        runCatching { chosen.requestFocus() }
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
                event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> true
                else -> false
            }
        }
        .focusGroup()) {
        Column(Modifier
            .align(Alignment.CenterStart)
            .offset(x = 600.dp)
            .width(760.dp)
            .graphicsLayer {
                val grow = .96f + .04f * appear.value
                scaleX = grow
                scaleY = grow
            }
            // The page's ground under the glass: over Aplicaciones' banners the bare glass let them read
            // through its choices (the TV, 8 December 2026)
            .drawBehind {
                drawRoundRect(look.ground, cornerRadius = CornerRadius(34.dp.toPx()))
                glass(look, 34.dp.toPx())
            }
            .padding(start = 36.dp, end = 36.dp, top = 40.dp, bottom = 34.dp)) {
            BasicText(asking.title, style = styles.dialogTitle, modifier = Modifier.padding(start = 20.dp))
            BasicText(asking.sub, style = styles.dialogSub, modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 22.dp))
            val focusAt = asking.chosen.coerceIn(0, (asking.options.size - 1).coerceAtLeast(0))
            // Añadir app may list many: the focused choice scrolls into view (2 dp kept for its 3 % lift)
            val scrolls = asking.options.size > CHOICES_SHOWN
            Column(verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (scrolls) {
                    Modifier.heightIn(max = (CHOICES_SHOWN * (ROW_H + 8) - 8 + 4).dp).verticalScroll(rememberScrollState())
                        .padding(vertical = 2.dp)
                } else Modifier) {
                asking.options.forEachIndexed { index, option ->
                    OptionRow(option, checked = index == asking.chosen,
                        modifier = (if (index == focusAt) Modifier.focusRequester(chosen) else Modifier).focusProperties {
                            if (index == 0) up = FocusRequester.Cancel
                            if (index == asking.options.lastIndex) down = FocusRequester.Cancel
                        }) {
                        if (!leaving) {
                            asking.pick(index)
                            leave()
                        }
                    }
                }
            }
            asking.note?.let {
                BasicText(it, style = styles.sheetNote, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp))
            }
        }
    }
}

/** A choice of the dialog (docs/redesign: .srow): filled and 3 % larger with the focus, the one in use checked. */
@Composable
private fun OptionRow(label: String, checked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(ROW_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + .03f * p
            scaleY = 1f + .03f * p
        }
        .drawBehind {
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = CornerRadius(20.dp.toPx()))
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = lerp(look.text, look.ink, lift.value)
        BasicText(label, style = styles.settingsRow.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (checked) {
            Spacer(Modifier.width(18.dp))
            Image(rememberVectorPainter(Icons.check), contentDescription = null,
                colorFilter = ColorFilter.tint(lerp(look.accent, look.ink, lift.value)), modifier = Modifier.size(24.dp))
        }
    }
}
