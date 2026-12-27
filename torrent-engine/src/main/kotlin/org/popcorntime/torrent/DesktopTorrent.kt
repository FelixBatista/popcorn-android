package org.popcorntime.torrent

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.Vectors
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack.bool_types
import org.popcorntime.shared.HttpByteRange
import org.popcorntime.shared.StartupBufferPolicy
import org.popcorntime.shared.StorageReserve
import org.popcorntime.shared.TorrentFiles
import org.popcorntime.shared.TorrentPieceBudget
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** Safe, URL-free information for callers to report when metadata cannot be acquired. */
class TorrentMetadataTimeoutException : IllegalStateException("Torrent metadata timed out")
class TorrentStorageException : IllegalStateException("Insufficient space for torrent storage")

/** Owns one desktop torrent and its loopback range server. Use from a background thread. */
class DesktopTorrent(
    private val source: String,
    private val directory: File,
    private val requestedIndex: Int? = null,
    private val localOnly: Boolean = false,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val session = run { NativeTorrentLibrary.configure(); SessionManager() }
    private val workers = Executors.newFixedThreadPool(3)
    private var server: HttpServer? = null
    private var handle: TorrentHandle? = null
    private var info: TorrentInfo? = null
    // getTorrentInfo() wraps data owned by these native parameters.
    private var metadataParams: AddTorrentParams? = null
    private var index = -1
    private var selectedFile: File? = null
    private var url: String? = null
    @Volatile private var startupProgress = 0f
    private val priorityLock = Any()
    private var playbackWindow = IntRange.EMPTY
    private val probes = mutableMapOf<Long, IntRange>()
    private var probeSequence = 0L
    private val urgentPieces = mutableSetOf<Int>()

    /** Signal cancellation without waiting for start() or an HTTP reader to finish. */
    fun cancel() { cancelled.set(true) }

    /** Stop downloads at the shared disk reserve without deleting any files. */
    fun ensureStorage() {
        val available = try { directory.usableSpace } catch (_: SecurityException) { 0L }
        if (!StorageReserve.canWrite(available)) {
            cancelled.set(true)
            runCatching { handle?.pause() }
            throw TorrentStorageException()
        }
    }

    private fun checkActive() {
        if (closed.get() || cancelled.get() || Thread.currentThread().isInterrupted) throw CancellationException()
    }

    /** Keep the magnet in this session after metadata arrives, avoiding a second peer discovery. */
    private fun loadMagnet(): TorrentInfo {
        val error = error_code()
        val params = AddTorrentParams(libtorrent.parse_magnet_uri(source, error))
        require(error.value() == 0) { "Invalid magnet" }
        params.savePath = directory.canonicalPath
        params.flags = params.flags.and_(TorrentFlags.AUTO_MANAGED.inv())
            .and_(TorrentFlags.PAUSED.inv()).or_(TorrentFlags.UPLOAD_MODE)
        val hash = params.infoHashes.best
        session.swig().async_add_torrent(params.swig())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(75)
        while (System.nanoTime() < deadline) {
            checkActive()
            val active = session.find(hash)
            if (active != null && active.isValid) {
                handle = active
                // torrentFile() wraps a native pointer and must not be called before metadata exists.
                if (active.status().hasMetadata()) {
                    val metadata = active.torrentFile()
                    if (metadata != null && metadata.isValid) return metadata
                }
            }
            Thread.sleep(100)
        }
        throw TorrentMetadataTimeoutException()
    }

    @Synchronized
    fun start(): String {
        checkActive()
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create download directory" }
        ensureStorage()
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
        val magnet = if (source.startsWith("magnet:")) loadMagnet() else null
        var localParams: AddTorrentParams? = null
        val torrent = if (magnet != null) magnet else {
            val metadata: ByteArray = when {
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
            require(metadata.isNotEmpty() && metadata.size <= 32 * 1024 * 1024) { "Invalid torrent metadata" }
            checkActive()
            val error = error_code()
            val params = AddTorrentParams(add_torrent_params.load_torrent_buffer(Vectors.bytes2byte_vector(metadata), error))
            require(error.value() == 0) { "Invalid torrent metadata" }
            // Retain tracker and v2 information from the original metadata.
            val info = params.torrentInfo ?: error("Invalid torrent metadata")
            metadataParams = params
            localParams = params
            info
        }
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
        localParams?.let { addLocalTorrent(it, torrent, localOnly) }
        val active = handle ?: error("Cannot start torrent")
        val priorities = Array(files.numFiles()) { if (it == index) Priority.DEFAULT else Priority.IGNORE }
        active.prioritizeFiles(priorities)
        active.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        active.unsetFlags(TorrentFlags.UPLOAD_MODE)
        active.resume()
        prioritizeFileEnd(active, torrent, files.fileOffset(index), files.fileSize(index))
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

    private fun addLocalTorrent(params: AddTorrentParams, torrent: TorrentInfo, onlyLocal: Boolean) {
        params.savePath = directory.canonicalPath
        params.flags = params.flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (onlyLocal) {
            params.trackers = emptyList()
            params.urlSeeds = emptyList()
            params.setDhtNodes(emptyList())
            params.flags = params.flags.or_(TorrentFlags.DISABLE_DHT)
                .or_(TorrentFlags.DISABLE_LSD).or_(TorrentFlags.DISABLE_PEX)
        }
        // Avoid downloading other files before the selected file is known.
        params.flags = params.flags.or_(TorrentFlags.UPLOAD_MODE)
        session.swig().async_add_torrent(params.swig())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < deadline) {
            checkActive()
            val active = session.find(torrent.infoHash())
            if (active != null && active.isValid) { handle = active; return }
            Thread.sleep(100)
        }
        error("Cannot start torrent")
    }

    /** Wait for a verified prefix, prioritizing it and the MP4 trailer while it downloads. */
    fun awaitStartupBuffer(timeout: Long, unit: TimeUnit): Boolean {
        require(timeout >= 0)
        val torrent = info ?: return false
        val active = handle ?: return false
        val files = torrent.files()
        val fileOffset = files.fileOffset(index)
        val fileSize = files.fileSize(index)
        val pieceLength = torrent.pieceLength()
        val first = (fileOffset / pieceLength).toInt()
        val count = StartupBufferPolicy.pieceCount(null, fileSize, pieceLength, fileOffset)
        val last = first + count - 1
        prioritizeWindow(0, startup = true)
        val deadline = System.nanoTime() + unit.toNanos(timeout).coerceAtMost(TimeUnit.DAYS.toNanos(1))
        var nextStorageCheck = 0L
        while (!closed.get() && !cancelled.get() && !Thread.currentThread().isInterrupted) {
            val now = System.nanoTime()
            if (now >= nextStorageCheck) {
                ensureStorage()
                nextStorageCheck = now + TimeUnit.SECONDS.toNanos(1)
            }
            var verified = 0L
            var total = 0L
            for (piece in first..last) {
                val start = maxOf(fileOffset, piece.toLong() * pieceLength)
                val end = minOf(fileOffset + fileSize, (piece.toLong() + 1) * pieceLength)
                val bytes = (end - start).coerceAtLeast(0)
                total += bytes
                if (active.havePiece(piece)) verified += bytes
            }
            startupProgress = if (total > 0) (verified.toDouble() / total).toFloat() else 0f
            if (verified == total && total > 0) {
                prioritizeWindow(0)
                return true
            }
            if (System.nanoTime() >= deadline) break
            Thread.sleep(100)
        }
        return false
    }

    fun startupBufferProgress(): Float = startupProgress

    private fun prioritizeFileEnd(active: TorrentHandle, torrent: TorrentInfo, fileOffset: Long, fileSize: Long) {
        val length = torrent.pieceLength()
        val first = (fileOffset / length).toInt()
        val last = ((fileOffset + fileSize - 1) / length).toInt()
        synchronized(priorityLock) {
            for (piece in last downTo maxOf(first, last - 1)) {
                if (!active.havePiece(piece)) {
                    active.piecePriority(piece, Priority.TOP_PRIORITY)
                    active.setPieceDeadline(piece, 1000)
                    urgentPieces.add(piece)
                }
            }
        }
    }

    /** Keep a bounded window near playback and independent short ranges for demuxer probes. */
    private fun prioritizeWindow(offset: Long, probe: Long? = null, startup: Boolean = false) {
        val torrent = info ?: return
        val active = handle ?: return
        val files = torrent.files()
        val fileOffset = files.fileOffset(index)
        val fileSize = files.fileSize(index)
        if (offset !in 0 until fileSize) return
        val length = torrent.pieceLength()
        val first = ((fileOffset + offset) / length).toInt()
        val last = ((fileOffset + fileSize - 1) / length).toInt()
        val count = when {
            startup -> StartupBufferPolicy.pieceCount(null, fileSize, length, fileOffset)
            probe != null -> 4
            else -> TorrentPieceBudget.count(8L * 1024 * 1024, length, 4, 24)
        }
        val wanted = first..minOf(last.toLong(), first.toLong() + count - 1).toInt()
        synchronized(priorityLock) {
            val previous = if (probe == null) playbackWindow else probes[probe] ?: IntRange.EMPTY
            if (probe == null) playbackWindow = wanted else probes[probe] = wanted
            for (piece in previous) {
                if (piece !in wanted && piece !in playbackWindow && probes.values.none { piece in it } &&
                    piece < last - 1 && urgentPieces.remove(piece)) {
                    active.resetPieceDeadline(piece)
                    active.piecePriority(piece, Priority.DEFAULT)
                }
            }
            wanted.forEachIndexed { order, piece ->
                if (!active.havePiece(piece)) {
                    active.piecePriority(piece, Priority.TOP_PRIORITY)
                    active.setPieceDeadline(piece, 1000 + order * 200)
                    urgentPieces.add(piece)
                }
            }
        }
    }

    private fun openProbe(): Long = synchronized(priorityLock) {
        if (probes.size >= 16) throw java.io.IOException("Too many concurrent torrent probes")
        (++probeSequence).also { probes[it] = IntRange.EMPTY }
    }

    private fun closeProbe(id: Long) {
        val active = handle ?: return
        val torrent = info ?: return
        val files = torrent.files()
        val last = ((files.fileOffset(index) + files.fileSize(index) - 1) / torrent.pieceLength()).toInt()
        synchronized(priorityLock) {
            for (piece in probes.remove(id) ?: IntRange.EMPTY) {
                if (piece !in playbackWindow && probes.values.none { piece in it } && piece < last - 1 && urgentPieces.remove(piece)) {
                    active.resetPieceDeadline(piece)
                    active.piecePriority(piece, Priority.DEFAULT)
                }
            }
        }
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
        // Short byte ranges are often metadata probes near the end of an MP4.
        val isProbe = range != null && (end - start + 1 <= 4L * torrent.pieceLength() ||
            start >= size - 2L * torrent.pieceLength())
        val probe = if (isProbe) openProbe() else null
        try {
            exchange.sendResponseHeaders(if (range == null) 200 else 206, end - start + 1)
            exchange.responseBody.use { output ->
                var offset = start
                var previousPiece = -1
                val buffer = ByteArray(64 * 1024)
                while (offset <= end && !closed.get() && !cancelled.get()) {
                    val absolute = files.fileOffset(index) + offset
                    val piece = (absolute / torrent.pieceLength()).toInt()
                    if (piece != previousPiece) {
                        prioritizeWindow(offset, probe)
                        previousPiece = piece
                    }
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
                    while (!closed.get() && !cancelled.get() && !active.havePiece(piece) &&
                        System.nanoTime() < deadline) Thread.sleep(100)
                    if (closed.get() || cancelled.get() || !active.havePiece(piece)) return
                    val pieceEnd = TorrentFiles.pieceEnd(files.fileOffset(index), size, torrent.pieceLength(), offset)
                    val count = minOf(buffer.size.toLong(), end - offset + 1, pieceEnd - offset).toInt()
                    while (!file.isFile && !closed.get() && !cancelled.get() && System.nanoTime() < deadline) Thread.sleep(100)
                    if (!file.isFile || closed.get() || cancelled.get()) return
                    RandomAccessFile(file, "r").use { input ->
                        input.seek(offset)
                        val read = input.read(buffer, 0, count)
                        if (read <= 0) return
                        output.write(buffer, 0, read)
                        offset += read
                    }
                }
            }
        } finally {
            if (probe != null) closeProbe(probe)
            exchange.close()
        }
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
        cancelled.set(true)
        server?.stop(0)
        workers.shutdownNow()
        // Native handles must outlive the HTTP workers that access them.
        var interrupted = Thread.interrupted()
        try {
            try { workers.awaitTermination(5, TimeUnit.SECONDS) }
            catch (_: InterruptedException) { interrupted = true }
            handle?.let { if (it.isValid) session.remove(it) }
            if (session.isRunning) session.stop()
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
