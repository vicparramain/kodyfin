package com.kodyfin.home.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kodyfin.home.R

/** One tile or card of a row, whatever it shows. */
data class Tile(
    val key: String,
    val title: String,
    val subtitle: String = "",
    val image: String? = null,
    val progress: Int = 0,
    /** Text drawn large on the tile when it has no picture (Kodyfin, Ajustes, Play Store). */
    val word: String? = null,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

/** The rows, top to bottom: Up and Down move exactly one row and land where that row was left. */
class RowsLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    init {
        orientation = VERTICAL
    }

    private fun rows() = (0 until childCount).map(::getChildAt)
        .filterIsInstance<RowView>().filter { it.visibility == View.VISIBLE && it.itemCount() > 0 }

    override fun focusSearch(focused: View, direction: Int): View? {
        if (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN) {
            val rows = rows()
            val current = rows.indexOfFirst { it.holds(focused) }
            if (current >= 0) {
                val target = current + if (direction == View.FOCUS_DOWN) 1 else -1
                if (target !in rows.indices) return focused // the ends: nowhere, not the clock
                return rows[target].rememberedView() ?: focused.also { rows[target].focusRemembered() }
            }
        }
        return super.focusSearch(focused, direction)
    }

    fun focusFirst() {
        rows().firstOrNull()?.focusRemembered()
    }
}

/** A titled horizontal row. Left and Right stop at its ends (no wrapping, no falling out). */
class RowView(context: Context, title: String, private val images: ImageLoader, private val tileWidth: Int, private val tileHeight: Int) :
    LinearLayout(context) {
    private val list = object : RecyclerView(context) {
        override fun focusSearch(focused: View, direction: Int): View? {
            if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                val item = findContainingItemView(focused) ?: return super.focusSearch(focused, direction)
                val next = getChildAdapterPosition(item) + if (direction == View.FOCUS_RIGHT) 1 else -1
                if (next < 0 || next >= (adapter?.itemCount ?: 0)) return focused
            }
            return super.focusSearch(focused, direction)
        }

        override fun requestChildFocus(child: View?, focused: View?) {
            super.requestChildFocus(child, focused)
            if (child != null) getChildAdapterPosition(child).takeIf { it != NO_POSITION }?.let { remembered = it }
        }
    }
    private val adapter = TileAdapter()
    private var remembered = 0
    private val label = TextView(context)

    init {
        orientation = VERTICAL
        label.text = title
        label.setTextColor(context.getColor(R.color.text))
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        label.setPadding(0, 0, 0, dp(8))
        addView(label)
        list.layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
        list.adapter = adapter
        list.itemAnimator = null
        list.clipToPadding = false
        list.clipChildren = false
        clipChildren = false
        // Room for the focus zoom at the row's start
        list.setPadding(dp(6), dp(6), dp(48), dp(6))
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, tileHeight + dp(12)))
        setPadding(0, 0, 0, dp(18))
    }

    fun setTitle(title: String) {
        label.text = title
    }

    fun setTiles(tiles: List<Tile>) {
        val focusedKey = adapter.tiles.getOrNull(remembered)?.key
        adapter.tiles = tiles
        adapter.notifyDataSetChanged()
        // The row keeps the card it was on when that card is still there
        remembered = tiles.indexOfFirst { it.key == focusedKey }.takeIf { it >= 0 } ?: remembered.coerceAtMost(maxOf(0, tiles.size - 1))
        visibility = if (tiles.isEmpty()) View.GONE else View.VISIBLE
    }

    fun itemCount() = adapter.itemCount
    fun holds(view: View): Boolean = list.findContainingItemView(view) != null

    fun rememberedView(): View? = list.findViewHolderForAdapterPosition(remembered)?.itemView

    fun focusRemembered() {
        val view = rememberedView()
        if (view != null) {
            view.requestFocus()
            return
        }
        list.scrollToPosition(remembered)
        list.post { list.findViewHolderForAdapterPosition(remembered)?.itemView?.requestFocus() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private inner class TileAdapter : RecyclerView.Adapter<TileHolder>() {
        var tiles: List<Tile> = emptyList()
        override fun getItemCount() = tiles.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TileHolder(TileView(parent.context, tileWidth, tileHeight))
        override fun onBindViewHolder(holder: TileHolder, position: Int) = holder.view.bind(tiles[position], images)
    }

    private class TileHolder(val view: TileView) : RecyclerView.ViewHolder(view)
}

/** A card in Kodyfin's look: rounded art, a title over a scrim, a progress line; on focus a white ring and 1.06. */
class TileView(context: Context, width: Int, height: Int) : FrameLayout(context) {
    private val art = ImageView(context)
    private val word = TextView(context)
    private val title = TextView(context)
    private val subtitle = TextView(context)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val tileWidth = width
    private val tileHeight = height

    init {
        layoutParams = RecyclerView.LayoutParams(width, height).apply { marginEnd = dp(12) }
        isFocusable = true
        isClickable = true
        clipToOutline = true
        background = GradientDrawable().apply {
            cornerRadius = dp(7).toFloat()
            setColor(context.getColor(R.color.surface))
        }
        foreground = context.getDrawable(R.drawable.tile_focus)
        art.scaleType = ImageView.ScaleType.CENTER_CROP
        addView(art, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val scrim = View(context).apply { background = context.getDrawable(R.drawable.tile_scrim) }
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        word.setTextColor(context.getColor(R.color.text))
        word.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        word.gravity = Gravity.CENTER
        addView(word, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(9))
            addView(title)
            addView(subtitle)
        }
        for (view in listOf(title, subtitle)) {
            view.maxLines = 1
            view.ellipsize = TextUtils.TruncateAt.END
        }
        title.setTextColor(context.getColor(R.color.text))
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        subtitle.setTextColor(context.getColor(R.color.text_meta))
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        addView(texts, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        progress.max = 100
        progress.progressTintList = android.content.res.ColorStateList.valueOf(context.getColor(R.color.accent))
        progress.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(70, 255, 255, 255))
        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM))
        setOnFocusChangeListener { _, focused ->
            animate().scaleX(if (focused) 1.06f else 1f).scaleY(if (focused) 1.06f else 1f).setDuration(160).start()
        }
    }

    fun bind(tile: Tile, images: ImageLoader) {
        images.load(art, tile.image, tileWidth, tileHeight)
        word.text = if (tile.image == null) (tile.word ?: tile.title) else ""
        title.text = if (tile.image == null && tile.word != null) "" else tile.title
        subtitle.text = tile.subtitle
        subtitle.visibility = if (tile.subtitle.isEmpty()) View.GONE else View.VISIBLE
        progress.visibility = if (tile.progress > 0) View.VISIBLE else View.GONE
        progress.progress = tile.progress
        contentDescription = tile.title
        setOnClickListener { tile.onClick() }
        setOnLongClickListener { tile.onLongClick?.invoke(); tile.onLongClick != null }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
