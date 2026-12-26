// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.core.app.ActivityCompat
import androidx.core.app.ActivityOptionsCompat
import androidx.core.util.Pair
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.fragments.BaseStreamLoadingFragment
import butter.droid.base.torrent.StreamInfo
import butter.droid.fragments.StreamLoadingFragment

class StreamLoadingActivity : ButterBaseActivity(), BaseStreamLoadingFragment.FragmentListener {
    private var info: StreamInfo? = null
    private var fragment: StreamLoadingFragment? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        window.setBackgroundDrawableResource(R.color.bg)
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_streamloading)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        info = intent.getParcelableExtra(EXTRA_INFO)
        if (info == null) {
            finish()
            return
        }
        VideoPlayerActivity.stopActivePlayerForReplacement()
        fragment = supportFragmentManager.findFragmentById(R.id.fragment) as? StreamLoadingFragment
    }

    override fun onTorrentServiceConnected() {
        super.onTorrentServiceConnected()
        fragment?.onTorrentServiceConnected()
    }

    override fun onTorrentServiceDisconnected() {
        fragment?.onTorrentServiceDisconnected()
        super.onTorrentServiceDisconnected()
    }

    override fun getStreamInformation(): StreamInfo? = info

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        fragment?.cancelStream()
        super.onBackPressed()
    }

    companion object {
        const val EXTRA_INFO = "mInfo"

        @JvmStatic fun startActivity(activity: Activity, info: StreamInfo): Intent =
            Intent(activity, StreamLoadingActivity::class.java).apply {
                putExtra(EXTRA_INFO, info)
                activity.startActivity(this)
            }

        @JvmStatic fun startActivity(activity: Activity, info: StreamInfo, vararg elements: Pair<View, String>): Intent =
            Intent(activity, StreamLoadingActivity::class.java).apply {
                putExtra(EXTRA_INFO, info)
                val options = ActivityOptionsCompat.makeSceneTransitionAnimation(activity, *elements)
                ActivityCompat.startActivity(activity, this, options.toBundle())
            }
    }
}
