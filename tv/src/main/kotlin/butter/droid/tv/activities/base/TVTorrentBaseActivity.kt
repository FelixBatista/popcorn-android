// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities.base

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import androidx.fragment.app.FragmentActivity
import butter.droid.base.ButterApplication
import butter.droid.base.activities.TorrentActivity
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener

/** Binds the torrent service only while a TV screen is visible. */
abstract class TVTorrentBaseActivity : FragmentActivity(), TorrentServerListener, TorrentActivity, ServiceConnection {
    @JvmField protected var mHandler: Handler? = null
    @JvmField protected var mService: TorrentService? = null
    private var serviceBound = false
    protected open val needsTorrentService: Boolean get() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        val language = PrefUtils.get(this, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        LocaleUtils.setCurrent(this, LocaleUtils.toLocale(language))
        super.onCreate(savedInstanceState)
    }

    protected open fun initializeLayout(layoutId: Int) {
        setContentView(layoutId)
        mHandler = Handler(mainLooper)
    }

    override fun onResume() {
        super.onResume()
        if (needsTorrentService && !serviceBound) {
            TorrentService.bindHere(this, this)
            serviceBound = true
        }
    }

    override fun onPause() {
        mService?.removeListener(this)
        if (serviceBound) {
            unbindService(this)
            serviceBound = false
        }
        mService = null
        super.onPause()
    }

    override fun setContentView(layoutResID: Int) {
        val language = PrefUtils.get(this, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        LocaleUtils.setCurrent(this, LocaleUtils.toLocale(language))
        super.setContentView(layoutResID)
    }

    protected fun getApp(): ButterApplication = application as ButterApplication
    override fun getTorrentService(): TorrentService? = mService

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        val current = (service as TorrentService.ServiceBinder).getService()
        mService = current
        current.addListener(this)
        current.setCurrentActivity(this)
        onTorrentServiceConnected()
    }

    override fun onServiceDisconnected(name: ComponentName) {
        mService?.removeListener(this)
        onTorrentServiceDisconnected()
        mService = null
        serviceBound = false
    }

    override fun onTorrentServiceConnected() = Unit
    override fun onTorrentServiceDisconnected() = Unit
    override fun onStreamPrepared(torrent: Torrent) = Unit
    override fun onStreamStarted(torrent: Torrent) = Unit
    override fun onStreamError(torrent: Torrent?, error: Exception) = Unit
    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onServerReady(url: String) = Unit
    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) = Unit
    override fun onStreamStopped() = Unit
}
