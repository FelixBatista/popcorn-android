// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.core.app.ActivityCompat
import androidx.core.app.ActivityOptionsCompat
import androidx.core.util.Pair
import butter.droid.base.fragments.BaseStreamLoadingFragment
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.SourceSwitch
import butter.droid.base.torrent.StreamInfo
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.tv.fragments.TVStreamLoadingFragment

class TVStreamLoadingActivity : TVBaseActivity(), BaseStreamLoadingFragment.FragmentListener {
    private var info: StreamInfo? = null
    private var fragment: TVStreamLoadingFragment? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_streamloading)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!SourceSwitch.valid(this, intent)) { finish(); return }
        info = SourceSwitch.info(intent) ?: intent.getParcelableExtra(EXTRA_STREAM_INFO)
        if (info == null) {
            finish()
            return
        }
        fragment = supportFragmentManager.findFragmentById(R.id.fragment) as? TVStreamLoadingFragment
    }

    override fun getStreamInformation(): StreamInfo? = info

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (fragment?.restorePreviousSource() == true) return
        fragment?.cancelStream()
        super.onBackPressed()
    }

    override fun onTorrentServiceDisconnected() {
        fragment?.onTorrentServiceDisconnected()
        super.onTorrentServiceDisconnected()
    }

    override fun onTorrentServiceConnected() {
        super.onTorrentServiceConnected()
        fragment?.onTorrentServiceConnected()
    }

    companion object {
        const val EXTRA_STREAM_INFO = "stream_info"
        const val EXTRA_SHOW_INFO = "show_info"

        @JvmStatic fun startActivity(activity: Activity, info: StreamInfo): Intent =
            Intent(activity, TVStreamLoadingActivity::class.java).apply {
                putExtra(EXTRA_STREAM_INFO, info)
                activity.startActivity(this)
            }

        @JvmStatic fun startActivity(activity: Activity, info: StreamInfo, show: Show?): Intent =
            Intent(activity, TVStreamLoadingActivity::class.java).apply {
                putExtra(EXTRA_STREAM_INFO, info)
                putExtra(EXTRA_SHOW_INFO, show?.forPlayback())
                activity.startActivity(this)
            }

        @JvmStatic fun startActivity(activity: Activity, info: StreamInfo, vararg elements: Pair<View, String>): Intent =
            Intent(activity, TVStreamLoadingActivity::class.java).apply {
                putExtra(EXTRA_STREAM_INFO, info)
                val options = ActivityOptionsCompat.makeSceneTransitionAnimation(activity, *elements)
                ActivityCompat.startActivity(activity, this, options.toBundle())
            }
    }
}
