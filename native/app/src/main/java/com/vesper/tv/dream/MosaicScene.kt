package com.vesper.tv.dream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Which tile of the mosaic changes next, and to what (pure: MosaicTest): never a tile changed in the last [REST]
 * changes, never a picture already on the wall, so the wall changes all over, a tile at a time.
 */
object MosaicPlan {
    const val REST = 6

    /** The first wall: the pool's first pictures, going round when it holds fewer than the tiles. */
    fun wall(pool: Int, tiles: Int): IntArray = IntArray(tiles) { if (pool == 0) -1 else it % pool }

    /** The next change: (tile, picture), or null when the pool has nothing that is not on the wall. */
    fun next(wall: IntArray, pool: Int, recent: List<Int>, random: Random): Pair<Int, Int>? {
        val off = (0 until pool).filter { it !in wall }
        if (off.isEmpty()) return null
        val tiles = wall.indices.filter { it !in recent.takeLast(REST) }.ifEmpty { wall.indices.toList() }
        return tiles[random.nextInt(tiles.size)] to off[random.nextInt(off.size)]
    }
}

/** The mosaic's layouts: the posters' wall (8 x 3) and the photos' (4 x 3), in board pixels. */
internal enum class MosaicGrid(val columns: Int, val rows: Int, val w: Int, val h: Int, val gap: Int, val radius: Int) {
    POSTERS(8, 3, 228, 342, 12, 14),
    PHOTOS(4, 3, 462, 342, 12, 16);

    val tiles get() = columns * rows
    val left get() = (1920 - columns * w - (columns - 1) * gap) / 2
    val top get() = (1080 - rows * h - (rows - 1) * gap) / 2
}

/**
 * Mosaico: the library's posters (Inicio's rows of posters and Mi lista, as the screensaver keeps them) as a wall, one
 * tile changing every few seconds with a crossfade; on its turns when Fotos holds enough, the household's photos
 * instead, one turn each. A discreet clock over a shade in the corner.
 */
class MosaicScene(private val context: Context) : DreamScene {
    override val kind = Scene.MOSAIC

    override fun ready(): Boolean = DreamStore.read(context).posters.size >= MOSAIC_FEWEST ||
        PhotoStore.photos(context).size >= Photos.MOSAIC_FEWEST

    @Composable
    override fun Content(stage: SceneStage) {
        val posters = remember { DreamStore.read(context).posters.map { it.art } }
        val photos = remember { PhotoStore.photos(context) }
        val usePhotos = remember {
            val can = photos.size >= Photos.MOSAIC_FEWEST
            (can && (posters.size < MOSAIC_FEWEST || turns++ % 2 == 1))
        }
        val loader: suspend (Int, Int, Int) -> ImageBitmap? = if (usePhotos) {
            { index, w, h -> PhotoStore.decode(photos[index], w, h)?.asImageBitmap() }
        } else {
            { index, w, h -> poster(context, posters[index], w, h) }
        }
        MosaicWall(if (usePhotos) MosaicGrid.PHOTOS else MosaicGrid.POSTERS, if (usePhotos) photos.size else posters.size,
            seed = System.currentTimeMillis(), onReady = stage::ready, load = loader)
    }

    private companion object {
        var turns = 0
        /** The posters' wall needs this many. */
        const val MOSAIC_FEWEST = 24
    }
}

/** A poster at the tile's size, from Coil (the cards' pictures, mostly in its disk cache already). */
private suspend fun poster(context: Context, url: String, w: Int, h: Int): ImageBitmap? = withContext(Dispatchers.IO) {
    val request = ImageRequest.Builder(context).data(url).size(w, h).build()
    (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
}

private class Tile(val picture: ImageBitmap?) {
    val alpha: Animatable<Float, AnimationVector1D> = Animatable(1f)
}

private const val CHANGE_EVERY_MS = 4_000L
private const val TILE_FADE_MS = 1_200

/** The wall: [grid]'s tiles from a pool of [pool] pictures made by [load] (index, width, height in pixels). */
@Composable
internal fun MosaicWall(grid: MosaicGrid, pool: Int, seed: Long, onReady: () -> Unit,
                        load: suspend (Int, Int, Int) -> ImageBitmap?) {
    // Each tile: what it shows, and what fades in over it
    val under = remember { mutableStateListOf<Tile?>().apply { repeat(grid.tiles) { add(null) } } }
    val over = remember { mutableStateListOf<Tile?>().apply { repeat(grid.tiles) { add(null) } } }
    LaunchedEffect(grid, pool) {
        if (pool == 0) return@LaunchedEffect
        val random = Random(seed)
        val wall = MosaicPlan.wall(pool, grid.tiles)
        val w = (grid.w * 1.5f).toInt()
        val h = (grid.h * 1.5f).toInt()
        // The first wall, all at once
        val pictures = wall.map { index -> if (index < 0) null else withContext(Dispatchers.Default) { load(index, w, h) } }
        pictures.forEachIndexed { tile, picture -> under[tile] = Tile(picture) }
        onReady()
        val recent = ArrayList<Int>()
        while (true) {
            delay(CHANGE_EVERY_MS)
            val (tile, index) = MosaicPlan.next(wall, pool, recent, random) ?: continue
            val picture = withContext(Dispatchers.Default) { load(index, w, h) } ?: continue
            wall[tile] = index
            recent += tile
            if (recent.size > MosaicPlan.REST) recent.removeAt(0)
            val coming = Tile(picture).apply { alpha.snapTo(0f) }
            over[tile] = coming
            launch {
                coming.alpha.animateTo(1f, tween(TILE_FADE_MS, easing = LinearEasing))
                under[tile] = coming
                over[tile] = null
            }
        }
    }
    Box(Modifier.fillMaxSize().background(DreamColors.ground)) {
        for (tile in 0 until grid.tiles) {
            val column = tile % grid.columns
            val row = tile / grid.columns
            val x = grid.left + column * (grid.w + grid.gap)
            val y = grid.top + row * (grid.h + grid.gap)
            Box(Modifier.offset(x.dp, y.dp).size(grid.w.dp, grid.h.dp).clip(RoundedCornerShape(grid.radius.dp))
                .background(DreamColors.plate)) {
                under[tile]?.picture?.let { TileImage(it) { 1f } }
                over[tile]?.let { coming -> coming.picture?.let { TileImage(it) { coming.alpha.value } } }
            }
        }
        // A veil over the wall, darker towards the clock's corner, so the wall rests
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(DreamColors.shade.copy(alpha = .18f))
            drawRect(Brush.verticalGradient(.55f to DreamColors.shade.copy(alpha = 0f), 1f to DreamColors.shade.copy(alpha = .35f)))
        })
        VideoWords(caption = null, eyebrow = null)
    }
}

@Composable
private fun TileImage(picture: ImageBitmap, alpha: () -> Float) {
    Image(picture, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() })
}
