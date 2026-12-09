package com.vesper.tv.quick

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import com.vesper.tv.games.Pads
import java.lang.reflect.Method

/**
 * What Panel rápido reads of the TV, as a normal app may (native/docs/spike.md: Panel rápido): the network from
 * ConnectivityManager (the Wi-Fi's name only with the location permission and the TV's location on), the paired devices
 * from BluetoothManager (with BLUETOOTH_CONNECT; whether each is connected and its battery through BluetoothDevice's
 * isConnected and getBatteryLevel, Android's own calls that apps may reach, a pad's battery from its input device
 * otherwise), the volume from AudioManager, the display from its mode. Nothing it reads is logged but states and counts.
 */
internal class QuickReader(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)

    /** The default network now (the Wi-Fi's name hidden: [watchNetwork] brings it as Android tells it). */
    fun network(): Net {
        val manager = connectivity ?: return Net(NetKind.NONE)
        val network = manager.activeNetwork ?: return Net(NetKind.NONE)
        val capabilities = runCatching { manager.getNetworkCapabilities(network) }.getOrNull() ?: return Net(NetKind.NONE)
        return netOf(capabilities)
    }

    private fun netOf(capabilities: NetworkCapabilities): Net {
        val internet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val info = capabilities.transportInfo as? WifiInfo
                val signal = info?.rssi?.let { rssi -> wifi?.let { Signal.of(it.calculateSignalLevel(rssi), it.maxSignalLevel) } }
                Net(NetKind.WIFI, wifiName(info?.ssid), signal, internet)
            }
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Net(NetKind.ETHERNET, internet = internet)
            else -> Net(NetKind.OTHER, internet = internet)
        }
    }

    /**
     * Follows the default network while the panel shows, asking Android for its location details (the Wi-Fi's name,
     * which it gives only to an app with the location permission while the TV's location is on): [onNet] at each
     * change, on the main thread. Returns the way to stop.
     */
    fun watchNetwork(onNet: (Net) -> Unit): () -> Unit {
        val manager = connectivity ?: return NOTHING
        val callback = object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                onNet(netOf(networkCapabilities))
            }

            override fun onLost(network: Network) {
                onNet(Net(NetKind.NONE))
            }
        }
        return runCatching {
            manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
            val stop: () -> Unit = { runCatching { manager.unregisterNetworkCallback(callback) } }
            stop
        }.getOrDefault(NOTHING)
    }

    /** Whether Vesper may see the paired devices (Android's "Dispositivos cercanos"). */
    fun bluetoothAllowed(): Boolean =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Bluetooth and the devices paired with the TV; a binder call or two a device, off the main thread. */
    @SuppressLint("MissingPermission") // bluetoothAllowed() first
    fun bluetooth(): Bluetooth {
        val adapter = bluetooth?.adapter ?: return Bluetooth(present = false, on = false, allowed = true, devices = emptyList())
        val on = runCatching { adapter.isEnabled }.getOrDefault(false)
        val allowed = bluetoothAllowed()
        if (!allowed || !on) return Bluetooth(present = true, on = on, allowed = allowed, devices = emptyList())
        val pads = runCatching { Pads.connected(context) }.getOrDefault(emptyList())
        val padNames = pads.map { it.name }.toSet()
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val devices = bonded.mapNotNull { device ->
            runCatching {
                val raw = device.alias ?: device.name ?: return@runCatching null
                val short = Pads.shortName(raw)
                val type = device.bluetoothClass
                val kind = kindOf(type?.majorDeviceClass ?: 0, type?.deviceClass ?: 0, short, padNames)
                val connected = call(IS_CONNECTED, device) as? Boolean ?: false
                val battery = (call(BATTERY, device) as? Int)?.takeIf { it in 0..100 }
                    ?: pads.firstOrNull { it.name == short }?.battery
                Device(if (kind == DeviceKind.PAD) short else raw, kind, connected, battery?.takeIf { connected }, device.address)
            }.getOrNull()
        }
        return Bluetooth(present = true, on = true, allowed = true, devices = devices)
    }

    /** Android's media volume. */
    fun sound(): Sound {
        val manager = audio ?: return Sound(level = 0, max = 0, muted = false, fixed = true)
        return runCatching {
            Sound(manager.getStreamVolume(AudioManager.STREAM_MUSIC), manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                manager.isStreamMute(AudioManager.STREAM_MUSIC), manager.isVolumeFixed)
        }.getOrDefault(Sound(level = 0, max = 0, muted = false, fixed = true))
    }

    /**
     * A step of the media volume. Over HDMI with HDMI-CEC, Android's AudioService sends the TV (or the soundbar on its
     * eARC) CEC's volume keys for it, as the remote's would; where the device keeps the volume fixed, nothing.
     */
    fun step(up: Boolean) {
        runCatching {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        }
    }

    fun toggleMute() {
        runCatching { audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0) }
    }

    /** The display: its mode's height, the best HDR it takes, and Android's frame rate matching. */
    fun picture(display: Display?): Picture {
        val shown = display ?: return Picture(height = null, hdr = null, matches = false)
        val mode = shown.mode
        val types = if (Build.VERSION.SDK_INT >= 34) mode.supportedHdrTypes.toList()
            else @Suppress("DEPRECATION") shown.hdrCapabilities?.supportedHdrTypes?.toList().orEmpty()
        val preference = runCatching { context.getSystemService(DisplayManager::class.java)?.matchContentFrameRateUserPreference }
            .getOrNull()
        val matches = preference == DisplayManager.MATCH_CONTENT_FRAMERATE_SEAMLESSS_ONLY ||
            preference == DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS
        return Picture(mode.physicalHeight, Hdr.best(types), matches)
    }

    private fun call(method: Method?, device: BluetoothDevice): Any? = runCatching { method?.invoke(device) }.getOrNull()

    companion object {
        private val NOTHING: () -> Unit = {}

        // BluetoothDevice's isConnected and getBatteryLevel: Android's own API (system API), which the hidden-API rules
        // let apps reach; each needs BLUETOOTH_CONNECT. Looked up once.
        private val IS_CONNECTED: Method? = runCatching { BluetoothDevice::class.java.getMethod("isConnected") }.getOrNull()
        private val BATTERY: Method? = runCatching { BluetoothDevice::class.java.getMethod("getBatteryLevel") }.getOrNull()
    }
}
