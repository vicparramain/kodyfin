package com.kodyfin.home.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Pictures for the cards: Jellyfin's, already resized by the server, and other apps' posters
 * (https, content:// or android.resource://), decoded no larger than the card. Kept in memory and
 * on disk in the app's cache, so Home shows them again without the network.
 */
class ImageLoader(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val disk = File(app.cacheDir, "images").apply { mkdirs() }
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun load(view: ImageView, url: String?, width: Int, height: Int) {
        view.tag = url
        view.setImageDrawable(null)
        if (url.isNullOrEmpty()) return
        memory.get(url)?.let { view.setImageBitmap(it); return }
        pool.execute {
            val bitmap = runCatching { fetch(url, width, height) }.getOrNull() ?: return@execute
            memory.put(url, bitmap)
            main.post { if (view.tag == url) view.setImageBitmap(bitmap) }
        }
    }

    private fun fetch(url: String, width: Int, height: Int): Bitmap? {
        val uri = Uri.parse(url)
        // Files of this app (the banners Sync draws) are read where they are, not copied
        if (uri.scheme == "file") return decode(File(uri.path ?: return null).readBytes(), width, height)
        val cached = File(disk, sha1(url))
        val bytes = if (cached.exists()) cached.readBytes() else {
            val read = when (Uri.parse(url).scheme) {
                "http", "https" -> (URL(url).openConnection() as HttpURLConnection).run {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    try { inputStream.use { it.readBytes() } } finally { disconnect() }
                }
                else -> app.contentResolver.openInputStream(Uri.parse(url))?.use { it.readBytes() } ?: return null
            }
            cached.writeBytes(read)
            read
        }
        return decode(bytes, width, height)
    }

    private fun decode(bytes: ByteArray, width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun sha1(text: String) =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
