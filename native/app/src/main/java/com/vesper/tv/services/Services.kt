package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.jellyfin.Kind
import java.text.Normalizer

/**
 * A service of Mis servicios (Kodyfin's providers.SERVICES): its TMDb providers in Spain (its plans, and the
 * store whose rentals play in its app), its Android packages (the TV's first), and which of its providers
 * only rent and sell. [free]: its providers whose titles free or with ads cost nothing (a free service's, never a
 * subscription's with ads), the grids' "Gratis en tus servicios"; [looked]: the kinds of those whose free titles TMDb's
 * discover cannot tell from the rest (it matches a provider and a kind of offer each on its own, and the service also
 * rents, sells or has a paid plan for them), so each one's offers are looked at before it counts.
 */
data class Service(val key: String, val name: String, val providers: List<Int>, val packages: List<String>,
                   val stores: List<Int> = emptyList(), val free: List<Int> = emptyList(), val looked: Set<Kind> = emptySet())

/**
 * The services Vesper knows (docs/redesign: Ajustes, Mis servicios) and which are the household's: each by
 * its switch, else on while its app is on the TV (Kodyfin's providers.chosen). Where a title is comes from
 * JustWatch through TMDb, credited wherever it shows. Pure but for [MyServices].
 */
object Services {
    const val REGION = "ES"

    /**
     * The board's twelve in its order, then the free ones and those the household named (WOW Presents Plus,
     * Runtime, Mediaset Infinity). Packages checked on the TV's apps (8 December 2026: atresplayer's TV app, RTVE Play's
     * rtve.tablet.android) and Kodyfin's notes; an app named as its service is found by its name too. The free titles
     * (TMDb's ES discover, 9 December 2026, read against each title's offers): rtve's, Pluto TV's, Plex's and Runtime's
     * are all free or with ads; Rakuten TV's films are mostly to rent there (2 of 12 free) and atresplayer's in its paid
     * plan (1 of 12), their series all with ads. Mediaset Infinity has no provider in Spain on TMDb (JustWatch tracks
     * only its paid Infinity+ inside Prime Video, 2811, and Italy's 359): its live channels are Vesper's, its titles none.
     */
    val ALL = listOf(
        Service("netflix", "Netflix", listOf(8, 1796, 175), listOf("com.netflix.ninja")),
        Service("prime", "Prime Video", listOf(119, 2100, 9, 10), listOf("com.amazon.amazonvideo.livingroom"), stores = listOf(10)),
        Service("disney", "Disney+", listOf(337), listOf("com.disney.disneyplus")),
        Service("max", "HBO Max", listOf(1899, 384), listOf("com.wbd.stream", "com.hbo.hbonow")),
        Service("appletv", "Apple TV", listOf(350, 2), listOf("com.apple.atve.androidtv.appletv"), stores = listOf(2)),
        Service("movistar", "Movistar Plus+", listOf(2241, 149), listOf("es.plus.yomvi")),
        Service("filmin", "Filmin", listOf(63, 64), listOf("com.filmin.androidtv", "com.filmin.filmin")),
        Service("skyshowtime", "SkyShowtime", listOf(1773), listOf("com.skyshowtime.skyshowtime.google")),
        Service("atresplayer", "atresplayer", listOf(62), listOf("com.antena3.atresplayer.tv", "com.a3.sgt"),
            free = listOf(62), looked = setOf(Kind.MOVIE)),
        Service("crunchyroll", "Crunchyroll", listOf(283), listOf("com.crunchyroll.crunchyroid")),
        // Rakuten TV's one provider rents, sells and has free titles with ads
        Service("rakuten", "Rakuten TV", listOf(35), listOf("tv.wuaki.apptv", "tv.wuaki"), stores = listOf(35),
            free = listOf(35), looked = setOf(Kind.MOVIE)),
        Service("mubi", "MUBI", listOf(11), listOf("com.mubi")),
        Service("rtve", "RTVE Play", listOf(541), listOf("rtve.tablet.android", "com.rtve.rtveplay"), free = listOf(541)),
        Service("pluto", "Pluto TV", listOf(300), listOf("tv.pluto.android"), free = listOf(300)),
        Service("plex", "Plex", listOf(538), listOf("com.plexapp.android"), free = listOf(538)),
        Service("flixole", "FlixOlé", listOf(393), emptyList()),
        Service("wow", "WOW Presents Plus", listOf(546), emptyList()),
        Service("runtime", "Runtime", listOf(1875), listOf("com.ammo.runtime.tv"), free = listOf(1875)),
        Service("mediaset", "Mediaset Infinity", emptyList(), listOf("tv.accedo.mitele_xdk")),
    )

    private val byKey = ALL.associateBy { it.key }

    /** The service of a TMDb provider, for a title's offers. */
    val serviceOf: Map<Int, Service> = ALL.flatMap { service -> service.providers.map { it to service } }.toMap()

    fun of(key: String): Service? = byKey[key]

    /** "Movistar Plus+" to "movistarplus": no case, accents, spaces or signs. */
    fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)
        .replace(Regex("""\p{M}+"""), "").lowercase().replace(Regex("""[\W_]+"""), "")

    /** What may follow a service's name in its app's ("HBO Max TV"): not another app's ("Plexamp"). */
    private val TAILS = setOf("tv", "app", "hd", "es", "android", "androidtv")

    /**
     * The package of a service's app on the TV ([installed]: package to label): one of its own, else an app
     * named as the service, or with a tail such as TV; null without one.
     */
    fun packageOnTv(service: Service, installed: Map<String, String>): String? {
        service.packages.firstOrNull { it in installed }?.let { return it }
        val wanted = plain(service.name)
        if (wanted.length < 3) return null
        return installed.entries.sortedBy { it.key }.firstOrNull { (_, label) ->
            val name = plain(label)
            name == wanted || (name.startsWith(wanted) && name.removePrefix(wanted) in TAILS)
        }?.key
    }

    /** The household's services: each by its switch ([choices]), else on while its app is on the TV. */
    fun chosen(choices: Map<String, Boolean>, installed: Map<String, String>): Set<String> =
        ALL.filter { choices[it.key] ?: (packageOnTv(it, installed) != null) }.mapTo(LinkedHashSet()) { it.key }

    /** The switches as kept ("netflix:1,max:0"); one for no service Vesper knows is dropped. */
    fun parseChoices(text: String?): Map<String, Boolean> = (text ?: "").split(',').mapNotNull { part ->
        val (name, value) = part.trim().split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        if (name !in byKey || value !in setOf("0", "1")) null else name to (value == "1")
    }.toMap()

    fun formatChoices(choices: Map<String, Boolean>): String =
        choices.filterKeys { it in byKey }.toSortedMap().entries.joinToString(",") { (name, on) -> "$name:${if (on) 1 else 0}" }

    /**
     * The providers of a service to ask TMDb's discover about: its plans, and its stores only with Mostrar
     * alquiler y compra, as discover matches a provider and a kind each on its own (a film for rent on Prime
     * Video's store and on another service's plan came back for Prime Video's plan).
     */
    fun discoverIds(service: Service, rentals: Boolean): List<Int> =
        service.providers.filter { rentals || it !in service.stores }

    /**
     * Where OK on a service's title goes (Kodyfin's elsewhere): the apps with a search get the title's name, as
     * their TV builds' manifests take it (Netflix's MainActivity any path of nflx://www.netflix.com, but https
     * only for /title, /watch, /browse, /home and /deeplink; Prime Video any path of app.primevideo.com;
     * Disney+ any path, its app links listing a search). Null for the others, which open at their home.
     */
    fun searchUri(service: Service, name: String): String? {
        val query = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        return when (service.key) {
            "netflix" -> "nflx://www.netflix.com/search?q=$query"
            "prime" -> "https://app.primevideo.com/search?phrase=$query"
            "disney" -> "https://www.disneyplus.com/search?q=$query"
            else -> null
        }
    }

    /** A provider's logo at TMDb's 92 px, for Mis servicios' 48 px tiles. */
    fun logoUrl(path: String): String = "https://image.tmdb.org/t/p/w92$path"

    /** A service's logo in TMDb's list of providers ([logos]: provider to path): its first plan's that has one. */
    fun logoOf(service: Service, logos: Map<Int, String>): String? = service.providers.firstNotNullOfOrNull { logos[it] }
}

/** What the household set in Mis servicios, kept on the device: the switches and Mostrar alquiler y compra. */
class MyServices(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun choices(): Map<String, Boolean> = Services.parseChoices(prefs.getString(CHOICES, null))

    fun choose(key: String, on: Boolean) {
        prefs.edit().putString(CHOICES, Services.formatChoices(choices() + (key to on))).apply()
    }

    var rentals: Boolean
        get() = prefs.getBoolean(RENTALS, false)
        set(value) = prefs.edit().putBoolean(RENTALS, value).apply()

    private companion object {
        const val FILE = "services"
        const val CHOICES = "choices"
        const val RENTALS = "rentals"
    }
}
