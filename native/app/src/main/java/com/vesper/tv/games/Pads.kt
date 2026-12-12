package com.vesper.tv.games

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent

/**
 * What a key does while a game plays (Kodyfin's retro study, The DualSense on Google TV): a pad's buttons go to the game by
 * where they sit, as LibretroDroid's RetroPad has them (Cross, at the bottom, is B; Circle, at the right, A; Square
 * Y; Triangle X), its PS button and the remote's Back open Vesper's pause; the remote's arrows are the D-pad and its
 * OK is A, so a game can be tried before a pad is paired. Anything else (the volume, Home) is Android's.
 */
object PadInput {
    sealed interface Routed {
        /** Vesper's pause menu opens (on the key's press; its release goes nowhere). */
        data object Pause : Routed
        /** To the game: the key LibretroDroid's RetroPad reads ([keyCode], already swapped), pressed or let go, on [port]. */
        data class Core(val keyCode: Int, val down: Boolean, val port: Int) : Routed
        /** Taken, nothing done (a pause key's release). */
        data object Swallow : Routed
        /** Not the game's: Android handles it (volume, Home, power). */
        data object Pass : Routed
    }

    /** The pad's face buttons by where they sit: Android names them as a pad prints them, RetroPad by place. */
    fun retroKey(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
        else -> keyCode
    }

    private val PAD_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2,
        KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT)
    private val ARROWS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT,
        KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT)
    private val OK = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
    private val PAUSE = setOf(KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)
    private val START = setOf(KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY)

    /**
     * A key while a game plays: [down] its press or release, [player] the game's player its device is ([player]: 1 for
     * the first pad; 0 for the remote and a keyboard), which picks the game's port.
     */
    fun route(keyCode: Int, down: Boolean, player: Int): Routed {
        val port = (player - 1).coerceIn(0, 3)
        return when (keyCode) {
            in PAUSE -> if (down) Routed.Pause else Routed.Swallow
            in PAD_KEYS -> Routed.Core(retroKey(keyCode), down, port)
            in ARROWS -> Routed.Core(keyCode, down, port)
            // The remote's OK is A, its menu or play key Start
            in OK -> Routed.Core(KeyEvent.KEYCODE_BUTTON_A, down, port)
            in START -> Routed.Core(KeyEvent.KEYCODE_BUTTON_START, down, port)
            else -> Routed.Pass
        }
    }

    /**
     * The game's player a pad is, 1 for the first: its place among the real pads connected ([pads]: their controller
     * numbers), not Android's number itself, which the phone's virtual remotes take first (Google TV's app: 1 and 2;
     * the DualSense was 3 on 12 December 2026, and its game heard none of its buttons). 0 for a device not among them.
     */
    fun player(controller: Int, pads: List<Int>): Int = pads.distinct().sorted().indexOf(controller) + 1

    /** A pad's D-pad from its hat, or its left stick pushed past halfway where the hat rests (a stick walks a NES game too). */
    fun dpad(hatX: Float, hatY: Float, stickX: Float, stickY: Float): Pair<Float, Float> {
        val x = if (kotlin.math.abs(hatX) > .5f) hatX else if (kotlin.math.abs(stickX) > .5f) kotlin.math.sign(stickX) else 0f
        val y = if (kotlin.math.abs(hatY) > .5f) hatY else if (kotlin.math.abs(stickY) > .5f) kotlin.math.sign(stickY) else 0f
        return x to y
    }
}

/** A pad on the TV: its name and its battery, 0 to 100 (null when Android does not say). */
data class Pad(val name: String, val battery: Int?)

object Pads {
    /** The pads connected now: Android's input devices that are game pads ([isPad]), each with its battery where known. */
    fun connected(context: Context): List<Pad> {
        val input = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return emptyList()
        return input.inputDeviceIds.toList().mapNotNull { id -> input.getInputDevice(id) }
            .filter { isPad(it.name, it.sources, it.controllerNumber, it.isVirtual) }
            .distinctBy { it.descriptor }
            .map { device ->
                val battery = runCatching {
                    val state = device.batteryState
                    percent(state.isPresent, state.capacity)
                }.getOrNull()
                Pad(shortName(device.name), battery)
            }
    }

    /**
     * Whether an input device is a pad to show: a gamepad with a controller's number and a joystick (its sticks or its
     * D-pad's hat), never a virtual one. The phone's remote (Google TV's app, "virtual-remote") has a gamepad's buttons
     * and was shown as a pad with a battery of 0 % (the TV, 9 December 2026); the remote and a pad's touchpad have no
     * gamepad's buttons. Pure, tested.
     */
    fun isPad(name: String, sources: Int, controller: Int, virtual: Boolean): Boolean =
        !virtual && controller > 0 && !name.contains("virtual", ignoreCase = true) &&
            (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD &&
            (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    /** A battery's percentage, or null where Android does not know it (none, or none it reads: 0 % is no pad on). Pure. */
    fun percent(present: Boolean, capacity: Float): Int? =
        if (!present || capacity.isNaN() || capacity <= 0f) null else (capacity * 100).toInt().coerceIn(1, 100)

    /** "DualSense Wireless Controller" is a DualSense, "Xbox Wireless Controller" an Xbox pad: the board's pill is short. */
    fun shortName(name: String): String = name
        .replace(Regex("(?i)\\b(wireless\\s+)?controller\\b"), "")
        .replace(Regex("(?i)^sony\\s+(interactive\\s+entertainment\\s+)?"), "")
        .trim().ifEmpty { name }
}
