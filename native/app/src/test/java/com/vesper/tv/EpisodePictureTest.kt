package com.vesper.tv

import com.vesper.tv.jellyfin.ImageRef
import com.vesper.tv.jellyfin.episodePicture
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/** An episode's card takes its own still, else its series' backdrop, thumb or poster: never an empty plate. */
class EpisodePictureTest {
    private val episode = UUID.fromString("00000000-0000-4000-8000-0000000000e1")
    private val series = UUID.fromString("00000000-0000-4000-8000-00000000005e")

    private fun item(still: String? = null, backdrop: String? = null, thumb: String? = null, poster: String? = null) =
        BaseItemDto(
            id = episode, type = BaseItemKind.EPISODE,
            imageTags = still?.let { mapOf(ImageType.PRIMARY to it) },
            parentBackdropItemId = backdrop?.let { series }, parentBackdropImageTags = backdrop?.let { listOf(it) },
            parentThumbItemId = thumb?.let { series }, parentThumbImageTag = thumb,
            seriesId = series, seriesPrimaryImageTag = poster,
        )

    @Test
    fun anEpisodeWithItsOwnStillShowsIt() {
        assertEquals(ImageRef(episode, ImageType.PRIMARY, "still"),
            episodePicture(item(still = "still", backdrop = "sky", thumb = "thumb", poster = "poster")))
    }

    @Test
    fun withoutAStillItShowsItsSeriesBackdrop() {
        assertEquals(ImageRef(series, ImageType.BACKDROP, "sky"), episodePicture(item(backdrop = "sky", thumb = "thumb", poster = "poster")))
    }

    @Test
    fun withoutABackdropItsSeriesThumb() {
        assertEquals(ImageRef(series, ImageType.THUMB, "thumb"), episodePicture(item(thumb = "thumb", poster = "poster")))
    }

    @Test
    fun theSeriesPosterIsTheLastResort() {
        assertEquals(ImageRef(series, ImageType.PRIMARY, "poster"), episodePicture(item(poster = "poster")))
    }

    @Test
    fun aSeriesWithNoPicturesLeavesTheCardItsPlate() {
        assertNull(episodePicture(item()))
    }

    @Test
    fun anEpisodesOwnBackdropComesBeforeItsSeriesOne() {
        val own = item(backdrop = "sky").copy(backdropImageTags = listOf("own"))
        assertEquals(ImageRef(episode, ImageType.BACKDROP, "own"), episodePicture(own))
    }
}
