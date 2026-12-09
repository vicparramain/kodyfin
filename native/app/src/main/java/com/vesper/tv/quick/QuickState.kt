package com.vesper.tv.quick

/**
 * Panel rápido's state (docs/redesign: PanelRapido): what each tile says and which tiles show, as Android tells it
 * ([QuickReader]) or as the shots invent it. Pure, so the unit tests read it. Names (the Wi-Fi's, a device's) and a
 * device's address live here only for the screen and for Android's own pages: never in a log line (Out logs
 * [QuickState.summary]: states and counts).
 */
data class QuickState(
    val net: Net = Net(NetKind.NONE),
    val bluetooth: Bluetooth = Bluetooth(present = true, on = true, allowed = true, devices = emptyList()),
    val sound: Sound = Sound(level = 0, max = 0, muted = false, fixed = true),
    val picture: Picture = Picture(height = null, hdr = null, matches = false),
) {
    /** For the log: kinds, states and counts, nothing that names the household's network or devices. */
    fun summary(): String {
        val connected = bluetooth.devices.count { it.connected }
        return "net=${net.kind.name.lowercase()}${if (net.kind != NetKind.NONE && !net.internet) " (no internet)" else ""} " +
            "bt=${when { !bluetooth.present -> "absent"; !bluetooth.allowed -> "not allowed"; !bluetooth.on -> "off"; else -> "on" }} " +
            "paired=${bluetooth.devices.size} connected=$connected sound=${when { sound.fixed -> "fixed"; sound.known -> "known"; else -> "tv" }}"
    }
}

// ----- the network -------------------------------------------------------------------------------------------------

/** What the TV is connected to: none, Wi-Fi, a cable or something else (a phone's tethering, a VPN alone). */
enum class NetKind { NONE, WIFI, ETHERNET, OTHER }

/**
 * The network: its kind, the Wi-Fi's name where Android gives it (Vesper holds the location permission and the TV's
 * location is on; otherwise Android hides it), its signal, and whether Android found the internet through it.
 */
data class Net(val kind: NetKind, val name: String? = null, val signal: Signal? = null, val internet: Boolean = true)

/** A Wi-Fi's signal, said in words (the board: "excelente"). */
enum class Signal {
    WEAK, FAIR, GOOD, EXCELLENT;

    companion object {
        /** From Android's levels, 0 to [max] (WifiManager.calculateSignalLevel; 4 on most devices): null when unknown. */
        fun of(level: Int, max: Int): Signal? {
            if (max <= 0 || level < 0) return null
            val part = level.coerceAtMost(max).toFloat() / max
            return when {
                part >= 1f -> EXCELLENT
                part >= .66f -> GOOD
                part >= .33f -> FAIR
                else -> WEAK
            }
        }
    }
}

/** A Wi-Fi's name as Android hands it (quoted, or "<unknown ssid>" while it hides it): the name, or null. */
fun wifiName(raw: String?): String? {
    val name = raw?.trim() ?: return null
    if (name.isEmpty() || name == "<unknown ssid>") return null
    return if (name.length >= 2 && name.startsWith('"') && name.endsWith('"')) name.substring(1, name.length - 1).ifEmpty { null }
    else name
}

/** What the Red tile says under its title. */
sealed interface NetLine {
    /** "Wi-Fi de casa · excelente", "Wi-Fi · buena" without its name, "sin internet" where Android found none. */
    data class Wifi(val name: String?, val signal: Signal?, val internet: Boolean) : NetLine
    /** A cable: "Cable · conectado", or "sin internet". */
    data class Cable(val internet: Boolean) : NetLine
    /** Another kind (tethering, a VPN): "Conectado". */
    data class Other(val internet: Boolean) : NetLine
    /** "Sin conexión". */
    data object None : NetLine
}

fun netLine(net: Net): NetLine = when (net.kind) {
    NetKind.NONE -> NetLine.None
    NetKind.WIFI -> NetLine.Wifi(net.name, net.signal, net.internet)
    NetKind.ETHERNET -> NetLine.Cable(net.internet)
    NetKind.OTHER -> NetLine.Other(net.internet)
}

// ----- Bluetooth ---------------------------------------------------------------------------------------------------

/** What a paired device is, for its icon and its place in the list (a pad before the TV's own remote). */
enum class DeviceKind { PAD, HEADPHONES, SPEAKER, KEYBOARD, OTHER, REMOTE }

/**
 * A device paired with the TV: its name (the household's own, Android's alias), its kind, whether it is connected now
 * and its battery (0 to 100) where the device tells it. [address] opens its own page of Android's settings (Conectar,
 * Desconectar, Olvidar), held for that alone: never shown, logged or kept.
 */
data class Device(val name: String, val kind: DeviceKind, val connected: Boolean, val battery: Int? = null,
                  val address: String? = null)

/**
 * Bluetooth on the TV: whether it has it ([present]), whether it is on, whether Vesper may see the devices (Android's
 * "Dispositivos cercanos", BLUETOOTH_CONNECT, which the computer grants: native/tools/tvspike.py), and the paired ones.
 */
data class Bluetooth(val present: Boolean, val on: Boolean, val allowed: Boolean, val devices: List<Device>)

/** The devices as the panel lists them: the connected first, each group by kind (a pad first, the remote last). */
fun ordered(devices: List<Device>): List<Device> =
    devices.sortedWith(compareBy<Device>({ !it.connected }, { it.kind.ordinal }))

/** What the Bluetooth tile says under its title. */
sealed interface BtLine {
    /** The TV has no Bluetooth (never the Streamer): the tile says so. */
    data object Absent : BtLine
    data object Off : BtLine
    /** Vesper may not see the devices yet: OK asks Android. */
    data object NotAllowed : BtLine
    data object NonePaired : BtLine
    /** "2 emparejados · ninguno conectado". */
    data class NoneConnected(val paired: Int) : BtLine
    /** "DualSense · 80 %", with "y 1 más" when more are connected. */
    data class Connected(val device: Device, val others: Int) : BtLine
}

fun btLine(bluetooth: Bluetooth): BtLine = when {
    !bluetooth.present -> BtLine.Absent
    !bluetooth.allowed -> BtLine.NotAllowed
    !bluetooth.on -> BtLine.Off
    bluetooth.devices.isEmpty() -> BtLine.NonePaired
    else -> {
        val connected = ordered(bluetooth.devices).filter { it.connected }
        if (connected.isEmpty()) BtLine.NoneConnected(bluetooth.devices.size)
        else BtLine.Connected(connected.first(), connected.size - 1)
    }
}

/**
 * A paired device's kind from its Bluetooth class (BluetoothClass: [major], and [deviceClass] with its minor bits) and
 * its name: one of the [pads] Android lists as a game pad is a pad, whatever its class says; a device of no clear class
 * whose name says it is a remote is the TV's remote. Pure.
 */
fun kindOf(major: Int, deviceClass: Int, name: String, pads: Set<String>): DeviceKind {
    if (name in pads) return DeviceKind.PAD
    val kind = when (major) {
        // AUDIO_VIDEO: worn (headset, hands-free, headphones) or a speaker of any other kind
        0x0400 -> if (deviceClass == 0x0404 || deviceClass == 0x0408 || deviceClass == 0x0418) DeviceKind.HEADPHONES
            else DeviceKind.SPEAKER
        // PERIPHERAL: its minor bits name a joystick or gamepad (0x04, 0x08) or a remote (0x0C); keyboards and mice
        0x0500 -> when (deviceClass and 0x3C) {
            0x04, 0x08 -> DeviceKind.PAD
            0x0C -> DeviceKind.REMOTE
            else -> if (deviceClass and 0xC0 != 0) DeviceKind.KEYBOARD else DeviceKind.OTHER
        }
        else -> DeviceKind.OTHER
    }
    return if (kind == DeviceKind.OTHER && REMOTE_WORDS.containsMatchIn(name)) DeviceKind.REMOTE else kind
}

private val REMOTE_WORDS = Regex("(?i)\\b(remote|mando)\\b")

// ----- the sound ---------------------------------------------------------------------------------------------------

/**
 * Android's media volume: its step and maximum, muted or not, and [fixed] where the device keeps it fixed
 * (AudioManager.isVolumeFixed: nothing an app sends changes it).
 */
data class Sound(val level: Int, val max: Int, val muted: Boolean, val fixed: Boolean) {
    /**
     * Whether Android knows the level. Over HDMI with HDMI-CEC the TV or the soundbar keeps the volume and Android's
     * own stays at its maximum: Left and Right still reach them (AudioService sends CEC's volume keys) and the TV shows
     * its own bar, so the tile says how to change it, never a level it does not know.
     */
    val known: Boolean get() = !fixed && max > 0 && level in 0 until max

    /** The level as the TV's bar says it, 0 to 100. */
    val percent: Int get() = if (max <= 0) 0 else (level.coerceIn(0, max) * 100f / max + .5f).toInt()
}

// ----- the picture -------------------------------------------------------------------------------------------------

/** HDR's kinds, the best first (Display.HdrCapabilities: 1 Dolby Vision, 4 HDR10+, 2 HDR10, 3 HLG). */
enum class Hdr(val type: Int) {
    DOLBY_VISION(1), HDR10_PLUS(4), HDR10(2), HLG(3);

    companion object {
        /** The best kind the display takes, of Android's [types]: null for none. */
        fun best(types: Collection<Int>): Hdr? = entries.firstOrNull { it.type in types }
    }
}

/** The display: its mode's height, the best HDR it takes, and whether the frame rate follows the video's. */
data class Picture(val height: Int?, val hdr: Hdr?, val matches: Boolean)

/** "4K", "1080p": a mode's height as a TV's menu says it. Null when unknown. */
fun resolution(height: Int?): String? = when {
    height == null || height <= 0 -> null
    height >= 2160 -> "4K"
    else -> "${height}p"
}

// ----- the tiles and the Temporizador --------------------------------------------------------------------------------

/** Panel rápido's tiles: Sonido across the panel, then two by two. */
enum class Tile { SOUND, NETWORK, BLUETOOTH, PICTURE, SLEEP, SETTINGS }

/**
 * Which tiles show and in which order: Sonido first, where the focus starts (the volume is what the panel is opened for
 * most); then Red and Bluetooth, Imagen, and last Temporizador while a video plays, else Vesper's Ajustes, which over a
 * video would leave it: two full rows under Sonido either way. Entrada is left out everywhere: no app but the system's
 * may switch the TV's input or read it (HdmiControlManager is Android's own), and Google TV's picker lived in its
 * launcher (native/docs/spike.md: Panel rápido).
 */
fun tiles(playing: Boolean): List<Tile> =
    listOf(Tile.SOUND, Tile.NETWORK, Tile.BLUETOOTH, Tile.PICTURE, if (playing) Tile.SLEEP else Tile.SETTINGS)

/** The Temporizador's choices, as the player's (Osd.kt's SleepChoices): off, at the end of what plays, or minutes. */
sealed interface SleepPick {
    data object Off : SleepPick
    data object AtEnd : SleepPick
    data class Minutes(val minutes: Int) : SleepPick
}

/** The player's minutes (Osd.kt's SLEEP_MINUTES). */
val SLEEP_MINUTES = listOf(15, 30, 60, 90)

/**
 * The Temporizador's next choice on OK ("OK cambia"): off, at the end (where something has an end: a channel has
 * none), 15, 30, 60, 90 minutes, and off again.
 */
fun nextSleep(current: SleepPick, atEnd: Boolean): SleepPick = when (current) {
    SleepPick.Off -> if (atEnd) SleepPick.AtEnd else SleepPick.Minutes(SLEEP_MINUTES.first())
    SleepPick.AtEnd -> SleepPick.Minutes(SLEEP_MINUTES.first())
    is SleepPick.Minutes -> SLEEP_MINUTES.firstOrNull { it > current.minutes }?.let { SleepPick.Minutes(it) } ?: SleepPick.Off
}
