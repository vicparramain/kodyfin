package com.vesper.tv.quick

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.vesper.tv.MainActivity
import com.vesper.tv.Out
import com.vesper.tv.Quiet
import com.vesper.tv.R
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.player.Playback
import com.vesper.tv.player.Sleep
import com.vesper.tv.ui.SystemPages
import com.vesper.tv.ui.VesperTheme
import com.vesper.tv.ui.look.Board
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.Looks
import com.vesper.tv.weather.Weather
import com.vesper.tv.weather.WeatherKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import com.vesper.tv.ui.look.edgeBumps
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier

/**
 * Panel rápido's own window: see-through, in a task of its own, over whatever shows (Vesper, its player, another app),
 * so what plays behind goes on (Vesper's player only pauses at its stop, and this leaves it started). Opened by Home
 * held (KeyService, [HomeHold]) and by Inicio's clock ([QuickLaunch]); Home held again, Back or Home close it, and so does
 * anything that takes the screen from it but a page of Android's it opened, whose Back comes back to it.
 */
class QuickActivity : ComponentActivity() {
    private lateinit var reader: QuickReader
    private var open by mutableStateOf(true)
    private var net by mutableStateOf(Net(NetKind.NONE))
    private var bluetooth by mutableStateOf(Bluetooth(present = true, on = false, allowed = true, devices = emptyList()))
    private var sound by mutableStateOf(Sound(level = 0, max = 0, muted = false, fixed = true))
    private var picture by mutableStateOf(Picture(height = null, hdr = null, matches = false))
    private var playback by mutableStateOf<Playback?>(null)
    /** A page of Android's opened from the panel: the stop it brings is not a leave. */
    private var away = false
    /** On the screen since its last start: a second open then closes it. */
    private var visible = false
    private var stopNetwork: () -> Unit = {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        quietly()
        reader = QuickReader(this)
        if (WeatherKeeper.sky == null) WeatherKeeper.load(applicationContext)
        net = reader.network()
        bluetooth = reader.bluetooth()
        sound = reader.sound()
        picture = reader.picture(display)
        playback = QuickHooks.playback()
        Out.i("quick: opened by ${intent.getStringExtra(QuickLaunch.EXTRA_FROM) ?: "?"} ${summary()}")
        val look = Looks.load(this)
        setContent {
            VesperTheme {
                CompositionLocalProvider(LocalLook provides look) {
                    Board {
                        var now by remember { mutableStateOf(LocalDateTime.now()) }
                        LaunchedEffect(Unit) {
                            while (true) {
                                delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
                                now = LocalDateTime.now()
                            }
                        }
                        val epoch = System.currentTimeMillis() / 1000
                        val weather = Weather.shown(WeatherKeeper.sky, WeatherKeeper.spot, epoch)?.let { Weather.degrees(it.temperature) }
                        val shown = playback
                        // Its own window: its own root bumps at the panel's edges (ui/look/Bump.kt)
                        Box(Modifier.edgeBumps()) {
                            QuickPanel(QuickState(net, bluetooth, sound, picture), shown?.let { sleepOf(it) }, QuickHooks.soundbar,
                                actions, open, behindOf(shown), now, weather, onBack = ::close, onClosed = ::leave)
                        }
                    }
                }
            }
        }
        // While it shows: the devices, the volume and what plays, once a second (the network tells its changes itself)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(1_000)
                    bluetooth = withContext(Dispatchers.Default) { reader.bluetooth() }
                    sound = reader.sound()
                    playback = QuickHooks.playback()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        stopNetwork = reader.watchNetwork { net = it }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (away) {
            // Back from Android's page: what it changed shows at once
            away = false
            bluetooth = reader.bluetooth()
            sound = reader.sound()
            picture = reader.picture(display)
        }
    }

    override fun onStop() {
        stopNetwork()
        stopNetwork = {}
        visible = false
        super.onStop()
        // Home, another app, the TV asleep: the panel goes; a page of Android's it opened keeps it under it
        if (!away && !isChangingConfigurations && !isFinishing) {
            Out.i("quick: left")
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val from = intent.getStringExtra(QuickLaunch.EXTRA_FROM) ?: "?"
        if (intent.getBooleanExtra(QuickLaunch.EXTRA_TOGGLE, false) && visible && open) {
            Out.i("quick: closed by $from")
            open = false
        } else {
            Out.i("quick: opened again by $from")
            open = true
        }
    }

    /** Every key: the background work waits for a moment without any, as in MainActivity. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        Quiet.touch()
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Android's own answer to requestPermissions")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != ASK_BLUETOOTH) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Out.i("quick: nearby devices ${if (granted) "granted" else "refused"}")
        bluetooth = reader.bluetooth()
    }

    /** Back: the panel goes out (160 ms), then the window. */
    private fun close() {
        Out.i("quick: closed")
        open = false
    }

    private fun leave() {
        if (isFinishing) return
        finish()
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    /** No move of Android's own, coming or going: the panel comes and goes by itself (QuickPanel). */
    private fun quietly() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun summary(): String = QuickState(net, bluetooth, sound, picture).summary() +
        if (playback != null) " over a video" else ""

    private fun refreshSoon() {
        lifecycleScope.launch {
            delay(SOUND_SETTLE_MS)
            sound = reader.sound()
        }
    }

    /** One of Android's pages (ui/AjustesAndroid.kt's), over the panel: Back comes back here. */
    private fun page(label: Int, what: String) {
        val intent = SystemPages.PAGES.firstOrNull { it.label == label }?.let { SystemPages.intent(this, it) }
        if (intent == null) {
            Out.i("quick: no page for $what on this TV")
            return
        }
        away = true
        runCatching { SystemPages.open(this, intent) }
            .onSuccess { Out.i("quick: Android's $what page") }
            .onFailure {
                away = false
                Out.w("quick: Android's $what page did not open (${it.javaClass.simpleName})")
            }
    }

    private val actions = object : QuickActions {
        override fun stepVolume(up: Boolean) {
            reader.step(up)
            refreshSoon()
        }

        override fun toggleMute() {
            reader.toggleMute()
            Out.i("quick: mute toggled (${QuickState(sound = sound).summary().substringAfter("sound=")})")
            refreshSoon()
        }

        override fun network() = page(R.string.android_network, "network")

        override fun device(device: Device) = openDevice(device)

        override fun pairing() = page(R.string.android_remotes, "pairing")

        override fun bluetoothOn() {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            if (packageManager.resolveActivity(intent, 0) == null) return page(R.string.android_remotes, "pairing")
            away = true
            runCatching { startActivity(intent) }
                .onSuccess { Out.i("quick: Android asked to turn Bluetooth on") }
                .onFailure {
                    away = false
                    Out.w("quick: Bluetooth's question did not open (${it.javaClass.simpleName})")
                }
        }

        override fun allowBluetooth() {
            Out.i("quick: asking for the nearby devices")
            away = true
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), ASK_BLUETOOTH)
        }

        override fun picture() = page(R.string.android_display_sound, "display")

        override fun settings() {
            Out.i("quick: Vesper's Ajustes")
            runCatching {
                startActivity(Intent(this@QuickActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(QuickLaunch.EXTRA_OPEN, QuickLaunch.OPEN_SETTINGS))
            }
            leave()
        }

        override fun sleep(pick: SleepPick) {
            val shown = playback ?: return
            val title = shown.nowPlaying?.title
            shown.setSleepTimer(when (pick) {
                SleepPick.Off -> null
                SleepPick.AtEnd -> title?.let { Sleep.AtEnd(it.id) }
                is SleepPick.Minutes -> Sleep.At(SystemClock.elapsedRealtime() + pick.minutes * 60_000L, pick.minutes)
            })
        }
    }

    /**
     * A device's own page of Android's settings (TvSettings' BluetoothAccessoryActivity: Conectar, Desconectar, Cambiar
     * nombre, Olvidar), named by its address as Android's own list opens it, with one of its icons by name (its Cambiar
     * nombre and Olvidar draw it, and 0 would end them). Where this TV has no such page, the pairing.
     */
    private fun openDevice(device: Device) {
        val address = device.address
        val icon = runCatching {
            @Suppress("DiscouragedApi")
            packageManager.getResourcesForApplication(TV_SETTINGS).getIdentifier(DEVICE_ICON, "drawable", TV_SETTINGS)
        }.getOrDefault(0)
        val intent = Intent().setComponent(ComponentName(TV_SETTINGS, DEVICE_PAGE))
            .putExtra("accessory_address", address)
            .putExtra("accessory_name", device.name)
            .putExtra("accessory_icon_res", icon)
        if (address == null || icon == 0 || packageManager.resolveActivity(intent, 0) == null) {
            Out.i("quick: no device page on this TV")
            return page(R.string.android_remotes, "pairing")
        }
        away = true
        runCatching { startActivity(intent) }
            .onSuccess { Out.i("quick: Android's page of a ${device.kind.name.lowercase()} (${if (device.connected) "connected" else "paired"})") }
            .onFailure {
                away = false
                Out.w("quick: the device page did not open (${it.javaClass.simpleName})")
                page(R.string.android_remotes, "pairing")
            }
    }

    private companion object {
        const val ASK_BLUETOOTH = 41
        /** What a step's volume takes to reach Android before it is read again. */
        const val SOUND_SETTLE_MS = 150L
        const val TV_SETTINGS = "com.android.tv.settings"
        const val DEVICE_PAGE = "com.android.tv.settings.accessories.BluetoothAccessoryActivity"
        const val DEVICE_ICON = "ic_qs_bluetooth_not_connected"

        /** The Temporizador of what plays, as its tile shows it. */
        fun sleepOf(playback: Playback): SleepState {
            val atEnd = !playback.args.live && playback.nowPlaying != null
            return when (val sleep = playback.sleep) {
                null -> SleepState(SleepPick.Off, null, atEnd)
                is Sleep.AtEnd -> SleepState(SleepPick.AtEnd, null, atEnd)
                is Sleep.At -> SleepState(SleepPick.Minutes(sleep.minutes),
                    ((sleep.atMs - SystemClock.elapsedRealtime() + 59_999L) / 60_000L).toInt().coerceAtLeast(1), atEnd)
            }
        }

        fun behindOf(playback: Playback?): Behind = when {
            playback == null -> Behind.NOTHING
            playback.args.live -> Behind.CHANNEL
            playback.nowPlaying?.title?.kind == Kind.EPISODE -> Behind.EPISODE
            else -> Behind.FILM
        }
    }
}
