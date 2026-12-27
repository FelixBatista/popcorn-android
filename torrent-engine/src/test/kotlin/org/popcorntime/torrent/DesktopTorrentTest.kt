package org.popcorntime.torrent

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest

/** Exercises the packaged JNI and verified-piece range server using synthetic data. */
class DesktopTorrentTest {
    @Test fun servesVerifiedRangesFromLocalTorrent() {
        val root = Files.createTempDirectory("popcorn-torrent-test")
        val data = ByteArray(100_000) { (it % 251).toByte() }
        val pieceLength = 16_384
        val hashes = data.asList().chunked(pieceLength).flatMap {
            MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).asIterable()
        }.toByteArray()
        val info = "d6:lengthi" + data.size + "e4:name11:fixture.mp412:piece lengthi" + pieceLength + "e6:pieces" + hashes.size + ":"
        val metadata = "d4:info".toByteArray() + info.toByteArray() + hashes + "ee".toByteArray()
        val torrent = root.resolve("fixture.torrent")
        Files.write(torrent, metadata)
        Files.write(root.resolve("fixture.mp4"), data)
        try {
            DesktopTorrent(torrent.toUri().toString(), root.toFile(), localOnly = true, preferRoutedInterfaces = true).use { engine ->
                val url = engine.start()
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("Range", "bytes=16000-35000")
                assertEquals(206, connection.responseCode)
                assertEquals("bytes 16000-35000/100000", connection.getHeaderField("Content-Range"))
                val received = connection.inputStream.use { it.readBytes() }
                assertArrayEquals(data.copyOfRange(16000, 35001), received)
                connection.disconnect()
                val invalid = URI(url).toURL().openConnection() as HttpURLConnection
                invalid.setRequestProperty("Range", "bytes=999999-")
                assertEquals(416, invalid.responseCode)
                invalid.disconnect()
                assertEquals(1f, engine.progress(), .001f)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
