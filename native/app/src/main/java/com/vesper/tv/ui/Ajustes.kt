package com.vesper.tv.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import com.vesper.tv.Tuning
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.BuildConfig
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.dev.ConfigStore
import com.vesper.tv.games.GamesKeeper
import com.vesper.tv.jellyfin.LibraryPrefs
import com.vesper.tv.phone.PhoneService
import com.vesper.tv.trakt.TraktShown
import com.vesper.tv.ui.look.Ahead
import com.vesper.tv.ui.look.AheadHost
import com.vesper.tv.ui.look.ArtUnder
import com.vesper.tv.ui.look.Caps
import com.vesper.tv.ui.look.HelpBar
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalCovered
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalPageOpening
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PaneGrid
import com.vesper.tv.ui.look.PaneHeader
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import com.vesper.tv.ui.look.RailBrand
import com.vesper.tv.ui.look.RailEyebrow
import com.vesper.tv.ui.look.RailRow
import com.vesper.tv.ui.look.RailStatus
import com.vesper.tv.ui.look.SettingCard
import com.vesper.tv.ui.look.SettingsBar
import com.vesper.tv.ui.look.SettingsSheet
import com.vesper.tv.ui.look.SheetLine
import com.vesper.tv.ui.look.StarGlow
import com.vesper.tv.ui.look.Theme
import com.vesper.tv.ui.look.ThemeSwatch
import com.vesper.tv.ui.look.Toggle
import com.vesper.tv.ui.look.Wordmark
import com.vesper.tv.ui.look.glass
import com.vesper.tv.ui.look.helps
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.railGround
import com.vesper.tv.ui.look.rememberKeepRoom
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.first
import com.vesper.tv.ui.look.fadingEdges
import com.vesper.tv.ui.look.EdgeBump

/** Ajustes' sections down the rail: each its icon, its name, the line under its name in the pane, and whether it is entered. */
private enum class Section(val icon: ImageVector, val label: Int, val sub: Int, val panel: Boolean = true) {
    PLAYBACK(Icons.play, R.string.section_playback, R.string.settings_sub_playback),
    HOME(Icons.home, R.string.section_home, R.string.settings_sub_home),
    SERVICES(Icons.layers, R.string.section_services, R.string.settings_sub_services),
    TRAKT(Icons.sync, R.string.section_trakt, R.string.settings_sub_trakt),
    APPS(Icons.grid, R.string.section_apps, R.string.settings_sub_apps),
    LOOK(Icons.palette, R.string.section_look, R.string.settings_sub_look),
    // Reposo: the screensaver, and when the TV dims and turns off (AjustesReposo.kt)
    REST(Icons.moon, R.string.section_rest, R.string.settings_sub_rest),
    SOUND(Icons.soundbar, R.string.section_sound, R.string.settings_sub_sound),
    GAMES(Icons.game, R.string.section_games, R.string.settings_sub_games),
    PHONE(Icons.phone, R.string.section_phone, R.string.settings_sub_phone),
    ANDROID(Icons.gear, R.string.section_android, R.string.settings_sub_android),
    // Tu Jellyfin and the keys, and Volver a configurar: the first-run wizard again (setup/)
    SETUP(Icons.restart, R.string.section_setup, R.string.settings_sub_setup),
    // What Vesper is: read in the pane, nothing in it to enter
    ABOUT(Icons.info, R.string.section_about, R.string.settings_sub_about, panel = false),
}

/**
 * The sections' groups, as Vesper Home's Ajustes groups its own: each eyebrow over its group's first section, the
 * household's own (Para ver) in the accent.
 */
private val GROUPS = mapOf(Section.PLAYBACK to R.string.settings_group_watch, Section.APPS to R.string.settings_group_tv,
    Section.SETUP to R.string.settings_group_vesper)

/**
 * Where Ajustes opens: where it was left (Vesper Home's settings_page), the device keeping it; on Aplicaciones once, from an
 * app's menu on Inicio's row (Ordenar en Ajustes: spec, Inicio, the apps' row).
 */
internal object AjustesOpening {
    private const val FILE = "ajustes"
    private const val SECTION = "section"
    private var apps = false

    /**
     * The focus rests on a button that opens Ajustes (the top bar's): MainActivity composes it ahead, a piece at a time, so OK
     * opens it at once (look.md 13).
     */
    var near by mutableStateOf(false)

    fun onApps() {
        apps = true
    }

    /** Whether the next opening is to be on Aplicaciones ([onApps]): one composed ahead would open where it was left. */
    val forApps: Boolean get() = apps

    /** Whether this opening is on Aplicaciones: true once after [onApps]. */
    fun takeApps(): Boolean = apps.also { apps = false }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The section Ajustes was left on, by its name. */
    fun last(context: Context): String? = prefs(context).getString(SECTION, null)

    fun keep(context: Context, section: String) {
        if (last(context) != section) prefs(context).edit().putString(SECTION, section).apply()
    }

    /** As a first visit: the shots open each theme's Ajustes on Reproducción. */
    fun forget(context: Context) {
        prefs(context).edit().remove(SECTION).apply()
    }
}

private fun opening(context: Context): Section = when {
    AjustesOpening.takeApps() -> Section.APPS
    else -> AjustesOpening.last(context)?.let { name -> Section.entries.firstOrNull { it.name == name } } ?: Section.entries.first()
}

/**
 * Ajustes as Vesper Home's (its SettingsActivity, v1.4.0's two panels): one sheet of glass over the last artwork, the
 * sections down a rail on its left in their groups, with a count or a value where they have one, and Vesper's state at its
 * foot; on its right the focused section's pane, its name and a line under it, its rows, and a bar at its foot with what
 * the focused piece is for, the keys it takes and a confirmation now and then.
 *
 * The pane follows the focus down the rail, composed ahead a piece at a time ([AheadHost]: composed at once, each section
 * stopped the TV for 100 to 450 ms) and shown with its name once whole. Right or OK goes in, to its first row (Pantalla y
 * aspecto: the theme in use), finishing the pane at once if it was still being composed;
 * Left at the pane's edge and Back come back to the section; Back on the rail closes. While the pane has the focus the rail
 * takes none, so Up and Down stop at the pane's ends. Ajustes opens where it was left.
 */
@Composable
fun AjustesScreen(onLook: (Look) -> Unit, onPlace: (Place) -> Boolean, onBack: () -> Unit, onResumen: (String) -> Unit = {},
                  onSetup: () -> Unit = {}) {
    val look = LocalLook.current
    val focusManager = LocalFocusManager.current
    val covered = LocalCovered.current
    val context = LocalContext.current
    /** Opened, or composed ahead while the focus rests on its button (MainActivity), and whether it is whole yet. */
    val pageOpening = LocalPageOpening.current
    /**
     * The section the rail's focus is on ([Ahead.next]) and the one the pane shows ([Ahead.shown]), read only where needed;
     * the first pane composed ahead too, as the rail and the sheet's foot are ([page]), so not even the opening stops the TV.
     */
    val ahead = remember { Ahead(opening(context), composed = false) }
    /** The sheet's rail, the pane's place and the sheet's foot, composed ahead a piece at a time: whole once [Ahead.whole]. */
    val page = remember { Ahead(Unit, composed = false) }
    LaunchedEffect(ahead) { snapshotFlow { ahead.next }.collect { AjustesOpening.keep(context, it.name) } }
    /** A section's rows have the focus: Back, and Left at the pane's edge, go back to its section. */
    var inPanel by remember { mutableStateOf(false) }
    /** Whether the rail's sections take the focus: not while the pane has it. */
    val railOpen = remember { mutableStateOf(true) }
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
    /** Reposo's Salvapantallas › Ver ahora: the screensaver over everything and the row it goes back to. */
    var reposoFrom by remember { mutableStateOf<FocusRequester?>(null) }
    /** Each section's first row, where Right goes in. */
    val firsts = remember { Section.entries.associateWith { FocusRequester() } }
    /** Right on a section whose pane was still being composed: the focus goes in once it shows. */
    var entering by remember { mutableStateOf<Section?>(null) }
    /** Aspecto de los subtítulos, opened from Reproducción's row over the whole sheet. */
    var subtitleLook by remember { mutableStateOf(false) }
    // Each closing reads the look again for its row, and the focus goes back to that row
    var lookVersion by remember { mutableIntStateOf(0) }
    val lookRow = remember { FocusRequester() }
    /** A row of Inicio or an app of Aplicaciones being moved: the panel takes every key until OK or Back. */
    var panelMoving by remember { mutableStateOf(false) }
    val rows = remember { Section.entries.associateWith { FocusRequester() } }
    val bar = remember { SettingsBar() }
    fun focusBack() {
        railOpen.value = true
        runCatching { rows.getValue(ahead.next).requestFocus() }
    }
    fun enter() {
        val section = ahead.next
        if (!section.panel || !section.ready()) return
        if (ahead.shown == section && ahead.whole) runCatching { firsts.getValue(section).requestFocus() }
        else {
            entering = section
            ahead.hurry = true
        }
    }
    LaunchedEffect(ahead) {
        snapshotFlow { ahead.shown.takeIf { ahead.whole } }.collect { now ->
            if (now == null || entering != now) return@collect
            entering = null
            // A frame to measure and place it, then in
            repeat(2) { awaitFrame() }
            if (ahead.next == now) runCatching { firsts.getValue(now).requestFocus() }
        }
    }
    // Each section's pane, made once: what changes it reads from state, as the pane is composed ahead (AheadHost)
    val onLookNow by rememberUpdatedState(onLook)
    val onResumenNow by rememberUpdatedState(onResumen)
    val panes = remember {
        Section.entries.associateWith { section ->
            val first = firsts.getValue(section)
            val pane: @Composable () -> Unit = when (section) {
                Section.PLAYBACK -> { { PlaybackPanel(first, lookRow = lookRow, lookVersion = lookVersion, onLook = { subtitleLook = true }) } }
                Section.HOME -> { {
                    HomePanel(first, onMoving = { panelMoving = it }, onResumen = { onResumenNow(it) }, onCity = { from -> cityAsk = from })
                } }
                Section.SERVICES -> { { ServicesPanel(first) } }
                Section.TRAKT -> { { TraktPanel(first, onAsk = { ask, from -> traktAsk = ask to from }) } }
                Section.APPS -> { { AppsPanel(first, onMoving = { panelMoving = it }, onAsk = { asking = it }) } }
                Section.LOOK -> { { AspectPanel({ onLookNow(it) }, first) } }
                Section.REST -> { { RestPanel(first, onReposo = { from -> reposoFrom = from }) } }
                Section.SOUND -> { { SoundPanel(first) } }
                Section.GAMES -> { { GamesPanel(first) } }
                Section.PHONE -> { { PhonePanel(first) } }
                Section.ANDROID -> { { AndroidPanel(first) } }
                Section.SETUP -> { { com.vesper.tv.setup.SetupPanel(first, onAgain = { from -> setupAsk = from }) } }
                Section.ABOUT -> { { AboutPane() } }
            }
            pane
        }
    }
    // Opened before it was composed whole (OK on its button at once, or another way in): what is left of it at once
    LaunchedEffect(pageOpening) {
        snapshotFlow { pageOpening.warm }.first { !it }
        if (!page.whole) page.hurry = true
        if (!ahead.whole) ahead.hurry = true
    }
    // Whole, it may come in (PageHost): the rail and the first pane, or the rail alone while what the pane shows is still
    // being read (Aplicaciones' banners), its pane then coming once read, as before
    LaunchedEffect(pageOpening) {
        snapshotFlow { page.whole && (ahead.whole || !ahead.next.ready()) }.first { it }
        pageOpening.whole = true
    }
    // Opened, the section's row takes the focus once the rail is placed and the page lets the focus in: two frames on, as
    // one composed ahead is let in by the frame after OK
    LaunchedEffect(pageOpening) {
        snapshotFlow { page.whole && !pageOpening.warm }.first { it }
        repeat(2) { awaitFrame() }
        focusBack()
    }
    // What some sections show is read from the device as Ajustes opens (Mis servicios' apps and logos, Aplicaciones'
    // banners, Juegos' cores, Android's pages), so each comes whole as the focus reaches it; the banners go as
    // Ajustes closes
    LaunchedEffect(Unit) { prefetchServices(context) }
    LaunchedEffect(Unit) { prefetchApps(context) }
    LaunchedEffect(Unit) { prefetchGames(context) }
    LaunchedEffect(Unit) { prefetchAndroidPages(context) }
    DisposableEffect(Unit) { onDispose { forgetApps() } }
    LaunchedEffect(subtitleLook) {
        if (subtitleLook || lookVersion == 0) return@LaunchedEffect
        awaitFrame()
        runCatching { lookRow.requestFocus() }
    }
    // The sheet's rail, the pane's place and the sheet's foot, made once ([page]): what changes they read from state
    val body = remember<@Composable () -> Unit> {
        {
            Row(Modifier.fillMaxSize()) {
                Rail(ahead, rows, railOpen, subtitleLook, onFocused = { section ->
                    // A move to another section composes it a piece at a time; the focus landing where it was (Ajustes
                    // opening, Back from the pane) leaves what was hurried hurried
                    val moved = ahead.next != section
                    ahead.next = section
                    if (moved && entering != section) {
                        entering = null
                        ahead.hurry = false
                    }
                }, onEnter = ::enter)
                Spacer(Modifier.width(1.dp).fillMaxHeight().background(SettingsSheet.divider))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    SectionHeader(ahead)
                    SheetLine(SettingsSheet.headerLine)
                    // The pane as one piece (the user, 8 December 2026: «Mis servicios se sigue cargando mal, como
                    // un trozo de pantalla hasta que está el resto»): the focused section's rows come in the same
                    // frame as its name, once what it shows has been read and they are composed whole, and nothing
                    // of it fades in on its own
                    Box(Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onFocusChanged {
                            inPanel = it.hasFocus
                            if (it.hasFocus) railOpen.value = false
                        }
                        .focusGroup()) {
                        AheadHost(ahead, content = { section -> if (Tuning.on("pane")) panes.getValue(section) else NO_PANE },
                            modifier = Modifier.fillMaxSize(), ready = { it.ready() })
                    }
                    HelpBar()
                }
            }
        }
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

    CompositionLocalProvider(LocalSettingsBar provides bar) {
        Box(Modifier
            .fillMaxSize()
            .drawWithContent { if (!covered) drawContent() }
            .background(look.ground)
            // After the focused piece: a choice's row takes Left and Right itself, a grid moves along its line
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || subtitleLook || asking != null || traktAsk != null ||
                    setupAsk != null || cityAsk != null || reposoFrom != null || panelMoving) {
                    return@onKeyEvent false
                }
                when (event.key) {
                    Key.Back -> {
                        if (inPanel) focusBack() else onBack()
                        true
                    }
                    // At the pane's left edge, back to the section; on the rail, nowhere: its row bumps
                    Key.DirectionLeft -> {
                        if (!inPanel) EdgeBump.bump(FocusDirection.Left)
                        else if (!focusManager.moveFocus(FocusDirection.Left)) focusBack()
                        true
                    }
                    Key.DirectionRight -> if (inPanel) false else {
                        enter()
                        true
                    }
                    else -> false
                }
            }
            .focusable()
        ) {
            if (Tuning.on("artunder")) ArtUnder()
            // A sheet opening (look.md 9): it grows from Motion.SHEET_FROM as the page fades in, once opened and whole.
            // Aspecto de los subtítulos takes its place: the sheet goes as the page comes, and comes back as the page goes
            val opening = remember { Animatable(0f) }
            LaunchedEffect(pageOpening) {
                snapshotFlow { !pageOpening.warm && pageOpening.whole }.first { it }
                opening.animateTo(1f, Motion.fade(Motion.PAGE_IN_MS))
            }
            val sheet = animateFloatAsState(if (subtitleLook) 0f else 1f, Motion.fade(), label = "sheet")
            // The page stays while the sheet comes back, read as it starts and ends, not every frame
            val pageStays by remember { derivedStateOf { sheet.value < 1f } }
            Box(Modifier
                .offset(SettingsSheet.LEFT.dp, SettingsSheet.TOP.dp)
                .size(SettingsSheet.WIDTH.dp, SettingsSheet.HEIGHT.dp)
                .graphicsLayer {
                    alpha = sheet.value
                    val grow = 1f - Motion.zoom(1f - Motion.SHEET_FROM) * (1f - minOf(opening.value, sheet.value))
                    scaleX = grow
                    scaleY = grow
                    // The sheet a layer of its own (look.md 13): what changes on it is drawn again, the rest laid down, and
                    // as it grows it is the layer that grows. Drawn live, its words were drawn again at each frame's size,
                    // the TV's glyph cache filling and sent to its GPU anew in every frame of the rise, which ran at 20 to
                    // 30 frames a second (its trace, 14 December 2026). The bench's "sheetlayer" off draws it live
                    if (Tuning.on("sheetlayer")) compositingStrategy = CompositingStrategy.Offscreen
                }) {
                // Glass.Panel(sheet, 22f, glassTint(false), 235): a sheet's glass, never the top bar's (dense).
                // A layer of its own, drawn once as the sheet opens and then only laid down (look.md 13): its
                // frost as it stands once the sheet is whole, so neither the sheet's growth nor what moves on it
                // draws it again. The bench's "stillglass" off draws it live in every frame, as before 14 December
                // 2026; "sheetglass" off leaves it out
                val still = Tuning.on("stillglass")
                val layer = if (!still) Modifier else Modifier.graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                if (Tuning.on("sheetglass")) {
                    Spacer(Modifier.matchParentSize().then(layer).glass(SettingsSheet.RADIUS.dp, whole = still))
                }
                // Its rail, the pane's place and its foot composed ahead a piece at a time, as the panes are: composed in
                // the frame Ajustes opened in, with its first pane, they stopped the TV for 97 ms (14 December 2026).
                // Made once: what changes, it reads from state
                AheadHost(page, content = { _ -> body }, modifier = Modifier.matchParentSize())
            }
            if (subtitleLook || pageStays) SubtitleLookPage(shown = { 1f - sheet.value }, open = subtitleLook, onClose = {
                subtitleLook = false
                lookVersion++
            })

            // Over everything; closed, the focus goes back to its row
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
                    runCatching { (if (toFirst) firsts.getValue(Section.TRAKT) else from).requestFocus() }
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
            reposoFrom?.let { from ->
                com.vesper.tv.dream.ReposoPreview(onClose = {
                    reposoFrom = null
                    runCatching { from.requestFocus() }
                })
            }
        }
    }
}

/** The pane's name and the line under it: the section it shows, changing in the same frame as its rows. */
@Composable
private fun SectionHeader(ahead: Ahead<Section>) {
    val section = ahead.shown
    PaneHeader(stringResource(section.label), stringResource(section.sub))
}

/** The pane left out (the bench's "pane" off). */
private val NO_PANE: @Composable () -> Unit = {}

/**
 * Whether what a section shows has been read: Mis servicios' apps and logos, Aplicaciones' banners, Juegos' cores, Android's
 * pages this TV answers.
 */
private fun Section.ready(): Boolean = when (this) {
    Section.SERVICES -> servicesReady()
    Section.APPS -> appsReady()
    Section.GAMES -> gamesReady()
    Section.ANDROID -> androidReady()
    else -> true
}

/**
 * The rail (SettingsActivity's left panel): Vesper's star, the sheet's name and the version; the sections in their groups,
 * scrolling under the focus; where Vesper stands with Jellyfin at its foot. Up and Down move along it and the pane follows
 * ([onFocused]); OK goes in ([onEnter]). Its rows take the focus only while [railOpen]. A move composes again only the two
 * rows it changes ([RailSection]): the whole rail and sheet composed again at every key were a third of what each cost.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Rail(ahead: Ahead<Section>, rows: Map<Section, FocusRequester>, railOpen: MutableState<Boolean>,
                 subtitleLook: Boolean, onFocused: (Section) -> Unit, onEnter: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val covered = LocalCovered.current
    val enterHint = stringResource(R.string.settings_hint_section)
    val closeHint = stringResource(R.string.settings_hint_close)
    val helps = Section.entries.associateWith { sectionHelp(it, look) }
    val badges = badges()
    Column(Modifier.width(SettingsSheet.RAIL.dp).fillMaxHeight().railGround()) {
        RailBrand(stringResource(R.string.settings_brand), Modifier.padding(start = 32.dp, top = 32.dp, end = 28.dp, bottom = 24.dp))
        SheetLine(SettingsSheet.railLine)
        val railScroll = rememberScrollState()
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(24.dp, scroll = railScroll)) {
            // Its ends fading where more lies past (a group's name the edge cuts reads as more above), as far as the
            // room the focused row keeps from them, so the focused row is never faded
            Column(Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (Tuning.on("railfade")) Modifier.fadingEdges(railScroll, 24.dp) else Modifier)
                .verticalScroll(railScroll)
                .padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 20.dp)
                .focusGroup()) {
                for (section in Section.entries) {
                    GROUPS[section]?.let { group ->
                        RailEyebrow(stringResource(group), own = section == Section.PLAYBACK, first = section == Section.entries.first())
                    }
                    RailSection(section, ahead, badges[section], helps[section], if (section.panel) enterHint else closeHint,
                        rows.getValue(section), railOpen, subtitleLook, onFocused, onEnter)
                }
            }
        }
        SheetLine(SettingsSheet.railLine)
        // Where Vesper stands: signed in to a Jellyfin, with its libraries as last heard
        val config = remember(covered) { ConfigStore.load(context) }
        val libraries = remember(covered) { LibraryPrefs.known(context).size }
        val status = when {
            config == null -> stringResource(R.string.settings_status_off)
            libraries > 0 -> pluralStringResource(R.plurals.settings_status_libraries, libraries, libraries)
            else -> stringResource(R.string.settings_status_on)
        }
        RailStatus(status, on = config != null, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 22.dp))
    }
}

/**
 * A section's row in the rail. The section on show keeps its quiet mark wherever the focus is, fading into the ring as the
 * ring grows: tied to the pane's focus, Back dropped it a frame before the ring came, a flash (the household, 13 December
 * 2026: «cuando vuelvo al panel principal hay un efecto flash raro»). Which section that is, it reads itself, so a move
 * composes again the row it leaves and the row it reaches, and nothing else.
 */
@Composable
private fun RailSection(section: Section, ahead: Ahead<Section>, badge: String?, help: String?, hint: String, row: FocusRequester,
                        railOpen: MutableState<Boolean>, subtitleLook: Boolean, onFocused: (Section) -> Unit, onEnter: () -> Unit) {
    val bar = LocalSettingsBar.current
    val selected by remember(section, ahead) { derivedStateOf { ahead.next == section } }
    RailRow(stringResource(section.label), section.icon, badge, selected = selected, onClick = onEnter,
        modifier = Modifier
            .padding(vertical = 1.5.dp)
            .focusRequester(row)
            .focusProperties {
                canFocus = railOpen.value && !subtitleLook
                if (section == Section.entries.first()) up = FocusRequester.Cancel
                if (section == Section.entries.last()) down = FocusRequester.Cancel
            },
        onFocused = { focused ->
            if (focused) {
                onFocused(section)
                bar.section(help, hint)
            }
        })
}

/** What a section is for, in the bar while its row has the focus. */
@Composable
private fun sectionHelp(section: Section, look: Look): String = when (section) {
    Section.PLAYBACK -> stringResource(R.string.settings_playback_note)
    Section.HOME -> stringResource(R.string.section_home_note)
    Section.SERVICES -> stringResource(R.string.section_services_note)
    Section.TRAKT -> stringResource(R.string.section_trakt_note)
    Section.APPS -> stringResource(R.string.section_apps_note)
    Section.LOOK -> stringResource(R.string.section_look_note, look.theme.title)
    Section.REST -> stringResource(R.string.section_rest_note)
    Section.SOUND -> stringResource(R.string.section_sound_note)
    Section.GAMES -> stringResource(R.string.section_games_note)
    Section.PHONE -> stringResource(R.string.section_phone_note)
    Section.ANDROID -> stringResource(R.string.section_android_note)
    Section.SETUP -> stringResource(R.string.section_setup_note)
    Section.ABOUT -> stringResource(R.string.settings_sub_about)
}

/**
 * The rail's counts and values (Vesper Home's "3/4", "4"): the theme in use, the services on, Inicio's apps, Trakt
 * connected, the games, the phones paired.
 */
@Composable
private fun badges(): Map<Section, String?> {
    val context = LocalContext.current
    val look = LocalLook.current
    val trakt = remember { VesperApp.of(context).trakt }
    val traktVersion = trakt.version
    val connected = remember(traktVersion) { trakt.shown().state == TraktShown.State.CONNECTED }
    val games by GamesKeeper.library.collectAsState()
    val phone by PhoneService.state.collectAsState()
    val connectedWord = stringResource(R.string.settings_badge_connected)
    return mapOf(
        Section.SERVICES to servicesOn()?.toString(),
        Section.TRAKT to connectedWord.takeIf { connected },
        Section.APPS to appsOnHome()?.toString(),
        Section.LOOK to look.theme.title,
        Section.GAMES to games?.games?.size?.takeIf { it > 0 }?.toString(),
        Section.PHONE to phone.paired.takeIf { it > 0 && PhoneService.on }?.toString(),
    )
}

/**
 * Pantalla y aspecto (Vesper Home's Look & theme): its eight themes four to a row, the one in use ringed in its colour; OK
 * chooses and the whole of Vesper turns at once, the bar saying so. Under them, what the focused theme's colour marks; last,
 * Ambiente, the atmosphere over Inicio's artwork ([AtmosphereChoice]).
 */
@Composable
private fun AspectPanel(onLook: (Look) -> Unit, first: FocusRequester) {
    val look = LocalLook.current
    val bar = LocalSettingsBar.current
    val context = LocalContext.current
    var previewed by remember { mutableStateOf<Theme?>(null) }
    val hint = stringResource(R.string.settings_hint_theme)
    PaneList {
        PaneSection(stringResource(R.string.theme_label), look.theme.title, first = true, grid = true)
        // The preview ends as the focus leaves the themes: down to Ambiente, as back to the sections
        PaneGrid(Theme.entries, 4, Modifier.onFocusChanged { if (!it.hasFocus) previewed = null }) { _, theme ->
            ThemeSwatch(theme, selected = theme == look.theme,
                onClick = {
                    if (theme != look.theme) onLook(Look(theme))
                    bar.say(context.getString(R.string.settings_said_theme, theme.title))
                },
                modifier = Modifier
                    .weight(1f)
                    .then(if (theme == look.theme) Modifier.focusRequester(first) else Modifier)
                    .helps(stringResource(R.string.accent_preview, theme.title), hint),
                onFocused = { if (it) previewed = theme })
        }
        PaneSection(stringResource(R.string.settings_look_marks), (previewed ?: look.theme).title, grid = true)
        AccentCard(previewed ?: look.theme)
        // Ambiente: Vesper Home's atmosphere over Inicio's artwork, its eight choices four to a line (ui/AjustesAmbiente.kt)
        AtmosphereChoice()
    }
}

/** What a theme's colour marks (docs/redesign: Acentos): a switch on, what is new and the progress, in its own colours. */
@Composable
private fun AccentCard(theme: Theme) {
    val shown = remember(theme) { Look(theme) }
    val label = manrope(21, 500, Look.Dark.body)
    CompositionLocalProvider(LocalLook provides shown) {
        SettingCard {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(SAMPLE_W.dp)) { Toggle(true, Modifier.offset(x = (-24).dp)) }
                    BasicText(stringResource(R.string.accent_switch), style = label, maxLines = 1)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(SAMPLE_W.dp)) {
                        Box(Modifier
                            .height(36.dp)
                            .drawBehind { drawRoundRect(shown.accent, cornerRadius = CornerRadius(10.dp.toPx())) }
                            .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Caps(stringResource(R.string.chip_new_episode), 20, shown.ink, tracking = .04f)
                        }
                    }
                    BasicText(stringResource(R.string.accent_new), style = label, maxLines = 1)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(SAMPLE_W.dp)) {
                        Spacer(Modifier.size(170.dp, 6.dp).drawBehind {
                            val r = CornerRadius(3.dp.toPx())
                            drawRoundRect(Look.Dark.track, cornerRadius = r)
                            drawRoundRect(shown.accent, size = Size(size.width * .48f, size.height), cornerRadius = r)
                        })
                    }
                    BasicText(stringResource(R.string.accent_progress), style = label, maxLines = 1)
                }
            }
        }
    }
}

/** The card's samples' column: the widest, the chip of what is new. */
private const val SAMPLE_W = 230

/** Acerca de: Vesper's name as its brand sets it, over what it is and whose data and art it shows. */
@Composable
private fun AboutPane() {
    val look = LocalLook.current
    PaneList {
        PaneSection(stringResource(R.string.settings_about_credits), first = true, grid = true)
        SettingCard {
            Column(Modifier.weight(1f)) {
                Wordmark(52, 8, Look.Dark.text, glow = StarGlow(10f, 2f, .75f), light = look.light)
                BasicText(stringResource(R.string.section_about_note), Modifier.padding(top = 22.dp),
                    style = manrope(20, 400, Look.Dark.body, line = 29))
            }
        }
    }
}
