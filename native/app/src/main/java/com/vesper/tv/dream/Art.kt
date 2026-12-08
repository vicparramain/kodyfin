package com.vesper.tv.dream

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** A painting the screensaver may show: its museum, title, artist and year, and its picture's address. */
data class Painting(
    /** "aic-16568", "met-436535": unique across museums. */
    val id: String,
    val museum: String,
    val title: String,
    val artist: String?,
    val year: String?,
    val image: String,
    val page: String,
)

/**
 * Cuadros de museos' sources (pure: ArtTest): open-access collections whose public-domain works' pictures are CC0 and
 * whose APIs need no key, the Art Institute of Chicago's (IIIF pictures at 1686 wide) and the Met's (its v1.1 search, the
 * full picture). Landscapes and calm works alone: a work must be a painting of a calm subject (landscapes, the sea, gardens,
 * flowers, rivers...) and nothing in its subjects, tags or title may be disturbing (war, death, violence, religion's
 * sufferings, monsters, nudes, hunting...). A title, an artist and a year show under each.
 */
object Art {
    const val AIC = "Art Institute of Chicago"
    const val MET = "The Metropolitan Museum of Art"
    const val AIC_IIIF = "https://www.artic.edu/iiif/2"
    /** The Met's pictures heavier than this are passed over (its originals run from 1 to 30 MB). */
    const val MET_MOST_BYTES = 9_000_000L

    /** At least one of these among a work's subjects or tags. */
    /** At least one word starting so among a work's subjects, tags or title. */
    private val CALM = listOf("landscape", "seascape", "coastal", "sea", "ocean", "beach", "river", "lake", "water", "garden",
        "flower", "tree", "forest", "mountain", "cloud", "sky", "countryside", "field", "harbor", "harbour", "boats", "winter",
        "snow", "spring", "summer", "autumn", "meadow", "pond", "lilies", "night", "cityscape", "townscape", "village")

    /** None of these words (one ending in * is every word it starts: "battle*" is battles too, "war" is not "warm"). */
    private val DISTURBING = listOf("war", "wars", "warfare", "warrior*", "battle*", "death", "dead", "dying", "skull*", "blood*",
        "violen*", "weapon*", "murder*", "kill*", "corpse*", "execution*", "martyr*", "crucifi*", "lamentation", "entombment",
        "pietà", "pieta", "deposition", "hell", "demon*", "devil*", "monster*", "sacrific*", "ritual*", "tortur*", "massacre*",
        "plague*", "disaster*", "shipwreck*", "wreck*", "fire", "fires", "burning", "storm*", "nude*", "naked", "hunt*", "game",
        "slaughter*", "funeral*", "mourn*", "grief", "judith", "holofernes", "salome", "sebastian", "suicide*", "drown*",
        "snake*", "serpent*", "behead*", "attack*", "fight*", "combat*", "soldier*", "army", "armies", "cannon*")

    private val WORDS = Regex("[\\p{L}]+")

    /** Whether a work's [subjects] (and its [title]) say it is calm. */
    fun calm(subjects: List<String>, title: String): Boolean {
        val words = WORDS.findAll((subjects + title).joinToString(" ").lowercase()).map { it.value }.toList()
        if (words.none { word -> CALM.any { word.startsWith(it) } }) return false
        return DISTURBING.none { entry ->
            if (entry.endsWith('*')) words.any { it.startsWith(entry.dropLast(1)) } else entry in words
        }
    }

    /** The Art Institute's search: public-domain paintings of landscapes and the like, a page of 100. */
    fun aicSearch(page: Int): String {
        val params = JSONObject()
            .put("query", JSONObject().put("bool", JSONObject().put("must", JSONArray()
                .put(JSONObject().put("term", JSONObject().put("is_public_domain", true)))
                .put(JSONObject().put("term", JSONObject().put("classification_titles.keyword", "painting")))
                .put(JSONObject().put("terms", JSONObject().put("subject_titles.keyword",
                    JSONArray(listOf("landscapes", "seascapes", "gardens", "flowers", "coastal scenes", "rivers", "trees", "water"))))))))
            .put("fields", JSONArray(listOf("id", "title", "artist_title", "date_display", "image_id", "subject_titles",
                "term_titles", "is_public_domain", "thumbnail")))
            .put("limit", 100).put("page", page.coerceAtLeast(1))
        return "https://api.artic.edu/api/v1/artworks/search?params=" + URLEncoder.encode(params.toString(), "UTF-8")
    }

    /** The paintings of an Art Institute search's answer that are public domain, have a picture, are wide enough and calm. */
    fun fromAic(body: String): List<Painting> {
        val json = JSONObject(body)
        val iiif = json.optJSONObject("config")?.optString("iiif_url")?.takeIf { it.startsWith("https://") } ?: AIC_IIIF
        val data = json.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { index ->
            val work = data.optJSONObject(index) ?: return@mapNotNull null
            if (!work.optBoolean("is_public_domain")) return@mapNotNull null
            val image = work.optString("image_id").takeIf { it.isNotEmpty() && it != "null" } ?: return@mapNotNull null
            val title = work.optString("title").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val subjects = strings(work.optJSONArray("subject_titles")) + strings(work.optJSONArray("term_titles"))
            if (!calm(subjects, title)) return@mapNotNull null
            // Wide works fill a TV best: none much taller than wide
            val thumb = work.optJSONObject("thumbnail")
            val w = thumb?.optInt("width") ?: 0
            val h = thumb?.optInt("height") ?: 0
            if (w > 0 && h > 0 && h > w * 1.25) return@mapNotNull null
            val id = work.optLong("id")
            Painting("aic-$id", AIC, title, work.optString("artist_title").takeIf { it.isNotEmpty() && it != "null" },
                work.optString("date_display").takeIf { it.isNotEmpty() && it != "null" },
                "$iiif/$image/full/1686,/0/default.jpg", "https://www.artic.edu/artworks/$id")
        }
    }

    /** The Met's search (v1.1, its first since the old one retired in October 2026): public-domain European landscapes. */
    fun metSearch(offset: Int): String =
        "https://collectionapi.metmuseum.org/public/collection/v1.1/search?q=landscape&hasImages=true&isPublicDomain=true" +
            "&departmentId=11&limit=40&offset=${offset.coerceAtLeast(0)}"

    fun metObject(id: Long) = "https://collectionapi.metmuseum.org/public/collection/v1/objects/$id"

    /** A Met search's object ids. */
    fun metIds(body: String): List<Long> {
        val ids = JSONObject(body).optJSONArray("objectIDs") ?: return emptyList()
        return (0 until ids.length()).map { ids.optLong(it) }.filter { it > 0 }
    }

    /** A Met object when it is a public-domain painting of a calm subject with a picture. */
    fun fromMet(body: String): Painting? {
        val work = JSONObject(body)
        if (!work.optBoolean("isPublicDomain")) return null
        if (!work.optString("classification").equals("Paintings", ignoreCase = true)) return null
        val image = work.optString("primaryImage").takeIf { it.startsWith("https://") } ?: return null
        val title = work.optString("title").trim().takeIf { it.isNotEmpty() } ?: return null
        val tags = work.optJSONArray("tags")?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("term") } }.orEmpty()
        if (!calm(tags, title)) return null
        val id = work.optLong("objectID")
        return Painting("met-$id", MET, title, work.optString("artistDisplayName").takeIf { it.isNotEmpty() },
            work.optString("objectDate").takeIf { it.isNotEmpty() }, image,
            work.optString("objectURL").takeIf { it.startsWith("https://") } ?: "https://www.metmuseum.org/art/collection/search/$id")
    }

    private fun strings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotEmpty() } }

    /** As kept in the app's files. */
    fun write(paintings: List<Painting>): String = JSONArray(paintings.map { p ->
        JSONObject().put("id", p.id).put("museum", p.museum).put("title", p.title).put("artist", p.artist ?: "")
            .put("year", p.year ?: "").put("image", p.image).put("page", p.page)
    }).toString()

    fun read(text: String): List<Painting> {
        val array = JSONArray(text)
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            Painting(item.getString("id"), item.getString("museum"), item.getString("title"),
                item.optString("artist").ifEmpty { null }, item.optString("year").ifEmpty { null }, item.getString("image"),
                item.optString("page"))
        }
    }
}
