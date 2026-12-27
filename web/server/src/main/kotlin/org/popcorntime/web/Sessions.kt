package org.popcorntime.web

import org.popcorntime.torrent.DesktopTorrent
import org.popcorntime.torrent.TorrentMetadataTimeoutException
import org.popcorntime.torrent.TorrentStorageException
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal class ApiException(val status: Int, override val message: String) : RuntimeException(message)

/** Opaque, short-lived handles prevent clients from supplying paths or arbitrary upstream URLs. */
internal class SourceRegistry {
    private data class Entry(val source: PlayableSource, val created: Long)
    private val entries = LinkedHashMap<String, Entry>(128, 0.75f, true)
    private val ttl = TimeUnit.MINUTES.toMillis(30)

    @Synchronized fun add(source: PlayableSource): String {
        val now = System.currentTimeMillis()
        entries.entries.removeIf { now - it.value.created > ttl }
        val id = UUID.randomUUID().toString()
        entries[id] = Entry(source, now)
        while (entries.size > 2048) entries.remove(entries.keys.first())
        return id
    }

    @Synchronized fun get(id: String): PlayableSource {
        val entry = entries[id] ?: throw ApiException(404, "Fonte expirada ou inexistente.")
        if (System.currentTimeMillis() - entry.created > ttl) {
            entries.remove(id)
            throw ApiException(404, "Fonte expirada ou inexistente.")
        }
        return entry.source
    }
}

internal class PlaybackSession(val id: String, val source: PlayableSource) {
    @Volatile var state = "preparing"
    @Volatile var error: String? = null
    @Volatile var upstream: String? = null
    @Volatile var mediaPath: Path? = null
    val stopped = CountDownLatch(1)
    val lastAccess = AtomicLong(System.currentTimeMillis())
    val activeRequests = AtomicInteger()
    private val preparationFinished = CountDownLatch(1)
    @Volatile private var torrent: DesktopTorrent? = null

    fun progress(): Float = if (state == "ready") 1f else torrent?.startupBufferProgress() ?: 0f

    @Synchronized fun attachTorrent(engine: DesktopTorrent) {
        torrent = engine
        if (stopped.count == 0L) engine.cancel()
    }

    @Synchronized fun detachTorrent() { torrent = null }

    fun touch() { lastAccess.set(System.currentTimeMillis()) }
    fun beginRequest() { activeRequests.incrementAndGet(); touch() }
    fun endRequest() { touch(); activeRequests.decrementAndGet() }

    /** Wake media requests only after the upstream is available, or preparation has ended. */
    @Synchronized fun markReady() {
        if (stopped.count != 0L) {
            state = "ready"
            touch()
        }
        preparationFinished.countDown()
    }

    @Synchronized fun markFailed(message: String) {
        if (stopped.count != 0L) {
            error = message
            state = "error"
            touch()
        }
        preparationFinished.countDown()
    }

    @Synchronized fun stop() {
        stopped.countDown()
        preparationFinished.countDown()
        torrent?.cancel()
    }

    fun awaitReady(timeout: Long, unit: TimeUnit): Boolean =
        preparationFinished.await(timeout, unit) && stopped.count != 0L && state == "ready"
}

/** At most two torrent engines run at once, including engines still shutting down. */
internal class Sessions(private val dataDirectory: Path) : AutoCloseable {
    private val sessions = ConcurrentHashMap<String, PlaybackSession>()
    private val slots = Semaphore(2)
    private val workers = Executors.newFixedThreadPool(2)
    private val reaper = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed = false

    init {
        reaper.scheduleAtFixedRate({
            val now = System.currentTimeMillis()
            sessions.values.forEach {
                val timeout = when (it.state) {
                    "preparing" -> TimeUnit.MINUTES.toMillis(3)
                    "error" -> TimeUnit.MINUTES.toMillis(1)
                    else -> TimeUnit.MINUTES.toMillis(15)
                }
                if (it.activeRequests.get() == 0 && now - it.lastAccess.get() > timeout) stop(it.id)
            }
        }, 1, 1, TimeUnit.MINUTES)
    }

    @Synchronized fun start(source: PlayableSource): PlaybackSession {
        if (closed) throw ApiException(503, "Servidor encerrando.")
        if (sessions.size >= 32) {
            sessions.values.filter { it.state == "error" }.minByOrNull { it.lastAccess.get() }?.let { stop(it.id) }
            if (sessions.size >= 32) throw ApiException(409, "Há sessões demais. Encerre uma sessão antes de continuar.")
        }
        if (!slots.tryAcquire()) throw ApiException(409, "Há duas sessões ativas. Feche uma sessão antes de abrir outra.")
        val session = PlaybackSession(UUID.randomUUID().toString(), source)
        sessions[session.id] = session
        workers.execute {
            var engine: DesktopTorrent? = null
            try {
                if (session.stopped.count == 0L) return@execute
                if (source.fixtureFile != null) {
                    session.mediaPath = source.fixtureFile
                } else {
                    val fixture = source.fixtureTorrent
                    if (fixture != null) validateFixtureTorrent(fixture, dataDirectory)
                    val location = fixture?.toUri()?.toString() ?: source.magnet ?: error("Fonte sem magnet")
                    engine = DesktopTorrent(location, dataDirectory.resolve("downloads").toFile(), source.fileIndex,
                        localOnly = fixture != null)
                    session.attachTorrent(engine)
                    val upstream = engine.start()
                    session.mediaPath = engine.filePath()?.let { Path.of(it) }
                    if (!engine.awaitStartupBuffer(90, TimeUnit.SECONDS)) {
                        if (session.stopped.count != 0L) {
                            session.markFailed("O vídeo demorou para carregar. Verifique a disponibilidade da fonte e tente outra versão.")
                            System.err.println("Falha ao preparar sessão ${session.id}: buffer inicial indisponível")
                        }
                        return@execute
                    }
                    session.upstream = upstream
                }
                session.markReady()
                if (session.stopped.count == 0L) return@execute
                // Continue checking space while libtorrent writes ahead of the player.
                while (!session.stopped.await(1, TimeUnit.SECONDS)) engine?.ensureStorage()
            } catch (e: Throwable) {
                if (e is VirtualMachineError || e is ThreadDeath) throw e
                if (session.stopped.count != 0L) {
                    val message = when (e) {
                        is TorrentStorageException -> "Espaço em disco insuficiente para continuar a reprodução. Libere espaço e tente novamente."
                        is TorrentMetadataTimeoutException -> "Não foi possível obter os dados do torrent. Verifique a disponibilidade da fonte e tente outra versão."
                        else -> "Não foi possível preparar a mídia. Verifique a disponibilidade da fonte."
                    }
                    session.markFailed(message)
                    System.err.println("Falha ao preparar sessão ${session.id}: ${e.javaClass.simpleName}")
                }
            } finally {
                session.detachTorrent()
                runCatching { engine?.close() }
                slots.release()
            }
        }
        return session
    }

    fun get(id: String): PlaybackSession {
        val session = sessions[id] ?: throw ApiException(404, "Sessão inexistente ou encerrada.")
        session.touch()
        return session
    }

    fun stop(id: String) {
        sessions.remove(id)?.stop()
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        sessions.keys.toList().forEach(::stop)
        reaper.shutdownNow()
        workers.shutdown()
        if (!workers.awaitTermination(40, TimeUnit.SECONDS)) workers.shutdownNow()
    }
}
