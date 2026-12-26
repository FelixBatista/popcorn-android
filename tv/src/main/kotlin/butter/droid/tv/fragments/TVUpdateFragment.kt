// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.content.Intent
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.leanback.app.GuidedStepFragment
import androidx.leanback.widget.GuidanceStylist
import androidx.leanback.widget.GuidedAction
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.R
import java.io.File

@Suppress("DEPRECATION")
class TVUpdateFragment : GuidedStepFragment() {
    override fun onCreateGuidance(savedInstanceState: Bundle?) = GuidanceStylist.Guidance(
        getString(R.string.update_available), getString(R.string.new_update), getString(R.string.app_name), null)

    override fun onCreateGuidanceStylist(): GuidanceStylist = TVWelcomeFragment.TermsGuidanceStylist()

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        actions.add(GuidedAction.Builder().id(R.id.action_update_now.toLong()).hasNext(true).title(getString(R.string.now)).build())
        actions.add(GuidedAction.Builder().id(R.id.action_update_later.toLong()).hasNext(true).title(getString(R.string.later)).build())
        super.onCreateActions(actions, savedInstanceState)
    }

    override fun onGuidedActionClicked(action: GuidedAction) {
        val host = activity ?: return
        when (action.id.toInt()) {
            R.id.action_update_now -> {
                val file = File(PrefUtils.get(host, ButterUpdateManager.UPDATE_FILE, ""))
                if (file.isFile) {
                    val uri = FileProvider.getUriForFile(host, host.packageName + ".provider", file)
                    host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ButterUpdateManager.ANDROID_PACKAGE)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
                host.finish()
            }
            R.id.action_update_later -> host.finish()
            else -> super.onGuidedActionClicked(action)
        }
    }
}
