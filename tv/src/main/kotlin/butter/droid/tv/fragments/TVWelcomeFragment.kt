// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.content.Intent
import android.os.Bundle
import androidx.leanback.app.GuidedStepFragment
import androidx.leanback.widget.GuidanceStylist
import androidx.leanback.widget.GuidedAction
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.R
import butter.droid.tv.activities.TVLaunchActivity
import butter.droid.tv.activities.TVMainActivity

@Suppress("DEPRECATION")
class TVWelcomeFragment : GuidedStepFragment() {
    override fun onCreateGuidance(savedInstanceState: Bundle?) = GuidanceStylist.Guidance(
        getString(R.string.terms_and_conditions), getString(R.string.terms), getString(R.string.app_name), null)

    override fun onCreateGuidanceStylist(): GuidanceStylist = TermsGuidanceStylist()

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        actions.add(GuidedAction.Builder().id(R.id.action_accept.toLong()).hasNext(true).title(getString(R.string.accept)).build())
        actions.add(GuidedAction.Builder().id(R.id.action_decline.toLong()).hasNext(true).title(getString(R.string.leave)).build())
        super.onCreateActions(actions, savedInstanceState)
    }

    override fun onGuidedActionClicked(action: GuidedAction) {
        val host = activity ?: return
        when (action.id.toInt()) {
            R.id.action_accept -> {
                PrefUtils.save(host, Prefs.FIRST_RUN, false)
                val data = host.intent.data
                if (data != null) startActivity(Intent(host, TVLaunchActivity::class.java)
                    .setAction(Intent.ACTION_VIEW).setData(data).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                else TVMainActivity.startActivity(host)
                host.finish()
            }
            R.id.action_decline -> host.finish()
            else -> super.onGuidedActionClicked(action)
        }
    }

    class TermsGuidanceStylist : GuidanceStylist() {
        override fun onProvideLayoutId() = R.layout.guidance_type1
    }
}
