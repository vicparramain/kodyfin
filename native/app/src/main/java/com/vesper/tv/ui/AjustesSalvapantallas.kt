package com.vesper.tv.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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
import com.vesper.tv.ui.look.Motion
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import com.vesper.tv.ui.look.focusLift
import com.vesper.tv.ui.look.glass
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
 * Ajustes › Salvapantallas: the one scene the screensaver shows (the household's wish of 10 December 2026: "un menú
 * donde elegir el que queremos, no que todos salgan en loop"; Cielo Vesper until chosen), or all of them by turns, as
 * before; Tus fotos once Fotos has photos. Ver ahora under them, the screensaver over Ajustes until a key. Then how:
 * Sonando ahora while music plays, how often the scenes change by turns, the scenes' sound (off until chosen), the
 * darker night version, the room the videos take, and the rule that lets the TV sleep. As Reproducción's: [first]
 * takes the focus as the section is entered; Left from a row, and Back, go to [section].
 */
@Composable
fun DreamPanel(first: FocusRequester, section: FocusRequester, onFocusIn: (Boolean) -> Unit, onAsk: (Asking) -> Unit,
               onPreview: () -> Unit) {
    val context = LocalContext.current
    val styles = LocalStyles.current
    // Read as Ajustes opened ([prefetchDream]), and again as the section shows
    val state by produceState(DreamKept.state) { value = withContext(Dispatchers.IO) { readState(context) }.also { DreamKept.state = it } }

    fun edge(top: Boolean = false, bottom: Boolean = false) = Modifier.focusProperties {
        left = section
        if (top) up = FocusRequester.Cancel
        if (bottom) down = FocusRequester.Cancel
    }

    val everyOptions = DreamPace.CHOICES.map { it to stringResource(R.string.dream_every_value, it) }
    val nightOptions = (NightHours.CHOICES.map<Int, Int?> { it } + listOf(null)).map { hour ->
        hour to (hour?.let { stringResource(R.string.dream_night_value, "%02d:00".format(Locale.ROOT, it)) }
            ?: stringResource(R.string.dream_night_never))
    }
    val roomOptions = DreamSettings.CAPS.map { it to stringResource(R.string.dream_room_value, it / 1024) }

    var chosen by remember { mutableStateOf(DreamSettings.chosen(context)) }
    var every by remember { mutableIntStateOf(DreamSettings.everyMinutes(context)) }

    // Under the section's note (two lines), to the screen's foot less 40 px; scrolling under the focus beyond it
    Column(Modifier
        .offset(640.dp, 226.dp)
        .width(1160.dp)
        .height(814.dp)
        .onFocusChanged { onFocusIn(it.hasFocus) }
        .focusGroup()
        .verticalScroll(rememberScrollState())
        .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(stringResource(R.string.dream_choose).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp))
        DreamSettings.CHOICES.forEachIndexed { index, scene ->
            val known = state
            // Tus fotos only once Fotos has photos: chosen without, the screensaver would show Cielo Vesper
            val photosMissing = scene == Scene.PHOTOS && (known == null || known.photos == 0)
            SceneRow(stringResource(scene.label()), note(scene, known), chosen == scene,
                (if (index == 0) Modifier.focusRequester(first) else Modifier).then(edge(top = index == 0))) {
                if (photosMissing) return@SceneRow
                chosen = scene
                DreamSettings.setChosen(context, scene)
            }
        }
        SceneRow(stringResource(R.string.dream_turns), stringResource(R.string.dream_note_turns, every), chosen == null, edge()) {
            chosen = null
            DreamSettings.setChosen(context, null)
        }
        LinkRow(stringResource(R.string.dream_try), edge(), onClick = onPreview)
        BasicText(stringResource(R.string.dream_how).uppercase(), style = styles.eyebrow,
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp))
        var playing by remember { mutableStateOf(DreamSettings.playingFirst(context)) }
        SwitchRow(stringResource(R.string.dream_playing_first), playing, edge()) {
            playing = !playing
            DreamSettings.setPlayingFirst(context, playing)
        }
        if (chosen == null) {
            ChoiceRow(stringResource(R.string.dream_every), stringResource(R.string.dream_every_sub), null, everyOptions, every,
                edge(), onAsk) {
                every = it
                DreamSettings.setEveryMinutes(context, it)
            }
        }
        var sound by remember { mutableStateOf(DreamSettings.sound(context)) }
        SwitchRow(stringResource(R.string.dream_sound), sound, edge()) {
            sound = !sound
            DreamSettings.setSound(context, sound)
        }
        var night by remember { mutableStateOf(DreamSettings.nightFrom(context)) }
        ChoiceRow(stringResource(R.string.dream_night), stringResource(R.string.dream_night_sub), null, nightOptions, night, edge(),
            onAsk) {
            night = it
            DreamSettings.setNightFrom(context, it)
        }
        var room by remember { mutableIntStateOf(DreamSettings.capMb(context)) }
        ChoiceRow(stringResource(R.string.dream_room), stringResource(R.string.dream_room_sub), stringResource(R.string.dream_room_note),
            roomOptions, room, edge(), onAsk) {
            room = it
            DreamSettings.setCapMb(context, it)
        }
        ValueRow(stringResource(R.string.dream_sleep), stringResource(R.string.dream_sleep_value), edge(bottom = true))
    }
}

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

/** A scene's row (docs/redesign: .srow glass): its name, what it shows, and the check of the one chosen. */
@Composable
private fun SceneRow(label: String, note: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val styles = LocalStyles.current
    var focused by remember { mutableStateOf(false) }
    val lift = focusLift(focused)
    Row(modifier
        .fillMaxWidth()
        .height(64.dp)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + Motion.zoom(.03f) * p
            scaleY = 1f + Motion.zoom(.03f) * p
        }
        .drawBehind {
            val radius = 20.dp.toPx()
            if (lift.value < .99f) glass(look, radius)
            if (lift.value > .01f) drawRoundRect(look.fill.copy(alpha = lift.value), cornerRadius = CornerRadius(radius))
        }
        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = styles.settingsRow.copy(color = lerp(look.text, look.ink, lift.value)), maxLines = 1,
            modifier = Modifier.weight(1f))
        Spacer(Modifier.width(18.dp))
        BasicText(note, style = styles.settingsValue.copy(color = lerp(look.meta, look.ink.copy(alpha = .7f), lift.value)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(18.dp))
        // The chosen one's check, its place kept on the others so the notes line up
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            if (chosen) Image(rememberVectorPainter(Icons.check), contentDescription = null,
                colorFilter = ColorFilter.tint(lerp(look.accent, look.ink, lift.value)), modifier = Modifier.size(24.dp))
        }
    }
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
