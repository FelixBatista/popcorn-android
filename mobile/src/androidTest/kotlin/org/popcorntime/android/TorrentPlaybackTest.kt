package org.popcorntime.android

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstream.TorrentOptions
import com.github.se_bastiaan.torrentstream.TorrentStream
import com.github.se_bastiaan.torrentstream.listeners.TorrentListener
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamWebServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Uses only synthetic data and a local torrent to exercise the Android streaming engine. */
@RunWith(AndroidJUnit4::class)
class TorrentPlaybackTest {
    @Test fun opensVerifiedLocalTorrentStream() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "torrent-instrumentation")
        assertTrue(dir.isDirectory || dir.mkdirs())
        val data = ByteArray(16384) { (it * 31).toByte() }
        File(dir, "sample.mp4").writeBytes(data)
        val metadata = ByteArrayOutputStream().apply {
            write("d4:infod6:lengthi16384e4:name10:sample.mp412:piece lengthi16384e6:pieces20:".toByteArray(Charsets.US_ASCII))
            write(MessageDigest.getInstance("SHA-1").digest(data))
            write("ee".toByteArray(Charsets.US_ASCII))
        }
        val torrentFile = File(dir, "sample.torrent").apply { writeBytes(metadata.toByteArray()) }
        val ready = CountDownLatch(1)
        val torrent = AtomicReference<Torrent>()
        val error = AtomicReference<Exception>()
        val engine = TorrentStream.init(TorrentOptions.Builder().saveLocation(dir).prepareSize(16384L).build())
        engine.addListener(object : TorrentListener {
            override fun onStreamPrepared(torrent: Torrent) = Unit
            override fun onStreamStarted(torrent: Torrent) = Unit
            override fun onStreamReady(value: Torrent) { torrent.set(value); ready.countDown() }
            override fun onStreamError(value: Torrent?, failure: Exception) { error.set(failure); ready.countDown() }
            override fun onStreamProgress(torrent: Torrent, status: StreamStatus) = Unit
            override fun onStreamStopped() = Unit
        })
        try {
            engine.startStream(Uri.fromFile(torrentFile).toString())
            assertTrue("Torrent preparation timed out", ready.await(30, TimeUnit.SECONDS))
            error.get()?.let { fail(it.toString()) }
            assertNotNull(torrent.get())
            torrent.get().getVideoStream().use { assertArrayEquals(data, it.readBytes()) }
            val server = TorrentStreamWebServer("127.0.0.1", 0)
            server.setVideoTorrent(torrent.get())
            val subtitles = File(dir, "sample.srt").apply { writeText("1\n00:00:00,000 --> 00:00:01,000\nTest\n") }
            server.setSrtSubtitleLocation(subtitles)
            try {
                server.start()
                val url = URL(server.getStreamUrl())
                fun status(address: String, method: String = "GET"): Int {
                    val connection = URL(address).openConnection() as HttpURLConnection
                    connection.requestMethod = method
                    connection.connectTimeout = 5000; connection.readTimeout = 10000
                    return try { connection.responseCode } finally { connection.disconnect() }
                }
                assertEquals(403, status("${url.protocol}://${url.authority}/video.mp4"))
                val token = url.path.split('/')[1]
                val wrongToken = (if (token[0] == '0') "1" else "0") + token.drop(1)
                assertEquals(403, status(url.toString().replace(token, wrongToken)))
                assertEquals(403, status(url.toString().replace("video.mp4", "video.mkv")))
                assertEquals(403, status(url.toString(), "POST"))
                assertEquals(200, status(url.toString(), "HEAD"))
                val subtitleUrl = url.toString().substringBeforeLast('.') + ".srt"
                val subtitle = URL(subtitleUrl).openConnection() as HttpURLConnection
                try {
                    assertEquals(200, subtitle.responseCode)
                    subtitle.inputStream.use { assertEquals(subtitles.readText(), it.bufferedReader().readText()) }
                } finally { subtitle.disconnect() }
                assertEquals(403, status("${url.protocol}://${url.authority}/video.srt"))
                val range = url.openConnection() as HttpURLConnection
                range.connectTimeout = 5000; range.readTimeout = 10000
                range.setRequestProperty("Range", "bytes=-128")
                try {
                    assertEquals(206, range.responseCode)
                    assertEquals("bytes 16256-16383/16384", range.getHeaderField("Content-Range"))
                    range.inputStream.use { assertArrayEquals(data.copyOfRange(data.size - 128, data.size), it.readBytes()) }
                } finally { range.disconnect() }
                val invalid = url.openConnection() as HttpURLConnection
                invalid.setRequestProperty("Range", "bytes=16384-")
                try { assertEquals(416, invalid.responseCode) } finally { invalid.disconnect() }
            } finally { server.stop(); subtitles.delete() }
        } finally { engine.stopStream(); torrentFile.delete(); File(dir, "sample.mp4").delete() }
    }
}
