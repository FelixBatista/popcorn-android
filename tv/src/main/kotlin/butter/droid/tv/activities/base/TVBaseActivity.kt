// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities.base

import android.app.AlertDialog
import android.content.Intent
import androidx.core.content.FileProvider
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.utils.VersionUtils
import butter.droid.tv.activities.TVSearchActivity
import java.io.File
import javax.inject.Inject

abstract class TVBaseActivity : TVTorrentBaseActivity() {
    @Inject @JvmField var updateManager: ButterUpdateManager? = null

    override fun initializeLayout(layoutId: Int) {
        super.initializeLayout(layoutId)
        if (!VersionUtils.isUsingCorrectBuild()) {
            AlertDialog.Builder(this).setMessage(butter.droid.base.R.string.wrong_abi)
                .setCancelable(false).show()
            updateManager?.apply {
                setListener { updateFile ->
                    val uri = FileProvider.getUriForFile(this@TVBaseActivity, "$packageName.provider", File(updateFile))
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ButterUpdateManager.ANDROID_PACKAGE)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
                checkUpdatesManually()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onSearchRequested(): Boolean {
        TVSearchActivity.startActivity(this)
        return true
    }
}
