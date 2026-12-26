// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.leanback.app.GuidedStepFragment
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.tv.fragments.TVPreferencesFragment

@Suppress("DEPRECATION")
class TVPreferencesActivity : TVBaseActivity() {
    override val needsTorrentService: Boolean get() = false
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) GuidedStepFragment.add(fragmentManager, TVPreferencesFragment())
    }

    override fun onBackPressed() {
        if (fragmentManager.backStackEntryCount > 0) fragmentManager.popBackStack()
        else super.onBackPressed()
    }

    companion object {
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, TVPreferencesActivity::class.java).apply { activity.startActivity(this) }
    }
}
