package com.vesper.tv.shots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.vesper.tv.music.MusicHub
import com.vesper.tv.music.RadioStations
import com.vesper.tv.music.RadioStream
import com.vesper.tv.music.Station
import com.vesper.tv.music.StationKind
import com.vesper.tv.ui.MusicView
import com.vesper.tv.ui.MusicaScreen

/**
 * Radio en directo as the shots show it: the national stations first, as RadioList orders them, then invented ones of
 * each kind, their logos painted (one with none: the radio's sign stands in), their streams at addresses that lead nowhere.
 */
internal object RadioFakes {
    private fun logo(seed: Int, name: String) = Pictures.url(Art.SERVICE, seed, name)
    private fun stream(id: String) = listOf(RadioStream("https://radio.invalid/$id.mp3", hls = false))

    private fun station(id: String, name: String, seed: Int?, kind: StationKind, region: String? = null) =
        Station(id, name, seed?.let { logo(it, name) }, kind, region, stream(id))

    val stations = listOf(
        station("radio-nacional", "Radio Nacional", 301, StationKind.NATIONAL),
        station("radio-3", "Radio 3", 302, StationKind.NATIONAL),
        station("cadena-ser", "Cadena SER", 303, StationKind.NATIONAL),
        station("cope", "COPE", 304, StationKind.NATIONAL),
        station("onda-cero", "Onda Cero", 305, StationKind.NATIONAL),
        station("los40", "LOS40", 306, StationKind.NATIONAL),
        station("radio-faro-inventada", "Radio Faro Inventada", 307, StationKind.TALK),
        station("marea-fm-inventada", "Marea FM Inventada", 308, StationKind.MUSIC),
        station("gol-radio-inventada", "Gol Radio Inventada", 309, StationKind.SPORTS),
        station("onda-inventada-sur", "Onda Inventada Sur", 310, StationKind.REGIONAL, "Andalucía"),
        station("radio-sin-logo-inventada", "Radio Sin Logo Inventada", null, StationKind.REGIONAL, "Galicia"),
    )
}

/**
 * Música with Radio en directo's row ([view] null: Para ti), or a station on air ([MusicView.Playing]: Cadena SER, its
 * stream telling a song), [playing] or paused. Nothing is asked and nothing plays.
 */
@Composable
internal fun RadioShot(view: MusicView? = null, playing: Boolean = true) {
    remember {
        MusicFakes.preset(playing)
        RadioStations.preset(RadioFakes.stations)
        if (view == MusicView.Playing) MusicHub.presetStation(RadioFakes.stations[2], "Laria - Mareas", playing)
    }
    MusicaScreen(nowPlaying = false, onPlace = { false }, onBack = {}, opening = view)
}
