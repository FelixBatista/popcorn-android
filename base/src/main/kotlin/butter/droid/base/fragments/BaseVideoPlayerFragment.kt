// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.fragments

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
import android.view.SurfaceView
import android.widget.Toast
import androidx.fragment.app.Fragment
import butter.droid.base.ButterApplication
import butter.droid.base.R
import butter.droid.base.beaming.BeamDeviceListener
import butter.droid.base.beaming.BeamManager
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.fragments.dialog.FileSelectorDialogFragment
import butter.droid.base.fragments.dialog.NumberPickerDialogFragment
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.subs.Caption
import butter.droid.base.subs.SubtitleDownloader
import butter.droid.base.subs.TimedTextObject
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.FragmentUtil
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.PrefUtils
import butter.droid.base.vlc.PlaybackMediaPlayer
import butter.droid.base.vlc.VLCInstance
import butter.droid.base.vlc.VLCOptions
import com.connectsdk.device.ConnectableDevice
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener
import org.popcorntime.shared.PlaybackCheckpointPolicy
import org.popcorntime.shared.ResumePolicy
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
    IVLCVout.OnNewVideoLayoutListener, TorrentServerListener, MediaPlayer.EventListener,
    SubtitleDownloader.ISubtitleDownloaderListener {

    @Inject lateinit var providerManager: ProviderManager
    @JvmField protected var mMedia: Media? = null
    @JvmField protected var mShowReload = false
    @JvmField protected var mCallback: Callback? = null

    private val checkpoint = PlaybackCheckpointPolicy()
    private var libVlc: LibVLC? = null
    private var player: MediaPlayer? = null
    private var contentDescriptor: ParcelFileDescriptor? = null
    private var attachedSurface: SurfaceView? = null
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
    private var routePause = false
    private var routeReady: Runnable? = null
    private var torrentService: TorrentService? = null
    private var hardwareDisabled = false
    private val handler = Handler(Looper.getMainLooper())

    private val update = object : Runnable {
        override fun run() {
            if (released || player == null || !isResumed) return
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
            if (FragmentUtil.isNotAdded(this@BaseVideoPlayerFragment)) return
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
        val callback = mCallback ?: (activity as? Callback)?.also { mCallback = it }
        val info = callback?.getInfo()
        if (callback == null || info == null || !VLCInstance.hasCompatibleCPU(activity)) {
            activity.finish()
            return
        }
        released = false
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
        resumePosition = callback.getResumePosition() ?: 0L
        PrefUtils.save(activity, RESUME_POSITION, resumePosition ?: 0L)
        mMedia = info.getMedia()
        val location = info.getVideoLocation().orEmpty()
        fullMediaAvailable = location.startsWith("file://") || location.startsWith("/")
        libVlc = VLCInstance.get(ButterApplication.getAppContext())
        player = PlaybackMediaPlayer(libVlc!!).also { it.setEventListener(this) }
        bindTorrentService(callback.getService())
        setProgressVisible(true)

        if (info.getSubtitleLanguage() == null) {
            subtitleLanguage = PrefUtils.get(activity, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
            info.setSubtitleLanguage(subtitleLanguage)
        }
        val media = mMedia
        if (media == null || (!providerManager.hasCurrentSubsProvider() && media.subtitles.isNullOrEmpty())) {
            info.setSubtitleLanguage(SubsProvider.SUBTITLE_LANGUAGE_NONE)
            subtitleLanguage = SubsProvider.SUBTITLE_LANGUAGE_NONE
        }
        info.getSubtitleLanguage()?.takeUnless { it == SubsProvider.SUBTITLE_LANGUAGE_NONE }?.let {
            subtitleLanguage = it
            loadOrDownloadSubtitle()
        }
        val textSize = if (PrefUtils.get(activity, Prefs.SUBTITLE_SIZE_AUTO, false)) -1 else
            PrefUtils.get(activity, Prefs.SUBTITLE_SIZE, resources.getInteger(R.integer.player_subtitles_default_text_size))
        updateSubtitleSize(textSize)
        prepareVlcVout()
        if (mediaReady) loadMedia()
    }

    override fun onResume() {
        super.onResume()
        if (shouldAttachVideoSurfaceOnResume()) prepareVlcVout()
        activity?.let { BeamManager.getInstance(it).addDeviceListener(deviceListener) }
        handler.removeCallbacks(update)
        handler.post(update)
    }

    override fun onPause() {
        handler.removeCallbacks(update)
        super.onPause()
        saveVideoCurrentTime()
        activity?.let { BeamManager.getInstance(it).removeDeviceListener(deviceListener) }
    }

    override fun onDestroy() {
        handler.removeCallbacks(update)
        saveVideoCurrentTime()
        super.onDestroy()
        activity?.let { PrefUtils.save(it, RESUME_POSITION, 0L) }
        released = true
        player?.apply { setEventListener(null); release() }
        player = null
        closeContentDescriptor()
        libVlc?.release()
        libVlc = null
        bindTorrentService(null)
    }

    /** The service can connect after the player view has been created. */
    fun bindTorrentService(service: TorrentService?) {
        if (torrentService === service) return
        torrentService?.removeListener(this)
        torrentService = service
        service?.addListener(this)
    }

    open fun onMediaReady() {
        mediaReady = true
        if (libVlc != null && !mediaLoaded) loadMedia()
    }

    protected open fun disableHardwareAcceleration() {
        hardwareDisabled = true
        saveVideoCurrentTime()
    }

    protected open fun loadMedia() {
        val info = mCallback?.getInfo()
        if (!setMediaForOutputRoute(info?.getVideoLocation(), shouldUseNoDirectRender())) return
        val current = player ?: return
        mediaLoaded = true
        val resume = activity?.let { PrefUtils.get(it, RESUME_POSITION, resumePosition ?: 0L) } ?: 0L
        if (resume > 0) current.setTime(resume)
        if (current.length > 0) duration = current.length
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
            activity?.let { Toast.makeText(it, "Error loading media", Toast.LENGTH_LONG).show(); it.finish() }
            return false
        }
        val uri = Uri.parse(location).let { if (it.scheme == null) Uri.parse("file://$location") else it }
        val flags = VLCOptions.MEDIA_VIDEO or (if (hardwareDisabled) VLCOptions.MEDIA_NO_HWACCEL else 0) or
            (if (externalOutput) VLCOptions.MEDIA_NO_DIRECT_RENDER else 0)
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
        if (!setMediaForOutputRoute(mCallback?.getInfo()?.getVideoLocation(), externalOutput)) {
            onReady?.run()
            return
        }
        resumeApplied = true
        routePosition = preservePosition.coerceAtLeast(0)
        routePause = !resumePlayback
        routeReady = onReady
        ended = false
        player?.play()
    }

    private fun applyPendingRouteResume() {
        if (routePosition < 0) return
        val position = routePosition
        val pause = routePause
        val ready = routeReady
        routePosition = -1
        routePause = false
        routeReady = null
        val current = player
        if (position > 0) try { current?.setTime(position) } catch (_: IllegalStateException) {}
        if (pause) current?.pause()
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
        if (output.areViewsAttached()) output.detachViews()
        output.removeCallback(this)
        output.setVideoView(surface)
        output.addCallback(this)
        output.attachViews(this)
        attachedSurface = surface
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
        val output = player?.vlcVout ?: return
        if (output.areViewsAttached()) output.detachViews()
        output.removeCallback(this)
        attachedSurface = null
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
            PlaybackCheckpointPolicy.Action.CLEAR -> PLAYBACK_STORAGE.execute { PlaybackResumeStore.clear(app, info) }
            PlaybackCheckpointPolicy.Action.SAVE -> PLAYBACK_STORAGE.execute { PlaybackResumeStore.save(app, info, position) }
            PlaybackCheckpointPolicy.Action.NONE -> Unit
        }
    }

    private fun clearResumePosition() {
        val app = activity?.applicationContext ?: return
        val info = mCallback?.getInfo() ?: return
        if (checkpoint.clear() == PlaybackCheckpointPolicy.Action.CLEAR)
            PLAYBACK_STORAGE.execute { PlaybackResumeStore.clear(app, info) }
    }

    private fun resumeVideo() {
        val activity = activity ?: return
        val current = player ?: return
        val callback = mCallback ?: return
        if (resumeApplied) return
        duration = current.length
        var position = resumePosition ?: 0L
        if (position <= 0) position = PlaybackResumeStore.get(activity, callback.getInfo())
        if (position <= 0) position = PrefUtils.get(activity, RESUME_POSITION, 0L)
        val restored = ResumePolicy.position(position, duration)
        if (restored < 0) return
        resumeApplied = true
        if (position > 0 && restored == 0L) clearResumePosition()
        else if (restored > 0) setCurrentTime(restored)
    }

    /** Explicit transport commands remain safe when play and pause arrive close together. */
    fun play() {
        if (ended) loadMedia() else if (!released) player?.play()
    }
    fun pause() { if (!released) player?.pause() }
    protected open fun stopVideoForSurfaceTransition() {
        if (!released) player?.let { persistPosition(true, getCurrentTime(), getDuration()); it.stop() }
    }
    protected open fun wasPlaybackActive() = playbackActive || isPlaying()
    protected open fun isPlaybackActive() = playbackActive
    fun togglePlayPause() {
        if (ended) loadMedia()
        player?.let { if (it.isPlaying) it.pause() else it.play() }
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
        onPlaybackEndReached()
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
        if (language == null || subtitleLanguage == language) return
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

    private fun loadOrDownloadSubtitle() {
        val media = mMedia ?: return
        val info = mCallback?.getInfo() ?: return
        val activity = activity ?: return
        val provider = providerManager.currentSubsProvider ?: return
        if (subtitleLanguage == SubsProvider.SUBTITLE_LANGUAGE_NONE) return
        val downloader = SubtitleDownloader(provider, activity, info, subtitleLanguage)
        downloader.setSubtitleDownloaderListener(this)
        try {
            val file = SubtitleDownloader.getDownloadedSubtitleFile(activity, media, subtitleLanguage)
            if (file.exists()) downloader.parseSubtitle(file)
        } catch (_: FileNotFoundException) {
            downloader.downloadSubtitle()
        }
    }

    override fun onNewVideoLayout(
        output: IVLCVout, width: Int, height: Int, visibleWidth: Int, visibleHeight: Int,
        sarNum: Int, sarDen: Int
    ) {
        if (width <= 0 || height <= 0) return
        activeSurface()?.post { changeSurfaceSize(false) }
    }

    protected open fun onSubtitleEnabledStateChanged(enabled: Boolean) = Unit
    override fun onSurfacesCreated(output: IVLCVout) = Unit
    override fun onSurfacesDestroyed(output: IVLCVout) = Unit

    private fun configureAudio() {
        val current = player ?: return
        if (audioConfigured || released) return
        val tracks = current.audioTracks ?: return
        val selected = tracks.firstOrNull { it.id == selectedAudioTrack && it.id >= 0 }?.id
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
                Timber.d("Video playback started")
                playbackActive = true
                activeSurface()?.holder?.setKeepScreenOn(true)
                configureAudio()
                duration = current.length
                applyPendingRouteResume()
                resumeVideo()
                setProgressVisible(false)
                changeSurfaceSize(false)
                showOverlay()
                updatePlayPauseState()
            }
            MediaPlayer.Event.Paused -> {
                playbackActive = false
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
                Timber.e("Video playback failed")
                playbackActive = false
                routePosition = -1
                val ready = routeReady
                routeReady = null
                routePause = false
                activeSurface()?.holder?.setKeepScreenOn(false)
                ready?.run()
                onErrorEncountered()
                updatePlayPauseState()
            }
            MediaPlayer.Event.Opening -> {
                playbackActive = true
                setProgressVisible(true)
            }
        }
    }

    override fun onStreamPrepared(torrent: Torrent) = Unit
    override fun onStreamStarted(torrent: Torrent) = Unit
    override fun onStreamStopped() = Unit
    override fun onStreamError(torrent: Torrent?, error: Exception) = Unit
    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onServerReady(url: String) = Unit
    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) {
        bufferedBytes = status.contiguousBytes
        bufferedFileSize = status.fileSize
        verifiedDownloadBytes = status.verifiedBytes
        downloadRate = status.downloadSpeed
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
        val media = try { current?.media } catch (_: IllegalStateException) { null }
        if (media != null) try {
            val stats = media.stats
            if (stats != null) {
                result.put("displayedFrames", stats.displayedPictures)
                result.put("lostFrames", stats.lostPictures)
                result.put("decodedFrames", stats.decodedVideo)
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
    }

    @Suppress("DEPRECATION")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.activity_player, menu)
        menu.findItem(R.id.action_reload)?.isVisible = mShowReload
    }

    @Suppress("DEPRECATION")
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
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
        if ((!external && !embedded) || childFragmentManager.findFragmentByTag("overlay_fragment") != null) return
        val options = mutableListOf<String>()
        val embeddedIndex = if (embedded) options.size.also { options += getString(R.string.embedded_subtitle_track) } else -1
        val languageIndex = if (external) options.size.also { options += getString(R.string.subtitle_language) } else -1
        val sizeIndex = options.size.also { options += getString(R.string.subtitle_size) }
        val timingIndex = options.size.also { options += getString(R.string.subtitle_timing) }
        StringArraySelectorDialogFragment.show(childFragmentManager, R.string.subtitle_settings, options.toTypedArray(), -1) { dialog, index ->
            when (index) {
                embeddedIndex -> showEmbeddedSubtitleTracks()
                languageIndex -> subtitleLanguageSettings()
                sizeIndex -> subtitleSizeSettings()
                timingIndex -> subtitleTimingSettings()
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
                FileSelectorDialogFragment.show(childFragmentManager) { file: File ->
                    if (!file.path.endsWith(".srt", ignoreCase = true)) {
                        view?.let { com.google.android.material.snackbar.Snackbar.make(it, R.string.unknown_error, 0).show() }
                    } else {
                        FileSelectorDialogFragment.hide()
                        dialog.dismiss()
                    }
                }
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
            putInt(NumberPickerDialogFragment.DEFAULT_VALUE, resources.getInteger(R.integer.player_subtitles_default_text_size))
        }
        dialog.setOnResultListener { updateSubtitleSize(it) }
        dialog.show(childFragmentManager, "overlay_fragment")
    }

    private fun subtitleTimingSettings() {
        val dialog = NumberPickerDialogFragment()
        dialog.arguments = Bundle().apply {
            putString(NumberPickerDialogFragment.TITLE, getString(R.string.subtitle_timing))
            putInt(NumberPickerDialogFragment.MAX_VALUE, 3600)
            putInt(NumberPickerDialogFragment.MIN_VALUE, -3600)
            putInt(NumberPickerDialogFragment.DEFAULT_VALUE, subtitleOffset / 60)
            putBoolean(NumberPickerDialogFragment.FOCUSABLE, true)
        }
        dialog.setOnResultListener {
            subtitleOffset = it * 60
            showTimedCaptionText(null)
            subtitleRefresh = true
        }
        dialog.show(childFragmentManager, "overlay_fragment")
    }

    override fun onSubtitleDownloadCompleted(isSuccessful: Boolean, subtitleFile: TimedTextObject?) {
        onSubtitleEnabledStateChanged(isSuccessful)
        subtitles = subtitleFile
        lastCaption = null
        subtitleRefresh = true
    }

    companion object {
        const val RESUME_POSITION = "resume_position"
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
