// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.text.Html
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.fragments.BaseVideoPlayerFragment
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.SourceSwitch
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.base.torrent.StreamInfo
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.base.subs.Caption
import butter.droid.base.utils.PrefUtils
import butter.droid.base.widget.StrokedTextView
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.events.*
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target
import de.greenrobot.event.EventBus
import java.lang.ref.WeakReference

/** TV playback controls and the Android media session for remote-control transport. */
class TVVideoPlayerFragment : BaseVideoPlayerFragment() {
    private var videoSurface: SurfaceView? = null
    private var subtitleView: StrokedTextView? = null
    private var progressView: ProgressBar? = null
    private var subtitleEnabled = false
    private var metadataApplied = false
    private var session: MediaSession? = null
    private var lastUpdate = -1L
    private var lastPosition = 0L
    private var lastPlaying = false
    private var lastBuffered = -1
    private var metadataTarget: Target? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TVButterApplication.getAppContext().component.inject(this)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_videoplayer, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        videoSurface = view.findViewById(R.id.video_surface)
        subtitleView = view.findViewById(R.id.subtitle_text)
        progressView = view.findViewById(R.id.progress_indicator)
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val context = context ?: return
        videoSurface?.visibility = View.VISIBLE
        subtitleView?.apply {
            visibility = View.INVISIBLE
            text = ""
            setTextColor(PrefUtils.get(context, Prefs.SUBTITLE_COLOR, Color.WHITE))
            setStrokeColor(PrefUtils.get(context, Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK))
            setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP, PrefUtils.get(context, Prefs.SUBTITLE_STROKE_WIDTH, 2))
        }
    }

    override fun onResume() {
        super.onResume()
        if (!EventBus.getDefault().isRegistered(this)) EventBus.getDefault().register(this)
    }

    override fun onPause() {
        super.onPause()
        if (!isMediaSessionActive() && EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this)
    }

    override fun onDestroyView() {
        metadataTarget?.let { Picasso.get().cancelRequest(it) }
        metadataTarget = null
        videoSurface = null
        subtitleView = null
        progressView = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        releaseSession()
        if (EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this)
        super.onDestroy()
    }

    override fun getVideoSurface() = videoSurface
    override fun showPlayerInfo(info: String) = Unit
    override fun showOverlay() = Unit
    override fun startBeamPlayerActivity() = Unit

    override fun loadMedia() {
        super.loadMedia()
        activateSession()
    }

    override fun onErrorEncountered() {
        val activity = activity ?: return
        if (!activity.isFinishing) AlertDialog.Builder(activity)
            .setTitle(R.string.encountered_error_title).setMessage(R.string.encountered_error)
            .setPositiveButton(R.string.ok) { _, _ -> activity.finish() }.show()
    }

    public override fun onHardwareAccelerationError() {
        showErrorDialog(getString(R.string.hardware_acceleration_error_title), getString(R.string.hardware_acceleration_error_message))
    }

    private fun showErrorDialog(title: String, message: String?) {
        val activity = activity ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity).setTitle(title).setMessage(message)
            .setPositiveButton(R.string.ok) { _, _ -> disableHardwareAcceleration(); loadMedia() }
            .setNegativeButton(android.R.string.cancel) { _, _ -> activity.finish() }.show()
    }

    override fun showTimedCaptionText(text: Caption?) {
        val target = subtitleView ?: return
        target.post {
            if (target !== subtitleView) return@post
            if (text == null) {
                target.text = ""
                target.visibility = View.INVISIBLE
            } else {
                @Suppress("DEPRECATION")
                val styled = SpannableString(Html.fromHtml(text.content.orEmpty()))
                styled.getSpans(0, styled.length, ForegroundColorSpan::class.java).forEach(styled::removeSpan)
                if (target.text.toString() != styled.toString()) {
                    target.text = styled
                    target.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun setProgressVisible(visible: Boolean) {
        progressView?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun onSubtitleStyleChanged() {
        val host = context ?: return
        subtitleView?.apply {
            setTextColor(PrefUtils.get(host, Prefs.SUBTITLE_COLOR, Color.WHITE))
            setStrokeColor(PrefUtils.get(host, Prefs.SUBTITLE_STROKE_COLOR, Color.BLACK))
            setStrokeWidth(TypedValue.COMPLEX_UNIT_DIP, PrefUtils.get(host, Prefs.SUBTITLE_STROKE_WIDTH, 2))
            setBackgroundColor(if (PrefUtils.get(host, SUBTITLE_BACKGROUND, false)) 0x99000000.toInt() else Color.TRANSPARENT)
        }
    }

    override fun startNextEpisode(info: StreamInfo, show: Show) {
        (activity as? TVVideoPlayerActivity)?.skipTo(info, show)
    }

    override fun launchSourceSwitch(
        selected: StreamInfo, previous: StreamInfo, show: Show?, position: Long, previousPosition: Long, profile: String, paused: Boolean,
    ): Boolean = activity?.let {
        SourceSwitch.launch(it, TVStreamLoadingActivity::class.java, selected, previous, show, position, previousPosition, profile, paused)
    } ?: false

    override fun updateSubtitleSize(size: Int) {
        val view = subtitleView ?: return
        if (size <= 0) view.setTextSize(TypedValue.COMPLEX_UNIT_PX,
            (getActiveVideoDisplayHeight().coerceAtLeast(1) * 0.05f))
        else view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
    }

    override fun onSubtitleEnabledStateChanged(enabled: Boolean) {
        super.onSubtitleEnabledStateChanged(enabled)
        subtitleEnabled = enabled
        subtitleView?.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
        EventBus.getDefault().post(ToggleSubtitleEvent(enabled))
    }

    override fun updatePlayPauseState() {
        val playing = isPlaybackActive()
        EventBus.getDefault().post(ToggleSubtitleEvent(subtitleEnabled))
        EventBus.getDefault().post(UpdatePlaybackStateEvent(playing))
        updateSessionState(playing, getCurrentTime())
    }

    private fun updateSessionState(playing: Boolean, position: Long) {
        val session = session ?: return
        val actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SEEK_TO
        session.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                position.coerceAtLeast(0), if (playing) 1f else 0f).build())
        lastUpdate = SystemClock.elapsedRealtime()
        lastPosition = position
        lastPlaying = playing
    }

    override fun onProgressChanged(currentTime: Long, duration: Long) {
        EventBus.getDefault().post(PlaybackProgressChangedEvent(currentTime, duration))
        publishBufferedProgress()
        if (session != null) {
            val now = SystemClock.elapsedRealtime()
            val playing = isPlaybackActive()
            val expected = lastPosition + if (playing) now - lastUpdate else 0
            if (lastUpdate < 0 || playing != lastPlaying || now - lastUpdate >= 5000 ||
                kotlin.math.abs(currentTime - expected) > 1500) updateSessionState(playing, currentTime)
            if (duration > 0 && !metadataApplied) setupMetadata()
        }
    }

    override fun onPlaybackEndReached() {
        EventBus.getDefault().post(UpdatePlaybackStateEvent(false))
        releaseSession()
    }

    override fun onStreamProgress(torrent: Torrent, streamStatus: StreamStatus) {
        super.onStreamProgress(torrent, streamStatus)
        publishBufferedProgress()
    }

    private fun publishBufferedProgress() {
        val buffered = getStreamerProgress()
        if (buffered != lastBuffered) {
            lastBuffered = buffered
            EventBus.getDefault().post(StreamProgressChangedEvent(buffered.toLong()))
        }
    }

    override fun onStreamError(torrent: Torrent?, error: Exception) {
        if (isAdded) showErrorDialog(getString(R.string.torrent_failed), error.message ?: getString(R.string.encountered_error))
    }

    fun onEventMainThread(event: StartPlaybackEvent) { play() }
    fun onEventMainThread(event: PausePlaybackEvent) { pause() }
    fun onEventMainThread(event: SeekBackwardEvent) = seekFromEvent(event.seek)
    fun onEventMainThread(event: SeekForwardEvent) = seekFromEvent(event.seek)
    fun onEventMainThread(event: ScaleVideoEvent) = scaleClick()
    fun onEventMainThread(event: ConfigureSubtitleEvent) = subsClick()

    private fun seekFromEvent(delta: Int) {
        if (isSeeking()) return
        setSeeking(true)
        try { seek(delta) } finally { setSeeking(false) }
    }

    @Suppress("DEPRECATION")
    private fun activateSession() {
        if (session != null) return
        val activity = activity ?: return
        val created = MediaSession(activity, "ButterMediaSession")
        created.setCallback(SessionCallback(activity))
        created.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        created.isActive = true
        session = created
        activity.setMediaController(MediaController(activity, created.sessionToken))
    }

    private fun releaseSession() {
        session?.apply { isActive = false; release() }
        session = null
    }

    private fun setupMetadata() {
        metadataApplied = true
        val session = session ?: return
        val info = mCallback?.getInfo() ?: return
        val media = info.getMedia() ?: return
        val title = if (info.isShow()) info.getShowTitle() else info.getTitle()
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, media.videoId)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, getDuration())
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
        if (info.isShow()) builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, info.getShowEpisodeTitle())
        val image = media.image
        if (!image.isNullOrEmpty()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, image)
            builder.putString(MediaMetadata.METADATA_KEY_ART_URI, image)
            session.setMetadata(builder.build())
            val target = object : Target {
                override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) {
                    builder.putBitmap(MediaMetadata.METADATA_KEY_ART, bitmap)
                    this@TVVideoPlayerFragment.session?.setMetadata(builder.build())
                    metadataTarget = null
                }
                override fun onBitmapFailed(error: Exception?, drawable: Drawable?) {
                    this@TVVideoPlayerFragment.session?.setMetadata(builder.build())
                    metadataTarget = null
                }
                override fun onPrepareLoad(drawable: Drawable?) = Unit
            }
            metadataTarget = target
            Picasso.get().load(image).into(target)
        } else session.setMetadata(builder.build())
    }

    fun isMediaSessionActive() = session?.isActive == true
    fun deactivateMediaSession() { session?.isActive = false }

    private inner class SessionCallback(context: Context) : MediaSession.Callback() {
        private val context = WeakReference(context)
        override fun onPlay() { EventBus.getDefault().post(StartPlaybackEvent()) }
        override fun onPause() { EventBus.getDefault().post(PausePlaybackEvent()) }
        override fun onSeekTo(position: Long) { seekTo(position) }
        override fun onFastForward() { EventBus.getDefault().post(SeekForwardEvent()) }
        override fun onRewind() { EventBus.getDefault().post(SeekBackwardEvent()) }

        @Suppress("DEPRECATION")
        override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) {
            val target = context.get() ?: return
            val media = extras?.getParcelable<Media>(TVMediaDetailActivity.EXTRA_ITEM) ?: return
            target.startActivity(TVMediaDetailActivity.buildIntent(target, media).setAction(media.videoId))
        }

        @Suppress("DEPRECATION")
        override fun onMediaButtonEvent(intent: Intent): Boolean {
            if (intent.action != Intent.ACTION_MEDIA_BUTTON) return super.onMediaButtonEvent(intent)
            val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
            val key = event.keyCode
            if (key !in setOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)) return super.onMediaButtonEvent(intent)
            if (event.action == KeyEvent.ACTION_UP) when (key) {
                KeyEvent.KEYCODE_MEDIA_PLAY -> onPlay()
                KeyEvent.KEYCODE_MEDIA_PAUSE -> onPause()
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> onFastForward()
                KeyEvent.KEYCODE_MEDIA_REWIND -> onRewind()
                else -> if (isPlaybackActive()) onPause() else onPlay()
            }
            return true
        }
    }
}
