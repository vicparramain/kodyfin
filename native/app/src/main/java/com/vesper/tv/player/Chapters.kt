package com.vesper.tv.player

import com.vesper.tv.jellyfin.Server
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.UUID

/**
 * Capítulos (the household, 9 December 2026: «Los "capítulos" mientras se reproduce una peli no aparecen, aunque sí están
 * marcados en la barra de reproducción»): the chapters Jellyfin read in the file as the panel lists them, the one playing,
 * and a chapter's own name. Most of the friend's films only number theirs ("Chapter 04", "Scene 4", "Capítulo 04": 324 of
 * the 372 names in the 40 of its 120 newest films that have chapters, 9 December 2026, counts only), and those are
 * «Capítulo 4», by their place in the list. None of its chapters has a picture (Jellyfin makes them only where its
 * library asks it to).
 */
internal object Chapters {
    /**
     * A chapter as Capítulos lists it: its place from 1 ([number]: «Capítulo 4» for one with no name of its own), where it
     * starts, its own name (null for one that only numbers itself) and its picture's address, where Jellyfin made one.
     */
    data class Row(val number: Int, val startMs: Long, val name: String?, val picture: String?)

    /** Fewer chapters than this are no choice: no Capítulos. */
    const val FEWEST = 2

    /**
     * Two marks this near are one chapter (a file's mark doubled), a chapter that starts this near the end leads nowhere,
     * and playback this short of a chapter's start is in it (where a seek to its start lands a little before).
     */
    const val NEAR_MS = 1_000L

    /**
     * The chapters to list for a file [durationMs] long (0 while unknown): by start, from 0, one row for a doubled mark
     * (with the name of its own and the picture either has), none past the end; nothing for fewer than [FEWEST].
     */
    fun rows(chapters: List<Chapter>, durationMs: Long): List<Row> {
        val kept = mutableListOf<Chapter>()
        for (chapter in chapters.sortedBy { it.startMs }) {
            val start = chapter.startMs.coerceAtLeast(0L)
            if (durationMs > 0L && start >= durationMs - NEAR_MS) continue
            val last = kept.lastOrNull()
            if (last != null && start - last.startMs < NEAR_MS) {
                val name = last.name.takeIf { ownName(it) != null } ?: chapter.name.takeIf { ownName(it) != null } ?: last.name
                kept[kept.lastIndex] = last.copy(name = name, picture = last.picture ?: chapter.picture)
                continue
            }
            kept += chapter.copy(startMs = start)
        }
        if (kept.size < FEWEST) return emptyList()
        return kept.mapIndexed { index, chapter -> Row(index + 1, chapter.startMs, ownName(chapter.name), chapter.picture) }
    }

    /** Which of [rows] plays at [positionMs]: the last one begun, [NEAR_MS] early; -1 before the first. */
    fun current(rows: List<Row>, positionMs: Long): Int {
        var found = -1
        for ((index, row) in rows.withIndex()) {
            if (row.startMs > positionMs + NEAR_MS) break
            found = index
        }
        return found
    }

    /** The own name of the chapter at [positionMs] (the seek bar's): null in one that only numbers itself, or before the first. */
    fun nameAt(rows: List<Row>, positionMs: Long): String? = rows.getOrNull(current(rows, positionMs))?.name

    /**
     * A chapter's name of its own, as the file writes it: none for one that only numbers it ("Chapter 04", "Capítulo 4",
     * "Scene 12", "Part 3", "04") or tells its time ("00:21:00.000"), nor for an empty one. A name read in the wrong
     * encoding is mended first ("CapÃ­tulo 04", UTF-8 read as Latin-1: 13 of the friend's names).
     */
    fun ownName(raw: String?): String? {
        val name = mended(raw?.trim().orEmpty()).trim()
        if (name.isEmpty() || NUMBERED.matches(name) || TIMECODE.matches(name)) return null
        return name
    }

    /** A number, alone or after a word for a chapter, a scene or a part in the languages files are written in. */
    private val NUMBERED = Regex("(?:(?:chapter|chapitre|cap[ií]tulo|capitolo|kapitel|hoofdstuk|chap|cap|ch|scene|sc[eè]ne|" +
        "escena|part|parte|partie|teil)\\s*\\.?\\s*(?:n[oº°]\\.?\\s*)?#?\\s*)?\\d{1,3}", RegexOption.IGNORE_CASE)

    /** A time, as some files name their chapters by where they start: "21:00", "00:21:00.000". */
    private val TIMECODE = Regex("\\d{1,2}(?::\\d{2}){1,3}(?:[.,]\\d+)?")

    private val WINDOWS_1252: Charset? = runCatching { Charset.forName("windows-1252") }.getOrNull()

    /**
     * [text] as it was written where it is UTF-8 read as Latin-1 or Windows-1252 ("CapÃ­tulo" is "Capítulo"); else as it
     * is. Latin-1 text read back as UTF-8 almost never decodes (an accent is one byte there, never a sequence UTF-8 takes).
     */
    fun mended(text: String): String {
        if (text.all { it.code < 0x80 }) return text
        for (charset in listOfNotNull(Charsets.ISO_8859_1, WINDOWS_1252)) {
            val bytes = try {
                charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text))
            } catch (_: CharacterCodingException) {
                continue
            }
            val decoded = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(bytes).toString()
            } catch (_: CharacterCodingException) {
                continue
            }
            if (decoded != text) return decoded
        }
        return text
    }
}

/**
 * The chapters of [item] as Jellyfin lists them, by start, each with its picture where Jellyfin made one: [picture] makes
 * its address from the chapter's place in Jellyfin's list, by which Jellyfin numbers the pictures, and the picture's tag.
 */
internal fun chaptersOf(item: BaseItemDto, picture: (index: Int, tag: String) -> String): List<Chapter> =
    item.chapters.orEmpty().mapIndexed { index, chapter ->
        Chapter(chapter.startPositionTicks / 10_000L, chapter.name, chapter.imageTag?.takeIf { it.isNotEmpty() }?.let { picture(index, it) })
    }.sortedBy { it.startMs }

/** A chapter's picture ([chaptersOf]), cut by Jellyfin to fill Capítulos' plate ([Server.CHAPTER_W] by [Server.CHAPTER_H]). */
internal fun chapterPicture(api: ApiClient, itemId: UUID, index: Int, tag: String): String =
    api.imageApi.getItemImageByIndexUrl(itemId = itemId, imageType = ImageType.CHAPTER, imageIndex = index, tag = tag,
        fillWidth = Server.CHAPTER_W, fillHeight = Server.CHAPTER_H, quality = 90)
