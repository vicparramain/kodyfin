package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.dream.ArtStore
import com.vesper.tv.dream.ClipStore
import com.vesper.tv.dream.Clips
import com.vesper.tv.dream.DreamPace
import com.vesper.tv.dream.DreamSettings
import com.vesper.tv.dream.DreamStage
import com.vesper.tv.dream.NightHours
import com.vesper.tv.dream.PhotoStore
import com.vesper.tv.dream.Scene
import com.vesper.tv.ui.look.LocalSettingsBar
import com.vesper.tv.ui.look.OptionChip
import com.vesper.tv.ui.look.PaneGrid
import com.vesper.tv.ui.look.PaneList
import com.vesper.tv.ui.look.PaneSection
import com.vesper.tv.ui.look.SettingsSheet
import com.vesper.tv.ui.look.helps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun Scene.label() = when (this) {
    Scene.SKY -> R.string.dream_scene_sky
    Scene.LIBRARY -> R.string.dream_scene_library
    Scene.FIRE -> R.string.dream_scene_fire
    Scene.AERIAL -> R.string.dream_scene_aerial
    Scene.NATURE -> R.string.dream_scene_nature
    Scene.PHOTOS -> R.string.dream_scene_photos
    Scene.MOSAIC -> R.string.dream_scene_mosaic
    Scene.ART -> R.string.dream_scene_art
    Scene.AGENDA -> R.string.dream_scene_agenda
    Scene.NOW_PLAYING -> R.string.dream_scene_playing
}

/** What the device has of each scene, read as the panel opens (files, counts: never a request). */
private class SceneState(val clips: Map<Scene, Pair<Int, Int>>, val photos: Int, val access: Boolean, val paintings: Int,
                         val usedBytes: Long)

private fun readState(context: Context): SceneState {
    val manifest = ClipStore.manifest(context)
    val have = ClipStore.have(context)
    val broken = ClipStore.broken(context)
    val clips = Clips.SCENES.associateWith { scene ->
        val videos = manifest.filter { it.scene == scene && !it.sound && it.id !in broken }
        videos.count { it.id in have } to videos.size
    }
    val access = PhotoStore.access()
    return SceneState(clips, if (access) PhotoStore.photos(context).size else 0, access, ArtStore.paintings(context).size,
        have.values.sum())
}

/**
 * What the device has of each scene, read as Ajustes opens ([prefetchDream]) so Salvapantallas shows whole, its rows' lines
 * in the first frame, as the focus reaches it (Ajustes' right side comes as one piece).
 */
private object DreamKept {
    var state by mutableStateOf<SceneState?>(null)
}

/** Salvapantallas read ahead, as Ajustes opens. */
internal suspend fun prefetchDream(context: Context) {
    DreamKept.state = withContext(Dispatchers.IO) { readState(context) }
}

/** Whether Salvapantallas has what it shows: Ajustes shows the section only then, whole. */
internal fun dreamReady(): Boolean = DreamKept.state != null

/**
 * Ajustes › Salvapantallas as Vesper Home's pane: the one scene the screensaver shows (the household's wish of 10 December
 * 2026: "un menú donde elegir el que queremos, no que todos salgan en loop"; Cielo Vesper until chosen), or all of them
 * by turns, as before, in a grid of choices as Vesper Home's atmosphere pills; what each shows, or what the device has
 * of it, in the bar as it has the focus. Tus fotos once Fotos has photos. Ver ahora under them, the screensaver over
 * Ajustes until a key. Then how: Sonando ahora while music plays, how often the scenes change by turns, the scenes' sound
 * (off until chosen), the darker night version, the room the videos take, and the rule that lets the TV sleep. [first]
 * takes the focus as the pane is entered: the scene in use.
 */
@Composable
fun DreamPanel(first: FocusRequester, onPreview: () -> Unit) {
    val context = LocalContext.current
    val bar = LocalSettingsBar.current
    // Read as Ajustes opened ([prefetchDream]), and again as the section shows
    val state by produceState(DreamKept.state) { value = withContext(Dispatchers.IO) { readState(context) }.also { DreamKept.state = it } }

    val everyOptions = DreamPace.CHOICES.map { it to stringResource(R.string.dream_every_value, it) }
    val nightOptions = (NightHours.CHOICES.map<Int, Int?> { it } + listOf(null)).map { hour ->
        hour to (hour?.let { stringResource(R.string.dream_night_value, "%02d:00".format(Locale.ROOT, it)) }
            ?: stringResource(R.string.dream_night_never))
    }
    val roomOptions = DreamSettings.CAPS.map { it to stringResource(R.string.dream_room_value, it / 1024) }

    var chosen by remember { mutableStateOf(DreamSettings.chosen(context)) }
    var every by remember { mutableIntStateOf(DreamSettings.everyMinutes(context)) }
    val pick = stringResource(R.string.settings_hint_row)

    /** A scene's pill, or all of them by turns' ([scene] null). */
    @Composable
    fun ScenePill(scene: Scene?, modifier: Modifier) {
        val known = state
        val label = scene?.let { stringResource(it.label()) } ?: stringResource(R.string.dream_turns)
        val help = scene?.let { note(it, known) } ?: stringResource(R.string.dream_note_turns, every)
        // Tus fotos only once Fotos has photos: chosen without, the screensaver would show Cielo Vesper
        val photosMissing = scene == Scene.PHOTOS && (known == null || known.photos == 0)
        OptionChip(label, chosen == scene, onClick = {
            if (photosMissing) {
                bar.say(help.ifEmpty { context.getString(R.string.dream_note_photos_none) })
                return@OptionChip
            }
            chosen = scene
            DreamSettings.setChosen(context, scene)
        }, modifier = modifier
            .then(if (chosen == scene) Modifier.focusRequester(first) else Modifier)
            .helps(help, pick))
    }

    PaneList {
        PaneSection(stringResource(R.string.dream_choose),
            chosen?.let { stringResource(it.label()) } ?: stringResource(R.string.dream_turns), first = true, grid = true)
        PaneGrid(DreamSettings.CHOICES, SCENE_COLUMNS) { _, scene -> ScenePill(scene, Modifier.weight(1f)) }
        // All of them by turns across the grid's foot, so Down reaches it from any of its columns
        ScenePill(null, Modifier.fillMaxWidth().padding(top = SettingsSheet.GRID_GAP.dp - 3.dp))
        Spacer(Modifier.height(SettingsSheet.GRID_GAP.dp))
        ValueSetting(stringResource(R.string.dream_try), null, null, chevron = true, onClick = onPreview)
        PaneSection(stringResource(R.string.dream_how))
        var playing by remember { mutableStateOf(DreamSettings.playingFirst(context)) }
        SwitchSetting(stringResource(R.string.dream_playing_first), playing, null) {
            playing = !playing
            DreamSettings.setPlayingFirst(context, playing)
        }
        if (chosen == null) {
            ChoiceSetting(stringResource(R.string.dream_every), everyOptions, every, stringResource(R.string.dream_every_sub)) {
                every = it
                DreamSettings.setEveryMinutes(context, it)
            }
        }
        var sound by remember { mutableStateOf(DreamSettings.sound(context)) }
        SwitchSetting(stringResource(R.string.dream_sound), sound, null) {
            sound = !sound
            DreamSettings.setSound(context, sound)
        }
        var night by remember { mutableStateOf(DreamSettings.nightFrom(context)) }
        ChoiceSetting(stringResource(R.string.dream_night), nightOptions, night, stringResource(R.string.dream_night_sub)) {
            night = it
            DreamSettings.setNightFrom(context, it)
        }
        var room by remember { mutableIntStateOf(DreamSettings.capMb(context)) }
        ChoiceSetting(stringResource(R.string.dream_room), roomOptions, room,
            helpOf(stringResource(R.string.dream_room_sub), stringResource(R.string.dream_room_note))) {
            room = it
            DreamSettings.setCapMb(context, it)
        }
        ValueSetting(stringResource(R.string.dream_sleep), stringResource(R.string.dream_sleep_value), null)
    }
}

/** The scenes' grid: three to a line, so the longest name keeps whole in its pill. */
private const val SCENE_COLUMNS = 3

/** What a scene's row says beside its mark: what it shows, or what the device has of it. */
@Composable
private fun note(scene: Scene, state: SceneState?): String = when (scene) {
    Scene.SKY -> stringResource(R.string.dream_note_sky)
    Scene.LIBRARY -> stringResource(R.string.dream_note_library)
    // They play at once from their addresses, and are kept on the device as they come
    Scene.AERIAL -> stringResource(R.string.dream_note_aerial)
    Scene.NATURE -> stringResource(R.string.dream_note_nature)
    Scene.FIRE -> stringResource(R.string.dream_note_fire)
    Scene.PHOTOS -> when {
        state == null -> ""
        !state.access -> stringResource(R.string.dream_note_photos_access)
        state.photos == 0 -> stringResource(R.string.dream_note_photos_none)
        else -> pluralStringResource(R.plurals.dream_note_photos, state.photos, state.photos)
    }
    Scene.MOSAIC -> stringResource(R.string.dream_note_mosaic)
    Scene.ART -> if (state == null || state.paintings == 0) stringResource(R.string.dream_note_art_none)
        else pluralStringResource(R.plurals.dream_note_art, state.paintings, state.paintings)
    Scene.AGENDA -> stringResource(R.string.dream_note_agenda)
    Scene.NOW_PLAYING -> stringResource(R.string.dream_note_playing)
}

/**
 * Ver ahora: the screensaver over Ajustes as it shows when the TV rests, its scenes and their moves, until any key, which
 * goes nowhere else (as Android's screensaver).
 */
@Composable
fun DreamPreview(onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier
        .fillMaxSize()
        .focusRequester(focus)
        .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown) onClose()
            true
        }
        .focusable()) {
        DreamStage()
    }
}
