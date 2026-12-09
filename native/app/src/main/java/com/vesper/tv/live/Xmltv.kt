package com.vesper.tv.live

import com.vesper.tv.jellyfin.PlotText
import java.io.Reader
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * An XMLTV guide read as a stream (TDTChannels' TV.xml.gz, dobleM's guiatv.xml.gz, Samsung TV Plus's mirror): a
 * window of text at a time, never the whole file in memory (dobleM's is about 95 MB of XML), keeping only the wanted
 * channels' programmes that overlap a time window. Android's XML parsers are no use on the computer's tests, and the
 * guides are plain enough: programmes one after another, each with its title, sub-title, desc, category and icon.
 */
object Xmltv {
    /** A plot is cut here, at a word, with an ellipsis: the hero shows two lines, the guide's top three. */
    const val MAX_PLOT = 280
    private const val CHUNK = 64 * 1024
    private const val OPEN = "<programme"
    private const val CLOSE = "</programme>"

    /**
     * The programmes of the [wanted] channels (the guide's id to the channel's key) that overlap [from] to [to]
     * (seconds), by channel key, each list in the guide's order. With [stopEarly], reading ends once every wanted
     * channel's block has gone by (dobleM lists each channel's week in one block): a guide that lists a channel in
     * pieces must not be read so. [art] keeps the programmes' pictures (Samsung's own; never Movistar's, which the
     * other two carry). [onChunk] hears each window read (the keeper lowers its thread's priority, or gives up).
     */
    fun read(reader: Reader, wanted: Map<String, String>, from: Long, to: Long, stopEarly: Boolean = false,
             art: Boolean = false, onChunk: () -> Unit = {}): Map<String, List<Programme>> {
        val out = LinkedHashMap<String, MutableList<Programme>>()
        val buffer = StringBuilder()
        val chunk = CharArray(CHUNK)
        val passed = HashSet<String>()
        var last: String? = null
        reading@ while (true) {
            val count = reader.read(chunk)
            if (count < 0) break
            buffer.append(chunk, 0, count)
            onChunk()
            var at = 0
            while (true) {
                val open = buffer.indexOf(OPEN, at)
                if (open < 0) {
                    // A tag cut by the window's end stays for the next window
                    at = maxOf(at, buffer.length - OPEN.length)
                    break
                }
                val tagEnd = buffer.indexOf(">", open)
                if (tagEnd < 0) {
                    at = open
                    break
                }
                val next = buffer[open + OPEN.length]
                if (!next.isWhitespace() && next != '>' && next != '/') {
                    // <programmes...>, not a programme
                    at = open + OPEN.length
                    continue
                }
                val head = buffer.substring(open + OPEN.length, tagEnd)
                if (head.endsWith("/")) {
                    at = tagEnd + 1
                    continue
                }
                val close = buffer.indexOf(CLOSE, tagEnd)
                if (close < 0) {
                    at = open
                    break
                }
                at = close + CLOSE.length
                val channel = attribute(head, "channel") ?: continue
                if (last != null && channel != last && last in wanted) passed.add(last)
                last = channel
                if (stopEarly && passed.size == wanted.size && wanted.keys.all { it in passed }) break@reading
                val key = wanted[channel] ?: continue
                val start = time(attribute(head, "start")) ?: continue
                val stop = time(attribute(head, "stop")) ?: continue
                if (stop <= start || stop <= from || start >= to) continue
                programme(buffer.substring(tagEnd + 1, close), start, stop, art)?.let { out.getOrPut(key) { mutableListOf() }.add(it) }
            }
            buffer.delete(0, at)
        }
        return out
    }

    /** A programme's text: its title (else none), the sub-title where it is one, the plot made plain, the genre. */
    private fun programme(inner: String, start: Long, stop: Long, art: Boolean): Programme? {
        val title = pick(elements(inner, "title"))?.let(::clean)?.takeIf { it.isNotEmpty() } ?: return null
        // dobleM's sub-title is a line of facts ("Entretenimiento | 2024 | TP | ★6.0/10"), not an episode's name
        val subtitle = pick(elements(inner, "sub-title"))?.let(::clean)
            ?.takeIf { it.isNotEmpty() && '|' !in it && !title.contains(it, ignoreCase = true) }
        val plot = pick(elements(inner, "desc"))?.let(::plot)
        val genre = elements(inner, "category").firstNotNullOfOrNull { Genres.of(clean(it.second)) }
        val picture = if (art) attribute(firstTag(inner, "icon") ?: "", "src")?.takeIf { it.startsWith("https://") } else null
        return Programme(start, stop, title, subtitle, plot, genre, picture)
    }

    /** Of an element given in several languages, the Spanish one, else one with no language, else the first. */
    private fun pick(found: List<Pair<String?, String>>): String? =
        (found.firstOrNull { it.first == "es" } ?: found.firstOrNull { it.first == null } ?: found.firstOrNull())?.second

    /** Each [tag] element's language and raw text, in order. */
    private fun elements(inner: String, tag: String): List<Pair<String?, String>> {
        val found = ArrayList<Pair<String?, String>>(2)
        val open = "<$tag"
        val close = "</$tag>"
        var at = 0
        while (true) {
            val start = inner.indexOf(open, at)
            if (start < 0) break
            val after = inner.getOrNull(start + open.length)
            if (after == null || (!after.isWhitespace() && after != '>' && after != '/')) {
                at = start + open.length
                continue
            }
            val tagEnd = inner.indexOf('>', start)
            if (tagEnd < 0) break
            val head = inner.substring(start + open.length, tagEnd)
            if (head.endsWith("/")) {
                at = tagEnd + 1
                continue
            }
            val end = inner.indexOf(close, tagEnd)
            if (end < 0) break
            found.add(attribute(head, "lang") to inner.substring(tagEnd + 1, end))
            at = end + close.length
        }
        return found
    }

    /** The attributes of the first [tag] element (an empty one, as icon's). */
    private fun firstTag(inner: String, tag: String): String? {
        val start = inner.indexOf("<$tag")
        if (start < 0) return null
        val end = inner.indexOf('>', start)
        return if (end < 0) null else inner.substring(start + tag.length + 1, end)
    }

    /** An attribute's value in a tag's attributes, in double or single quotes, its entities read. */
    fun attribute(head: String, name: String): String? {
        var at = 0
        while (true) {
            val found = head.indexOf(name, at)
            if (found < 0) return null
            val before = head.getOrNull(found - 1)
            var index = found + name.length
            while (index < head.length && head[index].isWhitespace()) index++
            if ((before == null || before.isWhitespace()) && head.getOrNull(index) == '=') {
                index++
                while (index < head.length && head[index].isWhitespace()) index++
                val quote = head.getOrNull(index)
                if (quote == '"' || quote == '\'') {
                    val end = head.indexOf(quote, index + 1)
                    if (end > index) return entities(head.substring(index + 1, end))
                }
                return null
            }
            at = found + name.length
        }
    }

    /** "20261208064900 +0100" (XMLTV's time, its offset optional: UTC without one) in seconds since the epoch. */
    fun time(text: String?): Long? {
        val value = text?.trim() ?: return null
        if (value.length < 14 || !value.substring(0, 14).all { it.isDigit() }) return null
        return runCatching {
            val local = LocalDateTime.of(value.substring(0, 4).toInt(), value.substring(4, 6).toInt(), value.substring(6, 8).toInt(),
                value.substring(8, 10).toInt(), value.substring(10, 12).toInt(), value.substring(12, 14).toInt())
            val zone = value.substring(14).trim()
            val offset = if (zone.length == 5 && (zone[0] == '+' || zone[0] == '-') && zone.substring(1).all { it.isDigit() }) {
                val minutes = zone.substring(1, 3).toInt() * 60 + zone.substring(3, 5).toInt()
                ZoneOffset.ofTotalSeconds((if (zone[0] == '-') -minutes else minutes) * 60)
            } else ZoneOffset.UTC
            local.toEpochSecond(offset)
        }.getOrNull()
    }

    /** An element's text made plain: CDATA unwrapped, entities read, Kodi's markup gone, spaces single. */
    fun clean(raw: String): String = plain(raw).replace(SPACES, " ").trim()

    /**
     * A desc made a plot: dobleM's bullets ("· ") gone, and its lines of credits and facts ("· País: España",
     * "· Reparto: ...") left out; the rest one paragraph, cut at [MAX_PLOT] at a word.
     */
    fun plot(raw: String): String? {
        // PlotText: the library channels' plots are Jellyfin's and TMDb's, some with Markdown's emphasis marks
        val lines = PlotText.plain(plain(raw)).split('\n').map { it.trim().trimStart('·', '•', '-').trim() }.filter { it.isNotEmpty() }
        val text = lines.filterNot { line -> FACTS.matches(Genres.fold(line.substringBefore(':', "")).trim()) && ':' in line }
            .joinToString(" ").replace(SPACES, " ").trim()
        if (text.isEmpty()) return null
        if (text.length <= MAX_PLOT) return text
        val cut = text.substring(0, MAX_PLOT)
        val word = cut.lastIndexOf(' ')
        return (if (word > MAX_PLOT / 2) cut.substring(0, word) else cut).trimEnd(',', ';', ':', ' ', '.') + "…"
    }

    /** The labels of dobleM's lines of facts, folded (Genres.fold): never a plot's. */
    private val FACTS = Regex("pais|productora|produccion|reparto|direccion|director(es)?|presenta(dor|dora|dores)?|guion|" +
        "musica|ano|duracion|genero|temporada|episodio|calificacion|edad|idioma|subtitulos|valoracion|interpretes|creador(es)?")

    private val SPACES = Regex("""[ \t\r ]+""")
    /** Kodi's markup in dobleM's texts: [COLOR teal]…[/COLOR], [B], [I] and the like; [CR] is a new line. */
    private val MARKUP = Regex("""\[/?(?:COLOR[^\]]*|B|I|UPPERCASE|LOWERCASE|CAPITALIZE|LIGHT|TABS[^\]]*)\]""", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("""\[CR\]""", RegexOption.IGNORE_CASE)

    private fun plain(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("<![CDATA[") && text.endsWith("]]>")) text = text.substring(9, text.length - 3)
        text = entities(text)
        if ('[' in text) text = text.replace(BREAK, "\n").replace(MARKUP, "")
        return text
    }

    /** XML's entities: the five named ones and numeric ones, decimal or hexadecimal. */
    fun entities(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val c = text[at]
            if (c != '&') {
                out.append(c)
                at++
                continue
            }
            val end = text.indexOf(';', at)
            if (end < 0 || end - at > 10) {
                out.append(c)
                at++
                continue
            }
            val name = text.substring(at + 1, end)
            val decoded: String? = when {
                name == "amp" -> "&"
                name == "lt" -> "<"
                name == "gt" -> ">"
                name == "quot" -> "\""
                name == "apos" -> "'"
                name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let { codePoint(it) }
                name.startsWith("#") -> name.substring(1).toIntOrNull()?.let { codePoint(it) }
                else -> null
            }
            if (decoded == null) {
                out.append(c)
                at++
            } else {
                out.append(decoded)
                at = end + 1
            }
        }
        return out.toString()
    }

    private fun codePoint(value: Int): String? = if (Character.isValidCodePoint(value)) String(Character.toChars(value)) else null
}
