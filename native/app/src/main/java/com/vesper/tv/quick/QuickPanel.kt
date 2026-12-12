package com.vesper.tv.quick

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.vesper.tv.ui.soundbarNote
import com.vesper.tv.ui.label
import com.vesper.tv.sonos.Eq
import com.vesper.tv.VesperApp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.player.PANEL_MS
import com.vesper.tv.player.PanelColumn
import com.vesper.tv.player.PanelGroup
import com.vesper.tv.player.PanelRow
import com.vesper.tv.player.SOFT
import com.vesper.tv.player.tint
import com.vesper.tv.ui.look.Baked
import com.vesper.tv.ui.look.Icon
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.Look
import com.vesper.tv.ui.look.PlayerStyles
import com.vesper.tv.ui.look.Shadow
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.manrope
import kotlinx.coroutines.android.awaitFrame
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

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

// The board's measures (docs/redesign: PanelRapido), in board pixels
private const val PANEL_W = 820
private const val PAD_TOP = 56
private const val PAD_END = 64
private const val PAD_START = 112
private const val PAD_BOTTOM = 48
/** The side's ground is clear at its left edge and whole from here, where its hairline runs (.side: 64 px). */
private const val EDGE = 64
private const val TILE_H = 150
private const val TILE_R = 26
private const val GAP = 16
/** The panel's close: quicker than its 260 ms coming (Movimiento: what leaves goes in 160 ms). */
private const val OUT_MS = 160
/** The Bluetooth list over the tiles, and back: a fade alone. */
private const val VIEW_MS = 200

private val CLOCK = manrope(44, 700, Look.Dark.text, line = 52, tracking = -0.02f, tabular = true)
private val DATE = manrope(21, 520, Look.Dark.body, line = 28)
private val TITLE = manrope(22, 640, Look.Dark.text, line = 26)
private val LINE = manrope(18, 500, Look.Dark.meta, line = 22)
private val LEVEL = manrope(19, 600, Look.Dark.text, tabular = true)
private val FOOT = manrope(18, 500, Look.Dark.meta, line = 25)
/** A focused tile's lift (docs/redesign: 0 18px 34px -12px rgba(0,0,0,.7)). */
private val TILE_LIFT = listOf(Shadow(18f, 34f, -12f, Color(0xB3000000)))

/**
 * Panel rápido (docs/redesign: PanelRapido), Google TV's settings panel made Vesper's: the clock and the day at its top,
 * then its tiles, two by two under Sonido, which spans the panel: Left and Right change the volume there, OK mutes it.
 * Red and Imagen open Android's pages; Bluetooth lists what is paired (each device's own page of Android's settings
 * from there); the last tile is the Temporizador while a video plays, else Vesper's Ajustes. Over everything and the
 * same in every mode, as the player's side panels are: the dim from the left and the side's own dark ground, its tiles
 * the player's tint, a focused one light and 3 % larger. It comes in from the right as the dim fades in (260 ms) and
 * goes in 160 ms; Back closes it, or the Bluetooth list first. [listShown]: the shots open it on the list.
 */
@Composable
internal fun QuickPanel(state: QuickState, sleep: SleepState?, soundbar: Soundbar?, actions: QuickActions, open: Boolean,
                        behind: Behind, now: LocalDateTime, weather: String?, onBack: () -> Unit, onClosed: () -> Unit,
                        listShown: Boolean = false) {
    val scale = LocalDensity.current.density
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
    val listed by animateFloatAsState(if (list) 1f else 0f, tween(VIEW_MS), label = "bluetooth list")
    BackHandler(enabled = open) {
        if (list) {
            fromList = true
            list = false
        } else onBack()
    }

    Box(Modifier.fillMaxSize()) {
        // The dim over what lies under the panel, heavier towards it (.paneldim): one row of pixels, stretched
        val dim = remember(scale) { PanelPictures.dim(scale) }
        Box(Modifier.fillMaxSize().drawBehind {
            val a = shown.value
            if (a > .01f) drawImage(dim, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = a,
                filterQuality = FilterQuality.Low)
        })
        val side = remember(scale) { PanelPictures.side(scale) }
        val hair = remember(scale) { PanelPictures.hair(scale) }
        Box(Modifier
            .align(Alignment.TopEnd)
            .width(PANEL_W.dp)
            .fillMaxHeight()
            .graphicsLayer {
                val a = shown.value
                alpha = a
                translationX = (1f - a) * size.width / 12f
            }
            .drawBehind {
                drawImage(side, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                drawImage(hair, dstOffset = IntOffset(EDGE.dp.roundToPx(), 0),
                    dstSize = IntSize(1.dp.roundToPx().coerceAtLeast(1), size.height.roundToInt()), filterQuality = FilterQuality.Low)
            }) {
            if (listed < 1f) {
                Tiles(state, sleep, soundbar, actions, behind, now, weather, focusBluetooth = fromList, takeFocus = !listShown,
                    onBluetooth = { list = true },
                    modifier = Modifier.graphicsLayer {
                        alpha = 1f - listed
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    })
            }
            if (listed > 0f || list) {
                BluetoothList(state.bluetooth, actions, shown = list,
                    modifier = Modifier.graphicsLayer {
                        alpha = listed
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    })
            }
        }
    }
}

/** The clock, the day and the tiles, and the foot; the focus on Sonido as they show, or on Bluetooth back from its list. */
@Composable
private fun Tiles(state: QuickState, sleep: SleepState?, soundbar: Soundbar?, actions: QuickActions, behind: Behind,
                  now: LocalDateTime, weather: String?, focusBluetooth: Boolean, takeFocus: Boolean, onBluetooth: () -> Unit,
                  modifier: Modifier) {
    val first = remember { FocusRequester() }
    val bluetoothTile = remember { FocusRequester() }
    Column(modifier.fillMaxSize().padding(start = PAD_START.dp, top = PAD_TOP.dp, end = PAD_END.dp, bottom = PAD_BOTTOM.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 26.dp), verticalAlignment = Alignment.Bottom) {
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
        BasicText(stringResource(when (behind) {
            Behind.NOTHING -> R.string.quick_foot
            Behind.FILM -> R.string.quick_foot_film
            Behind.EPISODE -> R.string.quick_foot_episode
            Behind.CHANNEL -> R.string.quick_foot_channel
        }), style = FOOT, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 22.dp))
    }
    LaunchedEffect(Unit) {
        if (!takeFocus && !focusBluetooth) return@LaunchedEffect
        awaitFrame()
        runCatching { (if (focusBluetooth) bluetoothTile else first).requestFocus() }
    }
}

/**
 * A tile (docs/redesign: the panel's 150 px tiles on .tint-s): its icon, its name and a line under it, two at most. At
 * rest the player's dark tint; focused, light with the ink of a focused control, 3 % larger over its lift (220 ms).
 */
@Composable
private fun QuickTile(icon: ImageVector, title: String, line: String, onClick: () -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    Column(modifier
        .height(TILE_H.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .tileFocus(lift)
        // A line in two takes the foot's room: 22 over the icon, 10 under a second line
        .padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 10.dp)) {
        Icon(icon, lerp(Look.Dark.text, Look.Dark.ink, p), size = 28.dp)
        BasicText(title, style = TITLE.copy(color = lerp(Look.Dark.text, Look.Dark.ink, p)), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
        BasicText(line, style = LINE.copy(color = lerp(Look.Dark.meta, Look.Dark.inkNote, p)), maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

/** A tile's ground: the tint at rest, the light fill and the lift as it takes the focus, 3 % larger. */
@Composable
private fun Modifier.tileFocus(lift: State<Float>): Modifier {
    val scale = LocalDensity.current.density
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val shadow = remember(measured, scale) {
        if (measured == IntSize.Zero) null
        else Baked.shadow((measured.width / scale).roundToInt(), (measured.height / scale).roundToInt(), TILE_R, TILE_LIFT, scale)
    }
    return this
        .onSizeChanged { measured = it }
        .graphicsLayer {
            val grown = 1f + .03f * lift.value
            scaleX = grown
            scaleY = grown
        }
        .drawBehind {
            val p = lift.value
            val radius = TILE_R.dp.toPx()
            if (p > .01f && shadow != null) {
                val pad = (Baked.SHADOW_PAD * scale).roundToInt()
                drawImage(shadow, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(shadow.width, shadow.height), alpha = p)
            }
            if (p < .99f) tint(radius)
            if (p > .01f) drawRoundRect(Look.Dark.text.copy(alpha = p), cornerRadius = CornerRadius(radius))
        }
}

/**
 * Sonido, across the panel: its name (the soundbar's beside it once one is wired: [Soundbar]), and the volume. Left and
 * Right change it and OK mutes it, as the remote's own keys would. Where the level is known, its bar and number; over
 * HDMI-CEC the TV or the soundbar keeps it and shows its own bar, so the tile says which keys change it.
 */
@Composable
private fun SoundTile(sound: Sound, soundbar: Soundbar?, actions: QuickActions, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    val p = lift.value
    val ink = lerp(Look.Dark.text, Look.Dark.ink, p)
    val note = lerp(Look.Dark.meta, Look.Dark.inkNote, p)
    Column(modifier
        .height(TILE_H.dp)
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
        .padding(horizontal = 24.dp, vertical = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (soundbar != null) Icons.soundbar else Icons.volume, ink, size = 28.dp)
            BasicText(if (soundbar != null) stringResource(R.string.quick_sound_named, soundbar.name) else stringResource(R.string.quick_sound),
                style = TITLE.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp).weight(1f))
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
                Icon(Icons.volume, ink, size = 22.dp)
                VolumeBar(level, p, Modifier.padding(start = 16.dp).weight(1f))
                BasicText("$level", style = LEVEL.copy(color = ink, textAlign = TextAlign.End), maxLines = 1,
                    modifier = Modifier.padding(start = 16.dp).widthIn(min = 36.dp))
            }
            // The soundbar's Modo noche and Mejora de diálogos are tiles of their own, under this one (SoundbarTiles)
            BasicText(stringResource(R.string.quick_sound_hint), style = LINE.copy(color = note), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
        } else {
            BasicText(stringResource(if (sound.fixed) R.string.quick_sound_fixed else R.string.quick_sound_tv),
                style = TITLE.copy(color = ink), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 18.dp))
            BasicText(stringResource(if (sound.fixed) R.string.quick_sound_fixed_note else R.string.quick_sound_tv_note),
                style = LINE.copy(color = note), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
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

/** The volume's bar (the board: 10 px, a track of white at .22 and the level whole), in ink on a focused tile. */
@Composable
private fun VolumeBar(level: Int, focus: Float, modifier: Modifier) {
    val shown by animateFloatAsState(level.coerceIn(0, 100) / 100f, tween(160), label = "volume")
    Box(modifier.height(10.dp).drawBehind {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(lerp(Color(0x38FFFFFF), Color(0x290A0B0E), focus), cornerRadius = radius)
        val fill = lerp(Look.Dark.text, Look.Dark.ink, focus)
        val width = size.width * shown
        // A fill narrower than its two round ends cannot be round: it fades in at their size until it is as wide
        if (width >= size.height) drawRoundRect(fill, size = Size(width, size.height), cornerRadius = radius)
        else if (width > 0f) drawRoundRect(fill, size = Size(size.height, size.height), cornerRadius = radius, alpha = width / size.height)
    })
}

/**
 * Bluetooth's list (Bluetooth's tile, OK): the devices paired with the TV, the connected first with their battery, then
 * the others; OK on one opens its own page of Android's settings (Conectar, Desconectar, Olvidar), as no app but
 * Android's may connect one. Last, Emparejar un mando o accesorio, Google TV's own pairing.
 */
@Composable
private fun BluetoothList(bluetooth: Bluetooth, actions: QuickActions, shown: Boolean, modifier: Modifier) {
    val first = remember { FocusRequester() }
    val devices = ordered(bluetooth.devices)
    val connected = devices.filter { it.connected }
    val paired = devices.filterNot { it.connected }
    Box(modifier.fillMaxSize().padding(start = (PAD_START - 22).dp, end = (PAD_END - 22).dp)) {
        PanelColumn {
            BasicText(stringResource(R.string.quick_bluetooth), style = PlayerStyles.panelTitle,
                modifier = Modifier.padding(start = 22.dp, bottom = 8.dp))
            BasicText(stringResource(if (devices.isEmpty()) R.string.quick_bt_none_note else R.string.quick_bt_note),
                style = PlayerStyles.panelNote, modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 14.dp))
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

// ----- the panel's pictures ----------------------------------------------------------------------------------------

/**
 * The dim and the side's ground, gradients drawn once into pictures a pixel high and stretched (on the Streamer a
 * gradient shader over the screen costs about 30 ms a frame: native/docs/spike.md), and the side's hairline a pixel wide.
 */
private object PanelPictures {
    private val cache = HashMap<String, ImageBitmap>()

    @Synchronized
    private fun cached(key: String, make: () -> Bitmap): ImageBitmap =
        cache.getOrPut(key) { make().also { it.prepareToDraw() }.asImageBitmap() }

    /** .paneldim: rgba(5,6,8) at .30, .62 at 60 %, .70 at the right. */
    fun dim(scale: Float): ImageBitmap = cached("dim-$scale") {
        row((1920 * scale).roundToInt(), Look.Player.panelDim, floatArrayOf(0f, .6f, 1f))
    }

    /** .side: clear at its left edge, .86 at 64 px, .92 at the right. */
    fun side(scale: Float): ImageBitmap = cached("side-$scale") {
        val width = (PANEL_W * scale).roundToInt()
        row(width, Look.Player.side, floatArrayOf(0f, EDGE * scale / width, 1f))
    }

    /** The side's hairline at its edge, faint at the screen's top and foot. */
    fun hair(scale: Float): ImageBitmap = cached("hair-$scale") {
        val height = (1080 * scale).roundToInt()
        val bitmap = Bitmap.createBitmap(1, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        val line = Look.Player.sideLine
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(line.copy(alpha = 0f).toArgb(), line.toArgb(), line.toArgb(), line.copy(alpha = 0f).toArgb()),
            floatArrayOf(0f, .3f, .7f, 1f), Shader.TileMode.CLAMP)
        Canvas(bitmap).drawRect(0f, 0f, 1f, height.toFloat(), paint)
        bitmap
    }

    private fun row(width: Int, colors: List<Color>, stops: FloatArray): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), 1, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, colors.map { it.toArgb() }.toIntArray(), stops, Shader.TileMode.CLAMP)
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), 1f, paint)
        return bitmap
    }
}
