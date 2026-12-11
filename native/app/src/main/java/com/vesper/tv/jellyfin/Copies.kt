package com.vesper.tv.jellyfin

import java.util.UUID

/**
 * A film in several libraries (a 4K copy beside the HD one, Novedades beside Películas) is one title, as in Kodyfin
 * (kodyfin.duplicates, pages.versions_of and progress; Kodyfin's spec, Duplicates). The daily index groups the copies by
 * TMDb id (daily/ServerIndex.copies) and Server.kt reads them:
 * - the player plays the copy with the highest resolution, then the highest bitrate, the one asked for among equals
 *   ([best]), from wherever it was told to start; where the copies' lengths disagree ([disagree]), the one left
 *   unfinished, else among those as long as the film on TMDb;
 * - a page goes on from where the latest unfinished play of any copy was left ([resumed]), and its marks are the
 *   title's: in Mi lista or watched when any copy is, the rating of the copy opened, else another's ([marks]);
 * - once a copy is watched, the others of its length are marked watched too ([toMark]), which also drops a resume point
 *   left on one: Seguir viendo would bring the film back; and each day those watched elsewhere (Jellyfin's phone app),
 *   at the date of that play ([sweep]);
 * - the player's Info names the copy playing and lists them all in Versión ([label], [plain], [ordered], [names]), where
 *   a pick goes on in another from where the video is (Kodyfin's Elegir versión);
 * - a page's Elegir versión and a card's list them alike before playing ([versions]): a pick plays that copy, from the
 *   start, or from where the household left the film when it was left in a copy of the pick's length ([resumeIn]).
 * Kept pure for the tests.
 */
object Copies {
    /** One copy as these rules weigh it: its picture (its first media source's video) and the household's marks on it. */
    data class Copy(
        val id: UUID,
        val width: Int = 0,
        val height: Int = 0,
        /** Bits a second of its first media source, 0 when Jellyfin does not say. */
        val bitrate: Int = 0,
        /** Where it was left, in ticks; 0 when it was not. */
        val positionTicks: Long = 0L,
        /** When it was last played, in epoch seconds. */
        val lastPlayed: Long? = null,
        val favourite: Boolean = false,
        val played: Boolean = false,
        val likes: Boolean? = null,
        /** Its picture is HDR (HDR10, HDR10+, HLG or Dolby Vision). */
        val hdr: Boolean = false,
        /** Its length in whole minutes, 0 when Jellyfin does not say. */
        val minutes: Int = 0,
    )

    /** Copies whose lengths stray this far apart are not all the film ([disagree]). */
    const val COPIES_SPREAD = 0.10

    /** How far a copy's length may stray from the film's on TMDb and still be the film: a cut, the credits, PAL's pace. */
    const val FILM_SPREAD = 0.12

    /**
     * Whether [copies]' lengths disagree, the shortest under nine tenths of the longest: 69 of the server's 857 films in
     * several libraries on 9 December 2026, a copy cut short (a Dune: Parte dos of 101 minutes beside its 167) or another
     * film under the same TMDb id (a Mechanic: Resurrection of 160). Then TMDb's length tells which are the film ([best]).
     */
    fun disagree(copies: List<Copy>): Boolean {
        val lengths = copies.map { it.minutes }.filter { it > 0 }
        return lengths.size > 1 && lengths.min() < (1 - COPIES_SPREAD) * lengths.max()
    }

    /** Whether [best] weighs the film's length on TMDb for [copies]: their lengths disagree and none is left unfinished. */
    fun needsFilm(copies: List<Copy>): Boolean = disagree(copies) && resumed(copies) == null

    /**
     * The picture's class as Kodyfin ranked versions (pages.version_label): 2160, 1080 and 720, else its height. A
     * letterboxed film counts by its width (1920x800 is 1080).
     */
    fun rank(width: Int, height: Int): Int = when {
        width >= 3200 || height >= 2000 -> 2160
        width >= 1800 || height >= 1000 -> 1080
        width >= 1200 || height >= 700 -> 720
        else -> height
    }

    /**
     * The copy to play: the highest resolution, then the highest bitrate, then [asked]; the first of equals; null with none.
     * With [film], the film's length on TMDb in minutes, only the copies as long as it within [FILM_SPREAD] are weighed,
     * where there is any: a 4K cut short, or another film under the film's id, never plays for it.
     */
    fun best(copies: List<Copy>, asked: UUID, film: Int? = null): Copy? {
        // Copies of different lengths are not one cut: one left unfinished goes on in itself, where its place means the
        // same (La Odisea's 4K of 226 minutes, left at 36, beside a 1080p of 177 and TMDb's 173)
        if (disagree(copies)) resumed(copies)?.let { return it }
        val films = film?.takeIf { it > 0 }?.let { length ->
            copies.filter { it.minutes > 0 && kotlin.math.abs(it.minutes - length) <= length * FILM_SPREAD }
        }
        return (films?.takeIf { it.isNotEmpty() } ?: copies)
            .maxWithOrNull(compareBy<Copy>({ rank(it.width, it.height) }, { it.bitrate }, { it.id == asked }))
    }

    /** The copy where the latest unfinished play was left (Kodyfin's pages.progress), null when none is begun. */
    fun resumed(copies: List<Copy>): Copy? =
        copies.filter { it.positionTicks > 0 }.maxByOrNull { it.lastPlayed ?: Long.MIN_VALUE }

    /**
     * The title's marks: in Mi lista when any copy is, watched when any is, and the rating of [opened], else of the
     * first copy rated (Kodyfin's ratings.state_of).
     */
    fun marks(copies: List<Copy>, opened: UUID): TitleMarks = TitleMarks(
        favourite = copies.any { it.favourite },
        played = copies.any { it.played },
        likes = copies.firstOrNull { it.id == opened }?.likes ?: copies.firstNotNullOfOrNull { it.likes },
    )

    /** A copy's version as Kodyfin named it (pages.version_label): 4K, 1080p, 720p or SD, and HDR when it is. */
    fun label(copy: Copy): String {
        val size = when (rank(copy.width, copy.height)) {
            2160 -> "4K"
            1080 -> "1080p"
            720 -> "720p"
            else -> "SD"
        }
        return if (copy.hdr) "$size HDR" else size
    }

    /** Its class in a word, for "hay otra en HD": 4K, HD (1080p and 720p) or SD. */
    fun plain(copy: Copy): String = when (rank(copy.width, copy.height)) {
        2160 -> "4K"
        1080, 720 -> "HD"
        else -> "SD"
    }

    /** Versión's order: the highest resolution first, then the highest bitrate, the index's order between equals. */
    fun ordered(copies: List<Copy>): List<Copy> =
        copies.sortedWith(compareByDescending<Copy> { rank(it.width, it.height) }.thenByDescending { it.bitrate })

    /**
     * The copies' names in Versión: their [label]s, the bitrate added where two read the same ("1080p · 12 Mb/s"), and
     * each one's length where the lengths disagree ([disagree]: "4K · 1 h 41 min" beside "1080p · 2 h 47 min"), as a
     * copy cut short, or another film under the same TMDb id, would otherwise read as the same film.
     */
    fun names(copies: List<Copy>): List<String> {
        val labels = copies.map(::label)
        val lengths = disagree(copies)
        return copies.mapIndexed { index, copy ->
            val label = labels[index]
            val rate = if (labels.count { it == label } > 1 && copy.bitrate > 0) " · ${(copy.bitrate + 500_000) / 1_000_000} Mb/s" else ""
            val length = if (lengths && copy.minutes > 0) " · ${spokenMinutes(copy.minutes)}" else ""
            label + rate + length
        }
    }

    /** One line of Elegir versión: the copy, its name in Versión ([names]) and where it goes on, in seconds (0: the start). */
    data class Version(val id: UUID, val name: String, val resumeAt: Int)

    /**
     * Elegir versión before playing (a page's button, a card's menu; Kodyfin's): the copies in Versión's order ([ordered])
     * with their [names], each with where it goes on ([resumeIn]) while the title can be resumed ([resumable]: not marked
     * since, as a mark clears Jellyfin's resume point).
     */
    fun versions(copies: List<Copy>, resumable: Boolean): List<Version> {
        val ordered = ordered(copies)
        val names = names(ordered)
        return ordered.mapIndexed { index, copy -> Version(copy.id, names[index], if (resumable) resumeIn(copies, copy.id) else 0) }
    }

    /**
     * Where [picked] goes on, in seconds, as a page's Reanudar would: where the latest unfinished play of any copy was left
     * ([resumed]), when [picked] is of that copy's length ([sameLength]); 0 when nothing is left unfinished, or when it was
     * left in another cut (a 4K of 226 minutes beside a 1080p of 177), where its place is another moment.
     */
    fun resumeIn(copies: List<Copy>, picked: UUID): Int {
        val left = resumed(copies) ?: return 0
        val copy = copies.firstOrNull { it.id == picked } ?: return 0
        return if (sameLength(copy, left)) (left.positionTicks / TICKS_A_SECOND).toInt() else 0
    }

    /** Jellyfin's ticks in a second. */
    private const val TICKS_A_SECOND = 10_000_000L

    /**
     * Mi lista's heart on [id] (a page's or a card's menu): in as that copy, out from every copy in it, as any of them
     * keeps the title there ([id] itself where none says so).
     */
    fun favouriteTargets(copies: List<Copy>, id: UUID, on: Boolean): List<UUID> =
        if (on) listOf(id) else copies.filter { it.favourite }.map { it.id }.ifEmpty { listOf(id) }

    /** Marcar como vista on [id], or taken back: [id] and every other copy not marked so yet, as any of them counts. */
    fun playedTargets(copies: List<Copy>, id: UUID, on: Boolean): List<UUID> =
        listOf(id) + copies.filter { it.id != id && it.played != on }.map { it.id }

    /**
     * After [watched] was played: the other copies to mark watched, those not marked yet and of its length ([sameLength]);
     * none unless it is watched.
     */
    fun toMark(copies: List<Copy>, watched: UUID): List<UUID> {
        val played = copies.firstOrNull { it.id == watched && it.played } ?: return emptyList()
        return copies.filter { it.id != watched && !it.played && sameLength(it, played) }.map { it.id }
    }

    /**
     * Whether two copies are one film by their lengths: within [COPIES_SPREAD] of each other, or a length unknown. A copy
     * cut short, or another film under the same TMDb id ([disagree]), is not watched for the other's play.
     */
    fun sameLength(a: Copy, b: Copy): Boolean =
        a.minutes <= 0 || b.minutes <= 0 || minOf(a.minutes, b.minutes) >= (1 - COPIES_SPREAD) * maxOf(a.minutes, b.minutes)

    /**
     * The daily sweep of one film's [copies] (Kodyfin's mark_copies, the household's choice of 9 December 2026): each copy
     * not watched beside a watched one of its length ([sameLength]), with the latest date of those plays (epoch seconds),
     * so Trakt and Tu resumen see the play they had, not a new one. A copy whose watched twins carry no date is left:
     * marked now, it would be a play today.
     */
    fun sweep(copies: List<Copy>): List<Pair<UUID, Long>> {
        val watched = copies.filter { it.played }
        if (watched.isEmpty()) return emptyList()
        return copies.filter { !it.played }.mapNotNull { copy ->
            watched.filter { sameLength(it, copy) }.mapNotNull { it.lastPlayed }.maxOrNull()?.let { copy.id to it }
        }
    }

    /**
     * What a card shows watched though its listing may say it only of another copy (ui/Seen.kt): each film Jellyfin
     * counts watched ([played]) with every copy of it in [groups] (the daily index's films in several libraries, by each
     * copy's id), as the film's page counts any copy ([marks]).
     */
    fun watchedCopies(played: Collection<UUID>, groups: Map<UUID, List<UUID>>): Set<UUID> =
        played.flatMapTo(HashSet()) { groups[it] ?: listOf(it) }
}
