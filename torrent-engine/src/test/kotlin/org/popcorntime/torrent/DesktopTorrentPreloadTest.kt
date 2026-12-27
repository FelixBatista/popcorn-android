package org.popcorntime.torrent

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.*
import org.junit.Test
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.swig.settings_pack.bool_types
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.popcorntime.shared.StartupBufferPolicy

private fun loopbackSettings(port: Int = 0) = SettingsPack.defaultSettings().apply {
    setEnableDht(false)
    setEnableLsd(false)
    setDhtBootstrapNodes("")
    listenInterfaces("127.0.0.1:$port")
    setBoolean(bool_types.enable_upnp.swigValue(), false)
    setBoolean(bool_types.enable_natpmp.swigValue(), false)
    setBoolean(bool_types.enable_ip_notifier.swigValue(), false)
    // The test deliberately hosts its tracker and web seed on loopback.
    setBoolean(bool_types.ssrf_mitigation.swigValue(), false)
}

/** Limit the production engine's native session to test-local discovery and listeners. */
private fun startLoopbackSession(engine: DesktopTorrent) {
    val field = DesktopTorrent::class.java.getDeclaredField("session")
    field.isAccessible = true
    val session = field.get(engine) as SessionManager
    session.start(SessionParams(loopbackSettings()))
}

/** A loopback-only web seed with no pre-existing media or external trackers. */
class DesktopTorrentPreloadTest {
    private class Fixture : AutoCloseable {
        val root = Files.createTempDirectory("popcorn-preload-test")
        val data = ByteArray(3 * 1024 * 1024 + 97) { ((it * 31 + 7) % 251).toByte() }
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val engine: DesktopTorrent

        init {
            server.executor = executor
            server.createContext("/fixture.mp4") { exchange ->
                try {
                    requested.countDown()
                    if (!release.await(30, TimeUnit.SECONDS)) return@createContext
                    val range = exchange.requestHeaders.getFirst("Range")
                    val match = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
                    if (range != null && match == null) {
                        exchange.sendResponseHeaders(416, -1)
                        return@createContext
                    }
                    val first = match?.groupValues?.get(1)?.toInt() ?: 0
                    val last = match?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.toInt()
                        ?.coerceAtMost(data.lastIndex) ?: data.lastIndex
                    if (first !in data.indices || last < first) {
                        exchange.sendResponseHeaders(416, -1)
                        return@createContext
                    }
                    exchange.responseHeaders.set("Accept-Ranges", "bytes")
                    if (range != null) exchange.responseHeaders.set("Content-Range", "bytes $first-$last/${data.size}")
                    exchange.sendResponseHeaders(if (range == null) 200 else 206, (last - first + 1).toLong())
                    exchange.responseBody.use { it.write(data, first, last - first + 1) }
                } finally { exchange.close() }
            }
            server.start()
            val pieceLength = 16_384
            val digest = MessageDigest.getInstance("SHA-1")
            val hashes = (data.indices step pieceLength).flatMap { offset ->
                digest.update(data, offset, minOf(pieceLength, data.size - offset))
                digest.digest().asIterable()
            }.toByteArray()
            val seed = "http://127.0.0.1:${server.address.port}/fixture.mp4"
            val metadata = ("d4:infod6:lengthi${data.size}e4:name11:fixture.mp4" +
                "12:piece lengthi${pieceLength}e6:pieces${hashes.size}:").toByteArray() + hashes +
                ("e8:url-list${seed.length}:${seed}e").toByteArray()
            val torrent = root.resolve("fixture.torrent")
            Files.write(torrent, metadata)
            val downloads = root.resolve("downloads")
            Files.createDirectories(downloads)
            engine = DesktopTorrent(torrent.toUri().toString(), downloads.toFile())

            // Start the native session with discovery disabled before DesktopTorrent starts it.
            // The test torrent has no trackers and its only web seed is loopback.
            startLoopbackSession(engine)
        }

        override fun close() {
            release.countDown()
            engine.close()
            server.stop(0)
            executor.shutdownNow()
            root.toFile().deleteRecursively()
        }
    }

    /** A magnet whose sole tracker and seeder are bound to loopback. */
    private class MagnetFixture(
        blockAnnounce: Boolean = false,
        failAnnounce: Boolean = false,
        preferRoutedInterfaces: Boolean = false,
        observer: ((TorrentObservation) -> Unit)? = null,
    ) : AutoCloseable {
        val root = Files.createTempDirectory("popcorn-magnet-test")
        val data = ByteArray(3 * 1024 * 1024 + 97) { ((it * 17 + 3) % 251).toByte() }
        val announced = CountDownLatch(1)
        private val announceGate = CountDownLatch(if (blockAnnounce) 1 else 0)
        private val port = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        private val executor = Executors.newCachedThreadPool()
        private val tracker = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val seeder: SessionManager
        val engine: DesktopTorrent

        init {
            NativeTorrentLibrary.configure()
            tracker.executor = executor
            tracker.createContext("/announce") { exchange ->
                try {
                    announced.countDown()
                    if (!announceGate.await(30, TimeUnit.SECONDS)) return@createContext
                    if (failAnnounce) {
                        exchange.sendResponseHeaders(503, -1)
                        return@createContext
                    }
                    val peerPort = port
                    val compactPeer = byteArrayOf(127, 0, 0, 1, (peerPort shr 8).toByte(), peerPort.toByte())
                    val response = "d8:intervali2e5:peers6:".toByteArray() + compactPeer + "e".toByteArray()
                    exchange.responseHeaders.set("Content-Type", "text/plain")
                    exchange.sendResponseHeaders(200, response.size.toLong())
                    exchange.responseBody.use { it.write(response) }
                } finally { exchange.close() }
            }
            tracker.start()
            val seedDir = Files.createDirectories(root.resolve("seed"))
            Files.write(seedDir.resolve("fixture.mp4"), data)
            val pieceLength = 16_384
            val digest = MessageDigest.getInstance("SHA-1")
            val hashes = (data.indices step pieceLength).flatMap { offset ->
                digest.update(data, offset, minOf(pieceLength, data.size - offset))
                digest.digest().asIterable()
            }.toByteArray()
            val info = ("d6:lengthi${data.size}e4:name11:fixture.mp4" +
                "12:piece lengthi${pieceLength}e6:pieces${hashes.size}:").toByteArray() + hashes + "e".toByteArray()
            val metadata = "d4:info".toByteArray() + info + "e".toByteArray()
            val hash = digest.digest(info).joinToString("") { "%02x".format(it) }
            seeder = SessionManager()
            seeder.start(SessionParams(loopbackSettings(port)))
            val torrent = TorrentInfo(metadata)
            seeder.download(torrent, seedDir.toFile())
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            while (System.nanoTime() < deadline) {
                val handle = seeder.find(torrent.infoHash())
                if (handle != null && handle.isValid && handle.status().isSeeding) break
                Thread.sleep(100)
            }
            val handle = seeder.find(torrent.infoHash())
            if (handle == null || !handle.isValid || !handle.status().isSeeding) {
                seeder.stop()
                tracker.stop(0)
                executor.shutdownNow()
                root.toFile().deleteRecursively()
                error("O peer local não iniciou")
            }
            val announce = URLEncoder.encode("http://127.0.0.1:${tracker.address.port}/announce", StandardCharsets.UTF_8)
            engine = DesktopTorrent("magnet:?xt=urn:btih:$hash&tr=$announce", root.resolve("downloads").toFile(),
                observer = observer, preferRoutedInterfaces = preferRoutedInterfaces)
            startLoopbackSession(engine)
        }

        override fun close() {
            announceGate.countDown()
            engine.cancel()
            engine.close()
            seeder.stop()
            tracker.stop(0)
            executor.shutdownNow()
            root.toFile().deleteRecursively()
        }
    }

    @Test(timeout = 60_000) fun waitsForVerifiedPrefixAndServesSeekRanges() {
        Fixture().use { fixture ->
            val url = fixture.engine.start()
            assertTrue("O motor deve buscar dados ausentes no web seed", fixture.requested.await(20, TimeUnit.SECONDS))
            assertFalse("A espera não deve considerar dados ausentes prontos", fixture.engine.awaitStartupBuffer(200, TimeUnit.MILLISECONDS))
            assertEquals(0f, fixture.engine.startupBufferProgress(), .001f)
            fixture.release.countDown()
            assertTrue("O prefixo verificado deve ficar pronto", fixture.engine.awaitStartupBuffer(25, TimeUnit.SECONDS))
            assertEquals(1f, fixture.engine.startupBufferProgress(), .001f)

            val first = 2_800_000
            val last = 2_850_000
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Range", "bytes=$first-$last")
            try {
                assertEquals(206, connection.responseCode)
                assertEquals("bytes $first-$last/${fixture.data.size}", connection.getHeaderField("Content-Range"))
                assertArrayEquals(fixture.data.copyOfRange(first, last + 1), connection.inputStream.use { it.readBytes() })
            } finally { connection.disconnect() }
        }
    }

    @Test(timeout = 45_000) fun cancellationReleasesPendingStartupWait() {
        Fixture().use { fixture ->
            fixture.engine.start()
            assertTrue(fixture.requested.await(20, TimeUnit.SECONDS))
            val worker = Executors.newSingleThreadExecutor()
            try {
                val entered = CountDownLatch(1)
                val wait = worker.submit<Boolean> {
                    entered.countDown()
                    fixture.engine.awaitStartupBuffer(30, TimeUnit.SECONDS)
                }
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                fixture.engine.cancel()
                assertFalse(wait.get(3, TimeUnit.SECONDS))
            } finally { worker.shutdownNow() }
        }
    }

    @Test(timeout = 75_000) fun magnetDiscoversLocalPeerAndPlaysVerifiedRange() {
        val events = CopyOnWriteArrayList<TorrentObservation>()
        // A pre-started loopback fixture must retain its settings even when routing is preferred.
        MagnetFixture(preferRoutedInterfaces = true, observer = { events.add(it) }).use { fixture ->
            val url = fixture.engine.start()
            assertTrue("O magnet deve consultar o tracker local", fixture.announced.await(2, TimeUnit.SECONDS))
            assertTrue("O prefixo do peer local deve ser verificado", fixture.engine.awaitStartupBuffer(30, TimeUnit.SECONDS))
            assertEquals(listOf("starting", "metadata", "buffering", "ready"), events.map { it.phase }.distinct())
            assertEquals(1f, events.last().progress, .001f)
            assertEquals(1, events.last().discovery.trackersAccepted)
            assertEquals(false, events.last().discovery.dhtRunning)
            assertTrue("O tracker deve informar o peer local", (events.last().discovery.trackerPeers ?: 0) > 0)
            assertTrue("A sessão deve registrar a transferência de dados", (events.last().discovery.payloadBytes ?: 0) > 0)
            assertTrue((events.last().discovery.seeds ?: -1) >= 0)
            assertTrue((events.last().discovery.payloadRate ?: -1) >= 0)
            assertTrue(events.filter { it.phase != "ready" }.all { it.progress in 0f..1f })
            val first = 2_500_000
            val last = first + 65_536
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Range", "bytes=$first-$last")
            try {
                assertEquals(206, connection.responseCode)
                assertArrayEquals(fixture.data.copyOfRange(first, last + 1), connection.inputStream.use { it.readBytes() })
            } finally { connection.disconnect() }
        }
    }

    @Test(timeout = 30_000) fun loopbackListenersCanUseEphemeralPorts() {
        NativeTorrentLibrary.configure()
        val first = SessionManager()
        val second = SessionManager()
        try {
            first.start(SessionParams(loopbackSettings()))
            second.start(SessionParams(loopbackSettings()))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while ((!first.swig().is_listening() || !second.swig().is_listening()) && System.nanoTime() < deadline) Thread.sleep(20)
            val firstPort = first.swig().listen_port()
            val secondPort = second.swig().listen_port()
            assertTrue(firstPort > 0)
            assertTrue(secondPort > 0)
            assertNotEquals(firstPort, secondPort)
        } finally {
            if (first.isRunning) first.stop()
            if (second.isRunning) second.stop()
        }
    }

    @Test(timeout = 45_000) fun cancellationInterruptsMagnetMetadataDiscovery() {
        val observedTracker = CountDownLatch(1)
        val events = CopyOnWriteArrayList<TorrentObservation>()
        MagnetFixture(blockAnnounce = true, observer = {
            events.add(it)
            if (it.discovery.trackersAccepted == 1) observedTracker.countDown()
        }).use { fixture ->
            val worker = Executors.newSingleThreadExecutor()
            try {
                val start = worker.submit<String> { fixture.engine.start() }
                assertTrue("O magnet deve consultar o tracker local", fixture.announced.await(15, TimeUnit.SECONDS))
                assertTrue("A descoberta deve expor o tracker agregado", observedTracker.await(5, TimeUnit.SECONDS))
                assertEquals("metadata", events.last().phase)
                assertEquals(0, events.last().discovery.peers)
                fixture.engine.cancel()
                val failure = assertThrows(ExecutionException::class.java) { start.get(3, TimeUnit.SECONDS) }
                assertTrue(failure.cause is java.util.concurrent.CancellationException)
                assertFalse(events.any { it.phase == "ready" })
            } finally { worker.shutdownNow() }
        }
    }

    @Test(timeout = 45_000) fun trackerFailureDoesNotAbortOrRestartDiscovery() {
        val errorSeen = CountDownLatch(1)
        val events = CopyOnWriteArrayList<TorrentObservation>()
        MagnetFixture(failAnnounce = true, observer = {
            events.add(it)
            if ((it.discovery.trackerErrors ?: 0) > 0) errorSeen.countDown()
        }).use { fixture ->
            val worker = Executors.newSingleThreadExecutor()
            try {
                val start = worker.submit<String> { fixture.engine.start() }
                assertTrue("O tracker local deve receber a consulta", fixture.announced.await(15, TimeUnit.SECONDS))
                assertTrue("O erro deve aparecer somente como contagem", errorSeen.await(10, TimeUnit.SECONDS))
                assertFalse("Um erro isolado não encerra a descoberta", start.isDone)
                assertEquals("metadata", events.last().phase)
                assertEquals(1, events.last().discovery.trackersAccepted)
                assertEquals(0, events.last().discovery.seeds)
                assertEquals(0L, events.last().discovery.payloadBytes)
                assertEquals(0, events.last().discovery.payloadRate)
                fixture.engine.cancel()
                val failure = assertThrows(ExecutionException::class.java) { start.get(3, TimeUnit.SECONDS) }
                assertTrue(failure.cause is java.util.concurrent.CancellationException)
                assertFalse(events.any { it.phase == "ready" })
            } finally { worker.shutdownNow() }
        }
    }

    @Test(timeout = 45_000) fun outOfOrderPiecesDoNotCountAsStartupPrefix() {
        val root = Files.createTempDirectory("popcorn-out-of-order")
        val pieceLength = 16_384
        val data = ByteArray(20 * pieceLength) { ((it * 13 + 19) % 251).toByte() }
        val digest = MessageDigest.getInstance("SHA-1")
        val hashes = (data.indices step pieceLength).flatMap { offset ->
            digest.update(data, offset, pieceLength)
            digest.digest().asIterable()
        }.toByteArray()
        val metadata = ("d4:infod6:lengthi${data.size}e4:name11:fixture.mp4" +
            "12:piece lengthi${pieceLength}e6:pieces${hashes.size}:").toByteArray() + hashes + "ee".toByteArray()
        val torrent = root.resolve("fixture.torrent")
        Files.write(torrent, metadata)
        try {
            DesktopTorrent(torrent.toUri().toString(), root.resolve("downloads").toFile(), localOnly = true).use { engine ->
                val url = engine.start()
                val field = DesktopTorrent::class.java.getDeclaredField("handle").apply { isAccessible = true }
                val handle = field.get(engine) as TorrentHandle
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (handle.status().state() != TorrentStatus.State.DOWNLOADING && System.nanoTime() < deadline) Thread.sleep(20)
                assertEquals(TorrentStatus.State.DOWNLOADING, handle.status().state())
                fun addPiece(piece: Int) = handle.addPiece(piece, data.copyOfRange(piece * pieceLength, (piece + 1) * pieceLength))
                fun awaitPiece(piece: Int) {
                    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    while (!handle.havePiece(piece) && System.nanoTime() < end) Thread.sleep(20)
                    assertTrue("A peça $piece deve estar verificada", handle.havePiece(piece))
                }
                addPiece(19)
                addPiece(18)
                awaitPiece(19)
                awaitPiece(18)
                assertFalse(engine.awaitStartupBuffer(200, TimeUnit.MILLISECONDS))
                assertEquals(0f, engine.startupBufferProgress(), .001f)
                val count = StartupBufferPolicy.pieceCount(null, data.size.toLong(), pieceLength, 0)
                for (piece in (count - 1) downTo 0) addPiece(piece)
                assertTrue(engine.awaitStartupBuffer(15, TimeUnit.SECONDS))
                assertEquals(1f, engine.startupBufferProgress(), .001f)
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                connection.connectTimeout = 5_000
                connection.readTimeout = 10_000
                val first = 19 * pieceLength + 3
                connection.setRequestProperty("Range", "bytes=$first-${first + 100}")
                try {
                    assertEquals(206, connection.responseCode)
                    assertArrayEquals(data.copyOfRange(first, first + 101), connection.inputStream.use { it.readBytes() })
                } finally { connection.disconnect() }
            }
        } finally { root.toFile().deleteRecursively() }
    }
}
