// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MenuItem
import androidx.activity.OnBackPressedCallback
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.fragments.BaseVideoPlayerFragment
import butter.droid.base.pairing.PairingRuntime
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.LibraryStore
import butter.droid.base.torrent.TorrentService
import butter.droid.fragments.VideoPlayerFragment
import org.videolan.libvlc.util.AndroidUtil
import java.lang.ref.WeakReference

/** Owns the system media session and the embedded player's torrent ownership. */
class VideoPlayerActivity : ButterBaseActivity(), BaseVideoPlayerFragment.Callback {
    private var fragment: VideoPlayerFragment? = null
    private var streamInfo: StreamInfo? = null
    private var resumePosition: Long? = 0
    private var restoredPaused: Boolean? = null
    private var torrentReleased = false
    private var mediaSession: MediaSession? = null
    private var lastState = -1
    private var lastPosition = -1L
    private var lastUpdate = 0L

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_videoplayer)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leavePlayer()
        })
        fragment = supportFragmentManager.findFragmentById(R.id.video_fragment) as? VideoPlayerFragment
        setShowCasting(true)
        resumePosition = intent.getLongExtra(BaseVideoPlayerFragment.RESUME_POSITION, 0)
        streamInfo = intent.getParcelableExtra(INFO)
        if (intent.action == Intent.ACTION_VIEW) {
            val data = intent.data ?: return finish()
            val location = when {
                data.toString().startsWith("vlc://") -> data.toString().substring(6)
                data.scheme == null -> AndroidUtil.PathToUri(data.path ?: return finish()).toString()
                else -> data.toString()
            }
            streamInfo = StreamInfo("").apply { setVideoLocation(location) }
            resumePosition = intent.extras?.getLong("position", -1) ?: resumePosition
        }
        val info = streamInfo ?: return finish()
        if (!LibraryStore.allows(this, info.getMedia())) return finish()
        if (savedInstanceState != null &&
            savedInstanceState.getString(STATE_PROFILE) == LibraryStore.activeProfileId(this) &&
            savedInstanceState.getString(STATE_MEDIA) == LibraryStore.key(info).storageId) {
            resumePosition = savedInstanceState.getLong(STATE_POSITION)
            restoredPaused = savedInstanceState.getBoolean(STATE_PAUSED)
        }
        val player = fragment ?: return finish()
        activePlayer = WeakReference(this)
        createMediaSession(info.getTitle() ?: getString(R.string.the_video))
        player.onMediaReady()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        @Suppress("DEPRECATION")
        if (intent.getParcelableExtra<StreamInfo>(INFO) == null) return
        releaseTorrentOwnership()
        setIntent(intent)
        recreate()
    }

    @Suppress("DEPRECATION")
    private fun createMediaSession(title: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || mediaSession != null) return
        mediaSession = MediaSession(this, "PopcornTVPlayer").apply {
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    // A repeated play command must not pause an already playing stream.
                    fragment?.play()
                }
                override fun onPause() { fragment?.pause() }
                override fun onSeekTo(position: Long) { fragment?.seekTo(position) }
                override fun onFastForward() { fragment?.seekForwardClick() }
                override fun onRewind() { fragment?.seekBackwardClick() }
            })
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
            isActive = true
        }
        updateMediaSession(false, 0, 0)
    }

    fun updateMediaSession(playing: Boolean, position: Long, duration: Long) {
        val session = mediaSession ?: return
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val safePosition = position.coerceAtLeast(0)
        val now = SystemClock.elapsedRealtime()
        if (state == lastState && now - lastUpdate < MEDIA_SESSION_UPDATE_INTERVAL_MS &&
            kotlin.math.abs(safePosition - lastPosition) < 1000) return
        lastState = state
        lastPosition = safePosition
        lastUpdate = now
        session.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(state, safePosition, if (playing) 1f else 0f, now).build())
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
            fragment?.setPlaybackInPictureInPicture(true)
            fragment?.setPictureInPictureMode(true)
        }
        if (mService?.checkStopped() == true) finish()
    }

    override fun onPause() {
        if (isFinishing) releaseTorrentOwnership()
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            fragment?.setPlaybackInPictureInPicture(inPictureInPictureMode)
            fragment?.setPictureInPictureMode(inPictureInPictureMode)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val info = streamInfo
        val continuation = fragment?.playbackContinuation()
        if (info != null && continuation != null) {
            outState.putString(STATE_PROFILE, LibraryStore.activeProfileId(this))
            outState.putString(STATE_MEDIA, LibraryStore.key(info).storageId)
            outState.putLong(STATE_POSITION, continuation.first)
            outState.putBoolean(STATE_PAUSED, !continuation.second)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (activePlayer.get() === this) activePlayer = WeakReference(null)
        mediaSession?.apply { isActive = false; release() }
        mediaSession = null
        if (!isChangingConfigurations) releaseTorrentOwnership()
        super.onDestroy()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            leavePlayer()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun leavePlayer() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    fun stopPlayback() {
        stopPlaybackForReplacement()
        leavePlayer()
    }

    private fun stopPlaybackForReplacement() {
        releaseTorrentOwnership()
        finish()
    }

    private fun releaseTorrentOwnership() {
        val service = mService ?: return
        val info = streamInfo ?: return
        if (torrentReleased) return
        torrentReleased = true
        if (service.isManagedPlayback(info.getTorrentUrl(), info.getTorrentFile()))
            service.releaseManagedPlayback(info.getTorrentUrl(), info.getTorrentFile())
        else service.stopStreaming()
    }

    override fun getResumePosition(): Long? = resumePosition
    override fun getStartPaused(): Boolean = intent.getBooleanExtra(PairingRuntime.HANDOFF_PAUSED, false)
    override fun getRestoredPlaybackPaused(): Boolean? = restoredPaused
    override fun hasExplicitStartPosition(): Boolean = restoredPaused != null || intent.hasExtra(PairingRuntime.HANDOFF_PAUSED)
    override fun getInfo(): StreamInfo? = streamInfo
    @Suppress("DEPRECATION")
    override fun getShow(): Show? = intent.getParcelableExtra(StreamLoadingActivity.EXTRA_SHOW)
    override fun getService(): TorrentService? = mService

    override fun onTorrentServiceDisconnected() {
        fragment?.bindTorrentService(null)
        super.onTorrentServiceDisconnected()
    }

    override fun onTorrentServiceConnected() {
        super.onTorrentServiceConnected()
        val service = mService ?: return
        if (service.checkStopped()) {
            finish()
            return
        }
        fragment?.bindTorrentService(service)
    }

    companion object {
        const val INFO = "stream_info"
        private const val STATE_PROFILE = "playback.profile"
        private const val STATE_MEDIA = "playback.media"
        private const val STATE_POSITION = "playback.position"
        private const val STATE_PAUSED = "playback.paused"
        private const val MEDIA_SESSION_UPDATE_INTERVAL_MS = 1000L
        private var activePlayer = WeakReference<VideoPlayerActivity>(null)

        @JvmStatic @JvmOverloads fun startEpisode(context: Context, info: StreamInfo, show: Show?, resumePosition: Long,
                                                  paused: Boolean? = null): Intent =
            Intent(context, VideoPlayerActivity::class.java).apply {
                putExtra(INFO, info)
                putExtra(BaseVideoPlayerFragment.RESUME_POSITION, resumePosition)
                paused?.let { putExtra(PairingRuntime.HANDOFF_PAUSED, it) }
                putExtra(StreamLoadingActivity.EXTRA_SHOW, show?.forPlayback())
                context.startActivity(this)
            }

        @JvmStatic @JvmOverloads fun startActivity(context: Context, info: StreamInfo, resumePosition: Long = 0): Intent =
            Intent(context, VideoPlayerActivity::class.java).apply {
                putExtra(INFO, info)
                putExtra(BaseVideoPlayerFragment.RESUME_POSITION, resumePosition)
                context.startActivity(this)
            }

        @JvmStatic fun hasActivePlayer(): Boolean = activePlayer.get()?.let { !it.isFinishing && it.fragment != null } == true

        @JvmStatic fun returnToActivePlayer(context: Context): Boolean {
            if (!hasActivePlayer()) return false
            context.startActivity(Intent(context, VideoPlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            return true
        }

        @JvmStatic fun stopActivePlayerForReplacement() {
            activePlayer.get()?.takeUnless { it.isFinishing }?.stopPlaybackForReplacement()
        }
    }
}
