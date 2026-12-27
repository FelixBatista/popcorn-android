package org.popcorntime.desktop

import kotlinx.coroutines.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.popcorntime.shared.*
import org.popcorntime.torrent.DesktopTorrent
import java.io.File
import java.net.URI
import java.net.NetworkInterface
import java.security.MessageDigest
import java.awt.Toolkit
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JFileChooser

data class DesktopDeviceInfo(val width: Int?, val height: Int?, val ramMb: Long?, val logicalCores: Int)

enum class Screen { CATALOG, DETAILS, STREAMS, PLAYER, DOWNLOADS, LIBRARY, PROFILES, DISCOVERY, OPEN, SETTINGS }

private data class PlaybackTarget(
    val profile: String,
    val title: CatalogTitle,
    val videoId: String,
    val key: LibraryKey,
    val localPath: String?,
    val localSource: String? = null,
)

/** UI state is confined to the Swing dispatcher. Blocking network and torrent work runs on IO. */
class AppController(private val store: AppStore) {
    val library = DesktopLibrary(store)
    var libraryRevision by mutableStateOf(0); private set
    var searchFilter by mutableStateOf(DiscoveryFilter()); private set
    private val catalogIndex = linkedMapOf<String, CatalogTitle>()
    val recommendations = mutableStateListOf<CatalogTitle>()
    val visibleDownloads: List<Download> get() = downloads.filter { it.profileId == library.activeId }
    private var target: PlaybackTarget? = null
    private var sleepJob: Job? = null
    private var nextJob: Job? = null
    private var prefetchJob: Job? = null
    var switchingSource by mutableStateOf(false); private set
    val switchSources = mutableStateListOf<StreamSource>()
    private var currentSource: StreamSource? = null
    private var switchBackup: (() -> Unit)? = null
    private val manualTracks = mutableSetOf<String>()
    var nextCountdown by mutableStateOf<Int?>(null); private set
    var autoplay by mutableStateOf(store.setting("autoplay", "true") == "true"); private set
    var smartDownloads by mutableStateOf(store.setting("smartDownloads", "false") == "true"); private set
    private var previewFile: File? = null
    private val connection = AdaptiveConnection()
    private var lastNetwork = connection.networkKey()
    var measuredKbps by mutableStateOf<Long?>(null); private set
    var speedSamples by mutableStateOf<List<Long>>(emptyList()); private set
    var testingConnection by mutableStateOf(false); private set
    var deviceInfo by mutableStateOf(readDeviceInfo()); private set
    private val thumbnails = DesktopThumbnails()
    private var previewJob: Job? = null
    var previewImage by mutableStateOf<ImageBitmap?>(null); private set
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
    private var discoveryOrigin = Screen.CATALOG
    private var detailsOrigin = Screen.CATALOG
    private var streamOrigin = Screen.DETAILS
    private var activeDownload: String? = null
    private var queueGeneration = 0L
    private var closing = false

    private var repoKey = ""
    private var repo: CatalogRepository? = null
    private fun repository(): CatalogRepository {
        val key = catalogUrl + "|" + streamsUrl
        if (key != repoKey || repo == null) {
            repoKey = key
            repo = CatalogRepository(catalogUrl, streamsUrl)
        }
        return repo!!
    }
    private fun message(e: Throwable) = e.message ?: e.javaClass.simpleName
    private fun clearMessage() { error = null; notice = null }

    fun initialize() {
        testConnection()
        rememberCatalog(library.entries().map { it.title })
        updateRecommendations()
        loadCatalog()
        scheduleDownload()
    }

    fun changeType(value: TitleType) {
        if (type == value) return
        type = value
        loadCatalog()
    }

    fun search(value: String) {
        query = value
        loadCatalog(debounce = true)
    }

    fun filterSearch(value: DiscoveryFilter) {
        searchFilter = value
        loadCatalog()
    }

    private fun CatalogTitle.record() = DiscoveryRecord(id, title, genres, cast, directors, year, certification)

    private fun rememberCatalog(items: List<CatalogTitle>) {
        items.forEach { title ->
            val old = catalogIndex[title.id]
            catalogIndex[title.id] = if (old == null) title else title.copy(
                genres = title.genres.ifEmpty { old.genres }, cast = title.cast.ifEmpty { old.cast },
                directors = title.directors.ifEmpty { old.directors },
                certification = title.certification.ifEmpty { old.certification },
                durationMs = title.durationMs ?: old.durationMs)
        }
    }

    private fun updateRecommendations() {
        val watched = library.entries().filter { it.record.watchedAt > 0 }.map { it.title.id }.toSet()
        val byId = catalogIndex.toMap()
        recommendations.clear()
        recommendations.addAll(CatalogDiscovery.recommend(byId.values.map { it.record() }, watched)
            .mapNotNull { byId[it.id] }.filter(library::allows).take(12))
    }

    fun showSimilar(title: CatalogTitle) {
        discoveryOrigin = screen
        navigate(Screen.DISCOVERY)
        selected = title
        val byId = catalogIndex.toMap()
        val result = CatalogDiscovery.recommend(byId.values.map { it.record() }, setOf(title.id))
        titles.clear()
        titles.addAll(result.mapNotNull { byId[it.id] }.filter(library::allows))
    }

    fun updateLibrary() {
        libraryRevision++
        flushState()
        updateRecommendations()
    }

    fun mark(title: CatalogTitle, favorite: Boolean? = null, later: Boolean? = null) {
        library.mark(title, favorite, later)
        updateLibrary()
    }

    fun removeFromContinue(key: LibraryKey) { library.removeFromContinue(key); updateLibrary() }
    fun clearHistory() { library.clearHistory(); updateLibrary() }
    fun createCollection(name: String) { library.createCollection(name); updateLibrary() }
    fun addCollection(name: String, entry: DesktopLibraryEntry) {
        library.addToCollection(name, entry.record.key)
        updateLibrary()
    }
    fun collectTitle(name: String, title: CatalogTitle) {
        library.mark(title)
        val entry = library.entries().firstOrNull { it.title.id == title.id &&
            it.record.key.kind in setOf(LibraryKind.MOVIE, LibraryKind.SERIES) } ?: return
        addCollection(name, entry)
    }

    fun suggestions(): List<String> = if (query.isBlank()) emptyList() else
        CatalogDiscovery.search(catalogIndex.values.filter(library::allows).map { it.record() }, query, searchFilter)
            .map { it.title }.distinct().take(6)

    fun switchProfile(id: String, pin: CharArray) {
        if (id == library.activeId) return
        if (!library.switchProfile(id, pin)) { error = "PIN inválido."; return }
        request?.cancel()
        if (screen == Screen.PLAYER) stopPlayback()
        activeDownload?.let(::pauseDownload)
        libraryRevision++
        flushState()
        titles.clear()
        recommendations.clear()
        rememberCatalog(library.entries().map { it.title })
        updateRecommendations()
        streams.clear()
        selected = null
        navigate(Screen.LIBRARY)
    }

    fun createProfile(name: String, child: Boolean, rating: Int?, pin: CharArray): Boolean {
        val created = library.createProfile(name, child, rating, pin)
        if (created) updateLibrary() else error = "Verifique o nome e o PIN."
        return created
    }

    fun setPin(pin: CharArray, oldPin: CharArray = charArrayOf()): Boolean {
        val result = library.setPin(pin, oldPin)
        if (result) updateLibrary() else error = "Use um PIN numérico de 4 a 12 dígitos."
        return result
    }

    fun deleteProfile(id: String, pin: CharArray) {
        if (library.deleteProfile(id, pin)) {
            downloads.removeAll { it.profileId == id }
            persistDownloads()
            updateLibrary()
        } else error = "Não foi possível excluir o perfil."
    }

    fun updateAutoplay(value: Boolean) {
        autoplay = value
        store.setSetting("autoplay", value.toString())
        flushState()
    }

    fun updateSmartDownloads(value: Boolean) {
        smartDownloads = value
        store.setSetting("smartDownloads", value.toString())
        flushState()
        if (value) scheduleDownload()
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
                val result = repository().discovery(currentType, currentQuery, wantedPage,
                    enrich = currentQuery.isNotBlank())
                rememberCatalog(result)
                val filtered = if (currentQuery.isBlank() && searchFilter == DiscoveryFilter()) result else {
                    val candidates = catalogIndex.values.filter { it.type == currentType }.associateBy { it.id }
                    CatalogDiscovery.search(candidates.values.map { it.record() }, currentQuery, searchFilter)
                        .mapNotNull { candidates[it.id] }
                }.filter(library::allows)
                if (next) titles.addAll(filtered.filterNot { item -> titles.any { it.id == item.id } })
                else { titles.clear(); titles.addAll(filtered) }
                updateRecommendations()
                page = wantedPage
                if (filtered.isEmpty()) notice = "Nenhum título encontrado."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun details(title: CatalogTitle) {
        if (screen != Screen.DETAILS) detailsOrigin = screen
        request?.cancel()
        selected = title
        screen = Screen.DETAILS
        clearMessage()
        busy = true
        request = scope.launch {
            try {
                val detail = repository().details(title)
                rememberCatalog(listOf(detail))
                if (library.allows(detail)) selected = detail else {
                    selected = null
                    error = "Título restrito neste perfil."
                    screen = Screen.CATALOG
                }
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun findStreams(videoId: String) {
        val title = selected ?: return
        if (!library.allows(title)) { error = "Título restrito neste perfil."; return }
        request?.cancel()
        streamOrigin = screen
        streamVideoId = videoId
        screen = Screen.STREAMS
        streams.clear()
        clearMessage()
        busy = true
        request = scope.launch {
            try {
                val sources = repository().streams(title.type, videoId)
                streams.addAll(orderStreams(sources, title))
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
            Screen.STREAMS -> navigate(streamOrigin)
            Screen.DISCOVERY -> navigate(discoveryOrigin)
            Screen.DETAILS -> {
                navigate(detailsOrigin)
                if (detailsOrigin == Screen.CATALOG) loadCatalog()
            }
            Screen.DOWNLOADS, Screen.OPEN, Screen.SETTINGS, Screen.LIBRARY, Screen.PROFILES -> {
                navigate(Screen.CATALOG)
                loadCatalog()
            }
            Screen.CATALOG -> Unit
        }
    }

    private fun fingerprint(source: String, index: Int?): String {
        val hash = MessageDigest.getInstance("SHA-256").digest((source + "|" + index).toByteArray())
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun testConnection(force: Boolean = false) {
        if (testingConnection || store.setting("adaptiveTest", "true") != "true" ||
            store.setting("metered", "false") == "true") return
        testingConnection = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    connection.test(force) { windows -> scope.launch { speedSamples = windows } }
                }
                measuredKbps = result
                speedSamples = connection.samples()
            } finally { testingConnection = false }
        }
    }

    private fun readDeviceInfo(): DesktopDeviceInfo {
        val mode = runCatching {
            val manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val device = manager.activeWindow?.graphicsConfiguration?.device
                ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            device.displayMode
        }.getOrNull()
        val ram = runCatching {
            val bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
            bean.totalMemorySize / (1024 * 1024)
        }.getOrNull()?.takeIf { it > 0 }
        return DesktopDeviceInfo(mode?.width?.takeIf { it > 0 }, mode?.height?.takeIf { it > 0 },
            ram, Runtime.getRuntime().availableProcessors())
    }

    fun refreshDevice() {
        deviceInfo = readDeviceInfo()
        val network = connection.networkKey()
        val rate = connection.bandwidth()
        if (network != lastNetwork || measuredKbps != rate) {
            lastNetwork = network
            measuredKbps = rate
            speedSamples = connection.samples()
            testConnection()
        }
    }

    fun setResolution(value: String) {
        if (value !in setOf("auto", "360", "480", "720", "1080", "1440", "2160", "4320")) return
        store.setSetting("preferredHeight", value)
        store.setSetting("adaptiveMode", if (value == "auto") "auto" else "manual")
        flushState()
    }

    fun adaptiveExplanation(): String {
        val ceiling = adaptiveCeiling()
        val speed = measuredKbps?.let { "%.1f Mb/s".format(it / 1000.0) } ?: "conexão sem medição"
        val limit = if (ceiling > 0) "${ceiling}p" else "nenhuma resolução"
        return "O limite estimado é $limit, considerando a tela, a memória, o espaço livre e $speed. " +
            "A medição reserva 30% de margem. A disponibilidade de cada título será avaliada pelos seeders. " +
            "A aceleração de vídeo ainda não foi confirmada."
    }

    fun preferredResolution(): String {
        val saved = store.setting("preferredHeight", "auto")
        // Older versions wrote 720 on every settings save, even when untouched.
        return if (saved == "720" && store.setting("adaptiveMode", "") != "manual") "auto" else saved
    }

    private fun adaptiveProfile(title: CatalogTitle? = selected): AdaptiveProfile {
        val screen = deviceInfo.let { info ->
            if (info.width != null && info.height != null) minOf(info.width, info.height) else null
        }
        val ram = deviceInfo.ramMb
        val cacheVolume = generateSequence(store.directory.toFile()) { it.parentFile }.firstOrNull { it.exists() }
        return AdaptiveProfile(screenHeight = screen, bandwidthKbps = measuredKbps,
            ramMb = ram, freeBytes = cacheVolume?.usableSpace,
            preferredAudio = store.setting("language:" + library.activeId + ":audio", "").ifBlank {
                java.util.Locale.getDefault().toLanguageTag()
            }, originalLanguage = title?.originalLanguage,
            overrideHeight = preferredResolution().toIntOrNull())
    }

    fun adaptiveCeiling(): Int = AdaptivePlayback.ceiling(adaptiveProfile(null))

    fun adaptiveWarningCeiling(): Int = AdaptivePlayback.warningCeiling(adaptiveProfile(null))

    fun recommendation(sources: List<StreamSource>): AdaptiveDecision =
        AdaptivePlayback.decide(sources.mapIndexed { i, source -> sourceOption(source, i.toString()) }, adaptiveProfile())

    fun automaticSources(sources: List<StreamSource>, title: CatalogTitle? = selected): List<StreamSource> {
        val decision = AdaptivePlayback.decide(
            sources.mapIndexed { i, source -> sourceOption(source, i.toString()) }, adaptiveProfile(title),
        )
        return decision.ordered.take(3).mapNotNull { it.id.toIntOrNull()?.let(sources::getOrNull) }
    }

    private fun recommendedStream(sources: List<StreamSource>, title: CatalogTitle? = selected): StreamSource? =
        AdaptivePlayback.decide(sources.mapIndexed { i, source -> sourceOption(source, i.toString()) },
            adaptiveProfile(title)).source?.id?.toIntOrNull()?.let(sources::getOrNull)

    /** The version list is global. The automatic action separately applies the shared policy. */
    private fun orderStreams(sources: List<StreamSource>, title: CatalogTitle): List<StreamSource> =
        DesktopStreamOrder.order(sources)

    fun canPlay(source: StreamSource): Boolean {
        val option = sourceOption(source)
        val height = option.height ?: 360
        return AdaptivePlayback.decide(listOf(option.copy(height = height)),
            adaptiveProfile().copy(overrideHeight = height)).compatible.isNotEmpty()
    }

    private fun sourceOption(source: StreamSource, id: String = source.location): SourceOption {
        val metadata = listOf(source.label, source.filename.orEmpty()).joinToString(" ")
        return SourceOption(id, SourceSelectionPolicy.height(metadata), source.sizeBytes,
            source.durationMs ?: selected?.takeIf { it.type == TitleType.MOVIE }?.durationMs,
            source.bitrateKbps, source.seeds, SourceSelectionPolicy.codec(metadata),
            source.audioLanguages, source.subtitleLanguages, source.editionId,
            torrentId = fingerprint(DesktopStreamOrder.torrentId(source), null), fileIndex = source.fileIndex,
            fps = Regex("""(?i)(\d{2,3}(?:\.\d+)?)\s*fps""").find(metadata)?.groupValues?.get(1)?.toDoubleOrNull(),
            bitDepth = Regex("""(?i)\b(8|10|12)[ -]?bit\b""").find(metadata)?.groupValues?.get(1)?.toIntOrNull(),
            hdr = if (Regex("""(?i)\bhdr(?:10\+?)?\b|dolby vision""").containsMatchIn(metadata)) true else null)
    }

    fun resume(entry: DesktopLibraryEntry, restart: Boolean = false) {
        if (!library.allows(entry.title)) return
        val local = entry.localPath
        if (local != null) {
            if (File(local).isFile) play(local, entry.title.title, entry.videoId,
                catalog = if (entry.record.key.kind == LibraryKind.LOCAL) null else entry.title,
                localPath = local, resumePosition = if (restart) 0 else entry.record.positionMs,
                edition = entry.record.key.editionId)
            else error = "Arquivo offline indisponível."
            return
        }
        entry.localSource?.let {
            play(it, entry.title.title, entry.videoId, catalog = null,
                resumePosition = if (restart) 0 else entry.record.positionMs, edition = entry.record.key.editionId)
            return
        }
        request?.cancel()
        selected = entry.title
        streamOrigin = Screen.LIBRARY
        screen = Screen.STREAMS
        streamVideoId = entry.videoId
        streams.clear()
        busy = true
        request = scope.launch {
            try {
                val detail = try { repository().details(entry.title) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { entry.title }
                if (!library.allows(detail)) { error = "Título restrito neste perfil."; return@launch }
                selected = detail
                val sources = orderStreams(repository().streams(detail.type, entry.videoId), detail)
                streams.addAll(sources)
                val matching = sources.firstOrNull { fingerprint(it.location, it.fileIndex) == entry.record.key.editionId }
                if (matching != null) play(matching.location, detail.title, entry.videoId, matching.fileIndex,
                    detail, resumePosition = if (restart) 0 else entry.record.positionMs, stream = matching)
                else notice = "Escolha uma fonte para iniciar uma nova reprodução."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun play(source: String, title: String, key: String, index: Int? = null,
             catalog: CatalogTitle? = selected, localPath: String? = null, resumePosition: Long? = null,
             autoplay: Boolean = true, edition: String? = null, stream: StreamSource? = null,
             automaticCandidates: List<StreamSource> = emptyList(), attempted: Set<String> = emptySet()) {
        if (catalog != null && !library.allows(catalog)) { error = "Título restrito neste perfil."; return }
        if (stream != null && !canPlay(stream)) { error = "Esta versão é incompatível com o aparelho ou o espaço disponível."; return }
        if (catalog == null && library.activeProfile().child) { error = "Arquivo sem classificação."; return }
        request?.cancel()
        val previous = screen
        stopPlayback()
        if (previous != Screen.PLAYER) playerReturn = previous
        screen = Screen.PLAYER
        playingTitle = title
        playbackKey = key
        val media = catalog ?: CatalogTitle("local:" + fingerprint(key, null), TitleType.MOVIE, title)
        val libraryKey = library.key(media, key, edition ?: fingerprint(source, index),
            local = catalog == null)
        val current = PlaybackTarget(library.activeId, media, key, libraryKey, localPath,
            source.takeIf { catalog == null && (it.startsWith("magnet:") || it.startsWith("file:")) })
        currentSource = stream ?: StreamSource(source, "", index)
        manualTracks.clear()
        target = current
        clearMessage()
        busy = true
        val generation = ++playbackGeneration
        val initialPosition = resumePosition ?: library.resumePosition(current.profile, current.title,
            current.videoId, current.key, key, current.localPath, current.localSource)
        val tried = if (stream == null) attempted else attempted + DesktopStreamOrder.identity(stream)
        playbackJob = scope.launch {
            val pending = AtomicReference<DesktopTorrent?>()
            var transferred = false
            var started = false
            var retry: StreamSource? = null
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
                instance.subtitleStyle = SubtitleStyle(
                    store.setting("subtitleSize", "16").toIntOrNull()?.coerceIn(8, 48) ?: 16,
                    store.setting("subtitleColor", "16777215").toIntOrNull() ?: 0xFFFFFF,
                    store.setting("subtitleBackground", "false") == "true",
                    store.setting("subtitleOutline", "true") == "true")
                player = instance
                val imported = library.resumePosition(current.profile, current.title, current.videoId,
                    current.key, key, current.localPath, current.localSource)
                val saved = resumePosition ?: imported
                instance.prepare(location, saved)
                if (resumePosition == 0L) {
                    library.checkpoint(current.profile, current.title, current.videoId, current.key,
                        0, null, false, current.localPath, current.localSource)
                }
                if (imported > 0) flushState()
                // Torrent paths may still be sparse. Preview only completed or explicitly opened files.
                previewFile = current.localPath?.let(::File)?.takeIf { it.isFile }
                busy = false
                delay(250)
                if (generation != playbackGeneration) return@launch
                if (autoplay) instance.play() else instance.pause()
                monitorPlayback(instance, generation, current, automaticCandidates.isNotEmpty(), autoplay) {
                    started = true
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) {
                if (generation == playbackGeneration) {
                    // Only automatically selected versions may be retried. Never discard a
                    // saved position unless the edition and timeline are verified identical.
                    if (!started && automaticCandidates.isNotEmpty() && tried.size < 3 &&
                        e !is org.popcorntime.torrent.TorrentStorageException) {
                        val remaining = automaticCandidates.filter { candidate ->
                            DesktopStreamOrder.identity(candidate) !in tried &&
                                (initialPosition <= 0 || (stream != null &&
                                    SourceSelectionPolicy.canPreservePosition(sourceOption(stream), sourceOption(candidate))))
                        }
                        retry = recommendedStream(remaining, catalog)
                    }
                    if (retry == null) error = message(e)
                    busy = false
                    player?.close()
                    player = null
                    playbackTorrent?.let(::closeTorrent)
                    playbackTorrent = null
                    val backup = switchBackup
                    switchBackup = null
                    if (retry == null && backup != null) scope.launch { backup() }
                }
            } finally {
                if (!transferred) withContext(NonCancellable + Dispatchers.IO) { pending.getAndSet(null)?.close() }
            }
            retry?.let { next ->
                if (generation == playbackGeneration && screen == Screen.PLAYER) {
                    play(next.location, title, key, next.fileIndex, catalog, localPath, initialPosition,
                        autoplay, stream = next, automaticCandidates = automaticCandidates, attempted = tried)
                }
            }
        }
    }

    private suspend fun monitorPlayback(instance: DesktopPlayer, generation: Long, current: PlaybackTarget,
                                        retryBeforeStart: Boolean = false, autoPlay: Boolean = true,
                                        onStarted: () -> Unit = {}) {
        var started = !autoPlay
        val checkpoint = PlaybackCheckpointPolicy()
        val applied = mutableSetOf<String>()
        var prefetched = false
        while (currentCoroutineContext().isActive && generation == playbackGeneration && player === instance) {
            val state = instance.state()
            playback = state
            applyLanguages(instance, current.profile, applied)
            val duration = state.durationMs
            if (!prefetched && smartDownloads && duration != null && state.positionMs >= duration * 0.8) {
                prefetched = true
                prefetchNext(current, generation)
            }
            if (state.phase == PlaybackPhase.PLAYING) {
                started = true
                onStarted()
            }
            if (state.phase == PlaybackPhase.ERROR) {
                if (retryBeforeStart && !started) throw IllegalStateException(state.error ?: "Falha ao iniciar a reprodução.")
                error = state.error
                val backup = switchBackup
                switchBackup = null
                if (backup != null) scope.launch { backup() }
                break
            }
            if (state.phase == PlaybackPhase.PLAYING || state.phase == PlaybackPhase.PAUSED) switchBackup = null
            if (state.phase == PlaybackPhase.ENDED) {
                library.checkpoint(current.profile, current.title, current.videoId, current.key,
                    state.positionMs, state.durationMs, true, current.localPath, current.localSource)
                updateLibrary()
                scheduleNextEpisode(current, generation)
                break
            }
            when (checkpoint.update(state.positionMs, state.durationMs ?: 0L, System.nanoTime() / 1_000_000L, false)) {
                PlaybackCheckpointPolicy.Action.SAVE -> {
                    library.checkpoint(current.profile, current.title, current.videoId, current.key,
                        state.positionMs, state.durationMs, false, current.localPath, current.localSource)
                    if (System.nanoTime() - lastFlush > 15_000_000_000L) flushState()
                }
                PlaybackCheckpointPolicy.Action.CLEAR -> Unit
                PlaybackCheckpointPolicy.Action.NONE -> Unit
            }
            delay(1000)
        }
    }

    fun togglePlayback() {
        if (nextCountdown != null) cancelNext()
        val instance = player ?: return
        val state = playback ?: return
        if (state.phase == PlaybackPhase.ENDED) {
            try {
                instance.prepare(playbackLocation, 0)
                instance.play()
                val generation = playbackGeneration
                val current = target ?: return
                playbackJob = scope.launch { monitorPlayback(instance, generation, current) }
            } catch (e: Exception) { error = message(e) }
        } else if (state.wantsPlayback) instance.pause() else instance.play()
        playback = instance.state()
    }

    fun previewAt(positionMs: Long) {
        previewJob?.cancel()
        previewImage = null
        val file = previewFile ?: return
        val state = playback ?: return
        if (!state.seekable) return
        val time = positionMs.coerceAtLeast(0).let { state.durationMs?.let(it::coerceAtMost) ?: it }
        val generation = playbackGeneration
        previewJob = scope.launch {
            try {
                delay(150)
                val image = thumbnails.load(file, time)
                if (isActive && generation == playbackGeneration) previewImage = image?.toComposeImageBitmap()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Seek time remains available when decoding fails. */ }
            catch (_: LinkageError) { /* VLC preview support may be unavailable. */ }
        }
    }

    fun cancelPreview() {
        previewJob?.cancel()
        previewJob = null
        previewImage = null
    }

    fun seek(positionMs: Long) {
        val state = playback ?: return
        if (!state.seekable) return
        player?.seek(positionMs.coerceAtLeast(0).let { state.durationMs?.let(it::coerceAtMost) ?: it })
    }

    fun jump(deltaMs: Long) { seek((playback?.positionMs ?: 0) + deltaMs) }

    fun setRate(rate: Float) {
        if (runCatching { player?.rate(rate) }.getOrNull() != true) error = "Velocidade indisponível."
    }

    fun setAspect(aspect: String?) {
        if (runCatching { player?.aspect(aspect) }.isFailure) error = "Proporção indisponível."
    }

    fun setSubtitleDelay(ms: Long) { runCatching { player?.subtitleDelay(ms) }.onFailure { error = message(it) } }
    fun setAudioDelay(ms: Long) { runCatching { player?.audioDelay(ms) }.onFailure { error = message(it) } }

    fun selectTrack(kind: String, id: Int) {
        manualTracks.add(kind)
        runCatching { if (kind == "audio") player?.audioTrack(id) else player?.subtitleTrack(id) }
            .onFailure { error = message(it) }
    }

    private fun applyLanguages(instance: DesktopPlayer, profile: String, applied: MutableSet<String>) {
        for (kind in listOf("audio", "subtitle")) {
            if (kind in applied || kind in manualTracks) continue
            val preferred = store.setting("language:" + profile + ":" + kind, "")
            if (preferred.isBlank()) { applied.add(kind); continue }
            val tracks = runCatching { if (kind == "audio") instance.audioTracks() else instance.subtitleTracks() }
                .getOrDefault(emptyList())
            if (tracks.isEmpty()) continue
            val id = if (kind == "subtitle" && preferred.equals("off", true)) -1 else TrackLanguagePolicy.best(preferred, tracks)
            if (id != null) runCatching { if (kind == "audio") instance.audioTrack(id) else instance.subtitleTrack(id) }
            applied.add(kind)
        }
    }

    fun saveLanguage(kind: String, value: String) {
        if (kind !in setOf("audio", "subtitle")) return
        store.setSetting("language:" + library.activeId + ":" + kind, value.trim().take(40))
        flushState()
    }

    fun setting(name: String, fallback: String) = store.setting(name, fallback)
    fun setSetting(name: String, value: String) { store.setSetting(name, value); flushState() }

    fun loadSwitchSources() {
        val current = target ?: return
        if (current.title.id.startsWith("local:")) { error = "Fontes alternativas indisponíveis."; return }
        switchingSource = true
        switchSources.clear()
        request?.cancel()
        busy = true
        request = scope.launch {
            try { switchSources.addAll(orderStreams(repository().streams(current.title.type, current.videoId), current.title)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { if (isActive) busy = false }
        }
    }

    fun closeSwitchSources() {
        request?.cancel()
        switchingSource = false
        busy = false
        switchSources.clear()
    }

    fun canPreserve(source: StreamSource): Boolean = currentSource?.let {
        SourceSelectionPolicy.canPreservePosition(sourceOption(it), sourceOption(source))
    } ?: false

    fun switchSource(source: StreamSource, restartConfirmed: Boolean = false) {
        if (!canPlay(source)) { error = "Esta versão é incompatível com o aparelho ou o espaço disponível."; return }
        val current = target ?: return
        val old = currentSource ?: return
        if (old.location == source.location && old.fileIndex == source.fileIndex) { closeSwitchSources(); return }
        val compatible = canPreserve(source)
        if (!compatible && !restartConfirmed) return
        val state = playback ?: return
        val previousPath = current.localPath
        val previousPosition = state.positionMs
        val playing = state.wantsPlayback
        switchBackup = {
            play(old.location, current.title.title, current.videoId, old.fileIndex, current.title, previousPath,
                resumePosition = previousPosition, autoplay = playing, stream = old)
            notice = "A fonte anterior foi restaurada."
        }
        play(source.location, current.title.title, current.videoId, source.fileIndex, current.title,
            resumePosition = if (compatible) previousPosition else 0, autoplay = playing, stream = source)
    }

    fun availableMarker(type: String): EpisodeMarker? {
        val current = target ?: return null
        val state = playback ?: return null
        val episode = current.title.episodes.firstOrNull { it.id == current.videoId } ?: return null
        return EpisodePlaybackPolicy.marker(episode.markers, type, currentSource?.editionId,
            state.positionMs, state.durationMs, state.seekable)
    }

    fun skipMarker(type: String) { availableMarker(type)?.let { seek(it.endMs) } }

    fun sleepAfter(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) return
        val generation = playbackGeneration
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            if (generation == playbackGeneration) player?.pause()
        }
    }

    private fun scheduleNextEpisode(current: PlaybackTarget, generation: Long) {
        if (!autoplay || current.title.type != TitleType.SERIES) return
        if (nextEpisode(current) == null) return
        nextJob?.cancel()
        nextJob = scope.launch {
            for (seconds in 10 downTo 1) {
                if (generation != playbackGeneration) return@launch
                nextCountdown = seconds
                delay(1000)
            }
            nextCountdown = null
            try {
                val resolved = resolveNext(current) ?: return@launch
                val (next, source, candidates) = resolved
                if (generation == playbackGeneration && current.profile == library.activeId)
                    play(source.location, current.title.title, next.id, source.fileIndex, current.title,
                        stream = source, automaticCandidates = candidates)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
        }
    }

    private fun nextEpisode(current: PlaybackTarget): Episode? {
        if (current.title.type != TitleType.SERIES) return null
        return EpisodePlaybackPolicy.next(current.title.episodes, current.videoId)
    }

    private data class NextSources(val episode: Episode, val source: StreamSource, val candidates: List<StreamSource>)

    private suspend fun resolveNext(current: PlaybackTarget): NextSources? {
        val episodes = current.title.episodes.filter { it.season > 0 && it.number > 0 }
            .sortedWith(compareBy(Episode::season, Episode::number, Episode::id))
        val index = episodes.indexOfFirst { it.id == current.videoId }
        if (index < 0) return null
        for (next in episodes.drop(index + 1).take(10)) {
            val sources = try { repository().streams(TitleType.SERIES, next.id) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue }
            val candidates = automaticSources(sources, current.title)
            candidates.firstOrNull()?.let { return NextSources(next, it, candidates) }
        }
        return null
    }

    private fun prefetchNext(current: PlaybackTarget, generation: Long) {
        if (nextEpisode(current) == null) return
        prefetchJob = scope.launch {
            try {
                val (next, source) = resolveNext(current) ?: return@launch
                if (generation != playbackGeneration || current.profile != library.activeId ||
                    !library.allows(current.title)) return@launch
                val item = Download(UUID.randomUUID().toString(), current.title.title + " · " + next.title,
                    source.location, source.fileIndex, profileId = current.profile, mediaId = next.id,
                    titleId = current.title.id, automatic = true, sizeBytes = source.sizeBytes)
                if (smartDownloadAllowed(item)) {
                    downloads.add(item)
                    library.saveDownloadTitle(item.id, current.title)
                    persistDownloads()
                    scheduleDownload()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Prefetch is optional. */ }
        }
    }

    fun cancelNext() { nextJob?.cancel(); nextCountdown = null }

    private fun stopPlayback() {
        playbackGeneration++
        sleepJob?.cancel()
        prefetchJob?.cancel()
        cancelNext()
        switchingSource = false
        switchSources.clear()
        playbackJob?.cancel()
        playbackJob = null
        val old = player
        if (old != null) {
            runCatching {
                val state = old.state()
                val current = target
                if (current != null && state.phase != PlaybackPhase.ENDED && state.positionMs > 0)
                    library.checkpoint(current.profile, current.title, current.videoId, current.key,
                        state.positionMs, state.durationMs, false, current.localPath, current.localSource)
            }
            runCatching { old.close() }
        }
        player = null
        playback = null
        target = null
        currentSource = null
        cancelPreview()
        thumbnails.clear()
        previewFile = null
        val torrent = playbackTorrent
        playbackTorrent = null
        if (torrent != null) closeTorrent(torrent)
        if (playbackKey.isNotEmpty()) flushState()
        playbackKey = ""
        playbackLocation = ""
        busy = false
    }

    fun addDownload(source: String, title: String, index: Int? = null, sizeBytes: Long? = null) {
        if (downloads.any { it.source == source && it.fileIndex == index && it.profileId == library.activeId }) {
            notice = "Esta fonte já está na fila."
            return
        }
        if (screen != Screen.STREAMS && library.activeProfile().child) {
            error = "Fonte sem classificação."; return
        }
        if (screen == Screen.STREAMS && selected?.let(library::allows) != true) {
            error = "Título restrito neste perfil."; return
        }
        val catalog = selected.takeIf { screen == Screen.STREAMS }
        val item = Download(UUID.randomUUID().toString(), title, source, index, profileId = library.activeId,
            mediaId = streamVideoId.takeIf { catalog != null && it.isNotEmpty() }, titleId = catalog?.id, sizeBytes = sizeBytes)
        downloads.add(item)
        yieldAutomaticDownload()
        catalog?.let { library.saveDownloadTitle(item.id, it) }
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
        if (downloads.any { it.id == id && !it.automatic }) yieldAutomaticDownload()
        replaceDownload(id) { it.copy(phase = DownloadPhase.QUEUED, error = null) }
        persistDownloads()
        scheduleDownload()
    }

    private fun yieldAutomaticDownload() {
        val id = activeDownload ?: return
        if (downloads.none { it.id == id && it.automatic }) return
        queueGeneration++
        activeDownload = null
        downloadJob?.cancel()
        replaceDownload(id) { it.copy(phase = DownloadPhase.QUEUED) }
    }

    fun removeDownload(id: String) {
        if (activeDownload == id) { queueGeneration++; activeDownload = null; downloadJob?.cancel() }
        downloads.removeAll { it.id == id }
        library.removeDownloadTitle(id)
        persistDownloads()
        scheduleDownload()
    }

    private fun smartDownloadAllowed(item: Download): Boolean {
        val directory = store.directory.toFile()
        val connected = runCatching { NetworkInterface.getNetworkInterfaces().toList().any { it.isUp && !it.isLoopback } }
            .getOrDefault(false)
        val candidate = SmartDownloadCandidate(item.profileId, item.mediaId.orEmpty(), item.source + "|" + item.fileIndex, item.sizeBytes)
        val others = downloads.filter { it.id != item.id && it.profileId == item.profileId }
        val used = others.filter { it.automatic }.sumOf { it.sizeBytes ?: 0L }
        val metered = store.setting("metered", "false") == "true"
        val allowMetered = store.setting("allowMetered", "false") == "true"
        val quota = store.setting("smartQuotaMb", "2048").toLongOrNull()?.coerceIn(1, 1_000_000) ?: 2048L
        val budget = SmartDownloadBudget(smartDownloads, connected, metered, allowMetered, directory.usableSpace, used,
            quota * 1024 * 1024)
        val existing = others.map { Triple(it.profileId, it.mediaId.orEmpty(), it.source + "|" + it.fileIndex) }.toSet()
        return SmartDownloadPolicy.evaluate(candidate, budget, existing) == SmartDownloadDecision.QUEUE
    }

    private fun scheduleDownload() {
        if (closing || activeDownload != null) return
        val item = downloads.firstOrNull { it.phase == DownloadPhase.QUEUED && it.profileId == library.activeId && !it.automatic }
            ?: downloads.firstOrNull { it.phase == DownloadPhase.QUEUED && it.profileId == library.activeId && it.automatic &&
                smartDownloadAllowed(it) } ?: return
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
                    if (item.automatic && !smartDownloadAllowed(item)) {
                        replaceDownload(item.id) { it.copy(phase = DownloadPhase.QUEUED) }
                        persistDownloads()
                        break
                    }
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

    fun openDownload(item: Download) {
        if (item.profileId != library.activeId || item.phase != DownloadPhase.COMPLETE) return
        val file = item.path?.let(::File)
        if (file == null || !file.isFile) { error = "Arquivo offline indisponível."; return }
        val title = library.downloadTitle(item.id)
        if (title == null && library.activeProfile().child) { error = "Arquivo sem classificação."; return }
        if (title != null && !library.allows(title)) { error = "Título restrito neste perfil."; return }
        play(file.absolutePath, item.title, item.mediaId ?: item.id, catalog = title, localPath = file.absolutePath,
            edition = fingerprint(item.source, item.fileIndex))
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
        if (download) addDownload(source, title) else play(source, title, source, catalog = null)
    }

    fun openFile(file: File) {
        if (file.extension.equals("torrent", true)) openInput(file.toURI().toString(), false)
        else play(file.absolutePath, file.name, file.canonicalPath, catalog = null, localPath = file.absolutePath)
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
