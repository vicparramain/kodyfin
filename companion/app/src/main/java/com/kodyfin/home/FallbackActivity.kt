package com.kodyfin.home

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextClock
import com.kodyfin.home.kodi.KodiCommand
import com.kodyfin.home.kodi.KodiCommandService
import com.kodyfin.home.merge.CardAction
import com.kodyfin.home.merge.ContinueCard
import com.kodyfin.home.merge.Timeline
import com.kodyfin.home.jellyfin.SeguirViendo
import com.kodyfin.home.tv.TvListings
import com.kodyfin.home.tv.TvRows
import com.kodyfin.home.ui.ImageLoader
import com.kodyfin.home.ui.RowView
import com.kodyfin.home.ui.RowsLayout
import com.kodyfin.home.ui.Tile
import java.util.concurrent.Executors

/**
 * The fallback launcher, for when Kodi cannot be the home screen: Seguir viendo with Kodyfin's
 * and Netflix's cards merged by last activity, YouTube's channel, and the apps with Android's
 * settings and the Play Store. A thin first look in Kodyfin's visual system; it loads when Home
 * shows, keeps what it loaded, and never polls.
 */
class FallbackActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var images: ImageLoader
    private lateinit var rows: RowsLayout
    private lateinit var continueRow: RowView
    private lateinit var youtubeRow: RowView
    private lateinit var appsRow: RowView
    private var loadedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        images = ImageLoader(this)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val root = FrameLayout(this).apply { setBackgroundColor(getColor(R.color.ground)) }
        root.addView(TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "HH:mm"
            setTextColor(getColor(R.color.text))
            textSize = 20f
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.END or android.view.Gravity.TOP).apply { setMargins(0, dp(24), dp(48), 0) })
        rows = RowsLayout(this).apply { setPadding(dp(48), dp(72), 0, dp(24)); clipChildren = false }
        val cardW = dp(176)
        val cardH = dp(99)
        continueRow = RowView(this, getString(R.string.row_continue), images, cardW, cardH)
        youtubeRow = RowView(this, getString(R.string.row_youtube), images, cardW, cardH)
        appsRow = RowView(this, getString(R.string.row_apps), images, cardW, cardH)
        listOf(continueRow, youtubeRow, appsRow).forEach { rows.addView(it) }
        root.addView(ScrollView(this).apply {
            isFillViewport = true
            clipChildren = false
            addView(rows)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        showApps()
    }

    override fun onResume() {
        super.onResume()
        showApps()
        // When Home shows, not on a timer; a quick return within 15 s keeps what is there
        if (System.currentTimeMillis() - loadedAt > 15_000) load()
        if (currentFocus == null) main.post { rows.focusFirst() }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun load() {
        loadedAt = System.currentTimeMillis()
        worker.execute {
            val prefs = Prefs(this)
            val texts = AndroidTexts(this)
            val kodyfin = if (prefs.signedIn) try {
                Timeline.fromKodyfin(SeguirViendo(prefs.client(), prefs.userId).load(), prefs.server, texts)
            } catch (e: Exception) {
                Log.w("KodyfinHome", "Seguir viendo: ${e.message}")
                null
            } else emptyList()
            val granted = TvListings.granted(this)
            val now = System.currentTimeMillis()
            // Every service's Continue watching; Jellyfin wins a title both have
            val others = if (granted) Timeline.fromWatchNext(
                TvRows.continueWatchingAll(TvListings.watchNext(this), now, exclude = setOf(packageName)), texts,
            ) else emptyList()
            val youtube = if (granted) TvRows.channelPrograms(
                TvListings.channels(this), TvListings.previewPrograms(this), TvRows.YOUTUBE,
            ) else null
            main.post {
                if (isDestroyed) return@post
                val merged = Timeline.merge(listOf(kodyfin.orEmpty(), Timeline.withoutDuplicates(kodyfin.orEmpty(), others)))
                continueRow.setTiles(extraTiles(prefs.signedIn, granted) + merged.map(::continueTile))
                youtube?.let { (channel, programs) ->
                    youtubeRow.setTitle(getString(R.string.row_youtube_channel, channel.displayName))
                    youtubeRow.setTiles(programs.map { p ->
                        Tile("yt:${p.id}", p.title, image = p.thumbnailUri ?: p.posterUri,
                            onClick = { launch(Intent(this, LaunchActivity::class.java).putExtra("target", "preview")
                                .putExtra("row", p.id).putExtra("package", p.packageName)) })
                    })
                } ?: youtubeRow.setTiles(emptyList())
            }
        }
    }

    /** First cards that ask for something: signing in to Jellyfin, or reading the other apps' rows. */
    private fun extraTiles(signedIn: Boolean, granted: Boolean): List<Tile> = listOfNotNull(
        if (!signedIn) Tile("signin", getString(R.string.connect_jellyfin), word = getString(R.string.connect_jellyfin),
            onClick = { startActivity(Intent(this, SignInActivity::class.java)) }) else null,
        if (!granted) Tile("listings", getString(R.string.allow_rows), word = getString(R.string.allow_rows),
            onClick = { requestPermissions(arrayOf(TvListings.PERMISSION), 1) }) else null,
    )

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        load()
    }

    private fun continueTile(card: ContinueCard): Tile {
        val subtitle = listOf(card.episode, card.label).filter { it.isNotEmpty() }.joinToString(" · ")
        return when (val action = card.action) {
            is CardAction.Kodyfin -> Tile(card.key, card.title, subtitle, card.image, card.progress,
                onClick = { toKodi(KodiCommand.Resume(action.itemId, action.ticks, action.pageId, action.series)) },
                onLongClick = { toKodi(KodiCommand.OpenPage(action.pageId, action.series)) })
            is CardAction.TvRow -> Tile(card.key, card.title, subtitle, card.image, card.progress,
                onClick = { launch(Intent(this, LaunchActivity::class.java).putExtra("target", "watchnext")
                    .putExtra("row", action.rowId).putExtra("package", action.packageName)) })
        }
    }

    private fun toKodi(command: KodiCommand) {
        if (KodiApp.bringToFront(this)) KodiCommandService.start(this, command, sync = false)
    }

    private fun showApps() {
        val tiles = mutableListOf(Tile("kodyfin", "Kodyfin", word = "Kodyfin.", onClick = { toKodi(KodiCommand.Home) }))
        val banners = Sync.folder(this)?.let { java.io.File(it, "banners") }
        AppCatalog.tvApps(this).forEach { app ->
            // The banner Sync drew for Kodyfin, when there is one; else the app's name on a tile
            val banner = banners?.let { java.io.File(it, app.packageName + ".png") }?.takeIf { it.isFile }
                ?.let { "file://${it.absolutePath}?v=${it.lastModified()}" }
            tiles.add(Tile("app:${app.packageName}", app.label, image = banner, word = app.label, onClick = {
                launch(Intent(this, LaunchActivity::class.java).putExtra("target", "app").putExtra("package", app.packageName))
            }))
        }
        tiles.add(Tile("settings", getString(R.string.settings), word = getString(R.string.settings),
            onClick = { launch(Intent(this, LaunchActivity::class.java).putExtra("target", "settings")) }))
        tiles.add(Tile("playstore", getString(R.string.play_store), word = getString(R.string.play_store),
            onClick = { launch(Intent(this, LaunchActivity::class.java).putExtra("target", "playstore")) }))
        appsRow.setTiles(tiles)
    }

    private fun launch(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w("KodyfinHome", "could not open", e)
        }
    }
}
