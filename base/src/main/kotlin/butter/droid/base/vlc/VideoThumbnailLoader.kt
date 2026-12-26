// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Generates bounded previews from local, complete files on a single worker. */
class VideoThumbnailLoader(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun request(location: String, positionMs: Long, callback: (Bitmap?) -> Unit) {
        val request = generation.incrementAndGet()
        val key = location + "|" + positionMs.coerceAtLeast(0) / 1000
        val cached = synchronized(cache) { cache.get(key) }
        if (cached != null) {
            main.post { if (generation.get() == request) callback(cached) }
            return
        }
        WORKER.execute {
            if (generation.get() != request) return@execute
            val bitmap = extract(location, positionMs)
            if (bitmap != null) synchronized(cache) { cache.put(key, bitmap) }
            main.post { if (generation.get() == request) callback(bitmap) }
        }
    }

    fun cancel() { generation.incrementAndGet() }

    fun close() {
        cancel()
        synchronized(cache) { cache.evictAll() }
    }

    private fun extract(location: String, positionMs: Long): Bitmap? {
        val uri = Uri.parse(location)
        if (uri.scheme != null && uri.scheme != "file" && uri.scheme != "content") return null
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "content") retriever.setDataSource(app, uri)
            else retriever.setDataSource(uri.path ?: location)
            val timeUs = positionMs.coerceIn(0, Long.MAX_VALUE / 1000) * 1000
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 90)
            } else {
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull() ?: return null
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull() ?: return null
                if (width <= 0 || height <= 0 || width * height > 1920L * 1080) return null
                val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
                val scaled = Bitmap.createScaledBitmap(frame, 160, 90, true)
                if (scaled !== frame) frame.recycle()
                scaled
            }
        } catch (_: Exception) { null } finally { retriever.release() }
    }

    companion object {
        private val WORKER = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "video-previews").apply { isDaemon = true }
        }
    }
}
