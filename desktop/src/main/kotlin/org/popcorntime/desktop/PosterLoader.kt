package org.popcorntime.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.LinkedHashMap
import javax.imageio.ImageIO

/** Small bounded cache for catalog artwork. Network and decoding run on the IO dispatcher. */
internal object PosterLoader {
    private val permits = Semaphore(4)
    private val cache = object : LinkedHashMap<String, ImageBitmap>(80, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 80
    }

    suspend fun load(location: String): ImageBitmap? = permits.withPermit {
        synchronized(cache) { cache[location] }?.let { return@withPermit it }
        val image = runCatching { download(location) }.getOrNull() ?: return@withPermit null
        synchronized(cache) { cache[location] = image }
        image
    }

    private fun download(location: String): ImageBitmap? {
        var uri = URI(location)
        repeat(4) {
            if (uri.scheme != "https" || uri.host == null || uri.userInfo != null) return null
            val connection = uri.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 7000
            connection.readTimeout = 10000
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    uri = uri.resolve(connection.getHeaderField("Location") ?: return null)
                } else {
                    if (status !in 200..299) return null
                    val limit = 4 * 1024 * 1024
                    if (connection.contentLengthLong > limit) return null
                    val bytes = connection.inputStream.use { it.readNBytes(limit + 1) }
                    if (bytes.size > limit) return null
                    ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
                        val readers = ImageIO.getImageReaders(input)
                        if (!readers.hasNext()) return null
                        val reader = readers.next()
                        try {
                            reader.input = input
                            val width = reader.getWidth(0)
                            val height = reader.getHeight(0)
                            if (width <= 0 || height <= 0 || width.toLong() * height > 8_000_000) return null
                            return reader.read(0).toComposeImageBitmap()
                        } finally { reader.dispose() }
                    }
                }
            } finally { connection.disconnect() }
        }
        return null
    }
}
