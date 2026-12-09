package com.vesper.tv.shots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vesper.tv.VesperApp
import com.vesper.tv.sonos.Eq
import com.vesper.tv.sonos.Presence
import com.vesper.tv.sonos.Refusal
import com.vesper.tv.sonos.SoundbarState

/**
 * The soundbar's states as Ajustes › Sonido and the player draw them: none looked for yet (a fresh install, Inicio's
 * first 20 s), none on the network, a search under way, one found (Modo noche on, Modo noche automático on), and one that
 * stopped answering as a flip of Modo noche went. Stood in (Soundbar.standIn): no speaker is ever asked anything.
 */
internal enum class SoundbarCase { UNKNOWN, NONE, LOOKING, FOUND, REFUSED }

/** The soundbar of [case], set as the screen is first composed (before Ajustes or the player draw it). */
@Composable
internal fun SoundbarStandIn(case: SoundbarCase) {
    val context = LocalContext.current
    remember {
        VesperApp.of(context).soundbar.standIn(when (case) {
            SoundbarCase.UNKNOWN -> SoundbarState()
            SoundbarCase.NONE -> SoundbarState(presence = Presence.NONE, nightAuto = true)
            SoundbarCase.LOOKING -> SoundbarState(presence = Presence.NONE, looking = true, nightAuto = true)
            SoundbarCase.FOUND -> FOUND
            SoundbarCase.REFUSED -> FOUND.copy(answers = false, night = false, refused = Refusal(Eq.NIGHT, dryRun = false))
        })
    }
}

/** A soundbar found and answering: the board's model, Modo noche on, Mejora de diálogos off, Modo noche automático on. */
private val FOUND = SoundbarState(presence = Presence.FOUND, answers = true, model = "Sonos Arc", night = true, speech = false,
    nightAuto = true)
