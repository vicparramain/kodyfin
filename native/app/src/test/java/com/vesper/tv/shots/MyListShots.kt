package com.vesper.tv.shots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.daily.DailyKeeper
import com.vesper.tv.music.MusicSaved
import com.vesper.tv.music.PodcastStore
import com.vesper.tv.ui.ListLoad
import com.vesper.tv.ui.MiListaContent

/**
 * Mi lista as MiListaScreen draws it once [load] has come; with [music], the music kept on the device after Jellyfin's
 * rows (music/MusicSaved.kt): two stations, an album and a single, a mix and a playlist, two artists and two podcasts, the
 * newest first. Without it, Jellyfin's rows alone. Nothing is asked and nothing plays.
 */
@Composable
internal fun MyListShot(load: ListLoad, music: Boolean = false) {
    val context = LocalContext.current
    // Distrito Bruma, followed, says when its next episode comes on its hero
    remember { DailyKeeper.standInUpcoming(context, Fakes.upcomingList()) }
    remember {
        if (music) {
            MusicSaved.preset(listOf(RadioFakes.stations[2], RadioFakes.stations[0], MusicFakes.album, MusicFakes.lists[4],
                MusicFakes.lists[1], MusicFakes.lists[3], MusicFakes.artists[0], MusicFakes.artists[1]))
            PodcastStore.preset(listOf(PodcastFakes.podcasts[0], PodcastFakes.podcasts[2]), emptyMap())
        } else {
            MusicSaved.preset(emptyList())
            PodcastStore.preset(emptyList(), emptyMap())
        }
    }
    MiListaContent(load, onOpen = {}, onPlace = { false }, onBack = {})
}
