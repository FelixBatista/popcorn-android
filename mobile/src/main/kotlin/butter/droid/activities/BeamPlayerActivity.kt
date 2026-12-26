// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import androidx.activity.OnBackPressedCallback
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.beaming.BeamManager
import butter.droid.base.fragments.BaseVideoPlayerFragment
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.LibraryStore
import butter.droid.fragments.BeamPlayerFragment
import butter.droid.fragments.dialog.OptionDialogFragment

/** Hosts remote playback while the torrent service supplies the stream. */
class BeamPlayerActivity : ButterBaseActivity(), BaseVideoPlayerFragment.Callback {
    private var fragment: BeamPlayerFragment? = null
    private var info: StreamInfo? = null
    private var position = 0L
    private var profileId: String? = null
    private val beam get() = BeamManager.getInstance(this)

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        info = intent.getParcelableExtra(INFO)
        profileId = LibraryStore.activeProfileId(this)
        if (info == null || !LibraryStore.allows(this, info?.getMedia())) { finish(); return }
        position = intent.getLongExtra(RESUME_POSITION, 0).coerceAtLeast(0)
        initializeLayout(R.layout.activity_beamplayer)
        fragment = supportFragmentManager.findFragmentById(R.id.beam_fragment) as? BeamPlayerFragment
        setShowCasting(true)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = showExitDialog()
        })
    }

    override fun onResume() {
        super.onResume()
        if (profileId != LibraryStore.activeProfileId(this) || !LibraryStore.allows(this, info?.getMedia())) {
            beam.stopVideo()
            finish()
            return
        }
        if (mService?.checkStopped() == true) finish()
    }

    override fun onStop() {
        fragment?.let { mService?.removeListener(it) }
        super.onStop()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { showExitDialog(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun showExitDialog() {
        val title = info?.getTitle() ?: getString(R.string.the_video)
        OptionDialogFragment.show(supportFragmentManager, getString(R.string.leave_videoplayer_title),
            getString(R.string.leave_videoplayer_message, title), getString(android.R.string.yes),
            getString(android.R.string.no), object : OptionDialogFragment.Listener {
                override fun onSelectionPositive() {
                    beam.stopVideo()
                    mService?.stopStreaming()
                    finish()
                }
                override fun onSelectionNegative() = Unit
            })
    }

    override fun getInfo(): StreamInfo? = info
    override fun getService(): TorrentService? = mService
    override fun getResumePosition(): Long = position

    override fun onTorrentServiceConnected() {
        super.onTorrentServiceConnected()
        val service = mService ?: return
        if (service.checkStopped()) { finish(); return }
        fragment?.let(service::addListener)
    }

    companion object {
        const val INFO = "stream_info"
        const val RESUME_POSITION = "resume_position"

        @JvmStatic @JvmOverloads fun startActivity(context: Context, info: StreamInfo, resumePosition: Long = 0): Intent =
            Intent(context, BeamPlayerActivity::class.java).apply {
                putExtra(INFO, info)
                putExtra(RESUME_POSITION, resumePosition)
                context.startActivity(this)
            }
    }
}
