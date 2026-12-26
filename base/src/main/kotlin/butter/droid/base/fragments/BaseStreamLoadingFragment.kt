// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.fragments

import android.content.Context
import android.content.Intent
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.Formatter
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
import butter.droid.base.utils.LibraryStore
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.base.utils.SourceSwitch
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
    private var profileId: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val subtitleTimeout = Runnable {
        playbackStart.subtitlesFinished()
        startPlayer()
    }
    private var service: TorrentService? = null
    private var state: State? = null
    private val initialWait = InitialStreamWait()
    private var storageSuspended = false
    private var availableStorageBytes: Long? = null
    private var waitMessage: String? = null
    private var retryDialog: AlertDialog? = null
    private var restoringSource = false
    private val monitorInitialWait = object : Runnable {
        override fun run() {
            if (!isAdded || !isResumed || mPlayerStarted || playbackStart.getLocation() != null) return
            when (initialWait.stage(SystemClock.elapsedRealtime())) {
                InitialStreamWait.Stage.NONE -> Unit
                InitialStreamWait.Stage.NOTICE, InitialStreamWait.Stage.RETRY -> {
                    val host = activity ?: return
                    val message = when {
                        storageSuspended -> availableStorageBytes?.let {
                            getString(R.string.initial_wait_storage_space, Formatter.formatFileSize(host, it))
                        } ?: getString(R.string.initial_wait_storage)
                        !NetworkUtils.isNetworkConnected(host) -> getString(R.string.initial_wait_network)
                        else -> getString(R.string.initial_wait_data)
                    }
                    if (message != waitMessage) {
                        waitMessage = message
                        setState(State.WAITING_DATA, message)
                    }
                    if (initialWait.stage(SystemClock.elapsedRealtime()) == InitialStreamWait.Stage.RETRY &&
                        retryDialog == null && !host.isFinishing &&
                        childFragmentManager.fragments.none { it is androidx.fragment.app.DialogFragment && it.dialog?.isShowing == true }) {
                        retryDialog = AlertDialog.Builder(host).setMessage(message)
                            .setPositiveButton(R.string.initial_wait_retry) { _, _ ->
                                initialWait.reset(SystemClock.elapsedRealtime())
                                waitMessage = null
                                service?.retryStreaming()
                                if (service?.isStreaming() != true) startStream()
                            }.setNegativeButton(R.string.initial_wait_back) { _, _ ->
                                if (!restorePreviousSource()) {
                                    cancelStream()
                                    host.finish()
                                }
                            }.setOnDismissListener { retryDialog = null }.show()
                    }
                }
            }
            main.postDelayed(this, 1000)
        }
    }

    private fun stopInitialWait() {
        main.removeCallbacks(monitorInitialWait)
        retryDialog?.dismiss()
        retryDialog = null
    }

    enum class State { UNINITIALISED, WAITING_TORRENT, WAITING_SUBTITLES, WAITING_DATA, BUFFERING, STREAMING, ERROR }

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
        if (!LibraryStore.allows(requireContext(), mStreamInfo?.getMedia())) {
            activity?.finish()
            return
        }
        profileId = LibraryStore.activeProfileId(requireContext())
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
        stopInitialWait()
        service?.removeListener(this)
        super.onPause()
    }

    override fun onDetach() {
        stopInitialWait()
        main.removeCallbacks(subtitleTimeout)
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
        if (!isCurrentProfileAllowed()) { activity?.finish(); return }
        val location = playbackStart.getLocation() ?: return
        val currentService = service ?: return
        if (mPlayerStarted || !isAdded) return
        if (playbackStart.getReadyLocation() == null) {
            setState(State.WAITING_SUBTITLES)
            return
        }
        Timber.d("Starting video player")
        stopInitialWait()
        currentService.removeListener(this)
        mPlayerStarted = true
        startPlayerActivity(location, 0)
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        if (!isCurrentProfileAllowed()) { activity?.finish(); return }
        if (mPlayerStarted && !mPlayingExternal) {
            activity?.onBackPressed()
            return
        }
        if (!mPlayerStarted && playbackStart.getLocation() == null) {
            initialWait.reset(SystemClock.elapsedRealtime())
            waitMessage = null
            main.removeCallbacks(monitorInitialWait)
            main.post(monitorInitialWait)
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
        val host = context ?: return
        if (!SourceSwitch.valid(host, activity?.intent ?: return)) { activity?.finish(); return }
        if (!isCurrentProfileAllowed()) return
        val url = info.getTorrentUrl()
        val file = info.getTorrentFile().orEmpty()
        if (url.isNullOrEmpty()) {
            if (restorePreviousSource()) return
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

    protected fun isCurrentProfileAllowed(): Boolean {
        val host = context ?: return false
        val info = mStreamInfo ?: return false
        return profileId != null && profileId == LibraryStore.activeProfileId(host) && LibraryStore.allows(host, info.getMedia())
    }

    fun cancelStream() { service?.stopStreaming() }

    fun restorePreviousSource(): Boolean {
        val host = activity ?: return false
        val info = mStreamInfo ?: return false
        if (!SourceSwitch.hasPrevious(host.intent)) return false
        if (restoringSource) return true
        restoringSource = true
        stopInitialWait()
        return SourceSwitch.restore(host, info) { cancelStream() }
    }

    override fun onStreamStarted(torrent: Torrent) = setState(State.BUFFERING)
    override fun onStreamError(torrent: Torrent?, error: Exception) {
        ThreadUtils.runOnUiThread {
            if (!isAdded || activity == null || activity?.isFinishing == true) return@runOnUiThread
            if (restorePreviousSource()) return@runOnUiThread
            stopInitialWait()
            val message = when (error.message) {
                "Write error" -> R.string.error_files
                "Torrent error" -> R.string.torrent_failed
                else -> R.string.unknown_error
            }
            setState(State.ERROR, getString(message))
        }
    }

    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onStreamPrepared(torrent: Torrent) {
        main.post {
            if (!mPlayerStarted) initialWait.reset(SystemClock.elapsedRealtime())
        }
    }
    override fun onStreamStopped() = Unit

    override fun onServerReady(url: String) {
        ThreadUtils.runOnUiThread { handleServerReady(url) }
    }

    private fun handleServerReady(url: String?) {
        if (url.isNullOrEmpty()) {
            if (restorePreviousSource()) return
            setState(State.ERROR, if (isAdded) getString(R.string.unknown_error) else null)
            return
        }
        stopInitialWait()
        playbackStart.serverReady(url)
        startPlayer()
    }

    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) {
        ThreadUtils.runOnUiThread {
            if (mPlayerStarted) return@runOnUiThread
            storageSuspended = status.storageSuspended
            availableStorageBytes = status.availableStorageBytes
            if (initialWait.observe(status.verifiedBytes, SystemClock.elapsedRealtime())) {
                waitMessage = null
                retryDialog?.dismiss()
                retryDialog = null
            } else if (waitMessage != null) return@runOnUiThread
            if (playbackStart.getLocation() != null) startPlayer() else setState(State.STREAMING, status)
        }
    }

    private fun loadSubtitles() {
        val info = mStreamInfo ?: return
        val media = info.getMedia() ?: return
        val language = info.getSubtitleLanguage()
        val preferred = PrefUtils.get(requireActivity(), Prefs.SUBTITLE_DEFAULT, "en")
        if (language == SubsProvider.SUBTITLE_LANGUAGE_NONE ||
            (language == null && preferred == SubsProvider.SUBTITLE_LANGUAGE_NONE)) {
            info.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE)
            return
        }
        val provider = providerManager.currentSubsProvider ?: return
        if (!provider.isAvailable()) {
            info.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE)
            return
        }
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
        if (!isAdded || activity == null) return
        val media = info.getMedia() ?: return
        media.subtitles = items?.toMutableMap()
        if (mPlayerStarted) return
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
        main.removeCallbacks(subtitleTimeout)
        main.postDelayed(subtitleTimeout, PlaybackStartGate.SUBTITLE_WAIT_MS)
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
        main.removeCallbacks(subtitleTimeout)
        playbackStart.subtitlesFinished()
        if (!successful && !mPlayerStarted) mStreamInfo?.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE)
        if (!mPlayerStarted) startPlayer()
    }

    interface FragmentListener { fun getStreamInformation(): StreamInfo? }
}
