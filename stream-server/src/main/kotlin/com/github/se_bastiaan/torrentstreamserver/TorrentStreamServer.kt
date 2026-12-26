package com.github.se_bastiaan.torrentstreamserver

import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstream.TorrentOptions
import com.github.se_bastiaan.torrentstream.TorrentStream
import com.github.se_bastiaan.torrentstream.listeners.TorrentListener
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Coordinates the torrent session and the HTTP endpoint used by playback. */
class TorrentStreamServer private constructor() {
    private val listeners = CopyOnWriteArrayList<TorrentServerListener>()
    private var options = TorrentOptions.Builder().build()
    @Volatile private var stream: TorrentStream? = null
    @Volatile private var webServer: TorrentStreamWebServer? = null
    private var serverHost: String? = null
    private var serverPort: Int? = null

    fun getOptions() = options
    fun setTorrentOptions(value: TorrentOptions) {
        options = value
        stream?.setOptions(value)
    }
    fun setServerHost(value: String?) { serverHost = value }
    fun setServerPort(value: Int?) { serverPort = value }
    fun isStreaming() = stream?.isStreaming() == true
    fun resumeSession() { stream?.resumeSession() }
    fun pauseSession() { stream?.pauseSession() }
    fun getCurrentTorrentUrl() = stream?.getCurrentTorrentUrl()
    fun getTotalDhtNodes() = stream?.getTotalDhtNodes() ?: 0
    fun getCurrentTorrent() = stream?.getCurrentTorrent()
    fun getCurrentStreamUrl() = webServer?.takeIf { it.wasStarted() }?.getStreamUrl()

    fun addListener(listener: TorrentServerListener?) { if (listener != null) listeners.addIfAbsent(listener) }
    fun removeListener(listener: TorrentServerListener?) { if (listener != null) listeners.remove(listener) }

    fun startTorrentStream() {
        stream = TorrentStream.init(options).also { it.addListener(internalListener) }
    }

    fun stopTorrentStream() {
        stopStream()
        stream?.removeListener(internalListener)
        stream?.pauseSession()
        stream = null
    }

    @JvmOverloads @Throws(IOException::class, TorrentStreamNotInitializedException::class)
    fun startStream(torrentUrl: String, file: String = "", srtSubtitleFile: File? = null, vttSubtitleFile: File? = null) {
        val current = stream ?: throw TorrentStreamNotInitializedException()
        if (current.isStreaming()) return
        val server = TorrentStreamWebServer(serverHost, requireNotNull(serverPort) { "Server port is required" })
        server.setSrtSubtitleLocation(srtSubtitleFile)
        server.setVttSubtitleLocation(vttSubtitleFile)
        server.start()
        webServer = server
        current.startStream(torrentUrl, file)
    }

    fun setStreamSrtSubtitle(file: File?) { webServer?.setSrtSubtitleLocation(file) }
    fun setStreamVttSubtitle(file: File?) { webServer?.setVttSubtitleLocation(file) }

    fun stopStream() {
        webServer?.stop()
        webServer = null
        stream?.stopStream()
    }

    private val internalListener = object : TorrentListener {
        override fun onStreamPrepared(torrent: Torrent) { listeners.forEach { it.onStreamPrepared(torrent) } }
        override fun onStreamStarted(torrent: Torrent) { listeners.forEach { it.onStreamStarted(torrent) } }
        override fun onStreamError(torrent: Torrent?, error: Exception) { listeners.forEach { it.onStreamError(torrent, error) } }
        override fun onStreamProgress(torrent: Torrent, status: StreamStatus) { listeners.forEach { it.onStreamProgress(torrent, status) } }
        override fun onStreamStopped() { listeners.forEach { it.onStreamStopped() } }
        override fun onStreamReady(torrent: Torrent) {
            val server = webServer ?: return
            server.setVideoTorrent(torrent)
            listeners.forEach { it.onStreamReady(torrent) }
            server.getStreamUrl()?.let { url -> listeners.forEach { it.onServerReady(url) } }
        }
    }

    companion object {
        private val singleton by lazy { TorrentStreamServer() }
        @JvmStatic fun getInstance(): TorrentStreamServer = singleton
    }
}
