package org.popcorntime.web

import com.sun.net.httpserver.HttpServer
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack.bool_types
import org.popcorntime.shared.TitleType
import org.popcorntime.torrent.DesktopTorrent
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Browser-test-only peer and tracker. They listen exclusively on loopback. */
private fun loopbackSettings(port: Int = 0) = SettingsPack.defaultSettings().apply {
    setEnableDht(false)
    setEnableLsd(false)
    setDhtBootstrapNodes("")
    listenInterfaces("127.0.0.1:$port")
    setBoolean(bool_types.enable_upnp.swigValue(), false)
    setBoolean(bool_types.enable_natpmp.swigValue(), false)
    setBoolean(bool_types.enable_ip_notifier.swigValue(), false)
    // Only the test peer talks to this deliberately local tracker.
    setBoolean(bool_types.ssrf_mitigation.swigValue(), false)
}

private fun startLocalEngine(engine: DesktopTorrent) {
    val field = DesktopTorrent::class.java.getDeclaredField("session")
    field.isAccessible = true
    (field.get(engine) as SessionManager).start(SessionParams(loopbackSettings()))
}

/**
 * Starts the real web application with a synthetic torrent served by a local peer.
 * No production configuration permits loopback trackers or uses this factory.
 */
fun main() {
    val root = Path.of(requireNotNull(System.getenv("BROWSER_FIXTURE_DIR")))
    val webRoot = Path.of(requireNotNull(System.getenv("BROWSER_FIXTURE_WEB_ROOT")))
    val port = requireNotNull(System.getenv("BROWSER_FIXTURE_PORT")).toInt()
    val video = System.getenv("BROWSER_FIXTURE_VIDEO")?.let(Path::of) ?: root.resolve("video.mp4")
    val webm = video.fileName.toString().endsWith(".webm", true)
    val mediaName = if (webm) "fixture.webm" else "fixture.mp4"
    val content = Files.readAllBytes(video)
    val seedDir = Files.createDirectories(root.resolve("seed"))
    Files.write(seedDir.resolve(mediaName), content)
    val peerPort = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    val executor = Executors.newCachedThreadPool()
    val tracker = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    tracker.executor = executor
    tracker.createContext("/announce") { exchange ->
        try {
            // Leave enough time for the browser to observe the preparation screen.
            Thread.sleep(1500)
            val peer = byteArrayOf(127, 0, 0, 1, (peerPort shr 8).toByte(), peerPort.toByte())
            val reply = "d8:intervali2e5:peers6:".toByteArray() + peer + "e".toByteArray()
            exchange.responseHeaders.set("Content-Type", "text/plain")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        } catch (_: Exception) {
            // The browser may cancel while an announce is in flight.
        } finally { exchange.close() }
    }
    tracker.start()
    // Construction loads the packaged native library before the test seeder starts.
    DesktopTorrent("", root.resolve("unused").toFile()).close()
    val digest = MessageDigest.getInstance("SHA-1")
    val pieceLength = 16_384
    val hashes = (content.indices step pieceLength).flatMap { offset ->
        digest.update(content, offset, minOf(pieceLength, content.size - offset))
        digest.digest().asIterable()
    }.toByteArray()
    val info = ("d6:lengthi${content.size}e4:name${mediaName.length}:$mediaName" +
        "12:piece lengthi${pieceLength}e6:pieces${hashes.size}:").toByteArray() + hashes + "e".toByteArray()
    val metadata = "d4:info".toByteArray() + info + "e".toByteArray()
    val hash = digest.digest(info).joinToString("") { "%02x".format(it) }
    val seeder = SessionManager()
    seeder.start(SessionParams(loopbackSettings(peerPort)))
    val torrent = TorrentInfo(metadata)
    seeder.download(torrent, seedDir.toFile())
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
    while (System.nanoTime() < deadline) {
        val handle = seeder.find(torrent.infoHash())
        if (handle != null && handle.isValid && handle.status().isSeeding) break
        Thread.sleep(100)
    }
    val handle = seeder.find(torrent.infoHash())
    check(handle != null && handle.isValid && handle.status().isSeeding) { "Local peer did not start" }
    val announce = URLEncoder.encode("http://127.0.0.1:${tracker.address.port}/announce", StandardCharsets.UTF_8)
    val magnet = "magnet:?xt=urn:btih:$hash&tr=$announce"
    val catalog = FixtureProvider(root.resolve("catalog.json"))
    val provider = object : MediaProvider by catalog {
        override fun streams(type: TitleType, id: String): List<PlayableSource> =
            if (type == TitleType.MOVIE && id == "tt90000001")
                listOf(PlayableSource(
                    if (webm) "Torrent sintético 360p WebM VP8" else "Torrent sintético 360p MP4 H.264",
                    magnet = magnet, filename = mediaName, seeds = 64))
            else emptyList()
    }
    val sessions = Sessions(root.resolve("data"), torrentFactory = { location, downloads, index, localOnly, observer ->
        DesktopTorrent(location, downloads, index, localOnly, observer).also(::startLocalEngine)
    })
    val app = HttpApp(provider, SourceRegistry(), sessions, webRoot, "")
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 32)
    val webExecutor = Executors.newFixedThreadPool(16)
    server.executor = webExecutor
    server.createContext("/") { exchange -> app.handle(exchange) }
    Runtime.getRuntime().addShutdownHook(Thread {
        server.stop(0)
        sessions.close()
        seeder.stop()
        tracker.stop(0)
        webExecutor.shutdownNow()
        executor.shutdownNow()
    })
    server.start()
    println("Synthetic browser torrent fixture ready")
}
