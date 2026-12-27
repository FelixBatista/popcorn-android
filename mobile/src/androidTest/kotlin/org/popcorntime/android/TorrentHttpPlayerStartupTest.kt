// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.R
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.pairing.PairingRuntime
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.vlc.RemotePlaybackBridge
import butter.droid.fragments.VideoPlayerFragment
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstream.TorrentOptions
import com.github.se_bastiaan.torrentstream.TorrentStream
import com.github.se_bastiaan.torrentstream.listeners.TorrentListener
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamWebServer
import com.github.se_bastiaan.torrentstreamserver.nanohttpd.NanoHTTPD
import com.github.se_bastiaan.torrentstreamserver.nanohttpd.SimpleWebServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs a verified, locally seeded synthetic torrent through the real loopback HTTP
 * server and LibVLC player. Emulator timings cover this local path only and do not
 * predict peer discovery, network throughput or latency on a physical device.
 * Warmup ownership and cancellation are covered by the JVM handoff tests.
 */
@RunWith(AndroidJUnit4::class)
class TorrentHttpPlayerStartupTest {
    @Test fun autoplayAdvancesThroughTorrentHttp() = exerciseStartup(paused = false)

    @Test fun pausedHandoffAdvancesThroughTorrentHttp() = exerciseStartup(paused = true)

    @Test fun torrentHttpServesFullBodyAndRanges() = exerciseStartup(paused = false, httpOnly = true)

    @Test fun staticHttpControlAdvances() = exerciseStartup(paused = false, staticControl = true)

    private fun exerciseStartup(paused: Boolean, httpOnly: Boolean = false, staticControl: Boolean = false) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = File(context.cacheDir, "torrent-http-startup-${UUID.randomUUID()}")
        val seed = File(root, "seed")
        assertTrue(seed.mkdirs())
        val name = "synthetic.mp4"
        val bytes = instrumentation.context.assets.open("synthetic-playback.mp4").use { it.readBytes() }
        File(seed, name).writeBytes(bytes)
        val pieceLength = 16 * 1024
        val hashes = ByteArrayOutputStream().apply {
            for (offset in bytes.indices step pieceLength) {
                val end = minOf(offset + pieceLength, bytes.size)
                write(MessageDigest.getInstance("SHA-1").digest(bytes.copyOfRange(offset, end)))
            }
        }.toByteArray()
        val metadata = ByteArrayOutputStream().apply {
            write("d4:infod6:lengthi${bytes.size}e4:name${name.length}:$name".toByteArray(Charsets.US_ASCII))
            write("12:piece lengthi${pieceLength}e6:pieces${hashes.size}:".toByteArray(Charsets.US_ASCII))
            write(hashes)
            write("ee".toByteArray(Charsets.US_ASCII))
        }.toByteArray()
        val torrentFile = File(root, "synthetic.torrent").apply { writeBytes(metadata) }
        val ready = CountDownLatch(1)
        val readyAt = AtomicLong()
        val torrent = AtomicReference<Torrent>()
        val failure = AtomicReference<Exception>()
        val options = TorrentOptions.Builder().saveLocation(seed).prepareSize(pieceLength.toLong())
            .listenInterfaces("127.0.0.1:0").maxActiveDHT(0).build()
        val engine = TorrentStream.init(options)
        val listener = object : TorrentListener {
            override fun onStreamPrepared(torrent: Torrent) = Unit
            override fun onStreamStarted(torrent: Torrent) = Unit
            override fun onStreamReady(value: Torrent) {
                torrent.set(value)
                readyAt.set(SystemClock.elapsedRealtime())
                ready.countDown()
            }
            override fun onStreamError(value: Torrent?, error: Exception) {
                failure.set(error)
                ready.countDown()
            }
            override fun onStreamProgress(torrent: Torrent, status: StreamStatus) = Unit
            override fun onStreamStopped() = Unit
        }
        engine.addListener(listener)
        var server: TorrentStreamWebServer? = null
        var control: StaticVideoServer? = null
        try {
            engine.startStream(Uri.fromFile(torrentFile).toString())
            assertTrue("Torrent preparation timed out", ready.await(30, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Torrent preparation failed", it) }
            val verifiedTorrent = checkNotNull(torrent.get())
            val http = TorrentStreamWebServer("127.0.0.1", 0).also {
                it.setVideoTorrent(verifiedTorrent)
                it.start()
            }
            server = http
            val torrentUrl = checkNotNull(http.getStreamUrl())
            if (httpOnly) {
                verifyHttp(torrentUrl, bytes)
                return
            }
            val url = if (staticControl) {
                val static = StaticVideoServer(File(seed, name)).also { it.start() }
                control = static
                "http://127.0.0.1:${static.listeningPort}/video.mp4"
            } else torrentUrl
            assertEquals("http", URL(url).protocol)
            assertEquals("127.0.0.1", URL(url).host)
            val info = StreamInfo.forVideo(Movie().apply {
                videoId = "synthetic-http-startup"
                title = "Test pattern"
            }, url)
            val intent = Intent(context, VideoPlayerActivity::class.java)
                .putExtra(VideoPlayerActivity.INFO, info).apply {
                    if (paused) putExtra(PairingRuntime.HANDOFF_PAUSED, true)
                }
            val launchAt = SystemClock.elapsedRealtime()
            ActivityScenario.launch<VideoPlayerActivity>(intent).use { scenario ->
                fun playerSnapshot(): JSONObject {
                    var snapshot: JSONObject? = null
                    scenario.onActivity { activity ->
                        val player = activity.supportFragmentManager.findFragmentById(R.id.video_fragment) as VideoPlayerFragment
                        snapshot = JSONObject(player.getBenchmarkSnapshot())
                    }
                    return checkNotNull(snapshot)
                }
                fun awaitState(timeoutMs: Long = 45_000, predicate: (RemotePlaybackBridge.State) -> Boolean): RemotePlaybackBridge.State {
                    val deadline = SystemClock.elapsedRealtime() + timeoutMs
                    while (SystemClock.elapsedRealtime() < deadline) {
                        RemotePlaybackBridge.snapshot()?.takeIf(predicate)?.let { return it }
                        SystemClock.sleep(100)
                    }
                    throw AssertionError("Player did not reach expected state: ${RemotePlaybackBridge.snapshot()}")
                }
                val prepared = awaitState { it.ready && (!paused || !it.playing) }
                val preparedAt = SystemClock.elapsedRealtime()
                if (paused) {
                    SystemClock.sleep(500)
                    val held = checkNotNull(RemotePlaybackBridge.snapshot())
                    assertEquals(prepared.sessionId, held.sessionId)
                    assertFalse("Handoff should remain paused", held.playing)
                    assertTrue("Position advanced while paused", held.positionMs <= prepared.positionMs + 500)
                }
                val frameBeforePlay = paused && playerSnapshot().optBoolean("firstFrame")
                val playAt = if (paused) SystemClock.elapsedRealtime() else launchAt
                var frameAt: Long? = if (frameBeforePlay) playAt else null
                if (paused) RemotePlaybackBridge.play(prepared.sessionId)
                var nextSample = SystemClock.elapsedRealtime()
                var maxDirectPosition = 0L
                val advanced = awaitState(timeoutMs = 20_000) {
                    val now = SystemClock.elapsedRealtime()
                    if (now >= nextSample) {
                        val direct = playerSnapshot()
                        val position = direct.optLong("positionMs")
                        maxDirectPosition = maxOf(maxDirectPosition, position)
                        if (frameAt == null && direct.optBoolean("firstFrame")) frameAt = now
                        nextSample = now + 1000
                    }
                    it.sessionId == prepared.sessionId && it.playing && it.positionMs >= 1500
                }
                val advancedAt = SystemClock.elapsedRealtime()
                val finalDirect = playerSnapshot()
                maxDirectPosition = maxOf(maxDirectPosition, finalDirect.optLong("positionMs"))
                if (frameAt == null && finalDirect.optBoolean("firstFrame")) frameAt = advancedAt
                assertNotNull("LibVLC did not display a video frame", frameAt)
                assertTrue("Direct player clock did not advance", maxDirectPosition >= 1000)
                assertTrue("Playback did not advance", advanced.positionMs >= 1500)
                Log.i(TAG, "paused=$paused ready_to_advance_ms=${advancedAt - readyAt.get()} " +
                    "ready_to_player_ms=${preparedAt - readyAt.get()} " +
                    "launch_to_player_ms=${preparedAt - launchAt} " +
                    "play_to_first_frame_ms=${checkNotNull(frameAt) - playAt} first_frame_before_play=$frameBeforePlay " +
                    "play_to_advance_ms=${advancedAt - playAt} position_ms=${advanced.positionMs}")
            }
        } finally {
            control?.stop()
            server?.stop()
            engine.removeListener(listener)
            engine.stopStream()
            engine.pauseSession()
            root.deleteRecursively()
        }
    }

    private fun verifyHttp(url: String, expected: ByteArray) {
        fun request(method: String, range: String? = null, check: (HttpURLConnection) -> Unit) {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.connectTimeout = 5000
            connection.readTimeout = 10000
            if (range != null) connection.setRequestProperty("Range", range)
            try { check(connection) } finally { connection.disconnect() }
        }
        request("HEAD") {
            assertEquals(200, it.responseCode)
            assertEquals(expected.size.toString(), it.getHeaderField("Content-Length"))
        }
        val fullAt = SystemClock.elapsedRealtime()
        request("GET") {
            assertEquals(200, it.responseCode)
            it.inputStream.use { input -> assertArrayEquals(expected, input.readBytes()) }
        }
        val fullMs = SystemClock.elapsedRealtime() - fullAt
        val start = 16 * 1024
        val end = minOf(start + 16384, expected.size) - 1
        val rangeAt = SystemClock.elapsedRealtime()
        request("GET", "bytes=$start-$end") {
            assertEquals(206, it.responseCode)
            assertEquals("bytes $start-$end/${expected.size}", it.getHeaderField("Content-Range"))
            it.inputStream.use { input -> assertArrayEquals(expected.copyOfRange(start, end + 1), input.readBytes()) }
        }
        Log.i(TAG, "http_full_ms=$fullMs http_range_ms=${SystemClock.elapsedRealtime() - rangeAt}")
    }

    /** Static HTTP control uses the same server's range handling and the same asset. */
    private class StaticVideoServer(private val file: File) : SimpleWebServer("127.0.0.1", 0, true) {
        override fun serve(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response =
            serveFile("/video.mp4", session.headers, file, "video/mp4")
    }

    private companion object {
        const val TAG = "TorrentHttpStartupTest"
    }
}
