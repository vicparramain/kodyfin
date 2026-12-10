package com.vesper.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vesper.tv.BuildConfig
import com.vesper.tv.R
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Accent
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Mode
import com.vesper.tv.ui.look.StarGlow
import com.vesper.tv.ui.look.Wordmark
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
import kotlinx.coroutines.android.awaitFrame

private enum class Section(val icon: ImageVector, val label: Int, val panel: Boolean = false) {
    PLAYBACK(Icons.play, R.string.section_playback, panel = true),
    HOME(Icons.home, R.string.section_home, panel = true),
    SERVICES(Icons.layers, R.string.section_services, panel = true),
    TRAKT(Icons.sync, R.string.section_trakt, panel = true),
    APPS(Icons.grid, R.string.section_apps, panel = true),
    LOOK(Icons.palette, R.string.section_look, panel = true),
    SCREENSAVER(Icons.moon, R.string.section_screensaver, panel = true),
    SOUND(Icons.soundbar, R.string.section_sound, panel = true),
    GAMES(Icons.game, R.string.section_games, panel = true),
    PHONE(Icons.phone, R.string.section_phone, panel = true),
    ANDROID(Icons.gear, R.string.section_android, panel = true),
    // Tu Jellyfin and the keys, and Volver a configurar: the first-run wizard again (setup/)
    SETUP(Icons.restart, R.string.section_setup, panel = true),
    ABOUT(Icons.info, R.string.section_about),
}

private fun Mode.label() = when (this) {
    Mode.OSCURO -> R.string.mode_oscuro
    Mode.NEGRO -> R.string.mode_negro
    Mode.CLARO -> R.string.mode_claro
}

private fun Accent.label() = when (this) {
    Accent.MENTA -> R.string.accent_menta
    Accent.AZUL -> R.string.accent_azul
    Accent.LAVANDA -> R.string.accent_lavanda
    Accent.AMBAR -> R.string.accent_ambar
    Accent.CORAL -> R.string.accent_coral
    Accent.ROSA -> R.string.accent_rosa
    Accent.LIMA -> R.string.accent_lima
    Accent.NEUTRO -> R.string.accent_neutro
}

/** An accent as it shows in a mode: the dark modes' colour, or Claro's darker one. */
private fun Accent.color(mode: Mode) = Color(if (mode == Mode.CLARO) light else dark)

/** Ajustes opened on Aplicaciones, once: an app's menu on Inicio's row, Ordenar en Ajustes (spec: Inicio, the apps' row). */
internal object AjustesOpening {
    private var apps = false

    fun onApps() {
        apps = true
    }

    /** Whether this opening is on Aplicaciones: true once after [onApps]. */
    fun takeApps(): Boolean = apps.also { apps = false }
}

/**
 * Ajustes (docs/redesign: Ajustes): its sections down the left, the focused one told on the right. Built so
 * far: Reproducción (AjustesDetalle: languages and skips, each value in a centred choice dialog), Inicio (its
 * rows' switches and order, and the carousel's switch), Mis servicios (each with its rows on the right, entered with OK or
 * Right), Trakt (the account, the sync's switch, Desconectar: AjustesTrakt), Aplicaciones (Inicio's apps in the
 * household's order: Mover, Quitar de Inicio, Añadir app), Pantalla y aspecto (the board
 * Acentos: the mode and the accent, which every screen follows at once and the device keeps), Android's own
 * pages (AjustesAndroid: Vesper's stand-in for Google TV's settings panel), and what Vesper is. The others come
 * with what they set.
 */
@Composable
fun AjustesScreen(onLook: (Look) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit, onResumen: (String) -> Unit = {},
                  onSetup: () -> Unit = {}) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    var shown by remember { mutableStateOf(if (AjustesOpening.takeApps()) Section.APPS else Section.entries.first()) }
    /** A section's rows have the focus (Reproducción's, Mis servicios'): Back and Left go back to its section. */
    var inPanel by remember { mutableStateOf(false) }
    /** Reproducción's choice dialog, while it is open: it takes the keys. */
    var asking by remember { mutableStateOf<Asking?>(null) }
    /**
     * Ajustes › Trakt's dialog (Conectar Trakt's code, Desconectar's question) and the row it goes back to, while it is
     * open: it takes the keys.
     */
    var traktAsk by remember { mutableStateOf<Pair<TraktAsk, FocusRequester>?>(null) }
    /** Volver a configurar's question and the row it goes back to, while it is open: it takes the keys. */
    var setupAsk by remember { mutableStateOf<FocusRequester?>(null) }
    /** Inicio's Ciudad del tiempo dialog (ui/AjustesTiempo.kt) and the row it goes back to, while it is open: it takes the keys. */
    var cityAsk by remember { mutableStateOf<FocusRequester?>(null) }
    val panelFirst = remember { FocusRequester() }
    /** Aspecto de los subtítulos, opened from Reproducción's row over the whole page. */
    var subtitleLook by remember { mutableStateOf(false) }
    // Each closing reads the look again for its row, and the focus goes back to that row
    var lookVersion by remember { mutableIntStateOf(0) }
    val lookRow = remember { FocusRequester() }
    var railOpen by remember { mutableStateOf(false) }
    /** A row of Inicio or an app of Aplicaciones being moved: the panel takes every key until OK or Back. */
    var panelMoving by remember { mutableStateOf(false) }
    /** Salvapantallas' Ver ahora: the screensaver over everything until a key. */
    var dreaming by remember { mutableStateOf(false) }
    val rows = remember { Section.entries.associateWith { FocusRequester() } }
    fun focusBack() {
        runCatching { rows.getValue(shown).requestFocus() }
    }
    // At first: the section's row, a frame on, once the rows can take the focus
    LaunchedEffect(Unit) {
        awaitFrame()
        focusBack()
    }
    // What some sections show is read from the device as Ajustes opens (Mis servicios' apps and logos, Aplicaciones'
    // banners, Juegos' cores, Salvapantallas' scenes), so each comes whole as the focus reaches it; the banners go as
    // Ajustes closes
    val context = LocalContext.current
    LaunchedEffect(Unit) { prefetchServices(context) }
    LaunchedEffect(Unit) { prefetchApps(context) }
    LaunchedEffect(Unit) { prefetchGames(context) }
    LaunchedEffect(Unit) { prefetchDream(context) }
    DisposableEffect(Unit) { onDispose { forgetApps() } }
    LaunchedEffect(subtitleLook) {
        if (subtitleLook || lookVersion == 0) return@LaunchedEffect
        awaitFrame()
        runCatching { lookRow.requestFocus() }
    }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            wasCovered = true
            return@LaunchedEffect
        }
        if (!wasCovered) return@LaunchedEffect
        wasCovered = false
        awaitFrame()
        focusBack()
    }

    Box(Modifier
        .fillMaxSize()
        .drawWithContent { if (!covered) drawContent() }
        .background(look.ground)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || railOpen || subtitleLook || asking != null || traktAsk != null ||
                setupAsk != null || cityAsk != null || panelMoving || dreaming) {
                return@onPreviewKeyEvent false
            }
            when (event.key) {
                Key.Back -> {
                    if (inPanel) focusBack() else onBack()
                    true
                }
                Key.DirectionLeft -> {
                    if (!focusManager.moveFocus(FocusDirection.Left)) {
                        if (inPanel) focusBack() else railOpen = true
                    }
                    true
                }
                // The sections take the focus, and a section's rows once entered
                Key.DirectionRight -> when {
                    inPanel -> false
                    shown.panel -> {
                        runCatching { panelFirst.requestFocus() }
                        true
                    }
                    else -> true
                }
                else -> false
            }
        }
        .focusable()
    ) {
        BasicText(stringResource(R.string.place_settings), style = styles.title, modifier = Modifier.offset(GUTTER.dp, 76.dp))
        // Thirteen sections: 2 px between their rows keeps the last 54 px above the screen's foot
        Column(Modifier.offset(GUTTER.dp, 170.dp).width(400.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (section in Section.entries) {
                // Ajustes de Android leaves for Android's own pages: its chevron says so (docs/redesign: Ajustes' .go)
                SettingsRow(stringResource(section.label), section.icon, on = section == shown,
                    trailing = if (section == Section.ANDROID) Icons.chevron else null,
                    // Up and Down stay in the column, which the sections' rows lie beside
                    modifier = Modifier.focusRequester(rows.getValue(section)).focusProperties {
                        canFocus = !subtitleLook
                        if (section == Section.entries.first()) up = FocusRequester.Cancel
                        if (section == Section.entries.last()) down = FocusRequester.Cancel
                    },
                    onFocused = { shown = section }) {
                    when (section) {
                        Section.PLAYBACK, Section.HOME, Section.SERVICES, Section.TRAKT, Section.APPS, Section.LOOK,
                        Section.SCREENSAVER, Section.SOUND, Section.GAMES, Section.PHONE, Section.ANDROID, Section.SETUP ->
                            runCatching { panelFirst.requestFocus() }
                        Section.ABOUT -> Unit
                    }
                }
            }
        }
        // The right side as one piece (the user, 8 December 2026: «Mis servicios se sigue cargando mal, como un trozo de
        // pantalla hasta que está el resto; pasa muy parecido con los temas»: the heading came at once, the panel after
        // its own 200 ms fade, Mis servicios after reading the TV's apps): the focused section's heading, note and panel
        // come in the same frame, once what it shows has been read, and nothing of it fades in on its own. A fade of the
        // whole side at each move was drawn too (160 ms): its first frame showed nothing and each step blinked, where the
        // side changing at once showed the new section whole in the key's first frame
        val right = shown.takeIf { it.ready() }
        if (right != null) key(right) {
            Box(Modifier.fillMaxSize()) {
                RightSide(right, look, styles)
                if (right == Section.PLAYBACK) {
                    PlaybackPanel(panelFirst, rows.getValue(Section.PLAYBACK), onFocusIn = { inPanel = it }, onAsk = { asking = it },
                        lookRow = lookRow, lookVersion = lookVersion, onLook = { subtitleLook = true })
                }
                if (right == Section.HOME) {
                    HomePanel(panelFirst, rows.getValue(Section.HOME), onFocusIn = { inPanel = it }, onMoving = { panelMoving = it },
                        onResumen = onResumen, onCity = { from -> cityAsk = from })
                }
                if (right == Section.SERVICES) ServicesPanel(panelFirst, rows.getValue(Section.SERVICES)) { inPanel = it }
                if (right == Section.TRAKT) {
                    TraktPanel(panelFirst, rows.getValue(Section.TRAKT), onFocusIn = { inPanel = it },
                        onAsk = { ask, from -> traktAsk = ask to from })
                }
                if (right == Section.APPS) {
                    AppsPanel(panelFirst, rows.getValue(Section.APPS), onFocusIn = { inPanel = it }, onMoving = { panelMoving = it },
                        onAsk = { asking = it })
                }
                if (right == Section.ANDROID) AndroidPanel(panelFirst, rows.getValue(Section.ANDROID)) { inPanel = it }
                if (right == Section.GAMES) GamesPanel(panelFirst, rows.getValue(Section.GAMES)) { inPanel = it }
                if (right == Section.PHONE) PhonePanel(panelFirst, rows.getValue(Section.PHONE)) { inPanel = it }
                if (right == Section.LOOK) AspectPanel(onLook, panelFirst, rows.getValue(Section.LOOK)) { inPanel = it }
                if (right == Section.SOUND) {
                    SoundPanel(panelFirst, rows.getValue(Section.SOUND), onFocusIn = { inPanel = it }, onAsk = { asking = it })
                }
                if (right == Section.SCREENSAVER) {
                    DreamPanel(panelFirst, rows.getValue(Section.SCREENSAVER), onFocusIn = { inPanel = it }, onAsk = { asking = it },
                        onPreview = { dreaming = true })
                }
                if (right == Section.SETUP) {
                    com.vesper.tv.setup.SetupPanel(panelFirst, rows.getValue(Section.SETUP), onFocusIn = { inPanel = it },
                        onAgain = { from -> setupAsk = from })
                }
            }
        }
        if (subtitleLook) SubtitleLookPage(onClose = {
            subtitleLook = false
            lookVersion++
        })

        Clock(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 96.dp))
        Rail(Place.SETTINGS, railOpen,
            onPick = { picked ->
                railOpen = false
                if (picked != Place.SETTINGS && onPlace(picked)) return@Rail
                focusBack()
            },
            onLeave = {
                railOpen = false
                focusBack()
            })
        // Over everything, the clock and the rail too (AjustesDetalle); closed, the focus goes back to its row
        asking?.let { open ->
            ChoiceDialog(open, onClose = {
                asking = null
                runCatching { open.from.requestFocus() }
            })
        }
        traktAsk?.let { (open, from) ->
            TraktDialog(open, onClose = { toFirst ->
                traktAsk = null
                // Back to the row that asked; after Desconectar to the first, the account's row going
                runCatching { (if (toFirst) panelFirst else from).requestFocus() }
            })
        }
        setupAsk?.let { from ->
            com.vesper.tv.setup.SetupAgainDialog(onAgain = onSetup, onClose = {
                setupAsk = null
                runCatching { from.requestFocus() }
            })
        }
        cityAsk?.let { from ->
            CityDialog(onClose = {
                cityAsk = null
                runCatching { from.requestFocus() }
            })
        }
        if (dreaming) DreamPreview(onClose = {
            dreaming = false
            focusBack()
        })
    }
}

/**
 * Whether what a section shows has been read: Mis servicios' apps and logos, Aplicaciones' banners, Juegos' cores,
 * Salvapantallas' scenes.
 */
private fun Section.ready(): Boolean = when (this) {
    Section.SERVICES -> servicesReady()
    Section.APPS -> appsReady()
    Section.GAMES -> gamesReady()
    Section.SCREENSAVER -> dreamReady()
    else -> true
}

/** A section's heading and its note on the right (docs/redesign: Ajustes' .h-m and its line); Acerca de, Vesper's name. */
@Composable
private fun RightSide(section: Section, look: Look, styles: com.vesper.tv.ui.look.Styles) {
    BasicText(stringResource(section.label), style = styles.section, modifier = Modifier.offset(640.dp, 96.dp))
    val note = when (section) {
        // Its rows begin where a note would be (AjustesDetalle)
        Section.PLAYBACK -> null
        Section.HOME -> stringResource(R.string.section_home_note)
        Section.SERVICES -> stringResource(R.string.section_services_note)
        Section.TRAKT -> stringResource(R.string.section_trakt_note)
        Section.APPS -> stringResource(R.string.section_apps_note)
        Section.LOOK -> stringResource(R.string.section_look_note, stringResource(look.mode.label()),
            stringResource(look.accentName.label()))
        Section.SCREENSAVER -> stringResource(R.string.section_screensaver_note)
        Section.SOUND -> stringResource(R.string.section_sound_note)
        Section.GAMES -> stringResource(R.string.section_games_note)
        Section.PHONE -> stringResource(R.string.section_phone_note)
        Section.ANDROID -> stringResource(R.string.section_android_note)
        Section.SETUP -> stringResource(R.string.section_setup_note)
        Section.ABOUT -> stringResource(R.string.section_about_note, BuildConfig.VERSION_NAME)
    }
    // Acerca de: Vesper's name as its brand sets it (docs/redesign: Marca), over what it is and whose data and art it shows
    val about = section == Section.ABOUT
    if (about) {
        Wordmark(64, 10, 15f, 8, look.text, Modifier.offset(640.dp, 156.dp), glow = StarGlow(10f, 2f, .75f), light = look.light)
    }
    if (note != null) {
        BasicText(note, style = styles.bio, modifier = Modifier.offset(640.dp, if (about) 248.dp else 152.dp).width(1000.dp))
    }
}

/** A row of a settings list (docs/redesign: .srow): its icon and name; the section on show marked. */
@Composable
private fun SettingsRow(label: String, icon: ImageVector, on: Boolean, trailing: ImageVector?, modifier: Modifier,
                        onFocused: () -> Unit, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(64.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            val radius = CornerRadius(20.dp.toPx())
            if (on && lift.value < .99f) drawRoundRect(look.on, cornerRadius = radius)
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = radius)
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = lerp(look.text, look.ink, lift.value)
        Image(rememberVectorPainter(icon), contentDescription = null, colorFilter = ColorFilter.tint(color),
            modifier = Modifier.size(28.dp).graphicsLayer { alpha = .85f })
        Spacer(Modifier.width(18.dp))
        BasicText(label, style = styles.pill.copy(color = color, fontSize = styles.pill.fontSize * 23f / 20f), maxLines = 1,
            modifier = Modifier.weight(1f))
        trailing?.let {
            Image(rememberVectorPainter(it), contentDescription = null, colorFilter = ColorFilter.tint(color),
                modifier = Modifier.size(22.dp).graphicsLayer { alpha = .6f })
        }
    }
}

/**
 * Pantalla y aspecto (docs/redesign: Acentos) on the right, as every section shows its rows: the three modes, each
 * drawn small in its own colours, and the eight accents; OK or Right from the section enters, OK chooses, and the
 * whole of Vesper turns at once. What the focused accent marks shows under them. Left from the first card and
 * Back go back to [section]. Shown while the section has the focus, before it is entered (the TV, 8 December
 * 2026: it showed nothing until OK opened a page of its own).
 */
@Composable
private fun AspectPanel(onLook: (Look) -> Unit, first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var previewed by remember { mutableStateOf<Accent?>(null) }
    Box(Modifier
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup()
    ) {
        BasicText(stringResource(R.string.mode_label).uppercase(), style = styles.eyebrow, modifier = Modifier.offset(640.dp, 226.dp))
        Row(Modifier.offset(640.dp, 258.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Mode.entries.forEachIndexed { index, mode ->
                ModeCard(mode, look.accentName, chosen = mode == look.mode,
                    modifier = Modifier
                        .then(if (mode == look.mode) Modifier.focusRequester(first) else Modifier)
                        .focusProperties {
                            if (index == 0) left = section
                            up = FocusRequester.Cancel
                        }) {
                    onLook(Look(mode, look.accentName))
                }
            }
        }

        BasicText(stringResource(R.string.accent_label).uppercase(), style = styles.eyebrow, modifier = Modifier.offset(640.dp, 518.dp))
        Row(Modifier.offset(640.dp, 550.dp).onFocusChanged { if (!it.hasFocus) previewed = null },
            horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            Accent.entries.forEachIndexed { index, accent ->
                Swatch(accent, look.mode, chosen = accent == look.accentName, onFocused = { previewed = accent },
                    modifier = Modifier.focusProperties { if (index == 0) left = section }) {
                    onLook(Look(look.mode, accent))
                }
            }
        }

        AccentPreview(previewed ?: look.accentName, Modifier.offset(640.dp, 700.dp))
    }
}

/** A mode, drawn small in its own colours (docs/redesign: Acentos), its name under it, ticked when chosen. */
@Composable
private fun ModeCard(mode: Mode, accent: Accent, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Column(modifier
        .width(300.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.05f) * p
            scaleY = 1f + Motion.zoom(.05f) * p
            translationY = -6.dp.toPx() * p * Motion.moves
        }
        .drawBehind {
            glass(look, 26.dp.toPx())
            if (lift.value > .01f) drawRoundRect(look.text.copy(alpha = lift.value), cornerRadius = CornerRadius(26.dp.toPx()),
                style = Stroke(3.dp.toPx()))
        }
        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 18.dp)) {
        Spacer(Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(16.dp))
            .drawBehind { miniScreen(mode, accent) })
        Row(Modifier.padding(start = 4.dp, top = 14.dp).height(22.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(stringResource(mode.label()), style = styles.pill.copy(fontSize = styles.pill.fontSize * 22f / 20f,
                fontWeight = styles.rowTitle.fontWeight), maxLines = 1)
            if (chosen) {
                Spacer(Modifier.width(10.dp))
                Image(rememberVectorPainter(Icons.check), contentDescription = null, colorFilter = ColorFilter.tint(look.accent),
                    modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** A screen of [mode] in small: a poster, a title and its line, a button and a bar in the accent. */
private fun DrawScope.miniScreen(mode: Mode, accent: Accent) {
    val px = { v: Int -> v.dp.toPx() }
    drawRect(Color(mode.ground))
    if (mode == Mode.NEGRO) drawRoundRect(Color(mode.line), cornerRadius = CornerRadius(px(16)), style = Stroke(px(1)))
    val tone = accent.color(mode)
    drawRoundRect(Brush.verticalGradient(listOf(tone.copy(alpha = .85f), Color(mode.surface)), startY = px(14), endY = px(92)),
        topLeft = Offset(px(14).toFloat(), px(14).toFloat()), size = Size(px(52).toFloat(), px(78).toFloat()),
        cornerRadius = CornerRadius(px(7).toFloat()))
    drawRoundRect(Color(mode.text), topLeft = Offset(px(78).toFloat(), px(18).toFloat()), size = Size(px(120).toFloat(), px(12).toFloat()),
        cornerRadius = CornerRadius(px(6).toFloat()))
    drawRoundRect(Color(mode.meta), topLeft = Offset(px(78).toFloat(), px(40).toFloat()), size = Size(px(160).toFloat(), px(8).toFloat()),
        cornerRadius = CornerRadius(px(4).toFloat()))
    drawRoundRect(Color(if (mode == Mode.CLARO) mode.panel else mode.surface), topLeft = Offset(px(14).toFloat(), px(110).toFloat()),
        size = Size(px(130).toFloat(), px(30).toFloat()), cornerRadius = CornerRadius(px(15).toFloat()))
    if (mode == Mode.CLARO) drawRoundRect(Color(mode.hair), topLeft = Offset(px(14).toFloat(), px(110).toFloat()),
        size = Size(px(130).toFloat(), px(30).toFloat()), cornerRadius = CornerRadius(px(15).toFloat()), style = Stroke(px(1).toFloat()))
    drawRoundRect(tone, topLeft = Offset(px(14).toFloat(), px(148).toFloat()), size = Size(px(170).toFloat(), px(4).toFloat()),
        cornerRadius = CornerRadius(px(2).toFloat()))
}

/** An accent's swatch (docs/redesign: Acentos): its colour round, its name under it, ringed and ticked when chosen. */
@Composable
private fun Swatch(accent: Accent, mode: Mode, chosen: Boolean, onFocused: () -> Unit, modifier: Modifier = Modifier,
                   onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val tone = accent.color(mode)
    Column(modifier
        .width(96.dp)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier
            .size(76.dp)
            .graphicsLayer {
                val p = lift.value
                scaleX = 1f + Motion.zoom(.14f) * p
                scaleY = 1f + Motion.zoom(.14f) * p
                translationY = -6.dp.toPx() * p * Motion.moves
            }
            .drawBehind {
                if (chosen) drawCircle(tone.copy(alpha = .25f), radius = size.minDimension / 2 + 4.dp.toPx())
                drawCircle(tone)
            }, contentAlignment = Alignment.Center) {
            if (chosen) {
                Image(rememberVectorPainter(Icons.check), contentDescription = null,
                    // A mode's ink is what reads on its accent: near black on the dark modes' light ones, white on Claro's
                    colorFilter = ColorFilter.tint(Color(mode.ink)),
                    modifier = Modifier.size(30.dp))
            }
        }
        Spacer(Modifier.height(if (focused) 16.dp else 12.dp))
        val weight = when {
            focused -> 680
            chosen -> 600
            else -> 520
        }
        BasicText(stringResource(accent.label()), style = styles.pill.copy(
            fontSize = styles.pill.fontSize * 19f / 20f,
            fontWeight = androidx.compose.ui.text.font.FontWeight(weight),
            color = if (focused || chosen) look.text else look.body, textAlign = TextAlign.Center), maxLines = 1)
    }
}

/** What an accent marks (docs/redesign: Acentos): a switch on, what is new and the progress, in its colour. */
@Composable
private fun AccentPreview(accent: Accent, modifier: Modifier) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    val tone = accent.color(look.mode)
    Box(modifier
        .size(1100.dp, 330.dp)
        .drawBehind { glass(look, 30.dp.toPx()) }
        .padding(horizontal = 30.dp, vertical = 26.dp)) {
        BasicText(stringResource(R.string.accent_preview, stringResource(accent.label())).uppercase(), style = styles.eyebrow,
            maxLines = 1)
        val label = styles.pill.copy(fontSize = styles.pill.fontSize * 21f / 20f, fontWeight = styles.meta.fontWeight)
        Column(Modifier.offset(y = 64.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(52.dp, 30.dp).drawBehind {
                    drawRoundRect(tone, cornerRadius = CornerRadius(15.dp.toPx()))
                    drawCircle(Color(Mode.OSCURO.text), radius = 11.dp.toPx(), center = Offset(size.width - 15.dp.toPx(), size.height / 2))
                })
                Spacer(Modifier.width(16.dp))
                BasicText(stringResource(R.string.accent_switch), style = label, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(28.dp).clip(RoundedCornerShape(8.dp)).background(tone).padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center) {
                    BasicText(stringResource(R.string.chip_new_episode).uppercase(),
                        style = styles.chip.copy(color = look.ink), maxLines = 1)
                }
                Spacer(Modifier.width(16.dp))
                BasicText(stringResource(R.string.accent_new), style = label, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(180.dp, 6.dp).clip(CircleShape).drawBehind {
                    drawRect(look.line)
                    drawRect(tone, size = Size(size.width * .48f, size.height))
                })
                Spacer(Modifier.width(16.dp))
                BasicText(stringResource(R.string.accent_progress), style = label, maxLines = 1)
            }
        }
    }
}
