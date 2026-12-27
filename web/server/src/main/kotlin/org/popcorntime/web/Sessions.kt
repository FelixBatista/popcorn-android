package org.popcorntime.web

import org.popcorntime.torrent.DesktopTorrent
import org.popcorntime.torrent.TorrentDiscovery
import org.popcorntime.torrent.TorrentInvalidMediaException
import org.popcorntime.torrent.TorrentMetadataTimeoutException
import org.popcorntime.torrent.TorrentObservation
import org.popcorntime.torrent.TorrentStorageException
import java.io.File
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal class ApiException(val status: Int, override val message: String) : RuntimeException(message)

/** Opaque, short-lived handles prevent clients from supplying paths or arbitrary upstream URLs. */
internal class SourceRegistry {
    private data class Entry(val source: PlayableSource, val created: Long, val identity: String?)
    private val entries = LinkedHashMap<String, Entry>(128, 0.75f, true)
    private val identities = mutableMapOf<String, String>()
    private val ttl = TimeUnit.MINUTES.toNanos(30)

    private fun remove(id: String) {
        val entry = entries.remove(id) ?: return
        entry.identity?.let { identities.remove(it, id) }
    }

    @Synchronized fun add(source: PlayableSource): String {
        val now = System.nanoTime()
        entries.filterValues { now - it.created > ttl }.keys.toList().forEach(::remove)
        val identity = source.torrentIdentity()
        identity?.let { identities[it] }?.let { id ->
            if (entries[id] != null) return id
        }
        val id = UUID.randomUUID().toString()
        entries[id] = Entry(source, now, identity)
        if (identity != null) identities[identity] = id
        while (entries.size > 2048) remove(entries.keys.first())
        return id
    }

    @Synchronized fun get(id: String): PlayableSource {
        val entry = entries[id] ?: throw ApiException(404, "Fonte expirada ou inexistente.")
        if (System.nanoTime() - entry.created > ttl) {
            remove(id)
            throw ApiException(404, "Fonte expirada ou inexistente.")
        }
        return entry.source
    }
}

internal data class SessionSnapshot(
    val state: String,
    val phase: String,
    val progress: Float,
    val elapsedMs: Long,
    val stalledMs: Long,
    val error: String?,
    val errorCode: String?,
    val discovery: TorrentDiscovery?,
)

internal class PlaybackSession(
    val id: String,
    val source: PlayableSource,
    val attemptId: String? = null,
    private val nanoTime: () -> Long = System::nanoTime,
    private val dispatchReaderCancellation: (() -> Unit) -> Unit = { it() },
) {
    private val created = nanoTime()
    private var lastAdvance = created
    private var finished: Long? = null
    private var phase = "starting"
    private var verifiedProgress = 0f
    private var discovery: TorrentDiscovery? = null
    @Volatile var state = "preparing"
        private set
    @Volatile var error: String? = null
        private set
    private var errorCode: String? = null
    @Volatile var upstream: String? = null
        private set
    @Volatile var mediaPath: Path? = null
        private set
    val stopped = CountDownLatch(1)
    val lastAccess = AtomicLong(created)
    val activeRequests = AtomicInteger()
    @Volatile var accessed = false
        private set
    private val preparationFinished = CountDownLatch(1)
    private var torrent: DesktopTorrent? = null
    private val readers = mutableSetOf<() -> Unit>()

    @Synchronized fun snapshot(): SessionSnapshot {
        val now = finished ?: nanoTime()
        fun millisSince(start: Long) = TimeUnit.NANOSECONDS.toMillis((now - start).coerceAtLeast(0))
        return SessionSnapshot(state, phase, verifiedProgress, millisSince(created), millisSince(lastAdvance),
            error, errorCode, discovery)
    }

    fun progress(): Float = snapshot().progress

    @Synchronized fun observe(observation: TorrentObservation) {
        if (stopped.count == 0L || state != "preparing") return
        discovery = observation.discovery
        // The session publishes ready only after the upstream and verified prefix are available.
        val next = when (observation.phase) {
            "starting", "metadata", "buffering" -> observation.phase
            "ready" -> "buffering"
            else -> return
        }
        val order = mapOf("starting" to 0, "metadata" to 1, "buffering" to 2, "ready" to 3)
        if (order.getValue(next) < order.getValue(phase)) return
        val now = nanoTime()
        if (next != phase) {
            phase = next
            verifiedProgress = 0f
            lastAdvance = now
        }
        val value = observation.progress
        if (phase == "buffering" && value.isFinite()) {
            val bounded = value.coerceIn(0f, 1f)
            if (bounded > verifiedProgress) {
                verifiedProgress = bounded
                lastAdvance = now
            }
        }
    }

    @Synchronized fun attachTorrent(engine: DesktopTorrent) {
        torrent = engine
        if (stopped.count == 0L) engine.cancel()
    }

    @Synchronized fun detachTorrent() { torrent = null }

    fun touch() { lastAccess.set(nanoTime()); accessed = true }
    @Synchronized fun beginRequest(): Boolean {
        if (stopped.count == 0L) return false
        activeRequests.incrementAndGet()
        touch()
        return true
    }
    fun endRequest() { touch(); activeRequests.decrementAndGet() }

    /** Wake media requests only after the upstream is available, or preparation has ended. */
    @Synchronized fun markReady(upstream: String? = null, mediaPath: Path? = null) {
        if (stopped.count != 0L && state == "preparing") {
            val now = nanoTime()
            this.upstream = upstream
            this.mediaPath = mediaPath
            phase = "ready"
            verifiedProgress = 1f
            lastAdvance = now
            finished = now
            state = "ready"
            lastAccess.set(now)
        }
        preparationFinished.countDown()
    }

    @Synchronized fun markFailed(message: String, code: String = "internal") {
        if (stopped.count != 0L && state != "error") {
            error = message
            errorCode = code.takeIf { it in ERROR_CODES } ?: "internal"
            if (finished == null) finished = nanoTime()
            state = "error"
            lastAccess.set(nanoTime())
        }
        preparationFinished.countDown()
    }

    /** A reader registers before opening the loopback connection or writing a fixture. */
    @Synchronized fun registerReader(cancel: () -> Unit): AutoCloseable? {
        if (stopped.count == 0L) return null
        readers.add(cancel)
        return AutoCloseable { synchronized(this) { readers.remove(cancel) } }
    }

    @Synchronized fun stop() {
        if (stopped.count == 0L) return
        stopped.countDown()
        preparationFinished.countDown()
        torrent?.cancel()
        readers.toList().also { readers.clear() }.forEach(dispatchReaderCancellation)
    }

    fun awaitReady(timeout: Long, unit: TimeUnit): Boolean =
        preparationFinished.await(timeout, unit) && stopped.count != 0L && state == "ready"

    companion object {
        private val ERROR_CODES = setOf("metadata_timeout", "buffer_timeout", "storage", "invalid_media", "internal")
    }
}

internal typealias TorrentFactory = (String, File, Int?, Boolean, (TorrentObservation) -> Unit) -> DesktopTorrent

/** Two workers own the native engines until close() completes. */
internal class Sessions(
    private val dataDirectory: Path,
    private val torrentFactory: TorrentFactory = { location, downloads, fileIndex, localOnly, observer ->
        DesktopTorrent(location, downloads, fileIndex, localOnly = localOnly, observer = observer,
            preferRoutedInterfaces = true)
    },
    private val nanoTime: () -> Long = System::nanoTime,
) : AutoCloseable {
    private val sessions = LinkedHashMap<String, PlaybackSession>()
    private val attempts = mutableMapOf<String, String>()
    private val cancelledAttempts = LinkedHashMap<String, Long>()
    private val tasks = mutableMapOf<String, FutureTask<Unit>>()
    private val running = mutableMapOf<String, Pair<PlaybackSession, CountDownLatch>>()
    private val workers = ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32))
    private val readerClosers = ThreadPoolExecutor(4, 4, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64))
    private val reaper = Executors.newSingleThreadScheduledExecutor()
    private var closed = false

    init {
        reaper.scheduleAtFixedRate({ reap() }, 1, 1, TimeUnit.SECONDS)
    }

    private fun cancelReader(cancel: () -> Unit) {
        try {
            readerClosers.execute { runCatching { cancel() } }
        } catch (_: RejectedExecutionException) {
            // Shutdown already stops the underlying engine.
        }
    }

    private fun pruneCancellations(now: Long) {
        cancelledAttempts.entries.removeIf { now - it.value >= CANCELLATION_TTL }
    }

    private fun rememberCancellation(attemptId: String) {
        val now = nanoTime()
        pruneCancellations(now)
        cancelledAttempts.remove(attemptId)
        cancelledAttempts[attemptId] = now
        while (cancelledAttempts.size > MAX_CANCELLED) cancelledAttempts.remove(cancelledAttempts.keys.first())
    }

    @Synchronized fun start(source: PlayableSource, attemptId: String? = null): PlaybackSession {
        if (closed) throw ApiException(503, "Servidor encerrando.")
        val attempt = attemptId?.let(::normalizeAttemptId)
        pruneCancellations(nanoTime())
        if (attempt != null) {
            if (attempt in cancelledAttempts) throw ApiException(409, "Tentativa cancelada.")
            attempts[attempt]?.let { id ->
                sessions[id]?.let { existing ->
                    if (existing.source != source) throw ApiException(409, "Tentativa já utilizada.")
                    return existing
                }
            }
        }
        if (sessions.size >= 32) {
            sessions.values.filter { it.state == "error" }.minByOrNull { it.lastAccess.get() }?.let { stop(it.id) }
            if (sessions.size >= 32) throw ApiException(409, "Há sessões demais. Encerre uma sessão antes de continuar.")
        }
        // A stopped or failed engine may still be closing. Its worker keeps the physical slot,
        // and a replacement can wait in the bounded worker queue without blocking HTTP.
        if (sessions.values.count { it.state != "error" } >= 2) {
            throw ApiException(409, "Há duas sessões ativas. Feche uma sessão antes de abrir outra.")
        }
        val session = PlaybackSession(UUID.randomUUID().toString(), source, attempt, nanoTime, ::cancelReader)
        // A replacement may be returned immediately, but it cannot open an engine while a
        // previous cancelled or failed engine is still closing.
        val predecessors = running.values.filter { (previous, _) ->
            previous.stopped.count == 0L || previous.state == "error"
        }.map { it.second }
        val finished = CountDownLatch(1)
        val task = FutureTask<Unit> {
            val admitted = synchronized(this) {
                if (session.stopped.count == 0L) false
                else {
                    running[session.id] = session to finished
                    true
                }
            }
            try {
                if (admitted) {
                    for (previous in predecessors) {
                        while (!previous.await(100, TimeUnit.MILLISECONDS)) {
                            if (session.stopped.count == 0L) return@FutureTask
                        }
                    }
                    if (session.stopped.count != 0L) prepare(session)
                }
            } finally {
                synchronized(this) {
                    running.remove(session.id)
                    tasks.remove(session.id)
                    finished.countDown()
                }
            }
        }
        sessions[session.id] = session
        if (attempt != null) attempts[attempt] = session.id
        tasks[session.id] = task
        try {
            workers.execute(task)
        } catch (_: RejectedExecutionException) {
            stop(session.id)
            throw ApiException(503, "Servidor ocupado. Tente novamente.")
        }
        return session
    }

    private fun prepare(session: PlaybackSession) {
        var engine: DesktopTorrent? = null
        try {
            if (session.stopped.count == 0L) return
            val source = session.source
            if (source.fixtureFile != null) {
                session.markReady(mediaPath = source.fixtureFile)
            } else {
                val fixture = source.fixtureTorrent
                if (fixture != null) validateFixtureTorrent(fixture, dataDirectory)
                val location = fixture?.toUri()?.toString() ?: source.magnet ?: error("Fonte sem magnet")
                engine = torrentFactory(location, dataDirectory.resolve("downloads").toFile(), source.fileIndex,
                    fixture != null, session::observe)
                session.attachTorrent(engine)
                val upstream = engine.start()
                val mediaPath = engine.filePath()?.let { Path.of(it) }
                if (!engine.awaitStartupBuffer(90, TimeUnit.SECONDS)) {
                    if (session.stopped.count != 0L) {
                        session.markFailed("O vídeo demorou para carregar. Verifique a disponibilidade da fonte e tente outra versão.", "buffer_timeout")
                    }
                    return
                }
                session.markReady(upstream, mediaPath)
            }
            if (session.stopped.count == 0L) return
            // Continue checking space while libtorrent writes ahead of the player.
            while (!session.stopped.await(1, TimeUnit.SECONDS)) engine?.ensureStorage()
        } catch (e: Throwable) {
            if (e is VirtualMachineError || e is ThreadDeath) throw e
            if (session.stopped.count != 0L) {
                val (code, message) = when (e) {
                    is TorrentStorageException -> "storage" to "Espaço em disco insuficiente para continuar a reprodução. Libere espaço e tente novamente."
                    is TorrentMetadataTimeoutException -> "metadata_timeout" to "Não foi possível obter os dados do torrent. Verifique a disponibilidade da fonte e tente outra versão."
                    is TorrentInvalidMediaException -> "invalid_media" to "O torrent não contém um vídeo compatível. Tente outra versão."
                    else -> "internal" to "Não foi possível preparar a mídia. Verifique a disponibilidade da fonte."
                }
                session.markFailed(message, code)
                System.err.println("Falha ao preparar sessão: ${e.javaClass.simpleName}")
            }
        } finally {
            session.detachTorrent()
            runCatching { engine?.close() }
        }
    }

    @Synchronized fun get(id: String): PlaybackSession {
        val session = sessions[id] ?: throw ApiException(404, "Sessão inexistente ou encerrada.")
        session.touch()
        return session
    }

    @Synchronized fun stop(id: String) {
        val session = sessions.remove(id) ?: return
        session.attemptId?.let {
            attempts.remove(it, id)
            rememberCancellation(it)
        }
        session.stop()
        tasks.remove(id)?.let { task ->
            task.cancel(false)
            workers.remove(task)
        }
    }

    @Synchronized fun stopAttempt(attemptId: String) {
        val attempt = normalizeAttemptId(attemptId)
        val id = attempts[attempt]
        if (id != null) stop(id) else rememberCancellation(attempt)
    }

    @Synchronized internal fun reap() {
        val now = nanoTime()
        pruneCancellations(now)
        sessions.values.toList().forEach { session ->
            val timeout = when (session.state) {
                "preparing" -> TimeUnit.MINUTES.toNanos(3)
                "error" -> TimeUnit.MINUTES.toNanos(1)
                else -> TimeUnit.MINUTES.toNanos(15)
            }
            val orphaned = session.attemptId != null && !session.accessed && now - session.lastAccess.get() >= ORPHAN_TTL
            if (session.activeRequests.get() == 0 && (orphaned || now - session.lastAccess.get() >= timeout)) stop(session.id)
        }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            sessions.keys.toList().forEach(::stop)
        }
        reaper.shutdownNow()
        workers.shutdown()
        if (!workers.awaitTermination(40, TimeUnit.SECONDS)) workers.shutdownNow()
        readerClosers.shutdown()
    }

    companion object {
        private const val MAX_CANCELLED = 4096
        private val CANCELLATION_TTL = TimeUnit.MINUTES.toNanos(4)
        private val ORPHAN_TTL = TimeUnit.SECONDS.toNanos(15)
    }
}

internal fun normalizeAttemptId(value: String): String {
    if (!value.matches(Regex("[a-fA-F0-9]{32}|[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))) {
        throw ApiException(400, "Identificador de tentativa inválido.")
    }
    return value.replace("-", "").lowercase()
}
