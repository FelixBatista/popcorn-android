// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.component.CallbackMediaPlayerComponent
import uk.co.caprica.vlcj.player.component.InputEvents
import uk.co.caprica.vlcj.player.component.MediaPlayerSpecs
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Decodes only completed local files. Requests share a single decoder and a small,
 * file-versioned cache. Cancellation releases the native player before the next request.
 */
internal class DesktopThumbnails(
    private val decode: suspend (File, Long) -> BufferedImage? = VlcThumbnailDecoder::decode,
    private val capacity: Int = 12,
) {
    private data class Key(val path: String, val size: Long, val modified: Long, val time: Long)
    private val gate = Mutex()
    private val cache = object : LinkedHashMap<Key, BufferedImage>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, BufferedImage>?): Boolean =
            size > capacity.coerceAtLeast(0)
    }

    suspend fun load(file: File, positionMs: Long): BufferedImage? {
        if (!file.isFile || positionMs < 0 || file.extension.lowercase() !in VIDEO_EXTENSIONS) return null
        val path = runCatching { file.canonicalPath }.getOrNull() ?: return null
        val key = Key(path, file.length(), file.lastModified(), positionMs / 2_000 * 2_000)
        return gate.withLock {
            synchronized(cache) { cache[key] }?.let { return@withLock it }
            val image = decode(file, key.time) ?: return@withLock null
            currentCoroutineContext().ensureActive()
            synchronized(cache) { cache[key] = image }
            image
        }
    }

    fun clear() { synchronized(cache) { cache.clear() } }

    private companion object {
        val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "ts", "mpeg", "mpg")
    }
}

internal object VlcThumbnailDecoder {
    private const val WIDTH = 320
    private const val HEIGHT = 180

    /** VLC 3 video callbacks provide one scaled frame without disturbing the main player. */
    suspend fun decode(file: File, positionMs: Long): BufferedImage? = withContext(Dispatchers.IO) {
        if (!file.isFile || positionMs < 0) return@withContext null
        DesktopPlayer.configureVlc()
        val armed = AtomicBoolean(positionMs == 0L)
        val frame = AtomicReference<BufferedImage?>()
        val format = object : BufferFormatCallback {
            override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
                if (sourceWidth <= 0 || sourceHeight <= 0) return RV32BufferFormat(WIDTH, HEIGHT)
                val scale = minOf(WIDTH.toDouble() / sourceWidth, HEIGHT.toDouble() / sourceHeight)
                return RV32BufferFormat((sourceWidth * scale).toInt().coerceIn(1, WIDTH),
                    (sourceHeight * scale).toInt().coerceIn(1, HEIGHT))
            }
            override fun allocatedBuffers(buffers: Array<ByteBuffer>) = Unit
        }
        val render = RenderCallback { _, buffers, layout ->
            if (armed.compareAndSet(true, false)) {
                // A native callback must never propagate a Java exception into VLC.
                val image = runCatching {
                    val width = layout.width
                    val height = layout.height
                    val pitch = layout.pitches.first()
                    val bytes = buffers.first().duplicate().order(ByteOrder.nativeOrder())
                    require(width in 1..WIDTH && height in 1..HEIGHT && pitch >= width * 4 &&
                        bytes.capacity().toLong() >= (height - 1L) * pitch + width * 4L)
                    val result = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                    val pixels = (result.raster.dataBuffer as DataBufferInt).data
                    for (row in 0 until height) {
                        bytes.position(row * pitch)
                        bytes.asIntBuffer().get(pixels, row * width, width)
                    }
                    result
                }.getOrNull()
                if (image == null) armed.set(true) else frame.set(image)
            }
        }
        val factory = MediaPlayerFactory("--no-audio", "--no-spu", "--no-video-title-show", "--avcodec-threads=2")
        var component: CallbackMediaPlayerComponent? = null
        try {
            component = MediaPlayerSpecs.callbackMediaPlayerSpec().withFactory(factory)
                .withInputEvents(InputEvents.NONE).withLockedBuffers()
                .withBufferFormatCallback(format).withRenderCallback(render).callbackMediaPlayer()
            val player = component.mediaPlayer()
            val options = if (positionMs > 0) arrayOf(":start-time=" + (positionMs / 1000.0)) else emptyArray()
            if (!player.media().play(file.absolutePath, *options)) return@withContext null
            withTimeoutOrNull(6_000) {
                while (frame.get() == null) {
                    val time = player.status().time()
                    if (time >= (positionMs - 250).coerceAtLeast(0) && player.status().isPlaying) armed.set(true)
                    delay(30)
                }
                frame.get()
            }
        } finally {
            // Release the callback and factory before the mutex admits another decoder.
            runCatching { component?.release() }
            runCatching { factory.release() }
        }
    }
}
