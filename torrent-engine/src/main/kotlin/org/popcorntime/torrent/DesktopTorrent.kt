package org.popcorntime.torrent

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.StatsMetric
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
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.SessionStatsAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.popcorntime.shared.HttpByteRange
import org.popcorntime.shared.StartupBufferPolicy
import org.popcorntime.shared.StorageReserve
import org.popcorntime.shared.TorrentFiles
import org.popcorntime.shared.TorrentPieceBudget
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.StandardProtocolFamily
import java.nio.channels.DatagramChannel
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Logger

/** Safe, URL-free information for callers to report when metadata cannot be acquired. */
class TorrentMetadataTimeoutException : IllegalStateException("Torrent metadata timed out")
class TorrentStorageException : IllegalStateException("Insufficient space for torrent storage")
class TorrentInvalidMediaException : IllegalStateException("Invalid or unsupported torrent media")

/** Only aggregate measurements are exposed. A null value means it has not been measured. */
data class TorrentDiscovery(
    val peers: Int? = null,
    val dhtRunning: Boolean? = null,
    val dhtNodes: Long? = null,
    val trackersAccepted: Int? = null,
    val trackerReplies: Long? = null,
    val trackerErrors: Long? = null,
    val trackerPeers: Long? = null,
    val seeds: Int? = null,
    val payloadBytes: Long? = null,
    val payloadRate: Int? = null,
)

/** Preparation events are delivered in order on the preparation thread. */
data class TorrentObservation(val phase: String, val progress: Float, val discovery: TorrentDiscovery)

/** Ask the OS which source address it would route through, without sending a datagram. */
internal object TorrentListenRoutes {
    enum class Family { IPV4, IPV6 }

    private fun routeAddress(family: Family): InetAddress? {
        val protocol = if (family == Family.IPV4) StandardProtocolFamily.INET else StandardProtocolFamily.INET6
        val destination = if (family == Family.IPV4) byteArrayOf(1, 1, 1, 1) else
            byteArrayOf(0x26, 0x06, 0x47, 0x00, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x11)
        return DatagramChannel.open(protocol).use { channel ->
            channel.connect(InetSocketAddress(InetAddress.getByAddress(destination), 443))
            (channel.localAddress as? InetSocketAddress)?.address
        }
    }

    /** A null result keeps libtorrent's defaults when neither family has a usable route. */
    fun listenInterfaces(selectRoute: (Family) -> InetAddress? = ::routeAddress): String? {
        val endpoints = Family.entries.mapNotNull { family ->
            val address = try { selectRoute(family) }
            catch (_: IOException) { null }
            catch (_: SecurityException) { null }
            catch (_: UnsupportedOperationException) { null }
            if (address == null || address.isAnyLocalAddress || address.isLoopbackAddress ||
                address.isLinkLocalAddress || address.isMulticastAddress) return@mapNotNull null
            // Drop IPv6 scope IDs only for globally routed addresses. Link-local addresses are excluded above.
            val host = InetAddress.getByAddress(address.address).hostAddress
            when {
                family == Family.IPV4 && address is Inet4Address -> "$host:0"
                family == Family.IPV6 && address is Inet6Address -> "[$host]:0"
                else -> null
            }
        }
        return endpoints.takeIf { it.isNotEmpty() }?.joinToString(",")
    }
}

/** Owns one desktop torrent and its loopback range server. Use from a background thread. */
class DesktopTorrent(
    private val source: String,
    private val directory: File,
    private val requestedIndex: Int? = null,
    private val localOnly: Boolean = false,
    private val observer: ((TorrentObservation) -> Unit)? = null,
    private val preferRoutedInterfaces: Boolean = false,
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
    @Volatile private var observation = TorrentObservation("starting", 0f, TorrentDiscovery())
    private var published = false
    private var lastSampleNanos: Long? = null
    private var acceptedTrackers: Int? = null
    private var listenerInstalled = false
    private val trackerReplies = AtomicLong()
    private val trackerErrors = AtomicLong()
    private val trackerPeers = AtomicLong()
    private val listenSucceeded = AtomicLong()
    private val listenFailed = AtomicLong()
    private val measuredDhtNodes = AtomicLong(-1)
    private var loggedListenSucceeded = false
    private var loggedListenFailed = false
    private var loggedTrackerReply = false
    private var loggedTrackerError = false
    private var loggedPeer = false
    private val logger = Logger.getLogger(DesktopTorrent::class.java.name)
    // Alerts are native views, so copy only the counters while the callback is active.
    private val discoveryListener = object : AlertListener {
        override fun types() = intArrayOf(
            AlertType.TRACKER_REPLY.swig(), AlertType.TRACKER_ERROR.swig(),
            AlertType.LISTEN_SUCCEEDED.swig(), AlertType.LISTEN_FAILED.swig(),
            AlertType.SESSION_STATS.swig(),
        )

        override fun alert(alert: Alert<*>) {
            when (alert.type()) {
                AlertType.TRACKER_REPLY -> if (alert is TrackerReplyAlert) {
                    trackerReplies.incrementAndGet()
                    trackerPeers.addAndGet(alert.numPeers().coerceAtLeast(0).toLong())
                }
                AlertType.TRACKER_ERROR -> trackerErrors.incrementAndGet()
                AlertType.LISTEN_SUCCEEDED -> listenSucceeded.incrementAndGet()
                AlertType.LISTEN_FAILED -> listenFailed.incrementAndGet()
                AlertType.SESSION_STATS -> if (alert is SessionStatsAlert && StatsMetric.DHT_NODES_GAUGE_INDEX >= 0) {
                    measuredDhtNodes.set(alert.value(StatsMetric.DHT_NODES_GAUGE_INDEX))
                }
                else -> Unit
            }
        }
    }
    private val priorityLock = Any()
    private var playbackWindow = IntRange.EMPTY
    private val probes = mutableMapOf<Long, IntRange>()
    private var probeSequence = 0L
    private val urgentPieces = mutableSetOf<Int>()

    /** Signal cancellation without waiting for start() or an HTTP reader to finish. */
    fun cancel() { cancelled.set(true) }

    /** Stop downloads at the shared disk reserve without deleting any files. */
    @Synchronized fun ensureStorage() {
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

    /** Called only by the preparation thread, at most once per second except at phase boundaries. */
    private fun sampleDiscovery(force: Boolean = false) {
        val now = System.nanoTime()
        val previous = lastSampleNanos
        if (!force && previous != null && now - previous < TimeUnit.SECONDS.toNanos(1)) return
        lastSampleNanos = now
        val active = handle?.takeIf { it.isValid }
        // The 4j wrapper caches status() for 500 ms, including across forced phase snapshots.
        val status = active?.let { runCatching { it.status(true) }.getOrNull() }
        if (acceptedTrackers == null && active != null) {
            acceptedTrackers = runCatching { active.trackers().size }.getOrNull()
        }
        val dhtRunning = if (session.isRunning) runCatching { session.isDhtRunning }.getOrNull() else null
        val nodes = measuredDhtNodes.get().takeIf { it >= 0 }
        val discovery = TorrentDiscovery(
            peers = status?.numPeers()?.takeIf { it >= 0 },
            dhtRunning = dhtRunning,
            dhtNodes = nodes,
            trackersAccepted = acceptedTrackers,
            trackerReplies = if (listenerInstalled) trackerReplies.get() else null,
            trackerErrors = if (listenerInstalled) trackerErrors.get() else null,
            trackerPeers = if (listenerInstalled) trackerPeers.get() else null,
            seeds = status?.numSeeds()?.takeIf { it >= 0 },
            payloadBytes = status?.totalPayloadDownload()?.takeIf { it >= 0 },
            payloadRate = status?.downloadPayloadRate()?.takeIf { it >= 0 },
        )
        if (!loggedPeer && (discovery.peers ?: 0) > 0) {
            loggedPeer = true
            logger.info("Torrent discovery connected peers=${discovery.peers}")
        }
        if (!loggedTrackerReply && trackerReplies.get() > 0) {
            loggedTrackerReply = true
            logger.info("Torrent discovery received tracker reply")
        }
        if (!loggedTrackerError && trackerErrors.get() > 0) {
            loggedTrackerError = true
            logger.info("Torrent discovery received tracker error")
        }
        if (!loggedListenSucceeded && listenSucceeded.get() > 0) {
            loggedListenSucceeded = true
            logger.info("Torrent listener opened")
        }
        if (!loggedListenFailed && listenFailed.get() > 0) {
            loggedListenFailed = true
            logger.info("Torrent listener failed")
        }
        publish(observation.phase, observation.progress, discovery)
    }

    private fun publish(phase: String, progress: Float, discovery: TorrentDiscovery = observation.discovery) {
        val updated = TorrentObservation(phase, progress, discovery)
        if (published && updated == observation) return
        if (phase != observation.phase) logger.info("Torrent preparation phase=$phase discovery=$discovery")
        observation = updated
        published = true
        // A diagnostic consumer must not prevent playback.
        observer?.let { listener -> runCatching { listener(updated) } }
    }

    /** Last aggregate snapshot remains available after the native session is closed. */
    fun discoverySnapshot(): TorrentDiscovery = observation.discovery

    /** Keep the magnet in this session after metadata arrives, avoiding a second peer discovery. */
    private fun loadMagnet(): TorrentInfo {
        val error = error_code()
        val params = AddTorrentParams(libtorrent.parse_magnet_uri(source, error))
        if (error.value() != 0) throw TorrentInvalidMediaException()
        params.savePath = directory.canonicalPath
        params.flags = params.flags.and_(TorrentFlags.AUTO_MANAGED.inv())
            .and_(TorrentFlags.PAUSED.inv()).or_(TorrentFlags.UPLOAD_MODE)
        val hash = params.infoHashes.best
        session.swig().async_add_torrent(params.swig())
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(75)
        while (System.nanoTime() < deadline) {
            checkActive()
            val active = session.find(hash)
            if (active != null && active.isValid) handle = active
            sampleDiscovery()
            if (active != null && active.isValid) {
                // torrentFile() wraps a native pointer and must not be called before metadata exists.
                if (active.status().hasMetadata()) {
                    val metadata = active.torrentFile()
                    if (metadata != null && metadata.isValid) return metadata
                }
            }
            Thread.sleep(250)
        }
        sampleDiscovery(force = true)
        throw TorrentMetadataTimeoutException()
    }

    @Synchronized
    fun start(): String {
        checkActive()
        publish("starting", 0f)
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create download directory" }
        ensureStorage()
        if (!listenerInstalled) {
            session.addListener(discoveryListener)
            listenerInstalled = true
        }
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
        } else if (!session.isRunning) {
            val routed = if (preferRoutedInterfaces) TorrentListenRoutes.listenInterfaces() else null
            if (routed == null) {
                session.start()
            } else {
                // Start with the same defaults as SessionManager.start(), changing only listen interfaces.
                val params = SessionParams()
                val settings = params.settings
                settings.listenInterfaces(routed)
                params.settings = settings
                session.start(params)
                logger.info("Torrent discovery using routed listener interfaces")
            }
        }
        checkActive()
        publish("metadata", 0f)
        sampleDiscovery(force = true)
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
            if (metadata.isEmpty() || metadata.size > 32 * 1024 * 1024) throw TorrentInvalidMediaException()
            checkActive()
            val error = error_code()
            val params = AddTorrentParams(add_torrent_params.load_torrent_buffer(Vectors.bytes2byte_vector(metadata), error))
            if (error.value() != 0) throw TorrentInvalidMediaException()
            // Retain tracker and v2 information from the original metadata.
            val info = params.torrentInfo ?: throw TorrentInvalidMediaException()
            metadataParams = params
            localParams = params
            info
        }
        info = torrent
        val files = torrent.files()
        val names = Array(files.numFiles()) { files.fileName(it) }
        val sizes = LongArray(files.numFiles()) { if (files.padFileAt(it)) 0 else files.fileSize(it) }
        index = TorrentFiles.select(names, sizes, requestedIndex, true)
        if (index < 0) throw TorrentInvalidMediaException()
        val root = directory.canonicalFile
        val file = File(root, files.filePath(index)).canonicalFile
        check(file.toPath().startsWith(root.toPath())) { "Invalid torrent path" }
        selectedFile = file
        localParams?.let { addLocalTorrent(it, torrent, localOnly) }
        val active = handle ?: error("Cannot start torrent")
        checkActive()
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
        checkActive()
        publish("buffering", 0f)
        sampleDiscovery(force = true)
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
            sampleDiscovery()
            Thread.sleep(100)
        }
        error("Cannot start torrent")
    }

    /** Wait for a verified prefix, prioritizing it and the MP4 trailer while it downloads. */
    @Synchronized fun awaitStartupBuffer(timeout: Long, unit: TimeUnit): Boolean {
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
            sampleDiscovery()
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
            publish("buffering", startupProgress)
            if (verified == total && total > 0) {
                checkActive()
                prioritizeWindow(0)
                sampleDiscovery(force = true)
                checkActive()
                publish("ready", 1f)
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

    override fun close() {
        // Wake a pending metadata or buffer wait before acquiring the preparation lock.
        cancelled.set(true)
        synchronized(this) {
            if (!closed.compareAndSet(false, true)) return
            server?.stop(0)
            workers.shutdownNow()
            // Native handles must outlive the HTTP workers that access them.
            var interrupted = Thread.interrupted()
            try {
                try { workers.awaitTermination(5, TimeUnit.SECONDS) }
                catch (_: InterruptedException) { interrupted = true }
                if (listenerInstalled) {
                    session.removeListener(discoveryListener)
                    listenerInstalled = false
                }
                handle?.let { if (it.isValid) session.remove(it) }
                if (session.isRunning) session.stop()
            } finally {
                if (interrupted) Thread.currentThread().interrupt()
            }
        }
    }
}
