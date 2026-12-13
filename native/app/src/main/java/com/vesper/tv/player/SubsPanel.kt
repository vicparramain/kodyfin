package com.vesper.tv.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import com.vesper.tv.subs.SubsError
import com.vesper.tv.subs.SubsPhase
import com.vesper.tv.subs.SubsRow
import com.vesper.tv.subs.SubsWhy
import com.vesper.tv.subs.SubtitleSearch
import com.vesper.tv.ui.look.Icons
import com.vesper.tv.ui.look.PlayerStyles
import kotlinx.coroutines.android.awaitFrame
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Buscar subtítulos in the panel's place (Audio y subtítulos' row; no board draws it, so it takes the Temporizador's page:
 * its title, a line of what it does, its rows). OpenSubtitles' files in Spanish and then English, each language under its
 * heading (PanelGroup), the files on the device first, then the most downloaded; each row the release's name and under it
 * how many downloaded it and what it is: for the deaf, only the parts in another language, machine-translated, translated
 * with AI, or on the TV already. OK downloads one and puts it on (its row ticked, «En pantalla»), and the page stays, so
 * another can be tried; Back goes back to the list, where it is among the subtitles. The video waits paused meanwhile.
 */
@Composable
internal fun SubtitleSearchPage(playback: Playback) {
    val search = playback.openSubs
    val locale = LocalConfiguration.current.locales[0]
    val words = trackWords()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { search.search() }
    PanelColumn {
        BasicText(stringResource(R.string.opensubs_title), style = PlayerStyles.panelTitle,
            modifier = Modifier.padding(start = VideoSheet.INSET.dp, bottom = 8.dp))
        BasicText(subsNote(search, locale), style = PlayerStyles.panelNote,
            modifier = Modifier.padding(start = VideoSheet.INSET.dp, end = VideoSheet.INSET.dp, bottom = 14.dp))
        val alone = Modifier.focusRequester(first).focusProperties {
            up = FocusRequester.Cancel
            down = FocusRequester.Cancel
        }
        when (search.phase) {
            SubsPhase.IDLE, SubsPhase.SEARCHING -> PanelGroup(null) {
                PanelRow(stringResource(R.string.opensubs_searching), null, false, onClick = {}, modifier = alone)
            }
            SubsPhase.NONE -> PanelGroup(null) {
                PanelRow(stringResource(R.string.opensubs_none), stringResource(R.string.opensubs_none_note), false, onClick = {},
                    modifier = alone)
            }
            SubsPhase.FAILED -> PanelGroup(null) {
                PanelRow(stringResource(R.string.opensubs_again), null, false, onClick = { search.search(again = true) },
                    modifier = alone, icon = Icons.restart)
            }
            SubsPhase.FOUND -> {
                val rows = search.rows
                // A search that failed shows the files on the device alone, and Buscar otra vez after them
                val again = search.problem != null && search.problem?.why != SubsWhy.QUOTA
                val last = rows.lastOrNull()
                val byLanguage = rows.groupBy { it.result.language }
                var firstGroup = true
                for (language in SubtitleSearch.LANGUAGES) {
                    val group = byLanguage[language] ?: continue
                    PanelGroup(TrackRules.languageName(language, locale, words), first = firstGroup) {
                        group.forEach { row ->
                            val top = row === rows.first()
                            PanelRow(row.result.release.ifEmpty { stringResource(R.string.opensubs_no_release) }, rowNote(row, search, locale),
                                row.result.fileId == search.onScreen, onClick = { search.pick(row) },
                                modifier = (if (top) Modifier.focusRequester(first).focusProperties { up = FocusRequester.Cancel } else Modifier)
                                    .then(if (row === last && !again) Modifier.focusProperties { down = FocusRequester.Cancel } else Modifier))
                        }
                    }
                    firstGroup = false
                }
                if (again) PanelGroup(null) {
                    PanelRow(stringResource(R.string.opensubs_again), null, false, onClick = { search.search(again = true) },
                        modifier = Modifier.padding(top = 18.dp).focusProperties { down = FocusRequester.Cancel }, icon = Icons.restart)
                }
            }
        }
    }
    // On the first row of what shows: the wait, then the list as it comes
    LaunchedEffect(search.phase) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
}

/** The line under the page's title: why the last step failed, what is left of the day's downloads, or what the page does. */
@Composable
private fun subsNote(search: SubtitleSearch, locale: Locale): String {
    search.problem?.let { return subsWhy(it, locale) }
    search.remaining?.takeIf { it >= 0 }?.let { return pluralStringResource(R.plurals.opensubs_left, it, it) }
    return stringResource(R.string.opensubs_note)
}

/** Why OpenSubtitles did not give a list or a file, in the household's words. */
@Composable
private fun subsWhy(error: SubsError, locale: Locale): String = when (error.why) {
    SubsWhy.NETWORK -> stringResource(R.string.opensubs_why_network)
    SubsWhy.KEY -> stringResource(R.string.opensubs_why_key)
    SubsWhy.ACCOUNT -> stringResource(R.string.opensubs_why_account)
    SubsWhy.QUOTA -> error.resetUtc?.let { reset ->
        stringResource(R.string.opensubs_why_quota_until,
            DateTimeFormatter.ofPattern("HH:mm", locale).withZone(ZoneId.systemDefault()).format(reset))
    } ?: stringResource(R.string.opensubs_why_quota)
    SubsWhy.BUSY -> stringResource(R.string.opensubs_why_busy)
    SubsWhy.NOT_SENT -> stringResource(R.string.opensubs_why_dry_run)
    SubsWhy.FILE -> stringResource(R.string.opensubs_why_file)
    SubsWhy.NO_IDS -> stringResource(R.string.opensubs_why_ids)
    SubsWhy.REFUSED -> stringResource(R.string.opensubs_why_refused)
}

/** A file's line: what it is doing, or on the TV, how many downloaded it, and what it is; null when nothing says. */
@Composable
private fun rowNote(row: SubsRow, search: SubtitleSearch, locale: Locale): String? {
    val result = row.result
    if (search.fetching == result.fileId) return stringResource(R.string.opensubs_fetching)
    val parts = ArrayList<String>()
    when {
        result.fileId == search.onScreen -> parts += stringResource(R.string.opensubs_on_screen)
        row.kept -> parts += stringResource(R.string.opensubs_kept)
    }
    if (result.downloads > 0) {
        val count = result.downloads.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        parts += pluralStringResource(R.plurals.opensubs_downloads, count, NumberFormat.getIntegerInstance(locale).format(result.downloads))
    }
    if (result.hearingImpaired) parts += stringResource(R.string.opensubs_impaired)
    if (result.foreignPartsOnly) parts += stringResource(R.string.opensubs_foreign)
    if (result.machineTranslated) parts += stringResource(R.string.opensubs_machine)
    if (result.aiTranslated) parts += stringResource(R.string.opensubs_ai)
    return parts.joinToString(" · ").ifEmpty { null }
}
