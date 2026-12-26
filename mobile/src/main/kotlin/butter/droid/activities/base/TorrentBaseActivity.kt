// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities.base

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import butter.droid.base.ButterApplication
import butter.droid.base.activities.TorrentActivity
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import com.github.se_bastiaan.torrentstream.StreamStatus
import com.github.se_bastiaan.torrentstream.Torrent
import com.github.se_bastiaan.torrentstreamserver.TorrentServerListener

/** Binds the torrent service for the lifetime of a visible activity. */
abstract class TorrentBaseActivity : AppCompatActivity(), TorrentServerListener, TorrentActivity {
    @JvmField protected var mHandler = Handler(Looper.getMainLooper())
    @JvmField protected var mService: TorrentService? = null
    private var serviceBound = false
    protected open val needsTorrentService: Boolean get() = true
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val current = (binder as TorrentService.ServiceBinder).getService()
            mService = current
            current.addListener(this@TorrentBaseActivity)
            current.setCurrentActivity(this@TorrentBaseActivity)
            onTorrentServiceConnected()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            mService?.removeListener(this@TorrentBaseActivity)
            onTorrentServiceDisconnected()
            mService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val language = PrefUtils.get(this, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        LocaleUtils.setCurrent(this, LocaleUtils.toLocale(language))
        super.onCreate(savedInstanceState)
    }

    protected open fun initializeLayout(layoutId: Int) {
        setContentView(layoutId)
    }

    override fun onStart() {
        super.onStart()
        if (needsTorrentService && !serviceBound) {
            TorrentService.bindHere(this, connection)
            serviceBound = true
        }
    }

    override fun onResume() {
        super.onResume()
        mService?.addListener(this)
    }

    override fun onPause() {
        mService?.removeListener(this)
        super.onPause()
    }

    override fun onStop() {
        if (serviceBound) {
            unbindService(connection)
            serviceBound = false
        }
        mService = null
        super.onStop()
    }

    override fun setContentView(layoutResID: Int) {
        val language = PrefUtils.get(this, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        LocaleUtils.setCurrent(this, LocaleUtils.toLocale(language))
        super.setContentView(layoutResID)
    }

    protected fun getApp() = application as ButterApplication
    override fun getTorrentService(): TorrentService? = mService
    override fun onTorrentServiceConnected() = Unit
    override fun onTorrentServiceDisconnected() = Unit
    override fun onStreamPrepared(torrent: Torrent) = Unit
    override fun onStreamStarted(torrent: Torrent) = Unit
    override fun onStreamReady(torrent: Torrent) = Unit
    override fun onStreamError(torrent: Torrent?, error: Exception) = Unit
    override fun onStreamProgress(torrent: Torrent, status: StreamStatus) = Unit
    override fun onStreamStopped() = Unit
    override fun onServerReady(url: String) = Unit
}
