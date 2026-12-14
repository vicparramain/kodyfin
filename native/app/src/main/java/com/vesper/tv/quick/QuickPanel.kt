package com.vesper.tv.quick

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.VesperApp
import com.vesper.tv.player.PANEL_MS
import com.vesper.tv.player.PanelColumn
import com.vesper.tv.player.PanelGroup
import com.vesper.tv.player.PanelRow
import com.vesper.tv.player.SHEET_FROM
import com.vesper.tv.player.SOFT
import com.vesper.tv.ui.look.KeyHint
import com.vesper.tv.player.VideoSheet
import com.vesper.tv.player.videoGlass
import com.vesper.tv.sonos.Eq
import com.vesper.tv.ui.label
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.cinemaSurface
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.manrope
import com.vesper.tv.ui.look.rememberKeepRoom
import com.vesper.tv.ui.look.rimmed
import com.vesper.tv.ui.soundbarNote
import kotlinx.coroutines.android.awaitFrame
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import com.vesper.tv.ui.look.bumps

/** What the panel's tiles do: Android's work in QuickActivity, nothing in the shots. */
internal interface QuickActions {
    fun stepVolume(up: Boolean)
    fun toggleMute()
    /** Android's Red e Internet. */
    fun network()
    /** Android's own page of one paired device (Conectar, Desconectar, Olvidar), else its pairing. */
    fun device(device: Device)
    /** Google TV's pairing of a remote or an accessory. */
    fun pairing()
    /** Android's question to turn Bluetooth on. */
    fun bluetoothOn()
    /** Android's question for the nearby devices (BLUETOOTH_CONNECT), where the computer has not granted it. */
    fun allowBluetooth()
    /** Android's Pantalla y sonido. */
    fun picture()
    /** Vesper's Ajustes, the panel closing. */
    fun settings()
    fun sleep(pick: SleepPick)
}

/** The Temporizador as its tile tells it: what is set, the minutes left of a count, and whether there is an end to wait for. */
internal data class SleepState(val pick: SleepPick, val left: Int?, val atEnd: Boolean)

/** What plays behind the panel, for its foot: Atrás lo cierra y la película (el episodio, el canal) sigue. */
internal enum class Behind { NOTHING, FILM, EPISODE, CHANNEL }

// Panel rápido on Vesper Home's floating card (look.md §7: the player's panels' card, [VideoSheet]), in board pixels
/** The card's room over its clock and under its foot. */
private const val PAD_TOP = 36
private const val PAD_BOTTOM = 32
/** Where a tile's words start, and the clock's and the day's over the tiles. */
private const val TILE_INSET = 24
/**
 * A tile, Sonido's across the card as high, their corners and the room between them: a tile holds its icon, its name and
 * two lines under it (Imagen's mode, and that it follows the video), with the soundbar's row too the card's most.
 */
private const val TILE_H = 166
private const val SOUND_H = 166
private const val TILE_R = 28
private const val GAP = 16
/** A tile grows 2.5 % with the focus (look.md §9: a row's), so it never covers its neighbour. */
private const val TILE_ZOOM = .025f
/** What the focused tile keeps from the card's edges as the tiles scroll, should they ever be taller than the card. */
private const val KEEP = 24
/** The panel's close: quicker than its 240 ms coming (Movimiento: what leaves goes in 160 ms). */
private const val OUT_MS = 160
/** The Bluetooth list in the tiles' place, and back: a crossfade as the card takes the new height. */
private const val VIEW_MS = 200
/**
 * The card's glass and the dim under it, denser than the player's panels: it opens over any app, a bright picture
 * included, and at the player's 64 % tint over a 40 % dim it read badly (the household, 13 December 2026). Still not opaque.
 */
private const val QUICK_TINT = .9f
private val QUICK_DIM = Color(0x8C050608)

private val CLOCK = manrope(44, 700, Look.Dark.text, line = 52, tracking = -0.02f, tabular = true)
private val DATE = manrope(20, 520, Look.Dark.body, line = 27)
private val TITLE = manrope(24, 600, Look.Dark.text, line = 30)
private val LINE = manrope(20, 500, Look.Dark.meta, line = 26)
private val LEVEL = manrope(20, 600, Look.Dark.text, tabular = true)

/**
 * Panel rápido (docs/redesign: PanelRapido), Google TV's settings panel made Vesper's, on Vesper Home's floating card of
 * glass at the screen's right, in its middle (look.md §7): the clock and the day at its top, then its tiles, two by two
 * under Sonido, which spans the card: Left and Right change the volume there, OK mutes it. Red and Imagen open Android's
 * pages; Bluetooth lists what is paired in the tiles' place (each device's own page of Android's settings from there);
 * the last tile is the Temporizador while a video plays, else Vesper's Ajustes. Over everything, so the glass is the
 * theme's translucent tint (no blur reaches what lies under it), the screen dimmed evenly; a focused tile is Vesper
 * Home's light glass in its ring, 2.5 % larger, its words staying light. The card grows in from 94 % as the dim fades in
 * (240 ms) and goes in 160 ms; with Menos animaciones it only fades. Back closes it, or the Bluetooth list first.
 * [listShown]: the shots open it on the list.
 */
@Composable
internal fun QuickPanel(state: QuickState, sleep: SleepState?, soundbar: Soundbar?, actions: QuickActions, open: Boolean,
                        behind: Behind, now: LocalDateTime, weather: String?, onBack: () -> Unit, onClosed: () -> Unit,
                        listShown: Boolean = false) {
    val shown = remember { Animatable(0f) }
    val closed by rememberUpdatedState(onClosed)
    LaunchedEffect(open) {
        if (open) shown.animateTo(1f, tween(PANEL_MS, easing = SOFT))
        else {
            shown.animateTo(0f, tween(OUT_MS, easing = LinearEasing))
            closed()
        }
    }
    var list by remember { mutableStateOf(listShown) }
    // Back from the list: the focus comes back to the Bluetooth tile, not the first
    var fromList by remember { mutableStateOf(false) }
    BackHandler(enabled = open) {
        if (list) {
            fromList = true
            list = false
        } else onBack()
    }
    val from = if (Motion.less) 1f else SHEET_FROM
    Box(Modifier.fillMaxSize().drawBehind {
        val a = shown.value
        if (a > .01f) drawRect(QUICK_DIM, alpha = a)
    }) {
        Box(Modifier
            .align(Alignment.CenterEnd)
            .padding(end = VideoSheet.MARGIN.dp)
            .graphicsLayer {
                val a = shown.value
                alpha = a
                val grown = from + (1f - from) * a
                scaleX = grown
                scaleY = grown
            }
            .width(VideoSheet.WIDTH.dp)
            .heightIn(max = VideoSheet.MAX_H.dp)
            .videoGlass(VideoSheet.RADIUS.dp, tint = QUICK_TINT)
            .clip(RoundedCornerShape(VideoSheet.RADIUS.dp))) {
            // The tiles or the list, crossfading as the card takes the new one's height in one move
            AnimatedContent(list, label = "bluetooth list", transitionSpec = {
                fadeIn(tween(VIEW_MS, easing = SOFT)) togetherWith fadeOut(tween(VIEW_MS / 2)) using
                    SizeTransform(clip = true) { _, _ -> tween(PANEL_MS, easing = SOFT) }
            }) { listed ->
                if (listed) BluetoothList(state.bluetooth, actions, shown = list)
                else Tiles(state, sleep, soundbar, actions, behind, now, weather, focusBluetooth = fromList, takeFocus = !listShown,
                    onBluetooth = { list = true })
            }
        }
    }
}

/** The clock, the day and the tiles, and the keys at the foot; the focus on Sonido as they show, or on Bluetooth back from its list. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tiles(state: QuickState, sleep: SleepState?, soundbar: Soundbar?, actions: QuickActions, behind: Behind,
                  now: LocalDateTime, weather: String?, focusBluetooth: Boolean, takeFocus: Boolean, onBluetooth: () -> Unit) {
    val first = remember { FocusRequester() }
    val bluetoothTile = remember { FocusRequester() }
    val scroll = rememberScrollState()
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberKeepRoom(KEEP.dp, scroll = scroll)) {
        Column(Modifier.fillMaxWidth().verticalScroll(scroll)
            .padding(start = VideoSheet.PAD.dp, top = PAD_TOP.dp, end = VideoSheet.PAD.dp, bottom = PAD_BOTTOM.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = TILE_INSET.dp, end = TILE_INSET.dp, bottom = 24.dp),
                verticalAlignment = Alignment.Bottom) {
                BasicText("%02d:%02d".format(now.hour, now.minute), style = CLOCK, maxLines = 1)
                Spacer(Modifier.weight(1f))
                // The screensaver's date line: "lunes, 7 de diciembre · 14°"
                val pattern = stringResource(R.string.dream_date)
                val locale = LocalConfiguration.current.locales[0]
                val day = remember(pattern, locale, now.toLocalDate()) { DateTimeFormatter.ofPattern(pattern, locale).format(now) }
                BasicText(if (weather != null) stringResource(R.string.quick_pair, day, weather) else day, style = DATE,
                    maxLines = 1, modifier = Modifier.padding(bottom = 6.dp))
            }
            SoundTile(state.sound, soundbar, actions, Modifier.fillMaxWidth().focusRequester(first))
            SoundbarTiles()
            tiles(playing = sleep != null).drop(1).chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(top = GAP.dp), horizontalArrangement = Arrangement.spacedBy(GAP.dp)) {
                    pair.forEach { tile ->
                        val cell = Modifier.weight(1f)
                        when (tile) {
                            Tile.NETWORK -> QuickTile(Icons.wifi, stringResource(R.string.quick_network), netWords(netLine(state.net)),
                                onClick = { actions.network() }, modifier = cell)
                            Tile.BLUETOOTH -> {
                                val line = btLine(state.bluetooth)
                                QuickTile(Icons.bluetooth, stringResource(R.string.quick_bluetooth), btWords(line), onClick = {
                                    when (line) {
                                        BtLine.Absent -> Unit
                                        BtLine.NotAllowed -> actions.allowBluetooth()
                                        BtLine.Off -> actions.bluetoothOn()
                                        else -> onBluetooth()
                                    }
                                }, modifier = cell.focusRequester(bluetoothTile))
                            }
                            Tile.PICTURE -> QuickTile(Icons.sun, stringResource(R.string.quick_picture), pictureWords(state.picture),
                                onClick = { actions.picture() }, modifier = cell)
                            Tile.SLEEP -> if (sleep != null) {
                                QuickTile(Icons.moon, stringResource(R.string.sleep_title), sleepWords(sleep),
                                    onClick = { actions.sleep(nextSleep(sleep.pick, sleep.atEnd)) }, modifier = cell)
                            }
                            Tile.SETTINGS -> QuickTile(Icons.gear, stringResource(R.string.place_settings),
                                stringResource(R.string.quick_settings_line), onClick = { actions.settings() }, modifier = cell)
                            Tile.SOUND -> Unit
                        }
                    }
                }
            }
            // The keys, Vesper Home's pane hint at the sofa's 20 px
            KeyHint(stringResource(when (behind) {
                Behind.NOTHING -> R.string.quick_foot
                Behind.FILM -> R.string.quick_foot_film
                Behind.EPISODE -> R.string.quick_foot_episode
                Behind.CHANNEL -> R.string.quick_foot_channel
            }), Modifier.padding(top = 24.dp), lines = 2)
        }
    }
    LaunchedEffect(Unit) {
        if (!takeFocus && !focusBluetooth) return@LaunchedEffect
        awaitFrame()
        runCatching { (if (focusBluetooth) bluetoothTile else first).requestFocus() }
    }
}

/**
 * A tile (docs/redesign: the panel's tiles): its icon, its name and a line under it, two at most. At rest a faint fill in
 * a light hairline, Vesper Home's glass on glass; focused, its light glass in the bright ring ([tileFocus]), the words
 * staying light and the line brighter.
 */
@Composable
private fun QuickTile(icon: ImageVector, title: String, line: String, onClick: () -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Column(modifier
        .height(TILE_H.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .tileFocus(lift)
        // Room for a line in two: 20 over the icon, 12 under the second line
        .padding(start = TILE_INSET.dp, end = TILE_INSET.dp, top = 20.dp, bottom = 12.dp)) {
        Icon(icon, Look.Dark.text, size = 28.dp)
        BasicText(title, style = TITLE, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
        BasicText(line, style = LINE.copy(color = lerp(Look.Dark.meta, Look.Dark.body, p)), maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * A tile's ground: a faint fill in a light hairline at rest; as it takes the focus (160 ms), Vesper Home's light glass in
 * the bright ring, the tile 2.5 % larger (none with Menos animaciones).
 */
private fun Modifier.tileFocus(lift: State<Float>): Modifier = this
    .graphicsLayer {
        val grown = 1f + Motion.zoom(TILE_ZOOM) * lift.value
        scaleX = grown
        scaleY = grown
    }
    .drawBehind {
        val p = lift.value
        val radius = TILE_R.dp.toPx()
        if (p < .99f) rimmed(Color(0x14FFFFFF), radius, Color(0x24FFFFFF), 2.dp.toPx(), 1f - p)
        cinemaSurface(radius, p)
    }

/**
 * Sonido, across the card: its name (the soundbar's beside it once one is wired: [Soundbar]), and the volume. Left and
 * Right change it and OK mutes it, as the remote's own keys would. Where the level is known, its bar and number; over
 * HDMI-CEC the TV or the soundbar keeps it and shows its own bar, so the tile says which keys change it.
 */
@Composable
private fun SoundTile(sound: Sound, soundbar: Soundbar?, actions: QuickActions, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val note = lerp(Look.Dark.meta, Look.Dark.body, lift.value)
    Column(modifier
        .height(SOUND_H.dp)
        .bumps()
        .onFocusChanged { focused = it.isFocused }
        .onKeyEvent { event ->
            val up = when (event.key) {
                Key.DirectionLeft -> false
                Key.DirectionRight -> true
                else -> return@onKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) {
                if (soundbar != null) soundbar.step(up) else actions.stepVolume(up)
            }
            true
        }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
            if (soundbar != null) soundbar.toggleMute() else actions.toggleMute()
        }
        .tileFocus(lift)
        .padding(horizontal = TILE_INSET.dp, vertical = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (soundbar != null) Icons.soundbar else Icons.volume, Look.Dark.text, size = 28.dp)
            BasicText(if (soundbar != null) stringResource(R.string.quick_sound_named, soundbar.name) else stringResource(R.string.quick_sound),
                style = TITLE, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp).weight(1f))
            val muted = soundbar?.muted ?: (sound.known && sound.muted)
            val aside = when {
                muted -> stringResource(R.string.quick_sound_muted)
                soundbar != null -> soundbar.playing
                else -> null
            }
            // At the tile's end: the title takes the room between (with a spacer weighed too, it sat mid-tile)
            if (aside != null) BasicText(aside, style = LINE.copy(color = note), maxLines = 1, modifier = Modifier.padding(start = 16.dp))
        }
        val level = if (soundbar != null) soundbar.volume else sound.percent.takeIf { sound.known }
        if (level != null) {
            Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.volume, Look.Dark.text, size = 24.dp)
                VolumeBar(level, Modifier.padding(start = 16.dp).weight(1f))
                BasicText("$level", style = LEVEL.copy(textAlign = TextAlign.End), maxLines = 1,
                    modifier = Modifier.padding(start = 16.dp).widthIn(min = 40.dp))
            }
            // The soundbar's Modo noche and Mejora de diálogos are tiles of their own, under this one (SoundbarTiles)
            BasicText(stringResource(R.string.quick_sound_hint), style = LINE.copy(color = note), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
        } else {
            BasicText(stringResource(if (sound.fixed) R.string.quick_sound_fixed else R.string.quick_sound_tv),
                style = TITLE, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
            BasicText(stringResource(if (sound.fixed) R.string.quick_sound_fixed_note else R.string.quick_sound_tv_note),
                style = LINE.copy(color = note), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * Modo noche and Mejora de diálogos side by side under Sonido (docs/redesign: PanelRapido's soundbar), while the household's
 * Sonos soundbar is known and answered as the panel opened, decided then so tiles never come or go under the focus, as the
 * player's group decides (player/PanelSoundbar.kt): each says whether it is on, or that the speaker did not take the last
 * flip, and OK flips it, the tile at once and the speaker following (sonos/Soundbar.kt). Without a soundbar, nothing.
 */
@Composable
private fun SoundbarTiles() {
    val context = LocalContext.current
    val soundbar = remember { VesperApp.of(context).soundbar }
    val state by soundbar.state.collectAsState()
    val shown = remember { soundbar.state.value.let { it.known && it.answers } }
    if (!shown) return
    LaunchedEffect(Unit) { soundbar.refresh() }
    Row(Modifier.fillMaxWidth().padding(top = GAP.dp), horizontalArrangement = Arrangement.spacedBy(GAP.dp)) {
        for (eq in Eq.entries) {
            val line = if (state.refused?.eq == eq) soundbarNote(eq, state)
                else stringResource(if (state.value(eq) == true) R.string.quick_sound_on else R.string.quick_sound_off)
            QuickTile(if (eq == Eq.NIGHT) Icons.moon else Icons.soundbar, stringResource(eq.label()), line,
                onClick = { soundbar.flip(eq) }, modifier = Modifier.weight(1f))
        }
    }
}

/** The volume's bar: a 12 px track of white at .18 and the level in the accent, as the player's seek bar. */
@Composable
private fun VolumeBar(level: Int, modifier: Modifier) {
    val accent = LocalLook.current.accentOnArt
    val shown by animateFloatAsState(level.coerceIn(0, 100) / 100f, tween(160), label = "volume")
    Box(modifier.height(12.dp).drawBehind {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(Color(0x2EFFFFFF), cornerRadius = radius)
        val width = size.width * shown
        // A fill narrower than its two round ends cannot be round: it fades in at their size until it is as wide
        if (width >= size.height) drawRoundRect(accent, size = Size(width, size.height), cornerRadius = radius)
        else if (width > 0f) drawRoundRect(accent, size = Size(size.height, size.height), cornerRadius = radius, alpha = width / size.height)
    })
}

/**
 * Bluetooth's list (Bluetooth's tile, OK), in the tiles' place on the card: the devices paired with the TV, the connected
 * first with their battery, then the others; OK on one opens its own page of Android's settings (Conectar, Desconectar,
 * Olvidar), as no app but Android's may connect one. Last, Emparejar un mando o accesorio, Google TV's own pairing.
 */
@Composable
private fun BluetoothList(bluetooth: Bluetooth, actions: QuickActions, shown: Boolean) {
    val first = remember { FocusRequester() }
    val devices = ordered(bluetooth.devices)
    val connected = devices.filter { it.connected }
    val paired = devices.filterNot { it.connected }
    Box(Modifier.padding(horizontal = VideoSheet.PAD.dp)) {
        PanelColumn {
            BasicText(stringResource(R.string.quick_bluetooth), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 8.dp))
            BasicText(stringResource(if (devices.isEmpty()) R.string.quick_bt_none_note else R.string.quick_bt_note),
                style = PlayerStyles.panelNote, modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp, bottom = 14.dp))
            // The first row takes the focus as the list shows, and Up goes nowhere from it
            val top = Modifier.focusProperties { up = FocusRequester.Cancel }.focusRequester(first)
            if (connected.isNotEmpty()) PanelGroup(stringResource(R.string.quick_bt_connected), first = true) {
                connected.forEachIndexed { index, device ->
                    PanelRow(device.name, deviceNote(device), false, onClick = { actions.device(device) },
                        modifier = if (index == 0) top else Modifier, icon = kindIcon(device.kind))
                }
            }
            if (paired.isNotEmpty()) PanelGroup(stringResource(R.string.quick_bt_paired), first = connected.isEmpty()) {
                paired.forEachIndexed { index, device ->
                    PanelRow(device.name, deviceNote(device), false, onClick = { actions.device(device) },
                        modifier = if (index == 0 && connected.isEmpty()) top else Modifier, icon = kindIcon(device.kind))
                }
            }
            if (devices.isNotEmpty()) Spacer(Modifier.height(22.dp))
            PanelGroup(null) {
                PanelRow(stringResource(R.string.android_remotes), null, false, onClick = { actions.pairing() },
                    modifier = (if (devices.isEmpty()) top else Modifier).focusProperties { down = FocusRequester.Cancel },
                    icon = Icons.plus)
            }
        }
    }
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

private fun kindIcon(kind: DeviceKind): ImageVector = when (kind) {
    DeviceKind.PAD -> Icons.game
    DeviceKind.HEADPHONES -> Icons.audio
    DeviceKind.SPEAKER -> Icons.volume
    DeviceKind.KEYBOARD -> Icons.keyboard
    DeviceKind.REMOTE, DeviceKind.OTHER -> Icons.bluetooth
}

@Composable
private fun deviceNote(device: Device): String {
    val battery = device.battery
    return when {
        !device.connected -> stringResource(R.string.quick_bt_row_paired)
        battery != null -> stringResource(R.string.quick_bt_row_battery, battery)
        else -> stringResource(R.string.quick_bt_row_connected)
    }
}

// ----- the tiles' lines --------------------------------------------------------------------------------------------

@Composable
private fun netWords(line: NetLine): String = when (line) {
    NetLine.None -> stringResource(R.string.quick_net_none)
    is NetLine.Cable -> stringResource(if (line.internet) R.string.quick_cable else R.string.quick_cable_no_internet)
    is NetLine.Other -> stringResource(if (line.internet) R.string.quick_net_other else R.string.quick_net_other_no_internet)
    is NetLine.Wifi -> {
        val name = line.name ?: stringResource(R.string.quick_wifi)
        val how = if (!line.internet) stringResource(R.string.quick_no_internet) else line.signal?.let { signalWords(it) }
        if (how != null) stringResource(R.string.quick_pair, name, how) else name
    }
}

@Composable
private fun signalWords(signal: Signal): String = stringResource(when (signal) {
    Signal.EXCELLENT -> R.string.quick_signal_excellent
    Signal.GOOD -> R.string.quick_signal_good
    Signal.FAIR -> R.string.quick_signal_fair
    Signal.WEAK -> R.string.quick_signal_weak
})

@Composable
private fun btWords(line: BtLine): String = when (line) {
    BtLine.Absent -> stringResource(R.string.quick_bt_absent)
    BtLine.Off -> stringResource(R.string.quick_bt_off)
    BtLine.NotAllowed -> stringResource(R.string.quick_bt_ask)
    BtLine.NonePaired -> stringResource(R.string.quick_bt_none)
    is BtLine.NoneConnected -> pluralStringResource(R.plurals.quick_bt_none_connected, line.paired, line.paired)
    is BtLine.Connected -> {
        val battery = line.device.battery
        val named = if (battery != null) stringResource(R.string.quick_bt_battery, line.device.name, battery) else line.device.name
        if (line.others > 0) stringResource(R.string.quick_pair, named, stringResource(R.string.quick_bt_more, line.others)) else named
    }
}

/** The mode on one line ("4K · Dolby Vision") and the frame-rate matching on its own: in one, "vídeo" broke alone. */
@Composable
private fun pictureWords(picture: Picture): String {
    val mode = listOfNotNull(resolution(picture.height), picture.hdr?.let { hdrName(it) }).joinToString(" · ")
    val matches = if (picture.matches) stringResource(R.string.quick_picture_matches) else null
    val parts = listOfNotNull(mode.ifEmpty { null }, matches)
    return if (parts.isEmpty()) stringResource(R.string.android_display_sound) else parts.joinToString("\n")
}

private fun hdrName(hdr: Hdr): String = when (hdr) {
    Hdr.DOLBY_VISION -> "Dolby Vision"
    Hdr.HDR10_PLUS -> "HDR10+"
    Hdr.HDR10 -> "HDR10"
    Hdr.HLG -> "HLG"
}

@Composable
private fun sleepWords(sleep: SleepState): String {
    val set = when (val pick = sleep.pick) {
        SleepPick.Off -> stringResource(R.string.sleep_off)
        SleepPick.AtEnd -> stringResource(R.string.sleep_at_end)
        is SleepPick.Minutes -> stringResource(R.string.sleep_left, sleep.left ?: pick.minutes)
    }
    return stringResource(R.string.quick_pair, set, stringResource(R.string.live_ok_changes))
}
