package com.vesper.tv.music

import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToInt

/** A feed that holds no podcast Vesper can read (not RSS, broken before its first episode). */
class FeedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * A podcast's feed (RSS 2.0 with Apple's itunes: tags, as every podcast's is) read as it streams in: the channel's name,
 * author, words and picture, and each episode with an HTTPS sound of audio (an episode by plain http, or a video, is left
 * out: Vesper sends no plain http outside the home network). A feed may be large (two of Spain's top ones held 600
 * episodes in 2 MB on 9 December 2026, their notes in HTML): it is read once, at most [MOST_BYTES] of it and the text
 * of each element cut short, and the newest [MOST_EPISODES] kept. Nothing it names is fetched while it is read: no DTD,
 * no external entity.
 */
object PodcastFeeds {
    const val MOST_BYTES = 16L * 1024 * 1024
    const val MOST_EPISODES = 300
    /** Items read at most, whatever they hold: a feed of thousands stops there. */
    const val MOST_ITEMS = 5000
    /** What an episode's or a podcast's words keep, as plain text. */
    const val SUMMARY_CHARS = 1600
    /** What an element's text keeps as it is read (its HTML included). */
    private const val TEXT_CHARS = 24 * 1024

    fun parse(input: InputStream): PodcastFeed {
        val handler = Handler()
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
        }
        // Each where the parser knows it (Android's Expat knows few, and fetches nothing anyway)
        listOf("http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities",
            "http://apache.org/xml/features/nonvalidating/load-external-dtd").forEach { runCatching { factory.setFeature(it, false) } }
        runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        val reader = factory.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.entityResolver = EntityResolver { _, _ -> InputSource(StringReader("")) }
        try {
            reader.parse(InputSource(Capped(input, MOST_BYTES)))
        } catch (_: Enough) {
            // As many items as Vesper reads: the rest stays unread
        } catch (e: SAXException) {
            // Cut short or broken after its first episodes: what was read stands
            if (handler.episodes.isEmpty()) throw FeedException("not a podcast feed", e)
        } catch (e: IOException) {
            if (handler.episodes.isEmpty()) throw e
        }
        if (!handler.sawChannel) throw FeedException("not a podcast feed")
        return handler.feed()
    }

    /** Thrown by the handler once it has read [MOST_ITEMS] items. */
    private class Enough : SAXException("enough")

    /** Where an element's name comes from: RSS itself, Apple's itunes:, content:, Dublin Core, or another. */
    private enum class Space { RSS, ITUNES, CONTENT, DC, OTHER }

    /** The text an element holds that Vesper reads, by where it is. */
    private enum class Field { TITLE, ITUNES_TITLE, GUID, DATE, DC_DATE, DURATION, DESCRIPTION, SUMMARY, CONTENT, AUTHOR, IMAGE_URL }

    private class ItemParts {
        val text = HashMap<Field, String>()
        var cover: String? = null
        var audio: String? = null
        var type: String? = null
        var enclosureSeen = false
    }

    private class Handler : DefaultHandler() {
        val episodes = ArrayList<Episode>()
        var sawChannel = false
        private val channel = HashMap<Field, String>()
        private var channelCover: String? = null
        private var inChannel = false
        private var inImage = false
        private var item: ItemParts? = null
        private var depth = 0
        private var capture: StringBuilder? = null
        private var captureField: Field? = null
        private var captureDepth = -1
        private var items = 0

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            depth++
            // Inside a text Vesper reads (a description's HTML as elements): its words go on into it, a space between
            capture?.let {
                it.append(' ')
                return
            }
            val space = space(uri, qName)
            val name = local(localName, qName)
            val current = item
            when {
                space == Space.RSS && name == "channel" -> {
                    inChannel = true
                    sawChannel = true
                }
                space == Space.RSS && name == "item" && inChannel -> item = ItemParts()
                space == Space.RSS && name == "image" && inChannel && current == null -> inImage = true
                space == Space.ITUNES && name == "image" -> {
                    val href = https(attributes.getValue("href"))
                    if (current != null) current.cover = current.cover ?: href
                    else if (inChannel) channelCover = channelCover ?: href
                }
                space == Space.RSS && name == "enclosure" && current != null -> enclosure(current, attributes)
                else -> field(space, name, current != null)?.let { field ->
                    capture = StringBuilder()
                    captureField = field
                    captureDepth = depth
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            val text = capture ?: return
            val room = TEXT_CHARS - text.length
            if (room > 0) text.append(ch, start, minOf(length, room))
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val text = capture
            if (text != null) {
                if (depth != captureDepth) text.append(' ')
                if (depth == captureDepth) {
                    val field = captureField
                    capture = null
                    captureField = null
                    captureDepth = -1
                    if (field != null) keep(field, text.toString())
                }
                depth--
                return
            }
            val space = space(uri, qName)
            val name = local(localName, qName)
            when {
                space == Space.RSS && name == "item" && item != null -> endItem()
                space == Space.RSS && name == "image" && inImage -> inImage = false
                space == Space.RSS && name == "channel" -> inChannel = false
            }
            depth--
        }

        /** Which text this element holds for Vesper, where it is: the channel's, its picture's, an item's; null for none. */
        private fun field(space: Space, name: String, inItem: Boolean): Field? = when {
            !inChannel -> null
            inImage -> if (space == Space.RSS && name == "url") Field.IMAGE_URL else null
            space == Space.RSS -> when (name) {
                "title" -> Field.TITLE
                "description" -> Field.DESCRIPTION
                "guid" -> if (inItem) Field.GUID else null
                "pubDate" -> if (inItem) Field.DATE else null
                else -> null
            }
            space == Space.ITUNES -> when (name) {
                "title" -> if (inItem) Field.ITUNES_TITLE else null
                "duration" -> if (inItem) Field.DURATION else null
                "summary" -> Field.SUMMARY
                "author" -> if (inItem) null else Field.AUTHOR
                else -> null
            }
            space == Space.CONTENT && name == "encoded" -> Field.CONTENT
            space == Space.DC && name == "date" && inItem -> Field.DC_DATE
            else -> null
        }

        private fun keep(field: Field, text: String) {
            val target = item?.text ?: channel
            // The first of each: a second title (a feed's own mistake) does not replace it
            if (field !in target && text.isNotBlank()) target[field] = text
        }

        /** An item's first enclosure, kept where its sound is audio by HTTPS. */
        private fun enclosure(item: ItemParts, attributes: Attributes) {
            if (item.enclosureSeen) return
            item.enclosureSeen = true
            val url = attributes.getValue("url")?.trim() ?: return
            val type = attributes.getValue("type")?.trim()?.takeIf { it.isNotEmpty() }
            if (!url.startsWith("https://", ignoreCase = true) || !audio(url, type)) return
            item.audio = url
            item.type = type
        }

        private fun endItem() {
            val parts = item ?: return
            item = null
            if (++items > MOST_ITEMS) throw Enough()
            val audio = parts.audio ?: return
            val title = (parts.text[Field.TITLE] ?: parts.text[Field.ITUNES_TITLE])?.let(PlainText::line)?.takeIf { it.isNotEmpty() }
                ?: return
            val id = parts.text[Field.GUID]?.trim()?.takeIf { it.isNotEmpty() && it.length <= 400 } ?: audio
            val published = FeedDates.parse(parts.text[Field.DATE]).takeIf { it > 0 } ?: FeedDates.parse(parts.text[Field.DC_DATE])
            val words = listOf(Field.DESCRIPTION, Field.CONTENT, Field.SUMMARY).firstNotNullOfOrNull { parts.text[it] }
            episodes += Episode(id, title, published, FeedDurations.seconds(parts.text[Field.DURATION]),
                PlainText.of(words.orEmpty(), SUMMARY_CHARS), parts.cover, audio, parts.type)
        }

        fun feed(): PodcastFeed {
            val cover = channelCover ?: https(channel[Field.IMAGE_URL])
            // Newest first; those with no date after them, in the feed's order; each id once (the newest of a repeated one)
            val ordered = episodes.withIndex()
                .sortedWith(compareByDescending<IndexedValue<Episode>> { it.value.published }.thenBy { it.index })
                .map { it.value }
                .distinctBy { it.id }
                .take(MOST_EPISODES)
                .map { if (it.cover != null && it.cover == cover) it.copy(cover = null) else it }
            val words = channel[Field.DESCRIPTION] ?: channel[Field.SUMMARY]
            return PodcastFeed(channel[Field.TITLE]?.let(PlainText::line)?.takeIf { it.isNotEmpty() },
                channel[Field.AUTHOR]?.let(PlainText::line)?.takeIf { it.isNotEmpty() },
                PlainText.of(words.orEmpty(), SUMMARY_CHARS), cover, ordered)
        }

        private fun space(uri: String?, qName: String?): Space {
            if (!uri.isNullOrEmpty()) {
                val lower = uri.lowercase()
                return when {
                    "itunes.com/dtds/podcast-1.0.dtd" in lower -> Space.ITUNES
                    "purl.org/rss/1.0/modules/content" in lower -> Space.CONTENT
                    "purl.org/dc/elements/1.1" in lower -> Space.DC
                    else -> Space.OTHER
                }
            }
            // A parser that gave no namespace: the usual prefixes
            return when (qName?.substringBefore(':', "")?.lowercase()) {
                "" -> Space.RSS
                "itunes" -> Space.ITUNES
                "content" -> Space.CONTENT
                "dc" -> Space.DC
                else -> Space.OTHER
            }
        }

        private fun local(localName: String?, qName: String?): String =
            localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':').orEmpty()
    }

    /** Whether an enclosure is sound: an audio type, or none (or a generic one) on an address of an audio file. */
    internal fun audio(url: String, type: String?): Boolean {
        val kind = type?.lowercase().orEmpty()
        if (kind.startsWith("audio/")) return true
        if (kind.isNotEmpty() && kind != "application/octet-stream" && kind != "binary/octet-stream") return false
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        return AUDIO_FILES.any { path.endsWith(it) }
    }

    private val AUDIO_FILES = listOf(".mp3", ".m4a", ".aac", ".ogg", ".oga", ".opus", ".wav", ".flac")

    /** At most [left] bytes of [input], then its end. */
    private class Capped(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int {
            if (left <= 0) return -1
            val byte = super.read()
            if (byte >= 0) left--
            return byte
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val read = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (read > 0) left -= read
            return read
        }

        override fun skip(n: Long): Long {
            val skipped = super.skip(minOf(n, left))
            if (skipped > 0) left -= skipped
            return skipped
        }
    }
}

/**
 * A feed's dates: RFC 822's as RSS writes them ("Sat, 05 Dec 2026 12:45:00 +0100", the weekday optional and never
 * checked, seconds optional, a zone by offset or by name, Spanish month names too), else ISO 8601's
 * ("2026-12-09T01:35:16+01:00"), which some feeds use. 0 for anything else.
 */
internal object FeedDates {
    fun parse(text: String?): Long {
        val t = text?.replace(SPACES, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        return rfc822(t) ?: iso(t) ?: 0L
    }

    private fun rfc822(t: String): Long? {
        val m = RFC.find(t) ?: return null
        val (day, monthName, yearText, hour, minute, second, zone) = m.destructured
        val month = MONTHS[monthName.lowercase().take(3)] ?: return null
        val year = when (yearText.length) {
            4 -> yearText.toInt()
            2 -> yearText.toInt().let { if (it < 70) 2000 + it else 1900 + it }
            else -> return null
        }
        val offset = offsetOf(zone) ?: return null
        return at(year, month, day.toInt(), hour.ifEmpty { "0" }.toInt(), minute.ifEmpty { "0" }.toInt(),
            second.ifEmpty { "0" }.toInt(), offset)
    }

    private fun iso(t: String): Long? {
        val m = ISO.matchEntire(t) ?: return null
        val (year, month, day, hour, minute, second, zone) = m.destructured
        val offset = if (zone.isEmpty()) 0 else offsetOf(zone) ?: return null
        return at(year.toInt(), month.toInt(), day.toInt(), hour.ifEmpty { "0" }.toInt(), minute.ifEmpty { "0" }.toInt(),
            second.ifEmpty { "0" }.toInt(), offset)
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, offset: Int): Long? = runCatching {
        LocalDateTime.of(year, month, day, hour, minute, minOf(second, 59)).toEpochSecond(ZoneOffset.ofTotalSeconds(offset)) * 1000L
    }.getOrNull()

    /** A zone's offset in seconds: "+0100", "-05:00", "GMT", "EST"...; none is UTC; null for one unknown. */
    private fun offsetOf(zone: String): Int? {
        if (zone.isEmpty()) return 0
        val numeric = OFFSET.matchEntire(zone)
        if (numeric != null) {
            val (sign, hours, minutes) = numeric.destructured
            val total = hours.toInt() * 3600 + minutes.ifEmpty { "0" }.toInt() * 60
            if (hours.toInt() > 18) return null
            return if (sign == "-") -total else total
        }
        return ZONES[zone.lowercase()]?.let { it * 3600 } ?: 0
    }

    private val SPACES = Regex("\\s+")
    private val RFC = Regex("^(?:[A-Za-zÀ-ÿ]{2,12}\\.?,?\\s*)?(\\d{1,2})\\s+([A-Za-zÀ-ÿ]{3,12})\\.?,?\\s+(\\d{2,4})" +
        "(?:,?\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?(?:\\s*([A-Za-z]{1,5}|[+-]\\d{2}:?\\d{2}))?")
    private val ISO = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[Tt ](\\d{1,2}):(\\d{2})(?::(\\d{2})(?:[.,]\\d+)?)?)?\\s*" +
        "([Zz]|[+-]\\d{2}(?::?\\d{2})?)?")
    private val OFFSET = Regex("([+-])(\\d{2}):?(\\d{2})?")
    private val MONTHS = mapOf("jan" to 1, "ene" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "abr" to 4, "may" to 5,
        "jun" to 6, "jul" to 7, "aug" to 8, "ago" to 8, "sep" to 9, "set" to 9, "oct" to 10, "nov" to 11, "dec" to 12, "dic" to 12)
    private val ZONES = mapOf("gmt" to 0, "ut" to 0, "utc" to 0, "z" to 0, "wet" to 0, "west" to 1, "bst" to 1, "cet" to 1,
        "cest" to 2, "est" to -5, "edt" to -4, "cst" to -6, "cdt" to -5, "mst" to -7, "mdt" to -6, "pst" to -8, "pdt" to -7)
}

/**
 * An episode's length as itunes:duration gives it: seconds ("3195", "3195.5"), "mm:ss" or "hh:mm:ss". Null for none,
 * for nought ("00:00:00", which some feeds write for an unknown length), for more than a day, or for anything else.
 */
internal object FeedDurations {
    private const val MOST = 24 * 3600

    fun seconds(text: String?): Int? {
        val t = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = t.split(':')
        if (parts.size > 3) return null
        var total = 0.0
        for (part in parts) {
            val value = part.trim().replace(',', '.').toDoubleOrNull() ?: return null
            if (value < 0 || value.isNaN() || value.isInfinite()) return null
            total = total * 60 + value
            if (total > MOST) return null
        }
        return total.roundToInt().takeIf { it in 1..MOST }
    }
}

/**
 * A feed's words as plain text: its HTML's tags out (a paragraph, a line break or an item each ends a line), its
 * entities read, spaces made single, at most [of]'s most characters (cut at a word, with an ellipsis).
 */
internal object PlainText {
    fun of(text: String, most: Int): String {
        if (text.isBlank()) return ""
        var t = text.replace(HIDDEN, " ").replace(COMMENTS, " ")
        t = t.replace(BREAKS, "\n").replace(BLOCKS, "\n").replace(TAGS, "")
        t = entities(t)
        val lines = t.replace('\r', '\n').split('\n')
            .map { it.replace(SPACE_CHARS, " ").replace(SPACES, " ").trim() }
            .filter { it.isNotEmpty() }
        return cut(lines.joinToString("\n"), most)
    }

    /** One line: its breaks as spaces. */
    fun line(text: String): String = of(text, 600).replace('\n', ' ')

    private fun cut(text: String, most: Int): String {
        if (text.length <= most) return text
        val room = text.substring(0, most - 1)
        val end = room.lastIndexOfAny(charArrayOf(' ', '\n')).takeIf { it > most / 2 } ?: room.length
        return room.substring(0, end).trimEnd(',', ';', ':', ' ', '\n', '-') + "…"
    }

    private fun entities(text: String): String = ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        val code = when {
            name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)
            name.startsWith("#") -> name.substring(1).toIntOrNull()
            else -> NAMED[name]
        }
        if (code == null || code <= 0 || code > 0x10FFFF || code in 0xD800..0xDFFF) match.value
        else String(Character.toChars(code))
    }

    private val HIDDEN = Regex("<(script|style)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val COMMENTS = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val BREAKS = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLOCKS = Regex("</?(?:p|div|li|ul|ol|h[1-6]|blockquote|tr|table|section|article)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("<[A-Za-z/!][^>]*>")
    private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,15});")
    private val SPACE_CHARS = Regex("[\\t\\u00A0\\u2007\\u202F\\u200B]")
    private val SPACES = Regex(" {2,}")
    private val NAMED = mapOf(
        "amp" to '&'.code, "lt" to '<'.code, "gt" to '>'.code, "quot" to '"'.code, "apos" to '\''.code, "nbsp" to 0xA0,
        "hellip" to 0x2026, "mdash" to 0x2014, "ndash" to 0x2013, "lsquo" to 0x2018, "rsquo" to 0x2019, "ldquo" to 0x201C,
        "rdquo" to 0x201D, "laquo" to 0xAB, "raquo" to 0xBB, "iexcl" to 0xA1, "iquest" to 0xBF, "copy" to 0xA9, "reg" to 0xAE,
        "trade" to 0x2122, "euro" to 0x20AC, "middot" to 0xB7, "bull" to 0x2022, "deg" to 0xB0, "ordm" to 0xBA, "ordf" to 0xAA,
        "aacute" to 0xE1, "eacute" to 0xE9, "iacute" to 0xED, "oacute" to 0xF3, "uacute" to 0xFA, "ntilde" to 0xF1,
        "uuml" to 0xFC, "ccedil" to 0xE7, "agrave" to 0xE0, "egrave" to 0xE8, "ograve" to 0xF2,
        "Aacute" to 0xC1, "Eacute" to 0xC9, "Iacute" to 0xCD, "Oacute" to 0xD3, "Uacute" to 0xDA, "Ntilde" to 0xD1,
        "Uuml" to 0xDC, "Ccedil" to 0xC7,
    )
}
