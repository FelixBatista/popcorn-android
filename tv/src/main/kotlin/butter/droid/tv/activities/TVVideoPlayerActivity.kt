// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import butter.droid.base.fragments.BaseVideoPlayerFragment
import butter.droid.base.pairing.PairingRuntime
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.PlaybackLocation
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.tv.fragments.TVPlaybackOverlayFragment
import butter.droid.tv.fragments.TVVideoPlayerFragment

/** Owns the TV player and its torrent while preserving playback on transient backgrounding. */
class TVVideoPlayerActivity : TVBaseActivity(), BaseVideoPlayerFragment.Callback {
    private var player: TVVideoPlayerFragment? = null
    private var overlay: TVPlaybackOverlayFragment? = null
    private var info: StreamInfo? = null
    private var resumePosition = 0L
    private var backPressed = false
    private var streamStopped = false

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_videoplayer)
        info = intent.getParcelableExtra(EXTRA_STREAM_INFO)
        val current = info
        val location = current?.getVideoLocation()
        if (current == null || location == null ||
            !LibraryStore.allows(this, current.getMedia())) {
            finish()
            return
        }
        current.setVideoLocation(PlaybackLocation.normalize(location))
        resumePosition = intent.getLongExtra(EXTRA_RESUME_POSITION, 0).coerceAtLeast(0)
        player = supportFragmentManager.findFragmentById(R.id.fragment) as? TVVideoPlayerFragment
        overlay = supportFragmentManager.findFragmentById(R.id.playback_overlay_fragment) as? TVPlaybackOverlayFragment
        player?.onMediaReady() ?: finish()
    }

    override fun onResume() {
        super.onResume()
        backPressed = false
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        backPressed = true
        super.onBackPressed()
    }

    override fun onPause() {
        if (isFinishing && !streamStopped) {
            mService?.stopStreaming()
            streamStopped = true
        }
        val current = player
        if (current != null) {
            if (backPressed) current.deactivateMediaSession()
            val active = current.isMediaSessionActive()
            overlay?.setKeepEventBusRegistration(active)
            if (!active) PrefUtils.save(this, BaseVideoPlayerFragment.RESUME_POSITION, 0)
        }
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onVisibleBehindCanceled() {
        player?.pause()
        super.onVisibleBehindCanceled()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun getInfo(): StreamInfo? = info
    @Suppress("DEPRECATION")
    override fun getShow(): Show? = intent.getParcelableExtra(EXTRA_SHOW_INFO)
    override fun getService(): TorrentService? = mService
    override fun getResumePosition(): Long = resumePosition
    override fun getStartPaused(): Boolean = intent.getBooleanExtra(PairingRuntime.HANDOFF_PAUSED, false)
    override fun hasExplicitStartPosition(): Boolean = intent.hasExtra(PairingRuntime.HANDOFF_PAUSED)

    override fun onTorrentServiceConnected() {
        super.onTorrentServiceConnected()
        player?.bindTorrentService(mService)
    }

    override fun onTorrentServiceDisconnected() {
        player?.bindTorrentService(null)
        super.onTorrentServiceDisconnected()
    }

    fun skipTo(info: StreamInfo, show: Show?) {
        mService?.stopStreaming()
        streamStopped = true
        player?.apply { pause(); onPlaybackEndReached() }
        finish()
        TVStreamLoadingActivity.startActivity(this, info, show)
    }

    companion object {
        const val EXTRA_STREAM_INFO = "stream_info"
        const val EXTRA_SHOW_INFO = "episode_info"
        private const val EXTRA_RESUME_POSITION = "resume_position"

        @JvmStatic fun startActivity(context: Context, info: StreamInfo): Intent = startActivity(context, info, 0)

        @JvmStatic fun startActivity(context: Context, info: StreamInfo, resumePosition: Long): Intent =
            launch(context, info, null, resumePosition)

        @JvmStatic fun startActivity(context: Context, info: StreamInfo, show: Show?): Intent =
            launch(context, info, show, 0)

        @JvmStatic @JvmOverloads fun launch(context: Context, info: StreamInfo, show: Show?, resumePosition: Long,
                                            paused: Boolean? = null): Intent =
            Intent(context, TVVideoPlayerActivity::class.java).apply {
                putExtra(EXTRA_STREAM_INFO, info)
                if (show != null) putExtra(EXTRA_SHOW_INFO, show.forPlayback())
                putExtra(EXTRA_RESUME_POSITION, resumePosition.coerceAtLeast(0))
                paused?.let { putExtra(PairingRuntime.HANDOFF_PAUSED, it) }
                context.startActivity(this)
            }
    }
}
