package com.vesper.tv.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.ui.look.ChoiceValue
import com.vesper.tv.ui.look.RowChevron
import com.vesper.tv.ui.look.RowValue
import com.vesper.tv.ui.look.SettingRow
import com.vesper.tv.ui.look.SettingsSheet
import com.vesper.tv.ui.look.Toggle
import com.vesper.tv.ui.look.helps

/**
 * Ajustes' rows as Vesper Home's (SettingsActivity: rowBase, switchRow, choice, action): a row's name and at its right
 * what it holds; what it is for goes to the bar at the pane's foot while it has the focus ([help]), with the keys it takes.
 */

/** A row with a switch at its right ([Toggle]), flipped with OK. */
@Composable
internal fun SwitchSetting(label: String, on: Boolean, help: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    SettingRow(label, onClick, modifier.helps(help, stringResource(R.string.settings_hint_switch))) { Toggle(on) }
}

/**
 * A row whose value Left and Right change in place, round its [options] ("‹  Valor  ›" with the focus); OK steps on as
 * Right does. Back, not Left, goes back to the sections (Vesper Home's choices).
 */
@Composable
internal fun <T> ChoiceSetting(label: String, options: List<Pair<T, String>>, value: T, help: String?, modifier: Modifier = Modifier,
                               onPick: (T) -> Unit) {
    val at = options.indexOfFirst { it.first == value }.coerceAtLeast(0)
    fun step(by: Int) {
        if (options.size > 1) onPick(options[(at + by).mod(options.size)].first)
    }
    SettingRow(label, onClick = { step(1) }, modifier = modifier
        .helps(help, stringResource(R.string.settings_hint_choice))
        .onPreviewKeyEvent { event ->
            val by = when (event.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> return@onPreviewKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) step(by)
            true
        }) { p -> ChoiceValue(options[at].second, p, Modifier.widthIn(max = SettingsSheet.VALUE_MAX.dp)) }
}

/**
 * A row with a value at its right ([value], none when null or empty), and a chevron when OK opens another page
 * ([chevron]). [onClick] null: OK does nothing here, and the hint says only where Left goes. [hint] another key's word.
 */
@Composable
internal fun ValueSetting(label: String, value: String?, help: String?, modifier: Modifier = Modifier, chevron: Boolean = false,
                          hint: String? = null, onClick: (() -> Unit)? = null) {
    val keys = hint ?: stringResource(if (onClick != null) R.string.settings_hint_row else R.string.settings_hint_info)
    SettingRow(label, onClick ?: {}, modifier.helps(help, keys)) { p ->
        if (!value.isNullOrEmpty()) RowValue(value, p)
        if (chevron) RowChevron(p)
    }
}

/** A row's help: what it decides, then how it does it ("El idioma que suena al empezar un título. Original es…"). */
internal fun helpOf(vararg parts: String?): String? =
    parts.filterNot { it.isNullOrBlank() }.joinToString(" ") { part -> part!!.trim().let { if (it.last() in ".!?…»") it else "$it." } }
        .ifEmpty { null }
