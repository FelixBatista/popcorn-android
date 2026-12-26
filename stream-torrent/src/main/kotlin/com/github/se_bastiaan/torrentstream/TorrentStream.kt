/* Copyright (C) 2015-2018 Sébastiaan (github.com/se-bastiaan)
 * Licensed under the Apache License, Version 2.0. See third_party/Apache-2.0.txt.
 */
package com.github.se_bastiaan.torrentstream

import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.github.se_bastiaan.torrentstream.exceptions.DirectoryModifyException
import com.github.se_bastiaan.torrentstream.exceptions.NotInitializedException
import com.github.se_bastiaan.torrentstream.exceptions.TorrentInfoException
import com.github.se_bastiaan.torrentstream.listeners.DHTStatsAlertListener
import com.github.se_bastiaan.torrentstream.listeners.TorrentAddedAlertListener
import com.github.se_bastiaan.torrentstream.listeners.TorrentListener
import com.github.se_bastiaan.torrentstream.utils.FileUtils
import com.github.se_bastiaan.torrentstream.utils.ThreadUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.settings_pack

/** Owns the Android native session and runs metadata and preparation off the UI thread. */
class TorrentStream private constructor(options: TorrentOptions) {
    @Volatile private var configuration = options
    @Volatile private var session: SessionManager? = null
    @Volatile private var activeTorrent: Torrent? = null
    @Volatile private var currentUrl: String? = null
    @Volatile private var dhtNodes = 0
    @Volatile private var streaming = false
    @Volatile private var generation = 0L
    @Volatile private var initializationError: Exception? = null

    private val listeners = CopyOnWriteArrayList<TorrentListener>()
    private val initialized = CountDownLatch(1)
    private val sessionThread = HandlerThread("TORRENTSTREAM_LIBTORRENT").apply { start() }
    private val sessionHandler = Handler(sessionThread.looper)
    private var streamingThread: HandlerThread? = null
    private var streamingHandler: Handler? = null
    private var pendingListener: TorrentAddedAlertListener? = null

    private val preparationCheck = object : Runnable {
        override fun run() {
            val torrent = activeTorrent ?: return
            torrent.reconcilePreparation()
            if (streaming && activeTorrent === torrent) sessionHandler.postDelayed(this, 1500)
        }
    }

    private val dhtListener = object : DHTStatsAlertListener() {
        override fun stats(totalDhtNodes: Int) { dhtNodes = totalDhtNodes }
    }

    init {
        sessionHandler.post {
            try {
                session = SessionManager()
                val native = checkNotNull(session)
                applyOptions(configuration)
                native.addListener(dhtListener)
                native.startDht()
            } catch (error: Exception) {
                initializationError = error
                Log.e(TAG, "Cannot start torrent session", error)
            } catch (error: LinkageError) {
                initializationError = IllegalStateException("Cannot load torrent library", error)
                Log.e(TAG, "Cannot load torrent library", error)
            } finally {
                initialized.countDown()
            }
        }
    }

    fun getSessionManager(): SessionManager? = session
    fun getCurrentTorrent(): Torrent? = activeTorrent
    fun getCurrentTorrentUrl(): String? = currentUrl
    fun getTotalDhtNodes(): Int = dhtNodes
    fun isStreaming(): Boolean = streaming
    fun getOptions(): TorrentOptions = configuration

    fun resumeSession() {
        sessionHandler.post {
            val native = session ?: return@post
            if (native.isPaused) native.resume()
            if (!native.isDhtRunning) native.startDht()
        }
    }

    fun pauseSession() {
        if (!streaming) sessionHandler.post { if (!streaming) session?.pause() }
    }

    fun setOptions(options: TorrentOptions) {
        configuration = options
        sessionHandler.post { if (session != null) applyOptions(configuration) }
    }

    fun addListener(listener: TorrentListener?) {
        if (listener != null) listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: TorrentListener?) {
        if (listener != null) listeners.remove(listener)
    }

    @JvmOverloads @Synchronized
    fun startStream(torrentUrl: String, file: String = "") {
        if (streaming) return
        streaming = true
        val request = ++generation
        currentUrl = torrentUrl
        val worker = HandlerThread("TORRENTSTREAMER_STREAMING").apply { start() }
        streamingThread = worker
        streamingHandler = Handler(worker.looper).also { handler ->
            handler.post {
                try {
                    initialized.await()
                    if (request != generation) return@post
                    initializationError?.let { throw it }
                    val native = checkNotNull(session)
                    val directory = File(configuration.saveLocation)
                    if (!directory.isDirectory && !directory.mkdirs()) throw DirectoryModifyException()
                    val params = getTorrentParams(torrentUrl, directory, native)
                    params.setSavePath(directory.absolutePath)
                    params.setFlags(params.flags.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD))
                    val expectedHash = checkNotNull(params.torrentInfo).infoHashes().best.toString()
                    synchronized(this) {
                        if (request != generation) return@post
                        pendingListener?.let(native::removeListener)
                        val added = object : TorrentAddedAlertListener() {
                            override fun torrentAdded(alert: AddTorrentAlert) {
                                onTorrentAdded(native, alert, request, file, expectedHash, this)
                            }
                        }
                        pendingListener = added
                        native.addListener(added)
                        native.swig().async_add_torrent(params.swig())
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } catch (error: Exception) {
                    synchronized(this) {
                        if (request == generation) {
                            streaming = false
                            val failure = if (error is DirectoryModifyException || error is TorrentInfoException) error
                            else TorrentInfoException(error)
                            notifyListeners { it.onStreamError(null, failure) }
                        }
                    }
                }
            }
        }
    }

    private fun onTorrentAdded(native: SessionManager, alert: AddTorrentAlert, request: Long, file: String,
                               expectedHash: String, owner: TorrentAddedAlertListener) {
        synchronized(this) {
            if (pendingListener !== owner || alert.params().torrentInfo?.infoHashes()?.best?.toString() != expectedHash) return
            var handle: TorrentHandle? = null
            try {
                if (alert.error().isError) throw IllegalStateException(alert.error().message)
                handle = native.find(alert.handle().infoHash())
                if (handle == null || !handle.isValid) throw IllegalStateException("Torrent handle unavailable")
                if (request != generation || !streaming) {
                    native.remove(handle)
                    return
                }
                val torrent = Torrent(handle, internalListener, configuration.prepareSize, file)
                activeTorrent = torrent
                native.addListener(torrent)
                sessionHandler.removeCallbacks(preparationCheck)
                sessionHandler.postDelayed(preparationCheck, 1500)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Cannot prepare torrent", error)
                if (handle != null && handle.isValid) native.remove(handle)
                if (request == generation) {
                    streaming = false
                    notifyListeners { it.onStreamError(null, error) }
                }
            } finally {
                native.removeListener(owner)
                pendingListener = null
            }
        }
    }

    @Synchronized
    fun stopStream() {
        generation++
        streaming = false
        sessionHandler.removeCallbacks(preparationCheck)
        streamingHandler?.removeCallbacksAndMessages(null)
        streamingHandler = null
        pendingListener?.let { session?.removeListener(it) }
        pendingListener = null
        val torrent = activeTorrent
        if (torrent != null) {
            val location = torrent.saveLocation
            torrent.closeStreams()
            torrent.pause()
            session?.removeListener(torrent)
            session?.remove(torrent.torrentHandle)
            activeTorrent = null
            if (configuration.removeFiles == true) {
                thread(name = "torrent-cleanup", isDaemon = true) {
                    repeat(5) {
                        if (!location.exists() || FileUtils.recursiveDelete(location)) return@thread
                        try { Thread.sleep(1000) } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@thread
                        }
                    }
                }
            }
        }
        streamingThread?.quitSafely()
        streamingThread = null
        notifyListeners { it.onStreamStopped() }
    }

    private fun getTorrentParams(url: String, directory: File, native: SessionManager): AddTorrentParams {
        val data = when {
            url.startsWith("magnet:") -> native.fetchMagnet(url, 30, directory)
            url.startsWith("https://") || url.startsWith("http://") -> {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = true
                try { connection.inputStream.use(::readMetadata) } finally { connection.disconnect() }
            }
            url.startsWith("file:") -> FileInputStream(File(checkNotNull(Uri.parse(url).path))).use(::readMetadata)
            else -> throw IOException("Unsupported torrent location")
        }
        if (data == null || data.isEmpty()) throw IOException("Torrent metadata unavailable")
        val error = error_code()
        // Preserve trackers, web seeds and v2 piece layers in the full parameter object.
        val params = AddTorrentParams(add_torrent_params.load_torrent_buffer(Vectors.bytes2byte_vector(data), error))
        if (error.value() != 0) throw IOException(error.message())
        return params
    }

    private fun readMetadata(input: InputStream): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return result.toByteArray()
            if (result.size() + count > MAX_METADATA_BYTES) throw IOException("Torrent metadata too large")
            result.write(buffer, 0, count)
        }
    }

    private fun applyOptions(options: TorrentOptions) {
        val native = session ?: return
        val settings = SettingsPack()
            .anonymousMode(options.anonymousMode == true)
            .connectionsLimit(options.maxConnections ?: 200)
            .downloadRateLimit(options.maxDownloadSpeed ?: 0)
            .uploadRateLimit(options.maxUploadSpeed ?: 0)
            .activeDhtLimit(options.maxDht ?: 88)
        val port = options.listeningPort ?: -1
        if (port != -1) settings.setString(settings_pack.string_types.listen_interfaces.swigValue(), "0.0.0.0:$port")
        options.proxyHost?.let {
            settings.setString(settings_pack.string_types.proxy_hostname.swigValue(), it)
            options.proxyUsername?.let { user ->
                settings.setString(settings_pack.string_types.proxy_username.swigValue(), user)
                options.proxyPassword?.let { password ->
                    settings.setString(settings_pack.string_types.proxy_password.swigValue(), password)
                }
            }
        }
        options.peerFingerprint?.let { settings.setString(settings_pack.string_types.peer_fingerprint.swigValue(), it) }
        if (!native.isRunning) {
            native.start(SessionParams(settings))
            // A paused native session cannot verify files or exchange pieces.
            if (native.isPaused) native.resume()
        } else {
            native.applySettings(settings)
        }
    }

    private fun notifyListeners(action: (TorrentListener) -> Unit) {
        listeners.forEach { listener -> ThreadUtils.runOnUiThread { action(listener) } }
    }

    private val internalListener = object : TorrentListener {
        override fun onStreamPrepared(torrent: Torrent) {
            notifyListeners { it.onStreamPrepared(torrent) }
            if (configuration.autoDownload == true) torrent.startDownload()
        }
        override fun onStreamStarted(torrent: Torrent) = notifyListeners { it.onStreamStarted(torrent) }
        override fun onStreamReady(torrent: Torrent) = notifyListeners { it.onStreamReady(torrent) }
        override fun onStreamError(torrent: Torrent?, error: Exception) = notifyListeners { it.onStreamError(torrent, error) }
        override fun onStreamProgress(torrent: Torrent, status: StreamStatus) = notifyListeners { it.onStreamProgress(torrent, status) }
        override fun onStreamStopped() = Unit
    }

    companion object {
        private const val TAG = "TorrentStream"
        private const val MAX_METADATA_BYTES = 32 * 1024 * 1024
        @Volatile private var instance: TorrentStream? = null

        @JvmStatic @Synchronized
        fun init(options: TorrentOptions): TorrentStream {
            val existing = instance
            if (existing != null) {
                existing.setOptions(options)
                existing.resumeSession()
                return existing
            }
            return TorrentStream(options).also { instance = it }
        }

        @JvmStatic @Throws(NotInitializedException::class)
        fun getInstance(): TorrentStream = instance ?: throw NotInitializedException()
    }
}
