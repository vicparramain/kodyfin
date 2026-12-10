package com.vesper.tv.phone

import java.net.URI

/**
 * What the phone pastes in Escribir, read (Kodyfin's kodyfin.share, simpler): a YouTube link names its video, which the
 * TV can play; any other text, a post's pasted from Instagram or TikTok included, gives the words Buscar looks for, its
 * links, mentions and emoji left out and its hashtags read as words ("#DuneParteDos": "Dune Parte Dos"). Pure, tested.
 */
object PhoneLinks {
    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    /** An id's characters at the start of a path's part or a parameter: what follows them (a quote, a bracket) is not the id. */
    private val ID_START = Regex("^[A-Za-z0-9_-]+")
    /** A link, up to a space or what a text puts around one (brackets, quotes): YouTube's addresses hold none of them. */
    private val LINK = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"'«»()\[\]{}]+""")
    private val MENTION = Regex("""(?<![\p{L}\p{N}])@[\p{L}\p{N}._]+""")
    private val HASHTAG = Regex("""#([\p{L}\p{N}_]+)""")
    private val CAMEL = Regex("""(?<=\p{Ll})(?=\p{Lu})|(?<=\p{L})(?=\p{N})|(?<=\p{N})(?=\p{L})""")
    private val SYMBOLS = Regex("""[\p{So}\p{Sk}\p{Cs}\p{Co}\p{Cn}\u200D\uFE0E\uFE0F]""")
    private val YOUTUBE_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
        "youtube-nocookie.com", "www.youtube-nocookie.com")

    fun isVideoId(id: String): Boolean = VIDEO_ID.matches(id)

    /** The first YouTube video a text links to (a watch page, youtu.be, Shorts, a live, an embed), or null. */
    fun videoIn(text: String): String? = LINK.findAll(text).firstNotNullOfOrNull { videoOf(it.value) }

    /** The video of one YouTube address, or null for any other. */
    fun videoOf(link: String): String? {
        val address = link.trimEnd('.', ',', ')', ']', '!', '?', '»', '"', '\'')
        val uri = runCatching { URI(if (address.startsWith("http", ignoreCase = true)) address else "https://$address") }
            .getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()
        val id = when {
            host == "youtu.be" -> path.removePrefix("/")
            host in YOUTUBE_HOSTS -> when {
                path == "/watch" -> PhoneServer.form(uri.rawQuery.orEmpty())["v"]
                path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/") || path.startsWith("/v/") ->
                    path.split('/').getOrNull(2)
                else -> null
            }
            else -> null
        }
        return id?.let { ID_START.find(it)?.value }?.takeIf(::isVideoId)
    }

    /** The words of a text to look for: no links, mentions or emoji, hashtags as words, one line, [longest] characters at most. */
    fun words(text: String, longest: Int = PhoneServer.LONGEST_WORDS): String {
        val plain = text.replace(LINK, " ").replace(MENTION, " ")
            .replace(HASHTAG) { match -> " " + match.groupValues[1].replace('_', ' ').split(CAMEL).joinToString(" ") + " " }
            .replace(SYMBOLS, " ")
        val line = PhoneServer.clean(plain).trim(' ', '-', '·', '|', ':', ',', '.')
        if (line.length <= longest) return line
        val cut = line.take(longest)
        return cut.substringBeforeLast(' ', cut).trim()
    }
}
