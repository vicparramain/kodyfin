package com.vesper.tv.live

import androidx.annotation.StringRes
import com.vesper.tv.R
import com.vesper.tv.services.Services

/**
 * En directo's groups, in their order on the page (docs/redesign: Directo's pills); Favoritos is the household's own, and
 * Tu biblioteca the channels Vesper makes of what they have seen (live/Library.kt), right after it.
 */
enum class Group(@StringRes val label: Int) {
    FAVOURITES(R.string.live_group_favourites),
    LIBRARY(R.string.live_group_library),
    GENERAL(R.string.live_group_general),
    NEWS(R.string.live_group_news),
    REGIONAL(R.string.live_group_regional),
    FILM(R.string.live_group_film),
    SERIES(R.string.live_group_series),
    ANIME(R.string.live_group_anime),
    NATURE(R.string.live_group_nature),
    KIDS(R.string.live_group_kids),
    SPORT(R.string.live_group_sport),
    MUSIC(R.string.live_group_music),
    ENTERTAINMENT(R.string.live_group_entertainment),
}

/**
 * Where a channel plays (the user's rule, docs/live-tv.md): in Vesper from the broadcaster's own open stream, from
 * Pluto TV's anonymous session, Samsung TV Plus's free channels or Rakuten TV's, as its web player asks for them with no
 * account; or in the broadcaster's app, which OK opens. LIBRARY: Vesper's own, made of the household's library and played
 * from Jellyfin (live/Library.kt). YOUTUBE: a broadcaster that airs on YouTube live (La Séptima), played in Vesper from its
 * live's HLS (youtube/YouTube.kt's live), YouTube's app with its live page the fallback where that cannot be had.
 */
enum class Origin { BROADCASTER, PLUTO, SAMSUNG, APP, LIBRARY, YOUTUBE, RAKUTEN }

/** A channel En directo offers. */
data class Channel(
    /** "tdt:la1", "app:antena3", "yt:laseptima", "samsung:<id>", "pluto:<id>": the guide, the favourites and the player name it so. */
    val key: String,
    val name: String,
    val group: Group,
    val origin: Origin,
    /** Its stream: the broadcaster's HLS or Samsung's redirect; none for Pluto's (asked with a session as it plays) or an app's. */
    val stream: String? = null,
    /** The user agent its stream asks for (Samsung's mirror names one); null for Vesper's own. */
    val agent: String? = null,
    /** The channel's own logo (Pluto's, Samsung's), drawn at its size. */
    val logo: String? = null,
    /** The app OK opens, and the link into the channel once one is known (null: the app's TV entry). */
    val app: String? = null,
    /**
     * An app's channel whose app is not on the TV: the app's name, and the Play Store page OK opens to install it (its
     * package's page, else a search by its name). The channel still shows, so Telecinco and the others never vanish.
     */
    val storeName: String? = null,
    val storeLink: String? = null,
    val link: String? = null,
    /** A few letters for its mark where it has no logo (docs/redesign: DirectoReproductor's .lg). */
    val short: String = LiveCatalog.letters(name),
    /** Its card's tone where no picture of what is on is drawn: an index into Look.Live.tones. */
    val tone: Int = 0,
    /** Its frame rate as broadcast, when known: Spain's broadcasters send 25 or 50, and the display goes to 50 Hz first. */
    val fps: Float = 0f,
)

/** Where a channel's programmes come from, and its id there. */
enum class GuideSource { TDT, DOBLEM, SAMSUNG, PLUTO, RAKUTEN }

/**
 * The channels Vesper offers, chosen by hand so that no list brings in channels nobody chose (the brief, 8 December
 * 2026): the broadcasters whose own streams TDTChannels lists, the broadcasters' apps, Samsung TV Plus's free channels,
 * and Pluto TV's by a rule over its categories. The streams' addresses are read from TDTChannels' list as it is
 * each day (LiveKeeper), only on the hosts named here: a channel renamed there, or moved to another host, quietly
 * leaves Directo until this table follows it.
 */
object LiveCatalog {
    /**
     * A broadcaster's channel played in Vesper: its name, the hosts its stream may come from (the first one found wins), its
     * guide; [listed], its name in TDTChannels' list where that differs ("Cuéntame (RTVE)" is Cuéntame).
     */
    class Broadcast(val key: String, val name: String, val hosts: List<String>, val guide: String?, val group: Group,
                    val short: String, val tone: Int, val listed: String = name)

    /**
     * A channel in its broadcaster's app: offered only while that app is on the TV ([packages], else an app named as
     * one of [labels]), with the app's own mark. [link] is the deep link into the live channel: none is known yet
     * (docs/live-tv.md: the TV's APKs will tell), so OK opens the app's TV entry; once found, it goes here.
     */
    class InApp(val key: String, val name: String, val group: Group, val packages: List<String>, val labels: List<String>,
                val guide: Pair<GuideSource, String>?, val short: String, val tone: Int, val link: String? = null)

    /**
     * A broadcaster on YouTube live: its channel's live page ([link], "https://www.youtube.com/channel/<id>/live"), whose
     * video Vesper plays itself; offered with no app needed, YouTube's app ([YOUTUBE]) only its fallback.
     */
    class OnYouTube(val key: String, val name: String, val group: Group, val link: String, val guide: Pair<GuideSource, String>?,
                    val short: String, val tone: Int)

    /** A Samsung TV Plus channel, by its id in the mirror's Spanish line-up. */
    class Picked(val id: String, val group: Group)

    private val RTVE = listOf("rtvelivestream.rtve.es")
    private val RTVE_ZTNR = listOf("ztnr.rtve.es", "rtvelivestream.rtve.es")
    /** 3Cat's channels for Spain; the -int stream where TDTChannels lists one, for the world. */
    private val CAT_ES = listOf("directes-tv-es.3catdirectes.cat", "directes-tv-int.3catdirectes.cat")

    val BROADCASTERS = listOf(
        Broadcast("tdt:la1", "La 1", RTVE, "La1.TV", Group.GENERAL, "La 1", 0),
        Broadcast("tdt:la2", "La 2", RTVE, "La2.TV", Group.GENERAL, "La 2", 5),
        Broadcast("tdt:trece", "TRECE", listOf("play.cdn.enetres.net"), "13.TV", Group.GENERAL, "13", 2),
        Broadcast("tdt:24h", "24h", RTVE_ZTNR, "24Horas.TV", Group.NEWS, "24h", 1),
        Broadcast("tdt:3catinfo", "3CatInfo", CAT_ES, "324.TV", Group.NEWS, "3/24", 1),
        Broadcast("tdt:tv3", "TV3", listOf("directes-tv-int-dev.3catdirectes.cat"), "TV3.TV", Group.REGIONAL, "TV3", 2),
        Broadcast("tdt:33", "33", CAT_ES, "C33.TV", Group.REGIONAL, "33", 7),
        Broadcast("tdt:apunt", "À Punt", listOf("fastly.live.brightcove.com"), "APUNT.TV", Group.REGIONAL, "À P", 6),
        Broadcast("tdt:canalsur", "Canal Sur Andalucía", listOf("live-24-canalsur.interactvty.pro"), "CanalSurA.TV",
            Group.REGIONAL, "CS", 4),
        Broadcast("tdt:etb1", "ETB 1", listOf("cdn1.etbon.eus"), "ETB1.TV", Group.REGIONAL, "ETB1", 1),
        Broadcast("tdt:etb2", "ETB 2", listOf("cdn1.etbon.eus"), "ETB2.TV", Group.REGIONAL, "ETB2", 5),
        Broadcast("tdt:tvg", "TVG", listOf("crtvg-europa.flumotion.cloud"), "TVGAL.TV", Group.REGIONAL, "TVG", 0),
        Broadcast("tdt:tvg2", "TVG 2", listOf("crtvg-tvg2.flumotion.cloud"), "TVG2.TV", Group.REGIONAL, "TVG2", 7),
        Broadcast("tdt:3catanime", "3Cat Anime", CAT_ES, null, Group.ANIME, "3A", 6),
        Broadcast("tdt:clan", "Clan", RTVE_ZTNR, "Clan.TV", Group.KIDS, "Clan", 3),
        Broadcast("tdt:sx3", "SX3", CAT_ES, "SX3.TV", Group.KIDS, "SX3", 4),
        Broadcast("tdt:teledeporte", "Teledeporte", RTVE, "TDP.TV", Group.SPORT, "TDP", 4),
        Broadcast("tdt:esport3", "Esport3", CAT_ES, "E3.TV", Group.SPORT, "E3", 2),
        // RTVE Play's own channels, a series or a theme all day (TDTChannels' Eventuales, RTVE's hosts; 9 December 2026): its
        // passing specials (Al cielo con ella, RTVE 70 años) change their names and are left out
        Broadcast("tdt:cuentame", "Cuéntame", RTVE_ZTNR, "RTVE_Cuentame.TV", Group.SERIES, "Cuén", 3, listed = "Cuéntame (RTVE)"),
        Broadcast("tdt:lapromesa", "La Promesa", RTVE_ZTNR, "RTVE_Promesa.TV", Group.SERIES, "LP", 6, listed = "La Promesa (RTVE)"),
        Broadcast("tdt:somoscine", "Somos Cine", RTVE_ZTNR, "RTVE_SomosCine.TV", Group.FILM, "SC", 0,
            listed = "Somos Cine (RTVE)"),
        Broadcast("tdt:rtvecocina", "RTVE Cocina", RTVE_ZTNR, "RTVE_Cocina.TV", Group.ENTERTAINMENT, "Coc", 2,
            listed = "Cocina (RTVE)"),
        Broadcast("tdt:larevuelta", "La Revuelta", RTVE_ZTNR, "RTVE_Epoca.TV", Group.ENTERTAINMENT, "LR", 5,
            listed = "La Revuelta (RTVE)"),
        Broadcast("tdt:conciertosr3", "Conciertos Radio 3", RTVE_ZTNR, "RTVE_Conciertos_R3.TV", Group.MUSIC, "R3", 1,
            listed = "Conciertos Radio 3 (RTVE)"),
    )

    private val ATRESPLAYER = listOf("com.antena3.atresplayer.tv", "com.a3.sgt")
    private val ATRES_LABELS = listOf("atresplayer")
    /** Mediaset Infinity's TV app (its manifest takes any link of mitele.es and mediasetinfinity.es), also found by name. */
    private val MEDIASET = listOf("tv.accedo.mitele_xdk")
    private val MEDIASET_LABELS = listOf("Mediaset Infinity", "mitele")
    const val YOUTUBE = "com.google.android.youtube.tv"
    private const val PLEX = "com.plexapp.android"

    val APPS = listOf(
        InApp("app:antena3", "Antena 3", Group.GENERAL, ATRESPLAYER, ATRES_LABELS, GuideSource.DOBLEM to "Antena 3 HD", "A3", 3,
            link = "https://www.atresplayer.com/directos/antena3/"),
        InApp("app:telecinco", "Telecinco", Group.GENERAL, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "Telecinco.TV", "T5", 0,
            link = "https://www.mediasetinfinity.es/directo/telecinco/"),
        InApp("app:lasexta", "laSexta", Group.GENERAL, ATRESPLAYER, ATRES_LABELS, GuideSource.DOBLEM to "La Sexta HD", "La6", 4,
            link = "https://www.atresplayer.com/directos/lasexta/"),
        InApp("app:cuatro", "Cuatro", Group.GENERAL, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "Cuatro.TV", "4", 1,
            link = "https://www.mediasetinfinity.es/directo/cuatro/"),
        InApp("app:telemadrid", "Telemadrid", Group.REGIONAL, emptyList(), listOf("Telemadrid"),
            GuideSource.TDT to "Telemadrid.TV", "TM", 0),
        InApp("app:aragontv", "Aragón TV", Group.REGIONAL, emptyList(), listOf("Aragón TV", "Aragón Play"),
            GuideSource.TDT to "AragonTV.TV", "ATV", 3),
        InApp("app:neox", "Neox", Group.SERIES, ATRESPLAYER, ATRES_LABELS, GuideSource.DOBLEM to "Neox", "Neox", 7,
            link = "https://www.atresplayer.com/directos/neox/"),
        InApp("app:nova", "Nova", Group.SERIES, ATRESPLAYER, ATRES_LABELS, GuideSource.DOBLEM to "Nova", "Nova", 6,
            link = "https://www.atresplayer.com/directos/nova/"),
        InApp("app:atreseries", "Atreseries", Group.SERIES, ATRESPLAYER, ATRES_LABELS, GuideSource.DOBLEM to "Atreseries", "A3S", 5,
            link = "https://www.atresplayer.com/directos/atreseries/"),
        InApp("app:fdf", "FDF", Group.SERIES, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "FDF.TV", "FDF", 5,
            link = "https://www.mediasetinfinity.es/directo/fdf/"),
        InApp("app:boing", "Boing", Group.KIDS, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "Boing.TV", "Boing", 3,
            link = "https://www.mediasetinfinity.es/directo/boing/"),
        InApp("app:mega", "Mega", Group.ENTERTAINMENT, ATRESPLAYER, ATRES_LABELS, GuideSource.DOBLEM to "Mega", "Mega", 1,
            link = "https://www.atresplayer.com/directos/mega/"),
        InApp("app:divinity", "Divinity", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "Divinity.TV", "Div", 6,
            link = "https://www.mediasetinfinity.es/directo/divinity/"),
        InApp("app:energy", "Energy", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "Energy.TV", "Ener", 4,
            link = "https://www.mediasetinfinity.es/directo/energy/"),
        InApp("app:bemad", "Be Mad", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "Bemad.TV", "BeMad", 2,
            link = "https://www.mediasetinfinity.es/directo/bemad/"),
        // Mediaset Infinity's own channels, as it names them (TDTChannels lists their pages and guides, no stream: 9 December
        // 2026); its passing ones (Eventos, the reality shows' 24 hours) are left out
        InApp("app:infinitycomedia", "Infinity Comedia", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS,
            GuideSource.TDT to "Mitele_Comedia.TV", "IC", 4, link = "https://www.mediasetinfinity.es/directo/mitele-comedia/"),
        InApp("app:infinitycalle", "Infinity En la calle", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS,
            GuideSource.TDT to "Mitele_Calle.TV", "ICa", 1, link = "https://www.mediasetinfinity.es/directo/mitele-en-la-calle/"),
        InApp("app:infinityseries", "Infinity Top Series", Group.SERIES, MEDIASET, MEDIASET_LABELS,
            GuideSource.TDT to "Mitele_Series.TV", "ITS", 2, link = "https://www.mediasetinfinity.es/directo/mitele-top-series/"),
        InApp("app:infinityviajes", "Infinity Viajes", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS,
            GuideSource.TDT to "Mitele_Viajes.TV", "IV", 5, link = "https://www.mediasetinfinity.es/directo/mitele-viajes/"),
        InApp("app:mtmad", "mtmad", Group.ENTERTAINMENT, MEDIASET, MEDIASET_LABELS, GuideSource.TDT to "mtmad_24h.TV", "mtmad", 7,
            link = "https://www.mediasetinfinity.es/directo/mtmad-24h/"),
        // Plex's free channels, all of them behind one door: its app on its live TV. Its guide and streams answer only a
        // token, which its anonymous sign-in gives only to Plex's own apps (docs/live-tv.md), so Vesper lists none of them
        InApp("app:plex", "Plex", Group.ENTERTAINMENT, listOf(PLEX), listOf("Plex"), null, "Plex", 3,
            link = "https://watch.plex.tv/live-tv"),
    )

    /** The broadcasters that air on YouTube live (docs/live-tv.md): La Séptima's own channel. */
    val ON_YOUTUBE = listOf(
        OnYouTube("yt:laseptima", "La Séptima", Group.GENERAL, "https://www.youtube.com/channel/UCOCGPFW1UqPP9zdol7vEK1A/live",
            GuideSource.TDT to "LaSeptima.TV", "7", 7),
    )

    /** [ON_YOUTUBE] as channels: Vesper plays them, and opens YouTube's app on their live page where it cannot. */
    fun onYouTube(): List<Channel> = ON_YOUTUBE.map {
        Channel(it.key, it.name, it.group, Origin.YOUTUBE, app = YOUTUBE, link = it.link, short = it.short, tone = it.tone)
    }

    /** Samsung TV Plus's free channels Vesper offers, by group (the mirror's DRM ones never: Samsung.channels drops them). */
    val SAMSUNG = listOf(
        Picked("ES260000968", Group.NEWS), Picked("ESBC39000033J", Group.NEWS),
        Picked("ES33000058B", Group.FILM), Picked("ESBC400001QQ", Group.FILM), Picked("ES2300005G7", Group.FILM),
        Picked("ES2800001G7", Group.FILM), Picked("ES3000008O8", Group.FILM), Picked("ESBD80000288", Group.FILM),
        Picked("ESBD8000033W", Group.FILM),
        // Runtime's channels (Runtime, Acción and Comedia above): its app plays them only with an account, Samsung freely
        Picked("ESBD800004KU", Group.FILM), Picked("ES2200003DA", Group.FILM),
        Picked("ES400002P5", Group.SERIES), Picked("ES3300006QL", Group.SERIES), Picked("ES500005BP", Group.SERIES),
        Picked("ESBA3300029UG", Group.SERIES), Picked("ES80000246", Group.SERIES), Picked("ES45000012U", Group.SERIES),
        Picked("ES300029LP", Group.ANIME), Picked("ES3000288I", Group.ANIME), Picked("ES2100003VE", Group.ANIME),
        Picked("ES3200001F1", Group.NATURE), Picked("ESBA22000102A", Group.NATURE), Picked("ES1600003FF", Group.NATURE),
        Picked("ESBC3900004ED", Group.KIDS), Picked("ES2100002BU", Group.KIDS), Picked("ESBA33000262Z", Group.KIDS),
        Picked("ES1600007AI", Group.KIDS), Picked("ES4800002OZ", Group.KIDS),
        Picked("ES3800001V1", Group.SPORT), Picked("ES3500003JZ", Group.SPORT), Picked("ES1100001MT", Group.SPORT),
        Picked("ESBD2300004Y7", Group.MUSIC), Picked("ESBC2100002LV", Group.MUSIC), Picked("ES1200003SI", Group.MUSIC),
        Picked("ES3300004P0", Group.ENTERTAINMENT), Picked("ES33000079W", Group.ENTERTAINMENT),
        Picked("ES2700002YP", Group.ENTERTAINMENT), Picked("ES300033TI", Group.ENTERTAINMENT),
        Picked("ES1600006S8", Group.ENTERTAINMENT), Picked("ESAJ3800005C5", Group.ENTERTAINMENT),
    )

    /** Pluto TV's channels a group offers at most, in Pluto's own order. */
    const val PLUTO_PER_GROUP = 5

    /**
     * Pluto's categories by the words of their names, Spanish and English (Pluto names them in the network's language),
     * to Directo's groups; a channel takes its first category that maps. The first match in this order wins.
     */
    val PLUTO_GROUPS: List<Pair<String, Group>> = listOf(
        "anime" to Group.ANIME,
        "infantil" to Group.KIDS, "kids" to Group.KIDS, "ninos" to Group.KIDS, "familia" to Group.KIDS, "family" to Group.KIDS,
        "noticia" to Group.NEWS, "news" to Group.NEWS,
        "deporte" to Group.SPORT, "sport" to Group.SPORT,
        "musica" to Group.MUSIC, "music" to Group.MUSIC,
        "cine" to Group.FILM, "pelicula" to Group.FILM, "movie" to Group.FILM, "film" to Group.FILM,
        "document" to Group.NATURE, "naturaleza" to Group.NATURE, "nature" to Group.NATURE, "aventura" to Group.NATURE,
        "adventure" to Group.NATURE, "viaje" to Group.NATURE, "travel" to Group.NATURE,
        "serie" to Group.SERIES, "drama" to Group.SERIES, "crimen" to Group.SERIES, "crime" to Group.SERIES,
        "misterio" to Group.SERIES, "mystery" to Group.SERIES, "comedia" to Group.SERIES, "comedy" to Group.SERIES,
        "clasic" to Group.SERIES, "classic" to Group.SERIES, "sci-fi" to Group.SERIES, "ciencia ficcion" to Group.SERIES,
        "fantas" to Group.SERIES,
        "reality" to Group.ENTERTAINMENT, "entretenimiento" to Group.ENTERTAINMENT, "entertainment" to Group.ENTERTAINMENT,
        "estilo de vida" to Group.ENTERTAINMENT, "living" to Group.ENTERTAINMENT, "cocina" to Group.ENTERTAINMENT,
        "food" to Group.ENTERTAINMENT, "paranormal" to Group.ENTERTAINMENT,
    )

    /** Pluto's categories that only gather others ("Novedades", "Destacados", a season's): never a channel's group. */
    val PLUTO_SKIP = listOf("novedad", "new on", "nuevo en", "navidad", "christmas", "merry", "destacad", "featured", "popular")

    /** Channels never offered, whatever their category. */
    val PLUTO_DENY = listOf("erotic", "adult", "+18", "xxx")

    /**
     * Pluto's channels the household picks by hand, by id: offered whatever the rule says ([PLUTO_PICKS], in their
     * group) or never ([PLUTO_DROP]). Empty until the TV's Spanish line-up is seen (the PC sees the UK's).
     */
    val PLUTO_PICKS: Map<String, Group> = emptyMap()
    val PLUTO_DROP: Set<String> = emptySet()

    /**
     * The broadcasters' and the apps' channels in the order each group lists them, the main ones first; Samsung's and
     * Pluto's follow them in their group, in their own order.
     */
    val ORDER = listOf(
        "tdt:la1", "tdt:la2", "app:antena3", "app:cuatro", "app:telecinco", "app:lasexta", "yt:laseptima", "tdt:trece",
        "tdt:24h", "tdt:3catinfo",
        "tdt:tv3", "tdt:33", "tdt:apunt", "tdt:canalsur", "tdt:etb1", "tdt:etb2", "tdt:tvg", "tdt:tvg2", "app:telemadrid",
        "app:aragontv",
        "tdt:somoscine",
        "app:neox", "app:nova", "app:atreseries", "app:fdf", "tdt:cuentame", "tdt:lapromesa", "app:infinityseries",
        "tdt:3catanime",
        "tdt:clan", "tdt:sx3", "app:boing",
        "tdt:teledeporte", "tdt:esport3",
        "tdt:conciertosr3",
        "app:mega", "app:divinity", "app:energy", "app:bemad", "app:infinitycomedia", "app:infinitycalle", "app:infinityviajes",
        "app:mtmad", "tdt:rtvecocina", "tdt:larevuelta", "app:plex",
    )

    /** Each guide's ids to the channels' keys, for the channels above (Pluto's, Samsung's and Rakuten's go by their own ids). */
    fun guideIds(source: GuideSource): Map<String, String> = when (source) {
        GuideSource.TDT -> BROADCASTERS.mapNotNull { b -> b.guide?.let { it to b.key } }.toMap() +
            APPS.mapNotNull { a -> a.guide?.takeIf { it.first == GuideSource.TDT }?.let { it.second to a.key } }.toMap() +
            ON_YOUTUBE.mapNotNull { y -> y.guide?.takeIf { it.first == GuideSource.TDT }?.let { it.second to y.key } }.toMap()
        GuideSource.DOBLEM -> APPS.mapNotNull { a -> a.guide?.takeIf { it.first == GuideSource.DOBLEM }?.let { it.second to a.key } }.toMap()
        GuideSource.SAMSUNG -> SAMSUNG.associate { it.id to Samsung.key(it.id) }
        GuideSource.PLUTO, GuideSource.RAKUTEN -> emptyMap()
    }

    /** A few letters for a channel's mark: its first letters, or each word's first where it is long. */
    fun letters(name: String): String {
        val words = name.split(' ', '-').filter { it.isNotEmpty() }
        if (name.length <= 5) return name
        return if (words.size > 1) words.take(3).joinToString("") { it.take(1).uppercase() } else name.take(4)
    }

    /** A tone for a channel with none of its own (Pluto's, Samsung's): always the same one for the same channel. */
    fun toneOf(key: String, tones: Int = TONES): Int = Math.floorMod(key.hashCode(), tones)

    /** How many tones Look.Live has. */
    const val TONES = 8

    /**
     * Where an app channel's app is on the TV ([installed]: package to name): one of its packages, else an app named
     * as one of its labels (Services.plain: case, accents and spaces aside); null without one.
     */
    fun appOnTv(channel: InApp, installed: Map<String, String>): String? {
        channel.packages.firstOrNull { it in installed }?.let { return it }
        val names = channel.labels.map { Services.plain(it) }.filter { it.length >= 3 }
        if (names.isEmpty()) return null
        return installed.entries.sortedBy { it.key }.firstOrNull { (_, label) ->
            val name = Services.plain(label)
            names.any { wanted -> name == wanted || (name.startsWith(wanted) && name.removePrefix(wanted) in APP_TAILS) }
        }?.key
    }

    private val APP_TAILS = setOf("tv", "app", "hd", "es", "play", "android", "androidtv")

    /** The name of an app channel's app, as the household would look for it in the Play Store. */
    fun storeName(channel: InApp): String = when {
        channel.packages == listOf(YOUTUBE) -> "YouTube"
        channel.labels.isNotEmpty() -> channel.labels.first()
        else -> channel.name
    }

    /** The Play Store page that installs an app channel's app: its package's page, else a search for its name. */
    fun storeLink(channel: InApp): String = channel.packages.firstOrNull()?.let { "market://details?id=$it" }
        ?: ("market://search?q=" + java.net.URLEncoder.encode(storeName(channel), "UTF-8").replace("+", "%20") + "&c=apps")
}
