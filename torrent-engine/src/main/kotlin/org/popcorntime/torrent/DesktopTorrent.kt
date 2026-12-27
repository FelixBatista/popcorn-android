package org.popcorntime.torrent

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.Vectors
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack.bool_types
import org.popcorntime.shared.HttpByteRange
import org.popcorntime.shared.TorrentFiles
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Owns one desktop torrent and its loopback range server. Use from a background thread. */
class DesktopTorrent(
    private val source: String,
    private val directory: File,
    private val requestedIndex: Int? = null,
    private val localOnly: Boolean = false,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val session = run { NativeTorrentLibrary.configure(); SessionManager() }
    private val workers = Executors.newFixedThreadPool(3)
    private var server: HttpServer? = null
    private var handle: TorrentHandle? = null
    private var info: TorrentInfo? = null
    private var index = -1
    private var selectedFile: File? = null
    private var url: String? = null

    @Synchronized
    fun start(): String {
        check(!closed.get())
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create download directory" }
        if (localOnly) {
            require(source.startsWith("file:")) { "Local-only torrents require a local file" }
            val settings = SettingsPack.defaultSettings()
            settings.setEnableDht(false)
            settings.setEnableLsd(false)
            settings.setDhtBootstrapNodes("")
            settings.listenInterfaces("")
            listOf(
                bool_types.enable_upnp,
                bool_types.enable_natpmp,
                bool_types.enable_ip_notifier,
                bool_types.enable_outgoing_tcp,
                bool_types.enable_incoming_tcp,
                bool_types.enable_outgoing_utp,
                bool_types.enable_incoming_utp,
            ).forEach { settings.setBoolean(it.swigValue(), false) }
            settings.setBoolean(bool_types.ban_web_seeds.swigValue(), true)
            session.start(SessionParams(settings))
        } else {
            session.start()
        }
        val metadata: ByteArray? = when {
            source.startsWith("magnet:") -> session.fetchMagnet(source, 30, directory)
            source.startsWith("file:") -> java.net.URI(source).toURL().openStream().use { it.readNBytes(32 * 1024 * 1024 + 1) }
            else -> {
                val uri = java.net.URI(source)
                require(uri.scheme == "https" || uri.scheme == "http") { "Unsupported torrent location" }
                val connection = uri.toURL().openConnection()
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.getInputStream().use { it.readNBytes(32 * 1024 * 1024 + 1) }
            }
        }
        check(metadata != null && metadata.isNotEmpty() && metadata.size <= 32 * 1024 * 1024) { "Torrent metadata unavailable" }
        check(!closed.get())
        // Preserve trackers, web seeds and v2 piece layers carried by add_torrent_params.
        val error = error_code()
        val params = AddTorrentParams(add_torrent_params.load_torrent_buffer(Vectors.bytes2byte_vector(metadata), error))
        check(error.value() == 0) { error.message() }
        val torrent = params.torrentInfo ?: error("Invalid torrent metadata")
        info = torrent
        val files = torrent.files()
        val names = Array(files.numFiles()) { files.fileName(it) }
        val sizes = LongArray(files.numFiles()) { if (files.padFileAt(it)) 0 else files.fileSize(it) }
        index = TorrentFiles.select(names, sizes, requestedIndex, true)
        check(index >= 0) { "No supported video in torrent" }
        val root = directory.canonicalFile
        val file = File(root, files.filePath(index)).canonicalFile
        check(file.toPath().startsWith(root.toPath())) { "Invalid torrent path" }
        selectedFile = file
        val priorities = Array(files.numFiles()) { Priority.IGNORE }
        priorities[index] = Priority.DEFAULT
        params.filePriorities(priorities)
        params.setSavePath(root.absolutePath)
        params.flags = params.flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (localOnly) {
            params.trackers = emptyList()
            params.urlSeeds = emptyList()
            params.setDhtNodes(emptyList())
            params.flags = params.flags.or_(TorrentFlags.DISABLE_DHT)
                .or_(TorrentFlags.DISABLE_LSD).or_(TorrentFlags.DISABLE_PEX)
        }
        session.swig().async_add_torrent(params.swig())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var current = session.find(torrent.infoHash())
        while ((current == null || !current.isValid) && !closed.get() && System.nanoTime() < deadline) {
            Thread.sleep(100)
            current = session.find(torrent.infoHash())
        }
        check(current != null && current.isValid && !closed.get()) { "Cannot start torrent" }
        handle = current
        val http = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        http.executor = workers
        http.createContext("/video") { exchange ->
            try {
                serve(exchange, file)
            } catch (_: Exception) {
                exchange.close()
            }
        }
        server = http
        http.start()
        return ("http://127.0.0.1:" + http.address.port + "/video").also { url = it }
    }

    private fun serve(exchange: HttpExchange, file: File) {
        val torrent = info ?: return exchange.close()
        val active = handle ?: return exchange.close()
        val files = torrent.files()
        val size = files.fileSize(index)
        val range = exchange.requestHeaders.getFirst("Range")
        val parsed = range?.let { HttpByteRange.parse(it, size) }
        if (size <= 0 || (range != null && parsed == null)) {
            exchange.responseHeaders.set("Content-Range", "bytes */$size")
            exchange.sendResponseHeaders(416, -1)
            return exchange.close()
        }
        val start = parsed?.start ?: 0L
        val end = parsed?.endInclusive ?: (size - 1)
        exchange.responseHeaders.set("Accept-Ranges", "bytes")
        exchange.responseHeaders.set("Content-Type", "application/octet-stream")
        if (range != null) exchange.responseHeaders.set("Content-Range", "bytes " + start + "-" + end + "/" + size)
        if (exchange.requestMethod == "HEAD") {
            exchange.responseHeaders.set("Content-Length", (end - start + 1).toString())
            exchange.sendResponseHeaders(if (range == null) 200 else 206, -1)
            return exchange.close()
        }
        if (exchange.requestMethod != "GET") {
            exchange.sendResponseHeaders(405, -1)
            return exchange.close()
        }
        exchange.sendResponseHeaders(if (range == null) 200 else 206, end - start + 1)
        exchange.responseBody.use { output ->
            var offset = start
            val buffer = ByteArray(64 * 1024)
            while (offset <= end && !closed.get()) {
                val absolute = files.fileOffset(index) + offset
                val piece = (absolute / torrent.pieceLength()).toInt()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
                if (!active.havePiece(piece)) {
                    active.piecePriority(piece, Priority.TOP_PRIORITY)
                    active.setPieceDeadline(piece, 0)
                }
                while (!closed.get() && !active.havePiece(piece) && System.nanoTime() < deadline) Thread.sleep(100)
                if (closed.get() || !active.havePiece(piece)) return
                val pieceEnd = TorrentFiles.pieceEnd(files.fileOffset(index), size, torrent.pieceLength(), offset)
                val count = minOf(buffer.size.toLong(), end - offset + 1, pieceEnd - offset).toInt()
                while (!file.isFile && !closed.get() && System.nanoTime() < deadline) Thread.sleep(100)
                if (!file.isFile || closed.get()) return
                RandomAccessFile(file, "r").use { input ->
                    input.seek(offset)
                    val read = input.read(buffer, 0, count)
                    if (read <= 0) return
                    output.write(buffer, 0, read)
                    offset += read
                }
            }
        }
        exchange.close()
    }

    fun streamUrl(): String? = url

    fun filePath(): String? = selectedFile?.absolutePath

    fun progress(): Float {
        val active = handle ?: return 0f
        val size = info?.files()?.fileSize(index) ?: return 0f
        return if (size == 0L) 0f else ((active.fileProgress().getOrNull(index) ?: 0L).toDouble() / size).coerceIn(0.0, 1.0).toFloat()
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        server?.stop(0)
        workers.shutdownNow()
        handle?.let { if (it.isValid) session.remove(it) }
        if (session.isRunning) session.stop()
    }
}
