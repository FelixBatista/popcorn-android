package org.popcorntime.desktop

import kotlinx.coroutines.*
import androidx.compose.runtime.*
import org.popcorntime.shared.*
import org.popcorntime.torrent.DesktopTorrent
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JFileChooser

enum class Screen { CATALOG, DETAILS, STREAMS, PLAYER, DOWNLOADS, OPEN, SETTINGS }

/** UI state is confined to the Swing dispatcher. Blocking network and torrent work runs on IO. */
class AppController(private val store: AppStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var screen by mutableStateOf(Screen.CATALOG); private set
    var type by mutableStateOf(TitleType.MOVIE); private set
    var query by mutableStateOf(""); private set
    val titles = mutableStateListOf<CatalogTitle>()
    val streams = mutableStateListOf<StreamSource>()
    val downloads = mutableStateListOf<Download>().apply { addAll(store.downloads()) }
    var selected by mutableStateOf<CatalogTitle?>(null); private set
    var streamVideoId by mutableStateOf(""); private set
    var player by mutableStateOf<DesktopPlayer?>(null); private set
    var playback by mutableStateOf<PlaybackState?>(null); private set
    var playingTitle by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var notice by mutableStateOf<String?>(null); private set
    var catalogUrl by mutableStateOf(store.setting("catalog", "https://v3-cinemeta.strem.io/"))
    var streamsUrl by mutableStateOf(store.setting("streams", "https://torrentio.strem.fun/"))
    private var page = 1
    private var request: Job? = null
    private var playbackTorrent: DesktopTorrent? = null
    private var playbackKey = ""
    private var playbackLocation = ""
    private var playbackJob: Job? = null
    private var downloadJob: Job? = null
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cleanupJobs = mutableListOf<Job>()
    private val storage = Executors.newSingleThreadExecutor { task -> Thread(task, "popcorn-state").apply { isDaemon = true } }
    private var lastFlush = 0L
    private var lastDownloadSave = 0L
    private var playbackGeneration = 0L
    private var playerReturn = Screen.CATALOG
    private var activeDownload: String? = null
    private var queueGeneration = 0L
    private var closing = false

    private fun repository() = CatalogRepository(catalogUrl, streamsUrl)
    private fun message(e: Throwable) = e.message ?: e.javaClass.simpleName
    private fun clearMessage() { error = null; notice = null }

    fun initialize() { loadCatalog(); scheduleDownload() }

    fun changeType(value: TitleType) {
        if (type == value) return
        type = value
        loadCatalog()
    }

    fun search(value: String) {
        query = value
        loadCatalog(debounce = true)
    }

    fun loadCatalog(next: Boolean = false, debounce: Boolean = false) {
        request?.cancel()
        if (!next) { page = 1; titles.clear() }
        val wantedPage = if (next) page + 1 else 1
        val currentType = type
        val currentQuery = query
        busy = true
        clearMessage()
        request = scope.launch {
            try {
                if (debounce) delay(350)
                val result = repository().catalog(currentType, currentQuery, wantedPage)
                if (next) titles.addAll(result.filterNot { item -> titles.any { it.id == item.id } })
                else { titles.clear(); titles.addAll(result) }
                page = wantedPage
                if (result.isEmpty()) notice = "Nenhum título encontrado."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun details(title: CatalogTitle) {
        request?.cancel()
        selected = title
        screen = Screen.DETAILS
        clearMessage()
        busy = true
        request = scope.launch {
            try { selected = repository().details(title) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun findStreams(videoId: String) {
        val title = selected ?: return
        request?.cancel()
        streamVideoId = videoId
        screen = Screen.STREAMS
        streams.clear()
        clearMessage()
        busy = true
        request = scope.launch {
            try {
                streams.addAll(repository().streams(title.type, videoId))
                if (streams.isEmpty()) notice = "Nenhuma fonte disponível."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun navigate(target: Screen) {
        request?.cancel()
        busy = false
        clearMessage()
        if (screen == Screen.PLAYER && target != Screen.PLAYER) stopPlayback()
        screen = target
    }

    fun back() {
        when (screen) {
            Screen.PLAYER -> { val target = playerReturn; stopPlayback(); navigate(target) }
            Screen.STREAMS -> navigate(Screen.DETAILS)
            Screen.DETAILS, Screen.DOWNLOADS, Screen.OPEN, Screen.SETTINGS -> navigate(Screen.CATALOG)
            Screen.CATALOG -> Unit
        }
    }

    fun play(source: String, title: String, key: String, index: Int? = null) {
        request?.cancel()
        val previous = screen
        stopPlayback()
        playerReturn = if (previous == Screen.PLAYER) Screen.CATALOG else previous
        screen = Screen.PLAYER
        playingTitle = title
        playbackKey = key
        clearMessage()
        busy = true
        val generation = ++playbackGeneration
        playbackJob = scope.launch {
            val pending = AtomicReference<DesktopTorrent?>()
            var transferred = false
            try {
                val location = if (source.startsWith("magnet:") || source.startsWith("file:") || source.startsWith("https:")) {
                    withContext(Dispatchers.IO) {
                        val engine = DesktopTorrent(source, store.directory.resolve("downloads").toFile(), index)
                        pending.set(engine)
                        engine.start()
                    }
                } else source
                if (generation != playbackGeneration || screen != Screen.PLAYER) {
                    return@launch
                }
                playbackTorrent = pending.getAndSet(null)
                transferred = true
                playbackLocation = location
                val instance = DesktopPlayer()
                player = instance
                instance.prepare(location, store.position(key))
                busy = false
                delay(250)
                if (generation != playbackGeneration) return@launch
                instance.play()
                monitorPlayback(instance, generation, key)
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) {
                if (generation == playbackGeneration) {
                    error = message(e)
                    busy = false
                    player?.close()
                    player = null
                    playbackTorrent?.let(::closeTorrent)
                    playbackTorrent = null
                }
            } finally {
                if (!transferred) withContext(NonCancellable + Dispatchers.IO) { pending.getAndSet(null)?.close() }
            }
        }
    }

    private suspend fun monitorPlayback(instance: DesktopPlayer, generation: Long, key: String) {
        val checkpoint = PlaybackCheckpointPolicy()
        while (currentCoroutineContext().isActive && generation == playbackGeneration && player === instance) {
            val state = instance.state()
            playback = state
            if (state.phase == PlaybackPhase.ERROR) { error = state.error; break }
            if (state.phase == PlaybackPhase.ENDED) {
                store.savePosition(key, 0)
                flushState()
                break
            }
            when (checkpoint.update(state.positionMs, state.durationMs ?: 0L, System.nanoTime() / 1_000_000L, false)) {
                PlaybackCheckpointPolicy.Action.SAVE -> {
                    store.savePosition(key, state.positionMs)
                    if (System.nanoTime() - lastFlush > 15_000_000_000L) flushState()
                }
                PlaybackCheckpointPolicy.Action.CLEAR -> {
                    store.savePosition(key, 0)
                    flushState()
                }
                PlaybackCheckpointPolicy.Action.NONE -> Unit
            }
            delay(1000)
        }
    }

    fun togglePlayback() {
        val instance = player ?: return
        val state = playback ?: return
        if (state.phase == PlaybackPhase.ENDED) {
            try {
                instance.prepare(playbackLocation, 0)
                instance.play()
                val generation = playbackGeneration
                val key = playbackKey
                playbackJob = scope.launch { monitorPlayback(instance, generation, key) }
            } catch (e: Exception) { error = message(e) }
        } else if (state.wantsPlayback) instance.pause() else instance.play()
        playback = instance.state()
    }

    fun seek(positionMs: Long) { player?.seek(positionMs) }

    private fun stopPlayback() {
        playbackGeneration++
        playbackJob?.cancel()
        playbackJob = null
        val old = player
        if (old != null) {
            runCatching {
                val state = old.state()
                if (playbackKey.isNotEmpty() && state.phase != PlaybackPhase.ENDED && state.positionMs > 0)
                    store.savePosition(playbackKey, if (ResumePolicy.position(state.positionMs, state.durationMs ?: 0L) == 0L) 0L else state.positionMs)
            }
            runCatching { old.close() }
        }
        player = null
        playback = null
        val torrent = playbackTorrent
        playbackTorrent = null
        if (torrent != null) closeTorrent(torrent)
        if (playbackKey.isNotEmpty()) flushState()
        playbackKey = ""
        playbackLocation = ""
        busy = false
    }

    fun addDownload(source: String, title: String, index: Int? = null) {
        if (downloads.any { it.source == source && it.fileIndex == index }) {
            notice = "Esta fonte já está na fila."
            return
        }
        downloads.add(Download(UUID.randomUUID().toString(), title, source, index))
        persistDownloads()
        notice = "Adicionado à fila de downloads."
        scheduleDownload()
    }

    private fun replaceDownload(id: String, update: (Download) -> Download) {
        val index = downloads.indexOfFirst { it.id == id }
        if (index >= 0) downloads[index] = update(downloads[index])
    }

    fun pauseDownload(id: String) {
        if (activeDownload == id) { queueGeneration++; activeDownload = null; downloadJob?.cancel() }
        replaceDownload(id) { it.copy(phase = DownloadPhase.PAUSED) }
        persistDownloads()
        scheduleDownload()
    }

    fun resumeDownload(id: String) {
        replaceDownload(id) { it.copy(phase = DownloadPhase.QUEUED, error = null) }
        persistDownloads()
        scheduleDownload()
    }

    fun removeDownload(id: String) {
        if (activeDownload == id) { queueGeneration++; activeDownload = null; downloadJob?.cancel() }
        downloads.removeAll { it.id == id }
        persistDownloads()
        scheduleDownload()
    }

    private fun scheduleDownload() {
        if (closing || activeDownload != null) return
        val item = downloads.firstOrNull { it.phase == DownloadPhase.QUEUED } ?: return
        activeDownload = item.id
        val generation = ++queueGeneration
        replaceDownload(item.id) { it.copy(phase = DownloadPhase.DOWNLOADING) }
        persistDownloads()
        downloadJob = scope.launch {
            val pending = AtomicReference<DesktopTorrent?>()
            try {
                withContext(Dispatchers.IO) {
                    val torrent = DesktopTorrent(item.source, store.directory.resolve("downloads").toFile(), item.fileIndex)
                    pending.set(torrent)
                    torrent.start()
                }
                val engine = pending.get() ?: error("Torrent unavailable")
                while (isActive && generation == queueGeneration) {
                    val progress = withContext(Dispatchers.IO) { engine.progress() }
                    val path = engine.filePath()
                    replaceDownload(item.id) { it.copy(progress = progress, path = path,
                        phase = if (progress >= 1f) DownloadPhase.COMPLETE else DownloadPhase.DOWNLOADING) }
                    if (progress >= 1f || System.nanoTime() - lastDownloadSave > 15_000_000_000L) persistDownloads()
                    if (progress >= 1f) break
                    delay(2000)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) {
                if (generation == queueGeneration) {
                    replaceDownload(item.id) { it.copy(phase = DownloadPhase.ERROR, error = message(e)) }
                    persistDownloads()
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { pending.getAndSet(null)?.close() }
                if (generation == queueGeneration) {
                    activeDownload = null
                    scheduleDownload()
                }
            }
        }
    }

    fun chooseFile(videoOnly: Boolean, onFile: (File) -> Unit) {
        val chooser = JFileChooser()
        if (chooser.showOpenDialog(player?.component) == JFileChooser.APPROVE_OPTION) {
            val file = chooser.selectedFile
            if (videoOnly && !file.extension.lowercase().let { it in setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "ts", "mpeg", "mpg") }) {
                error = "Selecione um arquivo de vídeo."
            } else onFile(file)
        }
    }

    fun openInput(raw: String, download: Boolean) {
        val source = raw.trim()
        if (!source.startsWith("magnet:?xt=", true) && !source.startsWith("file:")) {
            error = "Informe um magnet válido ou selecione um arquivo."
            return
        }
        val title = if (source.startsWith("file:")) runCatching { File(URI(source)).name }.getOrDefault("Torrent") else "Torrent"
        if (download) addDownload(source, title) else play(source, title, source)
    }

    fun openFile(file: File) {
        if (file.extension.equals("torrent", true)) openInput(file.toURI().toString(), false)
        else play(file.absolutePath, file.name, file.canonicalPath)
    }

    fun saveSettings() {
        try {
            fun normalize(value: String): String {
                val uri = URI(value.trim())
                require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
                    uri.query == null && uri.fragment == null) { "Use um endereço HTTPS sem credenciais, consulta ou fragmento." }
                return uri.toString().trimEnd('/') + "/"
            }
            val catalog = normalize(catalogUrl)
            val streams = normalize(streamsUrl)
            store.configure(catalog, streams)
            flushState()
            catalogUrl = catalog; streamsUrl = streams
            error = null; notice = "Configurações salvas."
        } catch (e: Exception) { error = message(e) }
    }

    private fun closeTorrent(torrent: DesktopTorrent) {
        cleanupJobs.removeAll { it.isCompleted }
        cleanupJobs.add(cleanupScope.launch { runCatching { torrent.close() } })
    }

    private fun writeState(block: () -> Unit) {
        storage.execute {
            try { block() } catch (e: Exception) {
                scope.launch { error = "Falha ao salvar: " + message(e) }
            }
        }
    }

    private fun flushState() {
        lastFlush = System.nanoTime()
        writeState { store.flush() }
    }

    private fun persistDownloads() {
        lastDownloadSave = System.nanoTime()
        val snapshot = downloads.toList()
        writeState { store.saveDownloads(snapshot) }
    }

    fun close() {
        closing = true
        request?.cancel()
        stopPlayback()
        activeDownload?.let { pauseDownload(it) }
        downloadJob?.cancel()
        scope.cancel()
        // Finish queued state writes and release any native player resources on shutdown.
        try {
            storage.submit { store.flush() }.get(5, TimeUnit.SECONDS)
        } catch (_: Exception) { }
        storage.shutdown()
        runBlocking { withTimeoutOrNull(5000) { cleanupJobs.joinAll() } }
        cleanupScope.cancel()
    }
}
