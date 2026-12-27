// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.fragments

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.fragment.app.Fragment
import butter.droid.base.R
import butter.droid.base.beaming.BeamDeviceListener
import butter.droid.base.beaming.BeamManager
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.fragments.dialog.FileSelectorDialogFragment
import butter.droid.base.fragments.dialog.NumberPickerDialogFragment
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.subs.Caption
import butter.droid.base.subs.FormatSRT
import butter.droid.base.subs.SubtitleDownloader
import butter.droid.base.subs.TimedTextObject
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.FileUtils
import butter.droid.base.utils.FragmentUtil
import butter.droid.base.utils.SmartDownloads
import butter.droid.base.utils.StreamRecommendations
import butter.droid.base.utils.ManualSourcePicker
import butter.droid.base.utils.SourceSwitch
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.PrefUtils
import butter.droid.base.vlc.PlaybackMarkers
import butter.droid.base.vlc.RemotePlaybackBridge
import butter.droid.base.vlc.PlaybackMediaPlayer
import butter.droid.base.vlc.PlaybackMediaOptions
import butter.droid.base.vlc.PlaybackTransportPolicy
import butter.droid.base.vlc.PlaybackSurfaceGate
import butter.droid.base.vlc.AsyncResourceHandoff
import butter.droid.base.vlc.PlaybackStartupTrace
import butter.droid.base.vlc.PlaybackStartLifecycle
import butter.droid.base.vlc.VlcPlaybackWarmup
import butter.droid.base.vlc.VLCOptions
import com.connectsdk.device.ConnectableDevice
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener
import org.popcorntime.shared.PlaybackCheckpointPolicy
import org.popcorntime.shared.ManualSourcePolicy
import org.popcorntime.shared.ResumePolicy
import org.popcorntime.shared.TrackLanguage
import org.popcorntime.shared.EpisodeNumber
import org.popcorntime.shared.EpisodeSequence
import org.popcorntime.shared.PlaybackMarker
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media as VlcMedia
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import javax.inject.Inject
import kotlin.math.roundToLong

/** Shared LibVLC lifecycle, output routing, subtitles and playback controls for Android. */
abstract class BaseVideoPlayerFragment : Fragment(), IVLCVout.Callback,
    IVLCVout.OnNewVideoLayoutListener, TorrentServerListener, MediaPlayer.EventListener {

    @Inject lateinit var providerManager: ProviderManager
    @JvmField protected var mMedia: Media? = null
    @JvmField protected var mShowReload = false
    @JvmField protected var mCallback: Callback? = null

    private val checkpoint = PlaybackCheckpointPolicy()
    private var libVlc: LibVLC? = null
    private var playbackTrace: PlaybackStartupTrace? = null
    private var playerInitGeneration = 0L
    private var playerInit: AsyncResourceHandoff.Ticket<VlcPlaybackWarmup.Key, VlcPlaybackWarmup.Prepared>? = null
    private var pendingLifecyclePlay = false
    private var pendingPlayerError = false
    private var player: MediaPlayer? = null
    private var contentDescriptor: ParcelFileDescriptor? = null
    private var attachedSurface: SurfaceView? = null
    private var attachedOutput: IVLCVout? = null
    private val surfaceGate = PlaybackSurfaceGate()
    private var surfaceSession = 0L
    private var surfaceRequest = 0L
    private var surfaceCallback: SurfaceHolder.Callback? = null
    private var pendingSurfaceStart: (() -> Unit)? = null
    private var surfaceTimeout: Runnable? = null
    private var resumeOnSurfaceRestore = false
    private val transport = PlaybackTransportPolicy()
    private val wantsPlayback get() = transport.wantsPlayback
    private var routeIntentVersion: Long? = null
    private var resumePosition: Long? = 1L
    private var duration = 0L
    private var size = BEST_FIT
    private var bufferedBytes = 0L
    private var bufferedFileSize = 0L
    private var verifiedDownloadBytes = 0L
    private var downloadRate = 0
    private var fullMediaAvailable = false
    private var subtitleLanguage = SubsProvider.SUBTITLE_LANGUAGE_NONE
    private var subtitles: TimedTextObject? = null
    private var lastCaption: Caption? = null
    private var subtitleOffset = 0
    private var subtitleGeneration = 0L
    private var subtitleRequest: SubtitleDownloader.ISubtitleDownloaderListener? = null
    private var subtitleLookup: SubsProvider.Callback? = null
    private var sleepTask: Runnable? = null
    private var countdownTask: Runnable? = null
    private var countdownDialog: AlertDialog? = null
    private var markers: List<org.popcorntime.shared.PlaybackMarker> = emptyList()
    private var markerEdition = ""
    private var markerLoadSession: String? = null
    private var episodeRequest = 0L
    private var prefetchStarted = false
    private var lastMarker: PlaybackMarker? = null
    private var subtitleConfigured = false
    private var subtitleRefresh = true
    private var ended = false
    private var seeking = false
    private var mediaReady = false
    private var mediaLoaded = false
    private var publishedSecond = -1L
    private var publishedDuration = -1L
    private var lastDurationCheck = -1L
    private var released = false
    private var audioConfigured = false
    private var selectedAudioTrack = Int.MIN_VALUE
    private var resumeApplied = false
    private var playbackActive = false
    private var routePosition = -1L
    private var routeReady: Runnable? = null
    private var torrentService: TorrentService? = null
    private var hardwareDisabled = false
    private data class StorageSession(
        val context: Context, val info: StreamInfo, val profileId: String, var id: String? = null,
    )
    private var storageSession: StorageSession? = null
    private var profileId: String? = null
    private var engineConfirmed = false
    private var resumeConfirmed = false
    private var startPausedPending = false
    private var sourceRestoreScheduled = false
    private var remoteEdition: String? = null
    private var remoteSession: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var inPictureInPicture = false

    /** Capture the current transport intent before the host is recreated. */
    fun playbackContinuation(): Pair<Long, Boolean>? {
        if (!isCurrentProfile()) return null
        return (if (mediaLoaded) getCurrentTime() else resumePosition ?: 0L) to wantsPlayback
    }

    /** PiP can be paused at the Android lifecycle level while video continues. */
    fun setPlaybackInPictureInPicture(enabled: Boolean) {
        inPictureInPicture = enabled
        if (enabled) resumeDeferredPlayback()
        handler.removeCallbacks(update)
        if (enabled || isResumed) handler.post(update)
    }

    private val update = object : Runnable {
        override fun run() {
            if (released || player == null || (!isResumed && !inPictureInPicture)) return
            if (!isCurrentProfile()) { pause(); activity?.finish(); return }
            val current = player ?: return
            if (mediaLoaded) {
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (duration <= 0 || lastDurationCheck < 0 || now - lastDurationCheck >= 5000) {
                        val length = current.length
                        if (length > 0) duration = length
                        lastDurationCheck = now
                    }
                    if (isPlaying() && !playbackActive) {
                        playbackActive = true
                        updatePlayPauseState()
                    }
                    resumeVideo()
                    val position = getCurrentTime()
                    val second = position / 1000
                    if (second != publishedSecond || duration != publishedDuration) {
                        publishedSecond = second
                        publishedDuration = duration
                        onProgressChanged(position, duration)
                        persistPosition(false, position, duration)
                    }
                    publishRemoteState()
                    val requested = ResumePolicy.position(resumePosition ?: 0L, duration).coerceAtLeast(0)
                    if (ManualSourcePolicy.canCommit(engineConfirmed, resumeConfirmed, position, requested))
                        confirmSourceSwitch()
                    val marker = activeMarker()
                    if (marker != lastMarker) {
                        lastMarker = marker
                        activity?.invalidateOptionsMenu()
                    }
                    maybePrefetch(position)
                    if (subtitles != null && playbackActive) progressSubtitleCaption(position)
                } catch (_: IllegalStateException) {
                    // LibVLC may be released during a surface transition.
                }
            }
            handler.postDelayed(this, if (subtitles == null) 1000 else 500)
        }
    }

    private val deviceListener = object : BeamDeviceListener() {
        override fun onDeviceReady(device: ConnectableDevice) {
            super.onDeviceReady(device)
            if (FragmentUtil.isNotAdded(this@BaseVideoPlayerFragment) || !isCurrentProfile()) return
            startBeamPlayerActivity()
            activity?.finish()
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is Callback) mCallback = context
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        retainInstance = true
        setHasOptionsMenu(true)
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val activity = activity ?: return
        if (!SourceSwitch.valid(activity, activity.intent)) { activity.finish(); return }
        val callback = mCallback ?: (activity as? Callback)?.also { mCallback = it }
        val info = callback?.getInfo()
        if (callback == null || info == null) { activity.finish(); return }
        released = false
        // A retained fragment may receive a new view after a configuration change.
        if (player != null) {
            detachVideoSurface()
            player?.apply { setEventListener(null); release() }
            player = null
            closeContentDescriptor()
            libVlc?.release()
            libVlc = null
        }
        playerInit?.let(VlcPlaybackWarmup::cancel)
        val generation = ++playerInitGeneration
        val viewStarted = System.nanoTime()
        val trace = PlaybackStartupTrace().also { it.mark("player_view") }
        val app = activity.applicationContext
        val profile = LibraryStore.activeProfileId(app)
        profileId = profile
        mediaLoaded = false
        pendingLifecyclePlay = false
        pendingPlayerError = false
        // Establish the initial intent before the asynchronous engine claim. Commands
        // received while LibVLC initializes must remain authoritative.
        startPausedPending = callback.getRestoredPlaybackPaused()
            ?: (callback.getStartPaused() || SourceSwitch.startPaused(activity.intent))
        transport.reset(!startPausedPending)
        playerInit = VlcPlaybackWarmup.claim(app, VlcPlaybackWarmup.key(profile, info), trace) { prepared ->
            if (generation != playerInitGeneration || !isAdded || view == null || this.activity !== activity ||
                activity.isFinishing || !isCurrentProfile()) {
                prepared?.let(VlcPlaybackWarmup::discard)
                return@claim
            }
            playerInit = null
            if (prepared == null) {
                Timber.e("Unable to initialize playback engine")
                pendingPlayerError = true
                resumeDeferredPlayback()
                return@claim
            }
            playbackTrace = prepared.trace.also { it.markAt("player_view", viewStarted) }
            initializePlayer(activity, callback, info, profile, prepared)
        }
    }

    private fun initializePlayer(
        activity: Activity, callback: Callback, info: StreamInfo, profile: String, prepared: VlcPlaybackWarmup.Prepared,
    ) {
        surfaceSession = surfaceGate.begin()
        pendingSurfaceStart = null
        resumeOnSurfaceRestore = false
        val app = activity.applicationContext
        val storage = StorageSession(app, info, profile)
        storageSession = storage
        PLAYBACK_STORAGE.execute { storage.id = LibraryStore.beginSession(app, info, profile) }
        mediaLoaded = false
        checkpoint.reset()
        duration = 0
        bufferedBytes = 0
        bufferedFileSize = 0
        verifiedDownloadBytes = 0
        downloadRate = 0
        publishedSecond = -1
        publishedDuration = -1
        lastDurationCheck = -1
        resumeApplied = false
        engineConfirmed = false
        resumeConfirmed = false
        routeIntentVersion = null
        remoteEdition = butter.droid.base.pairing.PairingEdition.from(info.getTorrentUrl(), info.getTorrentFile())
        subtitleConfigured = false
        prefetchStarted = false
        resumePosition = callback.getResumePosition() ?: 0L
        PrefUtils.save(activity, RESUME_POSITION, resumePosition ?: 0L)
        mMedia = info.getMedia()
        val location = info.getVideoLocation().orEmpty()
        fullMediaAvailable = location.startsWith("file://") || location.startsWith("/")
        libVlc = prepared.vlc
        player = PlaybackMediaPlayer(prepared.vlc).also { it.setEventListener(this) }
        remoteSession?.let(RemotePlaybackBridge::detach)
        remoteSession = RemotePlaybackBridge.attach(
            { LibraryStore.activeProfileId(app) == profile }, ::play, ::pause, ::seekTo, ::getCurrentTime,
        )
        publishRemoteState()
        bindTorrentService(callback.getService())
        setProgressVisible(true)

        val defaultSubtitle = PrefUtils.get(activity, Prefs.SUBTITLE_DEFAULT, "en")
        val preferredSubtitle = LibraryStore.getLanguage(app, profile, "subtitle")
        val subtitlePreference = StartupSubtitlePolicy.preference(info.getSubtitleLanguage(), defaultSubtitle, preferredSubtitle)
        subtitleLanguage = if (mMedia == null) SubsProvider.SUBTITLE_LANGUAGE_NONE else subtitlePreference.language
        info.setSubtitleLanguage(subtitleLanguage)
        if (subtitleLanguage != SubsProvider.SUBTITLE_LANGUAGE_NONE) prepareStartupSubtitle(subtitlePreference)
        val textSize = if (PrefUtils.get(activity, Prefs.SUBTITLE_SIZE_AUTO, false)) -1 else
            PrefUtils.get(activity, Prefs.SUBTITLE_SIZE, resources.getInteger(R.integer.player_subtitles_default_text_size))
        updateSubtitleSize(textSize)
        onSubtitleStyleChanged()
        markers = emptyList()
        markerEdition = ""
        markerLoadSession = null
        loadMarkers()
        prepareVlcVout()
        resumeDeferredPlayback()
        playbackTrace?.mark("player_configured")
        if (isResumed) {
            handler.removeCallbacks(update)
            handler.post(update)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isCurrentProfile()) { pause(); activity?.finish(); return }
        if (shouldAttachVideoSurfaceOnResume()) prepareVlcVout()
        if (pendingSurfaceStart != null) scheduleSurfaceTimeout(surfaceSession)
        resumeDeferredPlayback()
        activity?.let { BeamManager.getInstance(it).addDeviceListener(deviceListener) }
        handler.removeCallbacks(update)
        handler.post(update)
    }

    override fun onPause() {
        handler.removeCallbacks(update)
        if (inPictureInPicture) handler.post(update)
        cancelCountdown()
        super.onPause()
        saveVideoCurrentTime()
        activity?.let { BeamManager.getInstance(it).removeDeviceListener(deviceListener) }
    }

    override fun onDestroy() {
        cancelPlayerInitialization()
        cancelSurfaceStart()
        removeSurfaceCallback()
        attachedSurface = null
        attachedOutput = null
        handler.removeCallbacks(update)
        sleepTask?.let(handler::removeCallbacks)
        cancelCountdown()
        invalidateSubtitleRequest()
        episodeRequest++
        saveVideoCurrentTime()
        super.onDestroy()
        activity?.let { PrefUtils.save(it, RESUME_POSITION, 0L) }
        released = true
        remoteSession?.let(RemotePlaybackBridge::detach)
        remoteSession = null
        player?.apply { setEventListener(null); release() }
        player = null
        storageSession = null
        closeContentDescriptor()
        libVlc?.release()
        libVlc = null
        bindTorrentService(null)
    }

    override fun onDestroyView() {
        cancelPlayerInitialization()
        playbackTrace = null
        inPictureInPicture = false
        handler.removeCallbacks(update)
        cancelSurfaceStart()
        detachVideoSurface()
        super.onDestroyView()
    }

    private fun cancelPlayerInitialization() {
        playerInitGeneration++
        playerInit?.let(VlcPlaybackWarmup::cancel)
        playerInit = null
        pendingPlayerError = false
    }

    /** The service can connect after the player view has been created. */
    fun bindTorrentService(service: TorrentService?) {
        if (torrentService === service) return
        torrentService?.removeListener(this)
        torrentService = service
        service?.addListener(this)
        service?.getCurrentTorrent()?.let(::onStreamPrepared)
    }

    open fun onMediaReady() {
        mediaReady = true
        resumeDeferredPlayback()
    }

    private fun playbackVisible() = isResumed || inPictureInPicture || inPictureInPicture()

    private fun resumeDeferredPlayback() {
        if (pendingPlayerError && playbackVisible()) {
            pendingPlayerError = false
            setProgressVisible(false)
            onErrorEncountered()
            return
        }
        when (PlaybackStartLifecycle.action(
            isResumed, inPictureInPicture || inPictureInPicture(), player != null && libVlc != null,
            mediaReady, mediaLoaded, pendingLifecyclePlay && wantsPlayback,
        )) {
            PlaybackStartLifecycle.Action.LOAD -> {
                pendingLifecyclePlay = false
                loadMedia()
            }
            PlaybackStartLifecycle.Action.PLAY -> {
                pendingLifecyclePlay = false
                play()
            }
            PlaybackStartLifecycle.Action.NONE -> Unit
        }
    }

    protected open fun disableHardwareAcceleration() {
        hardwareDisabled = true
        saveVideoCurrentTime()
    }

    protected open fun loadMedia() {
        if (!isCurrentProfile() || !playbackVisible()) return
        val info = mCallback?.getInfo()
        if (!awaitPlaybackSurface(info, PlaybackTransportPolicy.Operation.LOAD) { loadMedia() }) return
        if (!setMediaForOutputRoute(info?.getVideoLocation(), shouldUseNoDirectRender())) {
            restoreSourceOnFailure()
            return
        }
        startPausedPending = false
        val current = player ?: return
        mediaLoaded = true
        val resume = resumePosition ?: 0L
        if (resume > 0) current.setTime(resume)
        if (current.length > 0) duration = current.length
        playbackTrace?.mark("play_requested")
        current.play()
        ended = false
    }

    protected open fun shouldUseNoDirectRender() = attachedSurface != null && attachedSurface !== getVideoSurface()
    protected open fun shouldAttachVideoSurfaceOnResume() = true

    private fun setMediaForOutputRoute(location: String?, externalOutput: Boolean): Boolean {
        val current = player
        val vlc = libVlc
        val activity = activity
        if (current == null || vlc == null || location.isNullOrEmpty() || activity == null) {
            if (!restoreSourceOnFailure())
                activity?.let { Toast.makeText(it, "Error loading media", Toast.LENGTH_LONG).show(); it.finish() }
            return false
        }
        val uri = Uri.parse(location).let { if (it.scheme == null) Uri.parse("file://$location") else it }
        val flags = VLCOptions.MEDIA_VIDEO or (if (hardwareDisabled) VLCOptions.MEDIA_NO_HWACCEL else 0) or
            (if (externalOutput) VLCOptions.MEDIA_NO_DIRECT_RENDER else 0) or
            (if (startPausedPending && PlaybackStartLifecycle.usePausedMediaOption(location)) VLCOptions.MEDIA_PAUSED else 0)
        val media = try {
            if (uri.scheme.equals("content", true)) {
                closeContentDescriptor()
                val descriptor = activity.contentResolver.openFileDescriptor(uri, "r") ?: return false
                contentDescriptor = descriptor
                VlcMedia(vlc, descriptor.fileDescriptor)
            } else VlcMedia(vlc, uri)
        } catch (e: IOException) {
            Timber.w(e, "Unable to open content URI")
            return false
        } catch (e: SecurityException) {
            Timber.w(e, "Unable to open content URI")
            return false
        }
        try {
            VLCOptions.setMediaOptions(media, activity, flags)
            if (PlaybackMediaOptions.useHttpAvformat(location)) media.addOption(":demux=avformat")
            audioConfigured = false
            current.media = media
        } finally {
            media.release()
        }
        return true
    }

    private fun closeContentDescriptor() {
        try { contentDescriptor?.close() } catch (e: IOException) { Timber.w(e, "Unable to close content descriptor") }
        contentDescriptor = null
    }

    protected open fun reloadMediaForOutputRoute(
        preservePosition: Long, resumePlayback: Boolean, externalOutput: Boolean, onReady: Runnable?
    ) {
        if (!isCurrentProfile()) return
        val version = routeIntentVersion ?: transport.commandVersion.also { routeIntentVersion = it }
        transport.applyRouteIntent(version, resumePlayback)
        if (!awaitPlaybackSurface(mCallback?.getInfo(), PlaybackTransportPolicy.Operation.ROUTE) {
                reloadMediaForOutputRoute(preservePosition, wantsPlayback, externalOutput, onReady)
            }) return
        routeIntentVersion = null
        if (!setMediaForOutputRoute(mCallback?.getInfo()?.getVideoLocation(), externalOutput)) {
            onReady?.run()
            return
        }
        resumeApplied = true
        routePosition = preservePosition.coerceAtLeast(0)
        routeReady = onReady
        ended = false
        player?.play()
    }

    private fun applyPendingRouteResume() {
        if (routePosition < 0) return
        val position = routePosition
        val ready = routeReady
        routePosition = -1
        routeReady = null
        val current = player
        if (position > 0) try { current?.setTime(position) } catch (_: IllegalStateException) {}
        ready?.run()
    }

    protected abstract fun setProgressVisible(visible: Boolean)
    protected abstract fun showOverlay()
    protected abstract fun showPlayerInfo(info: String)
    protected abstract fun onProgressChanged(currentTime: Long, duration: Long)
    protected abstract fun updatePlayPauseState()
    protected abstract fun onErrorEncountered()
    protected abstract fun onHardwareAccelerationError()
    protected abstract fun showTimedCaptionText(text: Caption?)
    protected abstract fun getVideoSurface(): SurfaceView?
    protected abstract fun updateSubtitleSize(size: Int)
    abstract fun onPlaybackEndReached()
    abstract fun startBeamPlayerActivity()

    protected open fun setSeeking(value: Boolean) { seeking = value }
    protected open fun isSeeking() = seeking

    private fun prepareVlcVout() {
        val surface = getVideoSurface()
        val current = player
        if (surface != null && surface === attachedSurface && current != null && !released &&
            current.vlcVout.areViewsAttached()) return
        attachVideoSurface(surface)
    }

    private fun awaitPlaybackSurface(
        info: StreamInfo?, operation: PlaybackTransportPolicy.Operation, start: () -> Unit,
    ): Boolean {
        surfaceRequest++
        // Let the existing media loader report missing locations immediately.
        val location = info?.getVideoLocation()?.takeIf { it.isNotBlank() } ?: return true
        val uri = Uri.parse(location)
        val mime = if (uri.scheme.equals("content", true))
            runCatching { context?.contentResolver?.getType(uri) }.getOrNull() else null
        val needsSurface = PlaybackSurfaceGate.needsSurface(location, mime)
        if (operation == PlaybackTransportPolicy.Operation.PLAY && mediaLoaded) reconcileAttachedSurfaceForPlay()
        if (surfaceGate.request(surfaceSession, needsSurface)) {
            pendingSurfaceStart = null
            transport.clear()
            cancelSurfaceTimeout()
            return true
        }
        if (surfaceGate.isCurrent(surfaceSession) && transport.defer(operation)) {
            pendingSurfaceStart = start
            if (isResumed || inPictureInPicture()) scheduleSurfaceTimeout(surfaceSession)
        }
        return false
    }

    private fun cancelSurfaceTimeout() {
        surfaceTimeout?.let(handler::removeCallbacks)
        surfaceTimeout = null
    }

    private fun scheduleSurfaceTimeout(session: Long) {
        cancelSurfaceTimeout()
        surfaceTimeout = Runnable {
            surfaceTimeout = null
            if (!surfaceGate.isCurrent(session) || pendingSurfaceStart == null ||
                (!isResumed && !inPictureInPicture()) || !isCurrentProfile()) return@Runnable
            pendingSurfaceStart = null
            transport.clear()
            surfaceGate.discardRequest(session)
            Timber.e("Video surface did not become ready")
            if (!isResumed && inPictureInPicture()) { activity?.finish(); return@Runnable }
            if (restoreSourceOnFailure()) return@Runnable
            onErrorEncountered()
        }.also { handler.postDelayed(it, SURFACE_READY_TIMEOUT_MS) }
    }

    private fun inPictureInPicture(): Boolean = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
        activity?.isInPictureInPictureMode == true

    private fun cancelSurfaceStart() {
        surfaceGate.cancel(surfaceSession)
        pendingSurfaceStart = null
        transport.clear()
        routeIntentVersion = null
        resumeOnSurfaceRestore = false
        cancelSurfaceTimeout()
    }

    protected open fun attachVideoSurface(surface: SurfaceView?) = attachVideoSurface(surface, getCurrentTime())
    protected open fun attachVideoSurface(surface: SurfaceView?, preservePosition: Long) =
        attachVideoSurface(surface, preservePosition, false)
    protected open fun attachVideoSurface(surface: SurfaceView?, preservePosition: Long, resumeAfterAttach: Boolean) =
        attachVideoSurface(surface, preservePosition, resumeAfterAttach, null)

    protected open fun attachVideoSurface(
        surface: SurfaceView?, preservePosition: Long, resumeAfterAttach: Boolean, onReady: Runnable?
    ) {
        val current = player
        if (current == null || released || surface == null) {
            onReady?.run()
            return
        }
        val output = current.vlcVout
        removeSurfaceCallback()
        attachedSurface = null
        attachedOutput = null
        surfaceGate.surfaceDestroyed(surfaceSession)
        if (output.areViewsAttached()) output.detachViews()
        output.removeCallback(this)
        output.setVideoView(surface)
        output.addCallback(this)
        attachedSurface = surface
        attachedOutput = output
        val session = surfaceSession
        surfaceCallback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                // LibVLC detaches its views when the holder is destroyed. Reattach
                // after the new holder is valid, including PiP and display changes.
                handler.post {
                    if (surfaceGate.isCurrent(session) && player === current && attachedSurface === surface &&
                        holder.surface.isValid && !current.vlcVout.areViewsAttached()) {
                        current.vlcVout.setVideoView(surface)
                        current.vlcVout.addCallback(this@BaseVideoPlayerFragment)
                        current.vlcVout.attachViews(this@BaseVideoPlayerFragment)
                    }
                }
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (surfaceGate.isCurrent(session) && attachedSurface === surface) {
                    surfaceGate.surfaceDestroyed(session)
                    resumeOnSurfaceRestore = mediaLoaded && wantsPlayback && (playbackActive || current.isPlaying)
                }
            }
        }.also { surface.holder.addCallback(it) }
        // attachViews may synchronously invoke onSurfacesCreated.
        output.attachViews(this)
        surface.post {
            val active = player
            if (attachedSurface === surface && active != null && !released) {
                try {
                    changeSurfaceSize(false)
                    val target = if (preservePosition > 0 && active.length > 0)
                        minOf(preservePosition, active.length) else preservePosition.coerceAtLeast(0)
                    if (resumeAfterAttach) active.play()
                    if (target > 0) active.setTime(target)
                } catch (_: IllegalStateException) {
                    // The native player can be released while the surface is being laid out.
                } finally {
                    onReady?.run()
                }
            }
        }
    }

    protected open fun detachVideoSurface() {
        removeSurfaceCallback()
        surfaceGate.surfaceDestroyed(surfaceSession)
        resumeOnSurfaceRestore = false
        attachedSurface = null
        attachedOutput = null
        val output = player?.vlcVout ?: return
        if (output.areViewsAttached()) output.detachViews()
        output.removeCallback(this)
    }

    private fun removeSurfaceCallback() {
        val callback = surfaceCallback ?: return
        attachedSurface?.holder?.removeCallback(callback)
        surfaceCallback = null
    }

    protected open fun clearVideoSurface(surface: SurfaceView?) {
        if (surface == null || !surface.holder.surface.isValid) return
        val holder = surface.holder
        var canvas: android.graphics.Canvas? = null
        try {
            canvas = holder.lockCanvas()
            canvas?.drawColor(Color.BLACK)
        } catch (_: IllegalArgumentException) {
        } finally {
            if (canvas != null) try { holder.unlockCanvasAndPost(canvas) } catch (_: IllegalArgumentException) {}
        }
    }

    private fun activeSurface() = attachedSurface ?: getVideoSurface()
    protected open fun getActiveVideoDisplayHeight(): Int =
        (activeSurface()?.height ?: 0).takeIf { it > 1 } ?: resources.displayMetrics.heightPixels

    private fun saveVideoCurrentTime() {
        val current = player ?: return
        val activity = activity ?: return
        if (released) return
        try {
            PrefUtils.save(activity, RESUME_POSITION, current.time)
            persistPosition(true, getCurrentTime(), getDuration())
        } catch (_: IllegalStateException) {}
    }

    private fun persistPosition(force: Boolean, position: Long, length: Long) {
        val callback = mCallback ?: return
        val app = activity?.applicationContext ?: return
        if (player == null || released) return
        val info = callback.getInfo()
        when (checkpoint.update(position, length, SystemClock.elapsedRealtime(), force)) {
            PlaybackCheckpointPolicy.Action.CLEAR -> {
                val storage = storageSession
                if (storage != null) PLAYBACK_STORAGE.execute {
                    storage.id?.let { LibraryStore.clearCheckpoint(app, storage.info, it) }
                }
            }
            PlaybackCheckpointPolicy.Action.SAVE -> {
                val storage = storageSession
                PLAYBACK_STORAGE.execute {
                    if (storage != null) storage.id?.let {
                        LibraryStore.saveProgress(app, info ?: return@let, it, position, length.takeIf { value -> value > 0 })
                    }
                }
            }
            PlaybackCheckpointPolicy.Action.NONE -> Unit
        }
    }

    private fun clearResumePosition() {
        val storage = storageSession ?: return
        if (checkpoint.clear() == PlaybackCheckpointPolicy.Action.CLEAR)
            PLAYBACK_STORAGE.execute { storage.id?.let { LibraryStore.clearCheckpoint(storage.context, storage.info, it) } }
    }

    private fun resumeVideo() {
        val activity = activity ?: return
        val current = player ?: return
        val callback = mCallback ?: return
        if (resumeApplied) return
        duration = current.length
        var position = resumePosition ?: 0L
        if (!callback.hasExplicitStartPosition() && !SourceSwitch.hasPosition(activity.intent)) {
            if (position <= 0) position = PlaybackResumeStore.get(activity, callback.getInfo())
        }
        val restored = ResumePolicy.position(position, duration)
        if (restored < 0) return
        resumeApplied = true
        if (position > 0 && restored == 0L) clearResumePosition()
        else if (restored > 0) setCurrentTime(restored)
    }

    /** Explicit transport commands remain safe when play and pause arrive close together. */
    fun play() {
        if (!isCurrentProfile()) return
        transport.play()
        resumeOnSurfaceRestore = false
        startPausedPending = false
        if (playerInit != null || player == null || !playbackVisible()) {
            pendingLifecyclePlay = true
            return
        }
        pendingLifecyclePlay = false
        // Preserve the operation that will configure the media or output route.
        if (transport.pending != null) {
            if (transport.pending != PlaybackTransportPolicy.Operation.PLAY || !reconcileAttachedSurfaceForPlay()) return
            pendingSurfaceStart = null
            cancelSurfaceTimeout()
            transport.clear()
        }
        if (ended || !mediaLoaded) {
            startPausedPending = false
            loadMedia()
        } else if (!released && awaitPlaybackSurface(mCallback?.getInfo(), PlaybackTransportPolicy.Operation.PLAY) {
                if (wantsPlayback) play()
            }) player?.play()
    }

    private fun reconcileAttachedSurfaceForPlay(): Boolean {
        val current = player ?: return false
        val surface = attachedSurface ?: return false
        val output = current.vlcVout
        return surfaceGate.reconcileForPlay(
            surfaceSession, mediaLoaded, surface.holder.surface.isValid,
            attachedOutput === output && output.areViewsAttached(),
        )
    }

    fun pause() {
        transport.pause()
        pendingLifecyclePlay = false
        resumeOnSurfaceRestore = false
        if (!mediaLoaded || playerInit != null || player == null) startPausedPending = true
        if (!released && player?.isPlaying == true) player?.pause()
    }
    protected open fun stopVideoForSurfaceTransition() {
        routeIntentVersion = transport.commandVersion
        if (!released) player?.let { persistPosition(true, getCurrentTime(), getDuration()); it.stop() }
    }
    protected open fun wasPlaybackActive() = wantsPlayback && (playbackActive || isPlaying())
    protected open fun isPlaybackActive() = playbackActive
    fun togglePlayPause() {
        if (!isCurrentProfile()) return
        if (ended || !wantsPlayback) play() else pause()
    }
    protected fun isCurrentProfile(): Boolean {
        val context = context ?: return false
        return profileId != null && profileId == LibraryStore.activeProfileId(context)
    }
    fun seekForwardClick() = seek(10000)
    fun seekBackwardClick() = seek(-10000)
    fun scaleClick() {
        size = if (size < ORIGINAL) size + 1 else BEST_FIT
        changeSurfaceSize(true)
        showOverlay()
    }

    protected open fun setCurrentTime(time: Long) {
        val current = player ?: return
        if (duration <= 0 || released) return
        try { current.setTime(time.coerceIn(0, duration)) } catch (_: IllegalStateException) {}
    }
    fun seekTo(time: Long) = setCurrentTime(time)
    protected open fun getCurrentTime(): Long {
        val current = player ?: return 0
        if (released) return 0
        return try { current.time.coerceAtLeast(0) } catch (_: IllegalStateException) { 0 }
    }
    protected open fun getDuration() = duration
    fun getStreamerProgress(): Int {
        val value = when {
            fullMediaAvailable && duration > 0 -> duration
            duration <= 0 || bufferedFileSize <= 0 -> 0L
            else -> (duration * (bufferedBytes.toDouble() / bufferedFileSize)).roundToLong()
        }
        return value.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }
    protected open fun getAudioTracks(): Array<MediaPlayer.TrackDescription>? = player?.audioTracks
    protected open fun getSelectedAudioTrack() = player?.audioTrack ?: -1
    protected open fun selectAudioTrack(trackId: Int): Boolean {
        if (trackId < 0 || player?.setAudioTrack(trackId) != true) return false
        selectedAudioTrack = trackId
        return true
    }
    protected open fun getSubtitleTracks(): Array<MediaPlayer.TrackDescription>? = player?.spuTracks
    protected open fun getSelectedSubtitleTrack() = player?.spuTrack ?: -1
    protected open fun selectSubtitleTrack(trackId: Int) = player?.setSpuTrack(trackId) == true
    protected open fun getPlaybackRate(): Float = try {
        if (released) 1f else player?.rate ?: 1f
    } catch (_: IllegalStateException) { 1f }
    protected open fun setPlaybackRate(rate: Float): Boolean {
        val current = player ?: return false
        if (released || rate <= 0) return false
        return try { current.rate = rate; true } catch (_: IllegalStateException) { false }
    }
    protected open fun isPlaying(): Boolean = try {
        !released && player?.isPlaying == true
    } catch (_: IllegalStateException) { false }

    private fun endReached() {
        ended = true
        clearResumePosition()
        val storage = storageSession
        if (storage != null) PLAYBACK_STORAGE.execute {
            storage.id?.let { LibraryStore.complete(storage.context, storage.info, it) }
        }
        onPlaybackEndReached()
        showNextEpisodeAtEnd()
    }

    protected open fun changeSurfaceSize(message: Boolean) {
        val surface = activeSurface() ?: return
        val current = player ?: return
        var width = surface.width
        var height = surface.height
        if (width <= 1 || height <= 1) {
            if (surface !== getVideoSurface()) return
            val decor = activity?.window?.decorView ?: return
            width = decor.width
            height = decor.height
        }
        if (width <= 1 || height <= 1) return
        current.vlcVout.setWindowSize(width, height)
        val (aspect, scale, label) = when (size) {
            FILL -> Triple("$width:$height", 0f, getString(R.string.fill))
            WIDE -> Triple("16:9", 0f, "16:9")
            STANDARD -> Triple("4:3", 0f, "4:3")
            ORIGINAL -> Triple(null, 1f, getString(R.string.original_size))
            HORIZONTAL -> Triple(null, 0f, getString(R.string.fit_horizontal))
            VERTICAL -> Triple(null, 0f, getString(R.string.fit_vertical))
            else -> Triple(null, 0f, getString(R.string.best_fit))
        }
        if (message) showPlayerInfo(label)
        current.aspectRatio = aspect
        current.scale = scale
    }

    protected open fun seek(delta: Int) {
        if (player == null || released || duration <= 0) return
        setCurrentTime((getCurrentTime() + delta).coerceAtLeast(0))
        showOverlay()
        onProgressChanged(getCurrentTime(), duration)
        subtitleRefresh = true
    }

    protected open fun setLastSubtitleCaption(caption: Caption?) { lastCaption = caption; subtitleRefresh = true }
    protected open fun progressSubtitleCaption() = progressSubtitleCaption(getCurrentTime())
    protected open fun progressSubtitleCaption(position: Long) {
        val captions = subtitles?.captions ?: return
        val time = position - subtitleOffset
        val key = time.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        val entry = captions.floorEntry(key)
        val caption = entry?.value?.takeIf { time <= it.end.milliseconds }
        if (caption !== lastCaption || subtitleRefresh) {
            lastCaption = caption
            subtitleRefresh = false
            showTimedCaptionText(caption)
        }
    }

    private fun onSubtitleLanguageSelected(language: String?) {
        if (language == null || (subtitleLanguage == language && language != SubsProvider.SUBTITLE_LANGUAGE_NONE)) return
        invalidateSubtitleRequest()
        subtitleLanguage = language
        mCallback?.getInfo()?.setSubtitleLanguage(language)
        selectSubtitleTrack(-1)
        if (language == SubsProvider.SUBTITLE_LANGUAGE_NONE) {
            subtitles = null
            onSubtitleEnabledStateChanged(false)
            return
        }
        if (mMedia?.subtitles?.containsKey(language) != true) {
            subtitles = null
            onSubtitleEnabledStateChanged(false)
            return
        }
        showTimedCaptionText(null)
        loadOrDownloadSubtitle()
    }

    private fun invalidateSubtitleRequest() {
        subtitleGeneration++
        subtitleRequest = null
        subtitleLookup = null
    }

    /** Subtitle discovery and download run independently of player startup. */
    private fun prepareStartupSubtitle(preference: StartupSubtitlePolicy.Preference) {
        val media = mMedia ?: return
        val host = activity ?: return
        try {
            SubtitleDownloader.getDownloadedSubtitleFile(host, media, preference.language)
            loadOrDownloadSubtitle()
            return
        } catch (_: FileNotFoundException) {
            // A cached subtitle is optional. Resolve the provider list in the background.
        }
        fun applyLanguages(items: Map<String, String>?) {
            media.subtitles = items?.toMutableMap()
            val language = StartupSubtitlePolicy.available(preference, items?.keys.orEmpty().toList())
            if (language == null) {
                subtitleLanguage = SubsProvider.SUBTITLE_LANGUAGE_NONE
                mCallback?.getInfo()?.setSubtitleLanguage(subtitleLanguage)
                return
            }
            subtitleLanguage = language
            mCallback?.getInfo()?.setSubtitleLanguage(language)
            loadOrDownloadSubtitle()
        }
        if (media.subtitles != null) {
            applyLanguages(media.subtitles)
            return
        }
        val provider = providerManager.currentSubsProvider?.takeIf { it.isAvailable() } ?: return
        invalidateSubtitleRequest()
        val generation = subtitleGeneration
        val lookup = object : SubsProvider.Callback {
            override fun onSuccess(items: Map<String, String>?) {
                handler.post {
                    if (generation == subtitleGeneration && isAdded && !released && isCurrentProfile()) {
                        subtitleLookup = null
                        applyLanguages(items)
                    }
                }
            }
            override fun onFailure(e: Exception?) {
                handler.post {
                    if (generation == subtitleGeneration) subtitleLookup = null
                }
            }
        }
        subtitleLookup = lookup
        when (media) {
            is Movie -> provider.getList(media, lookup)
            is Episode -> provider.getList(media, lookup)
            else -> subtitleLookup = null
        }
    }

    private fun loadOrDownloadSubtitle() {
        val media = mMedia ?: return
        val info = mCallback?.getInfo() ?: return
        val host = activity ?: return
        if (subtitleLanguage == SubsProvider.SUBTITLE_LANGUAGE_NONE) return
        val languages = media.subtitles?.keys.orEmpty().toList()
        val match = TrackLanguage.preferred(languages, subtitleLanguage)
        if (match != null) subtitleLanguage = languages[match]
        invalidateSubtitleRequest()
        val generation = subtitleGeneration
        val listener = SubtitleDownloader.ISubtitleDownloaderListener { successful, parsed ->
            if (generation == subtitleGeneration && isAdded && !released) {
                subtitleRequest = null
                onSubtitleEnabledStateChanged(successful)
                subtitles = parsed
                lastCaption = null
                subtitleRefresh = true
            }
        }
        subtitleRequest = listener
        try {
            val file = SubtitleDownloader.getDownloadedSubtitleFile(host, media, subtitleLanguage)
            parseLocalSubtitle(file, subtitleLanguage, generation, listener)
        } catch (_: FileNotFoundException) {
            val provider = providerManager.currentSubsProvider ?: return
            SubtitleDownloader(provider, host, info, subtitleLanguage).apply {
                setSubtitleDownloaderListener(listener)
                downloadSubtitle()
            }
        }
    }

    private fun parseLocalSubtitle(
        file: File, language: String, generation: Long,
        listener: SubtitleDownloader.ISubtitleDownloaderListener,
    ) {
        PLAYBACK_STORAGE.execute {
            val parsed = try {
                file.inputStream().use {
                    FormatSRT().parseFile(file.toString(), FileUtils.inputstreamToCharsetString(it, language).split('\n').toTypedArray())
                }
            } catch (_: Exception) { null }
            handler.post {
                if (generation == subtitleGeneration && isAdded && !released)
                    listener.onSubtitleDownloadCompleted(parsed != null, parsed)
            }
        }
    }

    override fun onNewVideoLayout(
        output: IVLCVout, width: Int, height: Int, visibleWidth: Int, visibleHeight: Int,
        sarNum: Int, sarDen: Int
    ) {
        if (width <= 0 || height <= 0) return
        playbackTrace?.mark("video_layout")
        activeSurface()?.post { changeSurfaceSize(false) }
    }

    protected open fun onSubtitleEnabledStateChanged(enabled: Boolean) = Unit
    override fun onSurfacesCreated(output: IVLCVout) {
        if (output !== player?.vlcVout || attachedSurface?.holder?.surface?.isValid != true) return
        playbackTrace?.mark("surface_ready")
        val session = surfaceSession
        val request = surfaceRequest
        val retry = surfaceGate.surfaceCreated(session)
        val start = if (retry) pendingSurfaceStart else null
        if (retry) cancelSurfaceTimeout()
        handler.post {
            if (!surfaceGate.isCurrent(session) || released || !isCurrentProfile()) return@post
            if (request == surfaceRequest && start != null) {
                pendingSurfaceStart = null
                transport.clear()
                start.invoke()
            }
            if (resumeOnSurfaceRestore) {
                resumeOnSurfaceRestore = false
                if (wantsPlayback && mediaLoaded && player?.isPlaying == false) player?.play()
            }
        }
    }

    override fun onSurfacesDestroyed(output: IVLCVout) {
        if (output === player?.vlcVout) surfaceGate.surfaceDestroyed(surfaceSession)
    }

    private fun configureAudio() {
        val current = player ?: return
        if (audioConfigured || released) return
        val tracks = current.audioTracks ?: return
        val candidates = tracks.filter { it.id >= 0 }
        val preferred = profileId?.let { LibraryStore.getLanguage(requireContext().applicationContext, it, "audio") }
        val selected = tracks.firstOrNull { it.id == selectedAudioTrack && it.id >= 0 }?.id
            ?: TrackLanguage.preferred(candidates.map { it.name }, preferred)?.let { candidates[it].id }
            ?: tracks.firstOrNull { it.id >= 0 && isOriginal(it.name) }?.id
            ?: tracks.firstOrNull { it.id >= 0 && isEnglish(it.name) }?.id
            ?: tracks.firstOrNull { it.id >= 0 && it.name != null && !isRussian(it.name) }?.id
            ?: tracks.firstOrNull { it.id >= 0 }?.id
            ?: return
        try {
            current.setAudioTrack(selected)
            audioConfigured = true
        } catch (_: IllegalStateException) {}
    }

    private fun configureSubtitle() {
        if (subtitleConfigured || subtitleLanguage == SubsProvider.SUBTITLE_LANGUAGE_NONE) return
        val tracks = getSubtitleTracks()?.filter { it.id >= 0 }.orEmpty()
        if (tracks.isEmpty()) return
        subtitleConfigured = true
        if (mMedia?.subtitles?.containsKey(subtitleLanguage) == true) return
        val index = TrackLanguage.preferred(tracks.map { it.name }, subtitleLanguage) ?: return
        if (selectSubtitleTrack(tracks[index].id)) {
            invalidateSubtitleRequest()
            subtitles = null
            onSubtitleEnabledStateChanged(true)
        }
    }

    private fun isOriginal(name: String?): Boolean {
        val value = name?.lowercase(Locale.ENGLISH) ?: return false
        return value.contains("original") || value.contains("native") || value.contains("default") ||
            Regex("""\b(und|unknown)\b""").containsMatchIn(value)
    }

    private fun isEnglish(name: String?): Boolean {
        val value = name?.lowercase(Locale.ENGLISH) ?: return false
        return value.contains("english") || Regex("""\b(en|eng)\b""").containsMatchIn(value)
    }

    private fun isRussian(name: String): Boolean {
        val value = name.lowercase(Locale.ENGLISH)
        return value.contains("russian") || value.contains("рус") || Regex("""\b(rus|ru)\b""").containsMatchIn(value)
    }

    override fun onEvent(event: MediaPlayer.Event) {
        val current = player ?: return
        if (released) return
        when (event.type) {
            MediaPlayer.Event.Playing -> {
                if (!engineConfirmed && !playbackVisible()) {
                    pendingLifecyclePlay = wantsPlayback
                    current.pause()
                    return
                }
                playbackTrace?.mark("playing")
                engineConfirmed = true
                Timber.d("Video playback started")
                playbackActive = true
                activeSurface()?.holder?.setKeepScreenOn(true)
                configureAudio()
                configureSubtitle()
                duration = current.length
                applyPendingRouteResume()
                if (transport.shouldPauseOnPlaying()) current.pause()
                resumeVideo()
                setProgressVisible(false)
                changeSurfaceSize(false)
                showOverlay()
                updatePlayPauseState()
            }
            MediaPlayer.Event.Paused -> {
                engineConfirmed = true
                playbackActive = false
                duration = current.length
                configureAudio()
                configureSubtitle()
                resumeVideo()
                setProgressVisible(false)
                activeSurface()?.holder?.setKeepScreenOn(false)
                saveVideoCurrentTime()
                updatePlayPauseState()
            }
            MediaPlayer.Event.Stopped -> {
                playbackActive = false
                activeSurface()?.holder?.setKeepScreenOn(false)
                updatePlayPauseState()
            }
            MediaPlayer.Event.EndReached -> {
                playbackActive = false
                endReached()
                updatePlayPauseState()
            }
            MediaPlayer.Event.EncounteredError -> {
                engineConfirmed = false
                Timber.e("Video playback failed")
                playbackActive = false
                routePosition = -1
                val ready = routeReady
                routeReady = null
                activeSurface()?.holder?.setKeepScreenOn(false)
                ready?.run()
                if (restoreSourceOnFailure()) return
                onErrorEncountered()
                updatePlayPauseState()
            }
            MediaPlayer.Event.Opening -> {
                playbackActive = true
                setProgressVisible(true)
            }
            MediaPlayer.Event.Vout -> if (event.voutCount > 0) playbackTrace?.mark("video_output")
        }
        publishRemoteState()
    }

    override fun onStreamPrepared(torrent: Torrent) {
        val session = remoteSession ?: return
        if (markerLoadSession == session) return
        val file = try { torrent.videoFile } catch (_: Exception) { return }
        markerLoadSession = session
        PLAYBACK_STORAGE.execute {
            val result = PlaybackMarkers.read(file)
            handler.post {
                if (session == remoteSession && !released) {
                    markerEdition = file.name
                    markers = result
                }
            }
        }
    }
    override fun onStreamStarted(torrent: Torrent) = Unit
    override fun onStreamStopped() = Unit
    override fun onStreamError(torrent: Torrent?, error: Exception) {
        restoreSourceOnFailure()
    }
    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onServerReady(url: String) = Unit
    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) {
        bufferedBytes = status.contiguousBytes
        bufferedFileSize = status.fileSize
        verifiedDownloadBytes = status.verifiedBytes
        downloadRate = status.downloadSpeed
    }

    private fun publishRemoteState() {
        val session = remoteSession ?: return
        val current = player ?: return
        val value = try {
            val position = getCurrentTime()
            val requested = ResumePolicy.position(resumePosition ?: 0L, duration).coerceAtLeast(0)
            if (engineConfirmed && resumeApplied &&
                (requested <= 0 || position >= requested - 2000)) resumeConfirmed = true
            RemotePlaybackBridge.State(
                session, mMedia?.videoId ?: mMedia?.imdbId,
                position, duration.takeIf { it > 0 }, isPlaying(),
                !released && duration > 0 && current.isSeekable,
                engineConfirmed && resumeConfirmed, profileId ?: return,
                storageSession?.info?.let(LibraryStore::key),
                remoteEdition,
            )
        } catch (_: IllegalStateException) { return }
        if (Looper.myLooper() == Looper.getMainLooper()) RemotePlaybackBridge.publish(value)
        else handler.post { RemotePlaybackBridge.publish(value) }
    }

    /** Read-only diagnostics for the benchmark harness. */
    fun getBenchmarkSnapshot(): String {
        val result = org.json.JSONObject()
        val current = player
        result.put("engine", if (current != null) "VLC" else "none")
        result.put("positionMs", getCurrentTime())
        result.put("durationMs", getDuration())
        val playing = isPlaying()
        result.put("playing", playing)
        result.put("wantsPlayback", playing)
        result.put("phase", if (playing) "PLAYING" else "PAUSED")
        result.put("torrentServiceBound", torrentService != null)
        result.put("downloadBytes", verifiedDownloadBytes)
        result.put("downloadRate", downloadRate)
        result.put("readableBytes", bufferedBytes)
        result.put("fileSize", bufferedFileSize)
        try {
            current?.currentVideoTrack?.let { track ->
                result.put("videoCodec", track.originalCodec?.takeIf(String::isNotBlank) ?: track.codec)
                result.put("videoWidth", track.width)
                result.put("videoHeight", track.height)
            }
        } catch (_: IllegalStateException) {}
        val media = try { current?.media } catch (_: IllegalStateException) { null }
        if (media != null) try {
            val stats = media.stats
            if (stats != null) {
                result.put("displayedFrames", stats.displayedPictures)
                result.put("lostFrames", stats.lostPictures)
                result.put("decodedFrames", stats.decodedVideo)
                result.put("inputBitrate", stats.inputBitrate)
                result.put("lostAudioBuffers", stats.lostAbuffers)
                result.put("firstFrame", stats.displayedPictures > 0)
            }
        } catch (_: IllegalStateException) {
        } finally { media.release() }
        return result.toString()
    }

    interface Callback {
        fun getResumePosition(): Long?
        fun getInfo(): StreamInfo?
        fun getService(): TorrentService?
        fun getShow(): Show? = null
        fun getStartPaused(): Boolean = false
        fun getRestoredPlaybackPaused(): Boolean? = null
        fun hasExplicitStartPosition(): Boolean = false
    }

    @Suppress("DEPRECATION")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.activity_player, menu)
        menu.findItem(R.id.action_reload)?.isVisible = mShowReload
        val marker = activeMarker()
        if (marker != null) {
            menu.add(Menu.NONE, R.id.action_skip_marker, Menu.NONE, if (marker.kind == org.popcorntime.shared.MarkerKind.INTRO)
                R.string.player_skip_intro else R.string.player_skip_credits).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        if (menu.findItem(R.id.action_player_features) == null)
            menu.add(Menu.NONE, R.id.action_player_features, Menu.NONE, R.string.player_features)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
    }

    @Suppress("DEPRECATION")
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_skip_marker) {
            activeMarker()?.let { seekTo(it.endMs) }
            return true
        }
        if (item.itemId == R.id.action_player_features) {
            showAdvancedPlayerSettings()
            return true
        }
        if (item.itemId == R.id.action_reload) {
            player?.stop()
            clearVideoSurface(getVideoSurface())
            loadMedia()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    protected open fun subsClick() {
        val media = mMedia
        val external = !media?.subtitles.isNullOrEmpty()
        val embedded = !getSubtitleTracks().isNullOrEmpty()
        if (childFragmentManager.findFragmentByTag("overlay_fragment") != null) return
        val options = mutableListOf<String>()
        val embeddedIndex = if (embedded) options.size.also { options += getString(R.string.embedded_subtitle_track) } else -1
        val languageIndex = if (external) options.size.also { options += getString(R.string.subtitle_language) } else -1
        val sizeIndex = options.size.also { options += getString(R.string.subtitle_size) }
        val timingIndex = options.size.also { options += getString(R.string.subtitle_timing) }
        val styleIndex = options.size.also { options += getString(R.string.player_subtitle_style) }
        val fileIndex = options.size.also { options += getString(R.string.open_subtitle_file) }
        StringArraySelectorDialogFragment.show(childFragmentManager, R.string.subtitle_settings, options.toTypedArray(), -1) { dialog, index ->
            when (index) {
                embeddedIndex -> showEmbeddedSubtitleTracks()
                languageIndex -> subtitleLanguageSettings()
                sizeIndex -> subtitleSizeSettings()
                timingIndex -> subtitleTimingSettings()
                styleIndex -> subtitleStyleSettings()
                fileIndex -> chooseSubtitleFile()
            }
            dialog.dismiss()
        }
    }

    private fun showEmbeddedSubtitleTracks() {
        val tracks = getSubtitleTracks() ?: return
        if (tracks.isEmpty()) return
        val selected = tracks.indexOfFirst { it.id == getSelectedSubtitleTrack() }.coerceAtLeast(0)
        val names = tracks.mapIndexed { index, track ->
            when {
                track.id == -1 -> getString(R.string.no_subs)
                track.name.isNullOrEmpty() -> getString(R.string.subtitle_track_number, index + 1)
                else -> track.name
            }
        }.toTypedArray()
        StringArraySelectorDialogFragment.showSingleChoice(
            childFragmentManager, R.string.embedded_subtitle_track, names, selected
        ) { dialog, index ->
            val track = tracks.getOrNull(index)
            if (track != null && selectSubtitleTrack(track.id)) {
                invalidateSubtitleRequest()
                subtitles = null
                subtitleLanguage = SubsProvider.SUBTITLE_LANGUAGE_NONE
                mCallback?.getInfo()?.setSubtitleLanguage(subtitleLanguage)
                showTimedCaptionText(null)
                onSubtitleEnabledStateChanged(track.id != -1)
            }
            dialog.dismiss()
        }
    }

    private fun subtitleLanguageSettings() {
        val languages = mMedia?.subtitles?.keys?.sorted() ?: return
        val values = listOf(SubsProvider.SUBTITLE_LANGUAGE_NONE) + languages + "custom"
        val names = values.map {
            when (it) {
                SubsProvider.SUBTITLE_LANGUAGE_NONE -> getString(R.string.no_subs)
                "custom" -> "Custom.."
                else -> butter.droid.base.utils.LocaleUtils.toLocale(it).let { locale -> locale.getDisplayName(locale) }
            }
        }.toTypedArray()
        StringArraySelectorDialogFragment.showSingleChoice(
            childFragmentManager, R.string.subtitles, names, values.indexOf(subtitleLanguage)
        ) { dialog, index ->
            val language = values.getOrNull(index) ?: return@showSingleChoice
            if (language == "custom") {
                chooseSubtitleFile()
                dialog.dismiss()
            } else {
                onSubtitleLanguageSelected(language)
                dialog.dismiss()
            }
        }
    }

    private fun subtitleSizeSettings() {
        val dialog = NumberPickerDialogFragment()
        dialog.arguments = Bundle().apply {
            putString(NumberPickerDialogFragment.TITLE, getString(R.string.subtitle_size))
            putInt(NumberPickerDialogFragment.MAX_VALUE, 60)
            putInt(NumberPickerDialogFragment.MIN_VALUE, 10)
            putInt(NumberPickerDialogFragment.DEFAULT_VALUE, PrefUtils.get(requireContext(), Prefs.SUBTITLE_SIZE,
                resources.getInteger(R.integer.player_subtitles_default_text_size)))
        }
        dialog.setOnResultListener { size ->
            context?.let {
                PrefUtils.save(it, Prefs.SUBTITLE_SIZE, size)
                PrefUtils.save(it, Prefs.SUBTITLE_SIZE_AUTO, false)
            }
            updateSubtitleSize(size)
        }
        dialog.show(childFragmentManager, "overlay_fragment")
    }

    private fun subtitleTimingSettings() {
        val host = context ?: return
        val layout = android.widget.LinearLayout(host).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, 0)
        }
        val value = android.widget.TextView(host).apply { text = "%+d ms".format(subtitleOffset) }
        val slider = android.widget.SeekBar(host).apply {
            max = 100
            progress = (subtitleOffset / 100 + 50).coerceIn(0, max)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                    value.text = "%+d ms".format((progress - 50) * 100)
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar) = Unit
            })
        }
        layout.addView(value)
        layout.addView(slider)
        AlertDialog.Builder(host).setTitle(R.string.subtitle_timing).setView(layout)
            .setPositiveButton(R.string.ok) { _, _ ->
                subtitleOffset = (slider.progress - 50) * 100
                try { player?.setSpuDelay(subtitleOffset.toLong() * 1000) } catch (_: IllegalStateException) {}
                showTimedCaptionText(null)
                subtitleRefresh = true
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun cancelCountdown() {
        countdownTask?.let(handler::removeCallbacks)
        countdownTask = null
        countdownDialog?.dismiss()
        countdownDialog = null
    }

    private fun maybePrefetch(position: Long) {
        if (prefetchStarted || duration <= 0 || position < duration - duration / 5 || !isPlaying()) return
        val host = context ?: return
        val profile = profileId ?: return
        val service = torrentService ?: return
        if (!SmartDownloads.enabled(host) || LibraryStore.activeProfileId(host) != profile) return
        val episode = nextEpisode() ?: return
        val show = mCallback?.getShow() ?: return
        if (!LibraryStore.allowsEpisode(host, show, episode, profile)) return
        val session = remoteSession
        prefetchStarted = true
        fun enqueue(streams: Map<String, Media.Torrent>) {
            if (!isAdded || session != remoteSession || profileId != profile || !SmartDownloads.enabled(host) ||
                !LibraryStore.allowsEpisode(host, show, episode, profile)) return
            val selected = StreamRecommendations.recommended(host, streams.entries.toList(), { it.value }, { it.key }, show.originalLanguage) ?: return
            val info = StreamInfo(episode, show, selected.value.url, selected.value.file, null, selected.key)
            service.enqueueSmartDownload(DownloadItem.fromStreamInfo(info, selected.value), profile, show, episode)
        }
        val existing = episode.torrents.orEmpty()
        if (existing.isNotEmpty()) { enqueue(existing); return }
        val provider = providerManager.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW) as? TVProvider ?: return
        provider.getEpisodeStreams(show, episode, object : TVProvider.EpisodeStreamsCallback {
            override fun onSuccess(streams: Map<String, Media.Torrent>) { handler.post { enqueue(streams) } }
            override fun onFailure(e: Exception) = Unit
        })
    }

    private fun nextEpisode(): Episode? {
        val current = mMedia as? Episode ?: return null
        val show = mCallback?.getShow() ?: return null
        val next = EpisodeSequence.next(
            EpisodeNumber(current.season, current.episode),
            show.episodes.map { EpisodeNumber(it.season, it.episode) },
        ) ?: return null
        return show.episodes.firstOrNull { it.season == next.season && it.episode == next.episode }
    }

    private fun showNextEpisodeAtEnd() {
        val next = nextEpisode() ?: return
        val host = context ?: return
        if (!isResumed || countdownDialog != null) return
        val automatic = PrefUtils.get(host, AUTOPLAY, false)
        val dialog = AlertDialog.Builder(host)
            .setTitle(R.string.player_next_episode)
            .setMessage(if (automatic) getString(R.string.player_next_countdown, 10) else next.title.orEmpty())
            .setPositiveButton(R.string.player_play_now) { _, _ -> requestEpisode(next, automatic) }
            .setNegativeButton(R.string.cancel, null).create()
        countdownDialog = dialog
        dialog.setOnDismissListener {
            countdownTask?.let(handler::removeCallbacks)
            countdownTask = null
            countdownDialog = null
        }
        dialog.show()
        if (automatic) {
            var seconds = 10
            val task = object : Runnable {
                override fun run() {
                    if (countdownDialog !== dialog || !dialog.isShowing || !isResumed) return
                    seconds--
                    if (seconds <= 0) {
                        dialog.dismiss()
                        requestEpisode(next, true)
                    } else {
                        dialog.setMessage(getString(R.string.player_next_countdown, seconds))
                        handler.postDelayed(this, 1000)
                    }
                }
            }
            countdownTask = task
            handler.postDelayed(task, 1000)
        }
    }

    private fun requestEpisode(episode: Episode, automatic: Boolean = false) {
        val host = context ?: return
        val show = mCallback?.getShow() ?: return
        val profile = profileId ?: return
        if (!LibraryStore.allowsEpisode(host, show, episode, profile)) return
        val session = remoteSession
        val request = ++episodeRequest
        fun authorized() = isAdded && isResumed && request == episodeRequest && session == remoteSession &&
            profileId == profile && LibraryStore.allowsEpisode(host, show, episode, profile)
        fun open(streams: Map<String, Media.Torrent>) {
            if (!authorized()) return
            val entries = StreamRecommendations.order(host, streams.entries.toList(), { it.value }, { it.key }, show.originalLanguage)
            if (entries.isEmpty()) { Toast.makeText(host, R.string.no_video_found, Toast.LENGTH_SHORT).show(); return }
            fun launch(index: Int, auto: Boolean = false) {
                if (!authorized()) return
                val entry = entries[index]
                val info = StreamInfo(episode, show, entry.value.url, entry.value.file, null, entry.key)
                if (auto) info.markAutomatic()
                startNextEpisode(info, show)
            }
            if (automatic || entries.size == 1) {
                val best = StreamRecommendations.recommended(host, entries, { it.value }, { it.key }, show.originalLanguage)
                if (best == null) Toast.makeText(host, R.string.no_video_found, Toast.LENGTH_SHORT).show()
                else launch(entries.indexOf(best), auto = true)
            } else AlertDialog.Builder(host).setTitle(episode.title)
                .setItems(entries.map { it.key }.toTypedArray()) { _, index -> launch(index) }.show()
        }
        val existing = episode.torrents.orEmpty()
        if (existing.isNotEmpty()) { open(existing); return }
        val provider = providerManager.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW) as? TVProvider ?: return
        showPlayerInfo(getString(R.string.player_loading_episode))
        provider.getEpisodeStreams(show, episode, object : TVProvider.EpisodeStreamsCallback {
            override fun onSuccess(streams: Map<String, Media.Torrent>) {
                handler.post { open(streams) }
            }
            override fun onFailure(e: Exception) {
                handler.post {
                    if (authorized()) Toast.makeText(host, R.string.no_video_found, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    protected open fun startNextEpisode(info: StreamInfo, show: Show) = Unit

    private fun loadMarkers() {
        val info = mCallback?.getInfo() ?: return
        val location = info.getVideoLocation().orEmpty()
        val file = when {
            location.startsWith("file://") -> android.net.Uri.parse(location).path?.let(::File)
            location.startsWith("/") -> File(location)
            else -> null
        } ?: return
        val session = remoteSession
        markerLoadSession = session
        PLAYBACK_STORAGE.execute {
            val result = PlaybackMarkers.read(file)
            handler.post {
                if (session == remoteSession && !released) {
                    markerEdition = file.name
                    markers = result
                }
            }
        }
    }

    private fun activeMarker(): PlaybackMarker? {
        val seekable = try { player?.isSeekable == true } catch (_: IllegalStateException) { false }
        return markers.firstOrNull { it.target(getCurrentTime(), duration, markerEdition, seekable) != null }
    }

    private fun chooseSubtitleFile() {
        FileSelectorDialogFragment.show(childFragmentManager) { file ->
            if (!file.name.endsWith(".srt", ignoreCase = true)) {
                showPlayerInfo(getString(R.string.player_no_metrics))
            } else {
                invalidateSubtitleRequest()
                val generation = subtitleGeneration
                selectSubtitleTrack(-1)
                subtitleLanguage = "custom"
                val listener = SubtitleDownloader.ISubtitleDownloaderListener { successful, parsed ->
                    subtitles = parsed
                    lastCaption = null
                    subtitleRefresh = true
                    onSubtitleEnabledStateChanged(successful)
                }
                subtitleRequest = listener
                parseLocalSubtitle(file, "", generation, listener)
                FileSelectorDialogFragment.hide()
            }
        }
    }

    /** Available from both the touch toolbar and the TV playback overlay. */
    fun showAdvancedPlayerSettings() {
        val host = context ?: return
        if (!isAdded) return
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        fun action(label: Int, run: () -> Unit) { actions.add(getString(label) to run) }
        action(R.string.audio_track, ::showAudioChoices)
        action(R.string.subtitles, ::subsClick)
        action(R.string.player_preferred_audio) { choosePreferredLanguage("audio") }
        action(R.string.player_preferred_subtitle) { choosePreferredLanguage("subtitle") }
        action(R.string.playback_speed, ::chooseSpeed)
        action(R.string.scale, ::scaleClick)
        action(R.string.player_sleep_timer, ::chooseSleepTimer)
        action(R.string.player_statistics, ::showStatistics)
        if (!mCallback?.getInfo()?.getTorrentUrl().isNullOrBlank())
            action(R.string.player_change_source, ::chooseSource)
        nextEpisode()?.let { episode ->
            action(R.string.player_next_episode) { requestEpisode(episode) }
            val enabled = PrefUtils.get(host, AUTOPLAY, false)
            actions.add((getString(R.string.player_autoplay) + if (enabled) " ✓" else "") to {
                PrefUtils.save(host, AUTOPLAY, !enabled)
            })
        }
        if (supportsTouchLock()) action(R.string.player_lock_touch, ::lockTouches)
        activeMarker()?.let { marker ->
            action(if (marker.kind == org.popcorntime.shared.MarkerKind.INTRO) R.string.player_skip_intro
                else R.string.player_skip_credits) { seekTo(marker.endMs) }
        }
        AlertDialog.Builder(host).setTitle(R.string.player_features).setItems(actions.map { it.first }.toTypedArray()) { _, index ->
            actions[index].second.invoke()
        }.show()
    }

    protected open fun supportsTouchLock() = false
    protected open fun lockTouches() = Unit

    private fun chooseSource() {
        val host = activity ?: return
        val info = mCallback?.getInfo() ?: return
        val profile = profileId ?: return
        val session = remoteSession
        if (torrentService?.canSwitchPlaybackSource() != true) {
            showPlayerInfo(getString(R.string.player_sources_unavailable))
            return
        }
        ManualSourcePicker.show(host, info, getDuration(), ::getCurrentTime) { selected, position, previousPosition ->
            if (!isAdded || session != remoteSession || profile != LibraryStore.activeProfileId(host) ||
                torrentService?.canSwitchPlaybackSource() != true) return@show
            val wasPlaying = isPlaying()
            if (wasPlaying) pause()
            if (!launchSourceSwitch(selected, info, mCallback?.getShow(), position, previousPosition, profile, !wasPlaying) && wasPlaying) play()
        }
    }

    protected open fun launchSourceSwitch(
        selected: StreamInfo, previous: StreamInfo, show: Show?, position: Long, previousPosition: Long, profile: String, paused: Boolean,
    ): Boolean = false

    private fun restoreSourceOnFailure(): Boolean {
        if (sourceRestoreScheduled) return true
        val host = activity ?: return false
        val info = mCallback?.getInfo() ?: return false
        if (!SourceSwitch.hasPrevious(host.intent)) return false
        sourceRestoreScheduled = true
        handler.post {
            if (isAdded && !host.isFinishing) SourceSwitch.restore(host, info)
        }
        return true
    }

    private fun confirmSourceSwitch() {
        val host = activity ?: return
        if (!SourceSwitch.confirm(host)) return
        val storage = storageSession ?: return
        PLAYBACK_STORAGE.execute {
            storage.id?.let { LibraryStore.clearCheckpoint(storage.context, storage.info, it) }
        }
    }

    private fun showAudioChoices() {
        val host = context ?: return
        val tracks = getAudioTracks()?.filter { it.id >= 0 }.orEmpty()
        if (tracks.isEmpty()) { showPlayerInfo(getString(R.string.no_audio_tracks)); return }
        val names = tracks.mapIndexed { index, track ->
            track.name?.takeIf { it.isNotBlank() } ?: getString(R.string.audio_track_number, index + 1)
        }.toTypedArray()
        AlertDialog.Builder(host).setTitle(R.string.audio_track)
            .setSingleChoiceItems(names, tracks.indexOfFirst { it.id == getSelectedAudioTrack() }) { dialog, index ->
                selectAudioTrack(tracks[index].id)
                dialog.dismiss()
            }.show()
    }

    private fun choosePreferredLanguage(kind: String) {
        val host = context ?: return
        val profile = profileId ?: return
        val codes = listOf("", "en", "pt-BR", "pt-PT", "es", "fr", "de", "it", "ja", "ko", "zh", "ru")
        val labels = codes.map { code ->
            if (code.isEmpty()) getString(R.string.player_auto)
            else Locale.forLanguageTag(code).let { it.getDisplayName(it) }
        }.toTypedArray()
        val preferred = LibraryStore.getLanguage(host.applicationContext, profile, kind).orEmpty()
        AlertDialog.Builder(host).setTitle(if (kind == "audio") R.string.player_preferred_audio else R.string.player_preferred_subtitle)
            .setSingleChoiceItems(labels, codes.indexOf(preferred)) { dialog, index ->
                val code = codes[index]
                val app = host.applicationContext
                PLAYBACK_STORAGE.execute { LibraryStore.setLanguage(app, profile, kind, code) }
                if (code.isNotEmpty()) {
                    if (kind == "audio") {
                        val tracks = getAudioTracks()?.filter { it.id >= 0 }.orEmpty()
                        TrackLanguage.preferred(tracks.map { it.name }, code)?.let { selectAudioTrack(tracks[it].id) }
                    } else {
                        val tracks = getSubtitleTracks()?.filter { it.id >= 0 }.orEmpty()
                        val embedded = TrackLanguage.preferred(tracks.map { it.name }, code)
                        if (embedded != null && selectSubtitleTrack(tracks[embedded].id)) {
                            invalidateSubtitleRequest()
                            subtitles = null
                            onSubtitleEnabledStateChanged(true)
                        } else {
                            val languages = mMedia?.subtitles?.keys.orEmpty().toList()
                            TrackLanguage.preferred(languages, code)?.let { onSubtitleLanguageSelected(languages[it]) }
                        }
                    }
                }
                dialog.dismiss()
            }.show()
    }

    private fun chooseSpeed() {
        val host = context ?: return
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        AlertDialog.Builder(host).setTitle(R.string.playback_speed)
            .setSingleChoiceItems(speeds.map { "${it}x" }.toTypedArray(), speeds.indexOf(getPlaybackRate())) { dialog, index ->
                setPlaybackRate(speeds[index])
                dialog.dismiss()
            }.show()
    }

    private fun chooseSleepTimer() {
        val host = context ?: return
        val minutes = listOf(0, 15, 30, 45, 60)
        val labels = minutes.map { if (it == 0) getString(R.string.player_timer_off)
            else getString(R.string.player_timer_minutes, it) }.toTypedArray()
        AlertDialog.Builder(host).setTitle(R.string.player_sleep_timer)
            .setItems(labels) { _, index ->
                sleepTask?.let(handler::removeCallbacks)
                sleepTask = null
                if (minutes[index] > 0) {
                    val session = remoteSession
                    val task = Runnable { if (session == remoteSession && !released) pause() }
                    sleepTask = task
                    handler.postDelayed(task, minutes[index] * 60_000L)
                }
            }.show()
    }

    private fun showStatistics() {
        val host = context ?: return
        val stats = org.json.JSONObject(getBenchmarkSnapshot())
        val unavailable = getString(R.string.player_no_metrics)
        val message = listOf(
            "VLC",
            "${getString(R.string.player_stat_codec)}: ${stats.optString("videoCodec", unavailable)}",
            "${getString(R.string.player_stat_position)}: ${stats.optLong("positionMs")} ms",
            "${getString(R.string.player_stat_duration)}: ${stats.optLong("durationMs")} ms",
            "${getString(R.string.player_stat_decoded)}: ${stats.optString("decodedFrames", unavailable)}",
            "${getString(R.string.player_stat_displayed)}: ${stats.optString("displayedFrames", unavailable)}",
            "${getString(R.string.player_stat_lost)}: ${stats.optString("lostFrames", unavailable)}",
            "${getString(R.string.player_stat_download)}: ${stats.optInt("downloadRate")} B/s",
        ).joinToString("\n")
        AlertDialog.Builder(host).setTitle(R.string.player_statistics).setMessage(message)
            .setPositiveButton(R.string.ok, null).show()
    }

    protected open fun onSubtitleStyleChanged() = Unit

    private fun subtitleStyleSettings() {
        val host = context ?: return
        val labels = arrayOf(getString(R.string.subtitle_size), getString(R.string.subtitle_color),
            getString(R.string.subtitle_stroke_color), getString(R.string.subtitle_stroke_width),
            getString(R.string.player_subtitle_background))
        AlertDialog.Builder(host).setTitle(R.string.player_subtitle_style).setItems(labels) { _, index ->
            when (index) {
                0 -> subtitleSizeSettings()
                1, 2 -> {
                    val colors = listOf(Color.WHITE, Color.YELLOW, Color.CYAN, Color.BLACK)
                    val names = arrayOf(getString(R.string.player_color_white), getString(R.string.player_color_yellow),
                        getString(R.string.player_color_cyan), getString(R.string.player_color_black))
                    AlertDialog.Builder(host).setItems(names) { _, selected ->
                        PrefUtils.save(host, if (index == 1) Prefs.SUBTITLE_COLOR else Prefs.SUBTITLE_STROKE_COLOR, colors[selected])
                        onSubtitleStyleChanged()
                    }.show()
                }
                3 -> {
                    val values = (0..5).map(Int::toString).toTypedArray()
                    AlertDialog.Builder(host).setTitle(R.string.subtitle_stroke_width).setItems(values) { _, selected ->
                        PrefUtils.save(host, Prefs.SUBTITLE_STROKE_WIDTH, selected)
                        onSubtitleStyleChanged()
                    }.show()
                }
                4 -> AlertDialog.Builder(host).setTitle(R.string.player_subtitle_background)
                    .setItems(arrayOf(getString(R.string.player_background_none), getString(R.string.player_background_dark))) { _, selected ->
                        PrefUtils.save(host, SUBTITLE_BACKGROUND, selected == 1)
                        onSubtitleStyleChanged()
                    }.show()
            }
        }.show()
    }

    companion object {
        private const val SURFACE_READY_TIMEOUT_MS = 15_000L
        const val RESUME_POSITION = "resume_position"
        const val SUBTITLE_BACKGROUND = "plan3_subtitle_background"
        private const val AUTOPLAY = "plan3_autoplay"
        private const val BEST_FIT = 0
        private const val HORIZONTAL = 1
        private const val VERTICAL = 2
        private const val FILL = 3
        private const val WIDE = 4
        private const val STANDARD = 5
        private const val ORIGINAL = 6
        private val PLAYBACK_STORAGE = Executors.newSingleThreadExecutor()
    }
}
