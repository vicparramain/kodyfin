package com.vesper.tv.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Panel rápido's state on the computer (quick/QuickState.kt): what each tile says and which tiles show. Every name here
 * is invented, and no address is ever a real one.
 */
class QuickStateTest {
    private val pad = Device("Pad Brisa", DeviceKind.PAD, connected = true, battery = 80, address = "direccion-inventada")
    private val remote = Device("Mando Faro", DeviceKind.REMOTE, connected = true)
    private val headphones = Device("Auriculares Brisa", DeviceKind.HEADPHONES, connected = false)
    private val speaker = Device("Altavoz Duna", DeviceKind.SPEAKER, connected = false)

    @Test
    fun theSignalIsSaidFromAndroidsLevels() {
        assertEquals(Signal.EXCELLENT, Signal.of(4, 4))
        assertEquals(Signal.GOOD, Signal.of(3, 4))
        assertEquals(Signal.FAIR, Signal.of(2, 4))
        assertEquals(Signal.WEAK, Signal.of(1, 4))
        assertEquals(Signal.WEAK, Signal.of(0, 4))
        assertEquals(Signal.EXCELLENT, Signal.of(6, 4))
        assertNull(Signal.of(-1, 4))
        assertNull(Signal.of(2, 0))
    }

    @Test
    fun aWifisNameLosesItsQuotesAndAndroidsHiddenOneIsNone() {
        assertEquals("Casa Faro", wifiName("\"Casa Faro\""))
        assertEquals("Casa Faro", wifiName("Casa Faro"))
        assertNull(wifiName("<unknown ssid>"))
        assertNull(wifiName("\"\""))
        assertNull(wifiName("  "))
        assertNull(wifiName(null))
    }

    @Test
    fun theNetworksLineFollowsItsKind() {
        assertEquals(NetLine.None, netLine(Net(NetKind.NONE)))
        assertEquals(NetLine.Wifi("Casa Faro", Signal.GOOD, true), netLine(Net(NetKind.WIFI, "Casa Faro", Signal.GOOD)))
        assertEquals(NetLine.Wifi(null, null, false), netLine(Net(NetKind.WIFI, internet = false)))
        assertEquals(NetLine.Cable(true), netLine(Net(NetKind.ETHERNET)))
        assertEquals(NetLine.Other(false), netLine(Net(NetKind.OTHER, internet = false)))
    }

    @Test
    fun bluetoothsLineSaysFirstWhatKeepsTheDevicesAway() {
        val devices = listOf(pad, headphones)
        assertEquals(BtLine.Absent, btLine(Bluetooth(present = false, on = false, allowed = false, devices = emptyList())))
        assertEquals(BtLine.NotAllowed, btLine(Bluetooth(present = true, on = false, allowed = false, devices = emptyList())))
        assertEquals(BtLine.Off, btLine(Bluetooth(present = true, on = false, allowed = true, devices = devices)))
        assertEquals(BtLine.NonePaired, btLine(Bluetooth(present = true, on = true, allowed = true, devices = emptyList())))
    }

    @Test
    fun bluetoothsLineNamesTheFirstConnectedAndCountsTheOthers() {
        assertEquals(BtLine.NoneConnected(2), btLine(Bluetooth(true, true, true, listOf(headphones, speaker))))
        assertEquals(BtLine.Connected(pad, 1), btLine(Bluetooth(true, true, true, listOf(remote, headphones, pad))))
        assertEquals(BtLine.Connected(remote, 0), btLine(Bluetooth(true, true, true, listOf(headphones, remote))))
    }

    @Test
    fun theListPutsTheConnectedFirstAndTheRemoteLastOfThem() {
        assertEquals(listOf(pad, remote, headphones, speaker), ordered(listOf(remote, speaker, pad, headphones)))
    }

    @Test
    fun aDevicesKindComesFromItsClassThenItsName() {
        assertEquals(DeviceKind.HEADPHONES, kindOf(0x0400, 0x0418, "Auriculares Brisa", emptySet()))
        assertEquals(DeviceKind.HEADPHONES, kindOf(0x0400, 0x0404, "Cascos Brisa", emptySet()))
        assertEquals(DeviceKind.SPEAKER, kindOf(0x0400, 0x0414, "Altavoz Duna", emptySet()))
        assertEquals(DeviceKind.PAD, kindOf(0x0500, 0x0508, "Mando Brisa", emptySet()))
        assertEquals(DeviceKind.PAD, kindOf(0x0500, 0x0504, "Palanca Duna", emptySet()))
        assertEquals(DeviceKind.REMOTE, kindOf(0x0500, 0x050C, "Faro", emptySet()))
        assertEquals(DeviceKind.KEYBOARD, kindOf(0x0500, 0x0540, "Teclado Faro", emptySet()))
        assertEquals(DeviceKind.KEYBOARD, kindOf(0x0500, 0x05C0, "Teclado Duna", emptySet()))
        assertEquals(DeviceKind.OTHER, kindOf(0x0200, 0x020C, "Faro", emptySet()))
        // A device of no clear class is the TV's remote only by a word of its own name
        assertEquals(DeviceKind.REMOTE, kindOf(0x1F00, 0x1F00, "Mando Faro", emptySet()))
        assertEquals(DeviceKind.REMOTE, kindOf(0, 0, "Faro Remote", emptySet()))
        assertEquals(DeviceKind.OTHER, kindOf(0, 0, "Faro Remotely", emptySet()))
        // Android's own list of game pads wins over the class
        assertEquals(DeviceKind.PAD, kindOf(0x0400, 0x0418, "Pad Brisa", setOf("Pad Brisa")))
    }

    @Test
    fun theLevelShowsOnlyWhereAndroidKeepsIt() {
        val known = Sound(level = 6, max = 25, muted = false, fixed = false)
        assertTrue(known.known)
        assertEquals(24, known.percent)
        assertTrue(Sound(level = 0, max = 25, muted = true, fixed = false).known)
        // Over HDMI-CEC the TV keeps it and Android's stays at its top: no level the panel could trust
        assertFalse(Sound(level = 25, max = 25, muted = false, fixed = false).known)
        assertFalse(Sound(level = 6, max = 25, muted = false, fixed = true).known)
        assertFalse(Sound(level = 0, max = 0, muted = false, fixed = false).known)
        assertEquals(100, Sound(level = 25, max = 25, muted = false, fixed = false).percent)
    }

    @Test
    fun theBestHdrIsNamedAndTheModeAsMenusSayIt() {
        assertEquals(Hdr.DOLBY_VISION, Hdr.best(listOf(3, 2, 1)))
        assertEquals(Hdr.HDR10_PLUS, Hdr.best(listOf(2, 4)))
        assertEquals(Hdr.HDR10, Hdr.best(listOf(3, 2)))
        assertNull(Hdr.best(emptyList()))
        assertEquals("4K", resolution(2160))
        assertEquals("1080p", resolution(1080))
        assertNull(resolution(null))
        assertNull(resolution(0))
    }

    @Test
    fun twoFullRowsUnderSonidoAndTheTemporizadorOnlyOverAVideo() {
        assertEquals(listOf(Tile.SOUND, Tile.NETWORK, Tile.BLUETOOTH, Tile.PICTURE, Tile.SETTINGS), tiles(playing = false))
        assertEquals(listOf(Tile.SOUND, Tile.NETWORK, Tile.BLUETOOTH, Tile.PICTURE, Tile.SLEEP), tiles(playing = true))
        for (playing in listOf(false, true)) assertEquals(listOf(2, 2), tiles(playing).drop(1).chunked(2).map { it.size })
    }

    @Test
    fun theTemporizadorGoesRoundAsThePlayersDoes() {
        var pick: SleepPick = SleepPick.Off
        val seen = mutableListOf<SleepPick>()
        repeat(6) {
            pick = nextSleep(pick, atEnd = true)
            seen += pick
        }
        assertEquals(listOf(SleepPick.AtEnd, SleepPick.Minutes(15), SleepPick.Minutes(30), SleepPick.Minutes(60),
            SleepPick.Minutes(90), SleepPick.Off), seen)
        // A channel has no end to wait for
        assertEquals(SleepPick.Minutes(15), nextSleep(SleepPick.Off, atEnd = false))
    }

    @Test
    fun theLogLineHoldsStatesAndCountsOnly() {
        val state = QuickState(Net(NetKind.WIFI, "Casa Faro", Signal.EXCELLENT),
            Bluetooth(present = true, on = true, allowed = true, devices = listOf(pad, headphones)),
            Sound(level = 6, max = 25, muted = false, fixed = false))
        val line = state.summary()
        assertEquals("net=wifi bt=on paired=2 connected=1 sound=known", line)
        for (word in listOf("Casa", "Faro", "Brisa", "direccion")) assertFalse(line, line.contains(word))
        assertEquals("net=ethernet (no internet) bt=off paired=0 connected=0 sound=fixed",
            QuickState(Net(NetKind.ETHERNET, internet = false), Bluetooth(true, false, true, emptyList())).summary())
        assertEquals("net=none bt=not allowed paired=0 connected=0 sound=tv",
            QuickState(bluetooth = Bluetooth(true, true, false, emptyList()), sound = Sound(25, 25, false, false)).summary())
    }
}
