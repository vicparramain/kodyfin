package com.vesper.tv.games

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/**
 * Juegos' pictures (Kodyfin's kodyfin.gamecovers): each game's title screen, a shot of it playing and its box
 * from libretro's thumbnails, the pictures RetroArch shows, one repository per system (github.com/libretro-thumbnails),
 * each picture named after the game as the No-Intro and Redump lists name it, with libretro's substitutions.
 * thumbnails.libretro.com answered 404 to every picture on 2 December 2026, so they come from the repositories
 * themselves (raw.githubusercontent.com, HEAD as the ref, as some repositories' branch is main) and their listings
 * from GitHub's API, which needs no key (60 requests an hour: four a system, once a month).
 *
 * Matching, careful: the picture named as the game's own dump (the database's name its fingerprint found), else its
 * file's (the No-Intro name most sets carry), else one whose title is the game's, the version closest to the game's
 * own tags (its regions; no beta or demo unless it is one), then Spain's or Europe's, the USA's, Japan's. Nothing
 * that is not that title: no picture rather than a wrong game's.
 *
 * What leaves the TV: a system's name (its repository's listing) and the names of the household's games' pictures.
 */
object Covers {
    const val API = "https://api.github.com/repos/libretro-thumbnails/%s/git/trees/%s"
    const val RAW = "https://raw.githubusercontent.com/libretro-thumbnails/%s/HEAD/%s/%s.png"
    val KINDS = mapOf("box" to "Named_Boxarts", "snap" to "Named_Snaps", "title" to "Named_Titles")
    const val LISTING_DAYS = 30
    /** A game with no picture is looked for again after this. */
    const val RETRY_DAYS = 14

    private val UNSAFE = Regex("""[&*/:`<>?\\|]""")
    private val REGIONS = mapOf("spain" to listOf("spain"), "es" to listOf("spain"), "s" to listOf("spain"),
        "europe" to listOf("europe"), "e" to listOf("europe"), "eu" to listOf("europe"), "usa" to listOf("usa"),
        "us" to listOf("usa"), "u" to listOf("usa"), "japan" to listOf("japan"), "j" to listOf("japan"), "jp" to listOf("japan"),
        "world" to listOf("world"), "w" to listOf("world"), "germany" to listOf("germany"), "g" to listOf("germany"),
        "france" to listOf("france"), "f" to listOf("france"), "italy" to listOf("italy"), "i" to listOf("italy"),
        "korea" to listOf("korea"), "k" to listOf("korea"), "brazil" to listOf("brazil"), "b" to listOf("brazil"),
        "china" to listOf("china"), "c" to listOf("china"), "australia" to listOf("australia"), "a" to listOf("australia"),
        "asia" to listOf("asia"), "canada" to listOf("canada"), "netherlands" to listOf("netherlands"), "nl" to listOf("netherlands"),
        "sweden" to listOf("sweden"), "sw" to listOf("sweden"), "taiwan" to listOf("taiwan"), "russia" to listOf("russia"),
        "hong kong" to listOf("hong kong"), "scandinavia" to listOf("scandinavia"), "portugal" to listOf("portugal"),
        "ue" to listOf("usa", "europe"), "ju" to listOf("japan", "usa"), "jue" to listOf("japan", "usa", "europe"))
    private val FLAWS = setOf("beta", "proto", "prototype", "demo", "sample", "pirate", "hack", "bootleg", "kiosk", "program", "test")
    private val LANGUAGES = mapOf("es" to 0, "en" to 1)

    /** GitHub's name of a libretro system's repository ("Sega - Mega Drive - Genesis" is Sega_-_Mega_Drive_-_Genesis). */
    fun repoName(system: String) = system.replace(' ', '_')

    /** A name as libretro writes it in a picture's file name. */
    fun pictureName(text: String) = UNSAFE.replace(text, "_")

    fun pictureUrl(repo: String, kind: String, name: String): String =
        RAW.format(repoName(repo), KINDS.getValue(kind), URLEncoder.encode(name, "UTF-8").replace("+", "%20"))

    /** A name's title, compared loosely: tags, articles moved and punctuation aside (µ as u). */
    fun fold(name: String) = Systems.fold(Names.clean(name.replace("µ", "u").replace("μ", "u")))

    private fun tokens(name: String) = Names.tags(name).flatMap { tag -> tag.lowercase().split(',').map { it.trim() } }
        .filter { it.isNotEmpty() }

    fun regionsOf(name: String): Set<String> = tokens(name).flatMap { REGIONS[it].orEmpty() }.toSet()

    fun flawsOf(name: String): Set<String> = tokens(name).map { it.split(' ').first() }.filter { it in FLAWS }.toSet()

    fun languageRank(name: String): Int {
        val ranks = tokens(name).flatMap { it.split('+') }.map { it.trim() }.filter { Regex("^[a-z]{2}$").matches(it) }
            .map { LANGUAGES[it] ?: 2 }
        return ranks.minOrNull() ?: 1
    }

    /** The pictures of one kind a repository has: their names, and by each name's folded title. */
    class Listing(names: Collection<String>) {
        val names: Set<String> = names.toSet()
        val byTitle: Map<String, List<String>> = this.names.groupBy { fold(it) }

        fun lines(): String = names.sorted().joinToString("") { it + "\n" }

        companion object {
            fun fromLines(lines: List<String>) = Listing(lines.filter { it.isNotEmpty() })
        }
    }

    /**
     * The picture of a game among a listing's: its own name ([stem], the dump's or the file's), else the version of
     * its title (the stem's or [title]'s) closest to its tags; null when the listing has no picture of that title.
     */
    fun best(listing: Listing, stem: String, title: String = ""): String? {
        val exact = pictureName(stem)
        if (exact in listing.names) return exact
        val keys = listOf(fold(stem), if (title.isNotEmpty()) fold(title) else "").filter { it.isNotEmpty() }.toSet()
        // Sorted backwards (sortedDescending: SortedSet.reversed() is Java 21's, Android 15's)
        val found = keys.flatMap { listing.byTitle[it].orEmpty() }.distinct().sortedDescending()
        if (found.isEmpty()) return null
        val ours = regionsOf(stem)
        val flaws = flawsOf(stem)
        // Sorted backwards first: among equals, the latest build or date
        return found.minWithOrNull(compareBy<String>(
            { name ->
                val theirs = regionsOf(name)
                if (ours.isNotEmpty() && theirs.isNotEmpty() && "world" !in theirs && (ours intersect theirs).isEmpty()) 1 else 0
            },
            { (flawsOf(it) - flaws).size },
            { Names.preference(it).region },
            { languageRank(it) },
            { Names.preference(it) },
        ))
    }

    /** The picture names (without .png) of one folder's tree, as GitHub's API gives it. */
    fun treeNames(json: JSONObject): List<String> {
        val tree = json.optJSONArray("tree") ?: JSONArray()
        return (0 until tree.length()).mapNotNull { index ->
            val entry = tree.optJSONObject(index) ?: return@mapNotNull null
            val path = entry.optString("path")
            if (entry.optString("type") == "blob" && path.lowercase().endsWith(".png") && '/' !in path) path.dropLast(4) else null
        }
    }

    /** The tree id of one folder (Named_Boxarts...) in a repository's top tree, or null. */
    fun folderTree(json: JSONObject, folder: String): String? {
        val tree = json.optJSONArray("tree") ?: return null
        for (index in 0 until tree.length()) {
            val entry = tree.optJSONObject(index) ?: continue
            if (entry.optString("path") == folder && entry.optString("type") == "tree") return entry.optString("sha")
        }
        return null
    }

    /**
     * A picture that is a link in its repository (a version standing for another) comes as the link's text: the
     * name of its target, one step away; null when the body is no such text.
     */
    fun linkTarget(body: ByteArray): String? {
        if (body.size > 1024) return null
        val text = String(body, Charsets.UTF_8).trim()
        if (!text.lowercase().endsWith(".png") || '\n' in text) return null
        return text.substringAfterLast('/').dropLast(4)
    }

    fun isPng(body: ByteArray) = body.size > 8 && body[0] == 0x89.toByte() && body[1] == 'P'.code.toByte() &&
        body[2] == 'N'.code.toByte() && body[3] == 'G'.code.toByte()

    /** Where a game's pictures are kept: covers/<system>/<game>.card.png and .hero.png, under Vesper's files. */
    fun files(folder: File, key: String): Pair<File, File> {
        val system = key.substringBefore(':')
        val slug = Saves.slug(key.substringAfter(':'))
        val base = File(File(folder, system), slug)
        return File(base.path + ".card.png") to File(base.path + ".hero.png")
    }

    /** What is known of each game's pictures (covers.json): {key: {"card", "hero", "at", "by", "v"}}. */
    fun readState(folder: File): MutableMap<String, JSONObject> = runCatching {
        val json = JSONObject(File(folder, "covers.json").readText())
        json.keys().asSequence().associateWith { json.getJSONObject(it) }.toMutableMap()
    }.getOrDefault(HashMap())

    fun writeState(folder: File, state: Map<String, JSONObject>) {
        folder.mkdirs()
        val json = JSONObject()
        state.forEach { (key, entry) -> json.put(key, entry) }
        val part = File(folder, "covers.json.part")
        part.writeText(json.toString())
        val target = File(folder, "covers.json")
        if (!part.renameTo(target)) {
            target.delete()
            part.renameTo(target)
        }
    }

    /** Whether a game's pictures are to be looked for: never looked, in vain [RETRY_DAYS] ago, or before its dump had a name. */
    fun due(entry: JSONObject?, now: Long, name: String): Boolean {
        if (entry == null) return true
        if (entry.optBoolean("card") || entry.optBoolean("hero")) return false
        if (name.isNotEmpty() && entry.optString("by") != name) return true
        return now - entry.optLong("at") > RETRY_DAYS * 86_400_000L
    }

    /** Whether an entry says a game has a picture whose file is no longer kept ([card], [hero]: [files]'). */
    fun lost(entry: JSONObject?, card: File, hero: File): Boolean =
        entry != null && ((entry.optBoolean("card") && !card.isFile) || (entry.optBoolean("hero") && !hero.isFile))

    /**
     * How many times a small picture of pixel art grows, by whole pixels, so its width reaches at least [minWidth]
     * and stays under [maxWidth] where it can: the screen's scaling then keeps it crisp. 1 for a large one.
     */
    fun growth(width: Int, height: Int, minWidth: Int, maxWidth: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var factor = 1
        while (width * (factor + 1) <= maxWidth && width * factor < minWidth) factor++
        return factor
    }
}
