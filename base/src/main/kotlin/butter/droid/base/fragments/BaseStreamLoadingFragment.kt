// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.fragments

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.Fragment
import butter.droid.base.R
import butter.droid.base.activities.TorrentActivity
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.subs.SubtitleDownloader
import butter.droid.base.subs.TimedTextObject
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ThreadUtils
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener
import timber.log.Timber
import javax.inject.Inject

/** Coordinates the torrent service, subtitles, and the handoff to the player. */
abstract class BaseStreamLoadingFragment : Fragment(), TorrentServerListener,
    SubtitleDownloader.ISubtitleDownloaderListener, SubsProvider.Callback {

    @Inject lateinit var providerManager: ProviderManager

    @JvmField protected var mCallback: FragmentListener? = null
    @JvmField protected var mPlayingExternal = false
    @JvmField protected var mPlayerStarted = false
    @JvmField protected var mStreamInfo: StreamInfo? = null
    private val playbackStart = PlaybackStartGate()
    private var service: TorrentService? = null
    private var state: State? = null

    enum class State { UNINITIALISED, WAITING_TORRENT, WAITING_SUBTITLES, BUFFERING, STREAMING, ERROR }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        retainInstance = true
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mCallback = context as? FragmentListener
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        check(activity is TorrentActivity) { "Parent activity must provide a torrent service" }
        mStreamInfo = mCallback?.getStreamInformation()
        if (mStreamInfo == null) {
            activity?.finish()
            return
        }
        loadSubtitles()
    }

    fun onTorrentServiceConnected() {
        val activity = activity as? TorrentActivity ?: return
        service = activity.getTorrentService()
        service?.let {
            it.addListener(this)
            startStream()
        }
    }

    fun onTorrentServiceDisconnected() {
        service?.removeListener(this)
        service = null
    }

    protected fun setExternalPlayerIntent(intent: Intent?) { service?.setExternalPlayerIntent(intent) }

    override fun onPause() {
        service?.removeListener(this)
        super.onPause()
    }

    override fun onDetach() {
        service?.removeListener(this)
        mCallback = null
        super.onDetach()
    }

    protected abstract fun updateView(state: State, extra: Any?)
    protected abstract fun startPlayerActivity(location: String, resumePosition: Int)

    protected fun setState(value: State) = setState(value, null)

    private fun setState(value: State, extra: Any?) {
        state = value
        ThreadUtils.runOnUiThread {
            if (isAdded && view != null) updateView(value, extra)
        }
    }

    private fun startPlayer() {
        val location = playbackStart.getLocation() ?: return
        val currentService = service ?: return
        if (mPlayerStarted || !isAdded) return
        if (playbackStart.getReadyLocation() == null) {
            setState(State.WAITING_SUBTITLES)
            return
        }
        Timber.d("Starting video player")
        currentService.removeListener(this)
        startPlayerActivity(location, 0)
        mPlayerStarted = true
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        if (mPlayerStarted && !mPlayingExternal) {
            activity?.onBackPressed()
            return
        }
        service?.let {
            if (it.isStreaming() && it.isReady()) {
                it.getCurrentTorrent()?.let(::onStreamReady)
                handleServerReady(it.getCurrentStreamUrl())
            }
        }
        setState(state ?: State.WAITING_TORRENT)
    }

    private fun startStream() {
        val current = service ?: return
        val info = mStreamInfo ?: return
        val url = info.getTorrentUrl()
        val file = info.getTorrentFile().orEmpty()
        if (url.isNullOrEmpty()) {
            setState(State.ERROR, getString(R.string.torrent_failed))
            return
        }
        if (current.isStreaming() && current.getCurrentTorrentUrl() != url) {
            current.stopStreaming()
        } else if (current.isReady()) {
            current.getCurrentTorrent()?.let(::onStreamReady)
            handleServerReady(current.getCurrentStreamUrl())
        }
        current.streamTorrent(url, file)
    }

    fun cancelStream() { service?.stopStreaming() }

    override fun onStreamStarted(torrent: Torrent) = setState(State.BUFFERING)
    override fun onStreamError(torrent: Torrent?, error: Exception) {
        ThreadUtils.runOnUiThread {
            if (!isAdded || activity == null || activity?.isFinishing == true) return@runOnUiThread
            val message = when (error.message) {
                "Write error" -> R.string.error_files
                "Torrent error" -> R.string.torrent_failed
                else -> R.string.unknown_error
            }
            setState(State.ERROR, getString(message))
        }
    }

    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onStreamPrepared(torrent: Torrent) = Unit
    override fun onStreamStopped() = Unit

    override fun onServerReady(url: String) {
        ThreadUtils.runOnUiThread { handleServerReady(url) }
    }

    private fun handleServerReady(url: String?) {
        if (url.isNullOrEmpty()) {
            setState(State.ERROR, if (isAdded) getString(R.string.unknown_error) else null)
            return
        }
        playbackStart.serverReady(url)
        startPlayer()
    }

    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) {
        ThreadUtils.runOnUiThread {
            if (mPlayerStarted) return@runOnUiThread
            if (playbackStart.getLocation() != null) startPlayer() else setState(State.STREAMING, status)
        }
    }

    private fun loadSubtitles() {
        val media = mStreamInfo?.getMedia() ?: return
        val provider = providerManager.currentSubsProvider ?: return
        when (media) {
            is Episode -> provider.getList(media, this)
            is Movie -> provider.getList(media, this)
        }
    }

    override fun onSuccess(items: Map<String, String>?) {
        ThreadUtils.runOnUiThread { handleSubtitlesFound(items) }
    }

    private fun handleSubtitlesFound(items: Map<String, String>?) {
        val info = mStreamInfo ?: return
        if (!isAdded || activity == null || mPlayerStarted) return
        val media = info.getMedia() ?: return
        media.subtitles = items?.toMutableMap()
        playbackStart.subtitlesFinished()
        if (items.isNullOrEmpty()) {
            startPlayer()
            return
        }
        if (info.getSubtitleLanguage() == null) {
            val preferred = PrefUtils.get(requireActivity(), Prefs.SUBTITLE_DEFAULT, "en")
            info.setSubtitleLanguage(when {
                items.containsKey(preferred) -> preferred
                items.containsKey("en") -> "en"
                else -> SubsProvider.SUBTITLE_LANGUAGE_NONE
            })
        }
        val language = info.getSubtitleLanguage()
        if (language.isNullOrEmpty() || language == SubsProvider.SUBTITLE_LANGUAGE_NONE) {
            startPlayer()
            return
        }
        val provider = providerManager.currentSubsProvider
        if (provider == null || !provider.isAvailable()) {
            info.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE)
            startPlayer()
            return
        }
        playbackStart.subtitlesStarted()
        SubtitleDownloader(provider, requireActivity(), info, language).apply {
            setSubtitleDownloaderListener(this@BaseStreamLoadingFragment)
            downloadSubtitle()
        }
    }

    override fun onFailure(e: Exception?) {
        ThreadUtils.runOnUiThread { finishSubtitlePreparation(false) }
    }

    override fun onSubtitleDownloadCompleted(isSuccessful: Boolean, subtitleFile: TimedTextObject?) {
        ThreadUtils.runOnUiThread { finishSubtitlePreparation(isSuccessful) }
    }

    private fun finishSubtitlePreparation(successful: Boolean) {
        playbackStart.subtitlesFinished()
        if (!successful) mStreamInfo?.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE)
        startPlayer()
    }

    interface FragmentListener { fun getStreamInformation(): StreamInfo? }
}
