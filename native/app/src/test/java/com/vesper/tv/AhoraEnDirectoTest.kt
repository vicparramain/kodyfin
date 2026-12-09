package com.vesper.tv

import com.vesper.tv.live.Channel
import com.vesper.tv.live.Favourites
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Programme
import com.vesper.tv.ui.liveRowChannels
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Inicio's Ahora en directo: the channels watched last, the newest first, then the household's favourite channels, then
 * Vesper's own channels made of the library.
 */
class AhoraEnDirectoTest {
    // Invented channels, in Directo's order: Tu biblioteca's first, then a broadcaster's, then Pluto's
    private val docs = Channel("library:docs", "Vesper Documentales", Group.LIBRARY, Origin.LIBRARY)
    private val anime = Channel("library:anime", "Vesper Anime", Group.LIBRARY, Origin.LIBRARY)
    private val news = Channel("tdt:noticias", "Noticias Uno", Group.NEWS, Origin.BROADCASTER)
    private val films = Channel("pluto:cine-1", "Cine Uno", Group.FILM, Origin.PLUTO)
    private val offered = listOf(docs, anime, news, films)

    private fun day(vararg keys: String) =
        Guide(0, keys.associateWith { listOf(Programme(start = 1_000, stop = 4_600, title = "Un programa")) })

    @Test
    fun theFavouritesComeFirstThenTheLibrarysChannels() {
        val shown = liveRowChannels(offered, Favourites(listOf("pluto:cine-1", "tdt:noticias")), day("library:docs", "library:anime"))
        assertEquals(listOf(news, films, docs, anime), shown)
    }

    @Test
    fun aLibraryChannelMarkedFavouriteShowsOnceInItsPlace() {
        val shown = liveRowChannels(offered, Favourites(listOf("library:anime")), day("library:docs", "library:anime"))
        assertEquals(listOf(anime, docs), shown)
    }

    @Test
    fun aLibraryChannelWithNothingInTheGuideStaysOut() {
        assertEquals(listOf(docs), liveRowChannels(offered, Favourites.NONE, day("library:docs")))
        assertEquals(emptyList<Channel>(), liveRowChannels(offered, Favourites.NONE, Guide.EMPTY))
    }

    @Test
    fun theChannelsWatchedLastComeFirstTheNewestFirst() {
        // Cine Uno watched last, then Vesper Anime; Noticias Uno is a favourite, Vesper Documentales the library's
        val shown = liveRowChannels(offered, Favourites(listOf("tdt:noticias")), day("library:docs", "library:anime"),
            watched = listOf("pluto:cine-1", "library:anime"))
        assertEquals(listOf(films, anime, news, docs), shown)
    }

    @Test
    fun aFavouriteWatchedLatelyShowsOnceAmongTheWatched() {
        val shown = liveRowChannels(offered, Favourites(listOf("pluto:cine-1", "tdt:noticias")), day("library:docs"),
            watched = listOf("tdt:noticias"))
        assertEquals(listOf(news, films, docs), shown)
    }

    @Test
    fun aWatchedChannelNoLongerOfferedOrWithNothingOnStaysOut() {
        // A channel gone from Directo, and a library channel whose days ran out: neither can be put on
        val shown = liveRowChannels(offered, Favourites.NONE, day("library:docs"),
            watched = listOf("samsung:gone", "library:anime", "tdt:noticias"))
        assertEquals(listOf(news, docs), shown)
    }
}
