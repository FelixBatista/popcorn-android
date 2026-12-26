// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities.base

import android.app.AlertDialog
import android.content.Intent
import android.view.Menu
import android.view.MenuItem
import androidx.core.app.NavUtils
import androidx.core.app.TaskStackBuilder
import androidx.core.content.FileProvider
import butter.droid.BuildConfig
import butter.droid.R
import butter.droid.base.ButterApplication
import butter.droid.base.beaming.BeamManager
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.VersionUtils
import butter.droid.base.vpn.VPNManager
import butter.droid.fragments.dialog.BeamDeviceSelectorDialogFragment
import java.io.File
import javax.inject.Inject

open class ButterBaseActivity : TorrentBaseActivity(), BeamManager.BeamListener, VPNManager.Listener {
    @set:Inject lateinit var updateManager: ButterUpdateManager
    @JvmField protected var mShowCasting = false
    @JvmField protected var mVPNManager: VPNManager? = null

    override fun initializeLayout(layoutId: Int) {
        super.initializeLayout(layoutId)
        if (!VersionUtils.isUsingCorrectBuild()) {
            AlertDialog.Builder(this).setMessage(butter.droid.base.R.string.wrong_abi)
                .setCancelable(false).show()
            updateManager.setListener { file ->
                val uri = FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".provider", File(file))
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ButterUpdateManager.ANDROID_PACKAGE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            updateManager.checkUpdatesManually()
        }
    }

    override fun onResume() {
        val language = PrefUtils.get(this, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        LocaleUtils.setCurrent(this, LocaleUtils.toLocale(language))
        super.onResume()
        BeamManager.getInstance(this).addListener(this)
    }

    override fun onPause() {
        BeamManager.getInstance(this).removeListener(this)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (mVPNManager?.isPermissionPending != true) {
            mVPNManager?.stop()
            mVPNManager = null
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        mVPNManager?.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        mVPNManager?.stop()
        mVPNManager = null
        super.onDestroy()
    }

    protected fun onHomePressed() {
        val parent = NavUtils.getParentActivityIntent(this)
        if (parent != null && NavUtils.shouldUpRecreateTask(this, parent))
            TaskStackBuilder.create(this).addNextIntentWithParentStack(parent).startActivities()
        else finish()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        menuInflater.inflate(R.menu.activity_base, menu)
        val beam = BeamManager.getInstance(this)
        menu.findItem(R.id.action_casting)?.apply {
            isVisible = mShowCasting && beam.hasCastDevices()
            setIcon(if (beam.isConnected) R.drawable.ic_av_beam_connected else R.drawable.ic_av_beam_disconnected)
        }
        return true
    }

    @Suppress("DEPRECATION")
    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { onHomePressed(); true }
        R.id.action_casting -> { BeamDeviceSelectorDialogFragment.show(supportFragmentManager); true }
        else -> super.onOptionsItemSelected(item)
    }

    override fun updateBeamIcon() { supportInvalidateOptionsMenu() }
    fun setShowCasting(value: Boolean) { mShowCasting = value }
    override fun onVPNServiceReady() = Unit
    override fun onVPNStatusUpdate(state: VPNManager.State?, message: String?) = Unit
}
