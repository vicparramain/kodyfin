package com.vesper.tv.shots

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.quick.Behind
import com.vesper.tv.quick.Bluetooth
import com.vesper.tv.quick.Device
import com.vesper.tv.quick.DeviceKind
import com.vesper.tv.quick.Hdr
import com.vesper.tv.quick.Net
import com.vesper.tv.quick.NetKind
import com.vesper.tv.quick.Picture
import com.vesper.tv.quick.QuickActions
import com.vesper.tv.quick.QuickPanel
import com.vesper.tv.quick.QuickState
import com.vesper.tv.quick.Signal
import com.vesper.tv.quick.SleepPick
import com.vesper.tv.quick.SleepState
import com.vesper.tv.quick.Sound
import java.time.LocalDateTime

/**
 * What Panel rápido's shots show, all invented (no network, device or name of the household's): [HOME] a Wi-Fi with its
 * name, two devices paired and one connected, the volume Android knows; [FILM] over a film, a cable, a pad connected with
 * its battery and headphones paired, the TV keeping the volume, the Temporizador; [NO_NETWORK] nothing connected and
 * Bluetooth off, the volume fixed; [NOTHING_PAIRED] a Wi-Fi whose name Android hides, nothing paired, muted; [NOT_ALLOWED]
 * a Wi-Fi with no internet and the devices not allowed yet.
 */
internal enum class QuickCase { HOME, FILM, NO_NETWORK, NOTHING_PAIRED, NOT_ALLOWED }

/**
 * Panel rápido (quick/QuickPanel.kt) as QuickActivity draws it over whatever shows: here a painted frame, the panel open,
 * its clock at a Monday evening of December 2026 with a few degrees. Its tiles do nothing but the Temporizador's OK, which
 * moves on as the player's would, and Bluetooth's, which opens its list.
 */
@Composable
internal fun QuickShot(case: QuickCase) {
    val context = LocalContext.current
    val frame = remember { Pictures.paint(context, Pictures.url(Art.BACKDROP, 32), 1920, 1080).asImageBitmap() }
    val state = remember { quickState(case) }
    var sleep by remember { mutableStateOf(if (case == QuickCase.FILM) SleepState(SleepPick.AtEnd, null, atEnd = true) else null) }
    val actions = remember {
        object : QuickActions {
            override fun stepVolume(up: Boolean) {}
            override fun toggleMute() {}
            override fun network() {}
            override fun device(device: Device) {}
            override fun pairing() {}
            override fun bluetoothOn() {}
            override fun allowBluetooth() {}
            override fun picture() {}
            override fun settings() {}
            override fun sleep(pick: SleepPick) {
                sleep = SleepState(pick, (pick as? SleepPick.Minutes)?.minutes, atEnd = true)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Image(frame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        QuickPanel(state, sleep, soundbar = null, actions = actions, open = true,
            behind = if (case == QuickCase.FILM) Behind.FILM else Behind.NOTHING, now = LocalDateTime.of(2026, 12, 7, 21, 40),
            weather = "14°", onBack = {}, onClosed = {})
    }
}

private fun quickState(case: QuickCase): QuickState {
    val remote = Device("Mando Faro", DeviceKind.REMOTE, connected = true)
    return when (case) {
        QuickCase.HOME -> QuickState(
            Net(NetKind.WIFI, "Casa Faro", Signal.EXCELLENT),
            Bluetooth(present = true, on = true, allowed = true,
                devices = listOf(remote, Device("Auriculares Brisa", DeviceKind.HEADPHONES, connected = false))),
            Sound(level = 6, max = 25, muted = false, fixed = false),
            Picture(2160, Hdr.DOLBY_VISION, matches = true))
        QuickCase.FILM -> QuickState(
            Net(NetKind.ETHERNET),
            Bluetooth(present = true, on = true, allowed = true, devices = listOf(
                Device("Pad Brisa", DeviceKind.PAD, connected = true, battery = 80), remote,
                Device("Auriculares Brisa", DeviceKind.HEADPHONES, connected = false),
                Device("Altavoz Duna", DeviceKind.SPEAKER, connected = false))),
            Sound(level = 25, max = 25, muted = false, fixed = false),
            Picture(2160, Hdr.HDR10, matches = true))
        QuickCase.NO_NETWORK -> QuickState(
            Net(NetKind.NONE),
            Bluetooth(present = true, on = false, allowed = true, devices = emptyList()),
            Sound(level = 25, max = 25, muted = false, fixed = true),
            Picture(1080, null, matches = false))
        QuickCase.NOTHING_PAIRED -> QuickState(
            Net(NetKind.WIFI, null, Signal.FAIR),
            Bluetooth(present = true, on = true, allowed = true, devices = emptyList()),
            Sound(level = 9, max = 25, muted = true, fixed = false),
            Picture(2160, null, matches = false))
        QuickCase.NOT_ALLOWED -> QuickState(
            Net(NetKind.WIFI, "Casa Faro", Signal.GOOD, internet = false),
            Bluetooth(present = true, on = true, allowed = false, devices = emptyList()),
            Sound(level = 12, max = 25, muted = false, fixed = false),
            Picture(null, null, matches = false))
    }
}
