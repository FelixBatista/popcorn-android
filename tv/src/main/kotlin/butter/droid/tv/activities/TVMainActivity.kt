// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.base.utils.reportUsableFrame

class TVMainActivity : TVBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_main)
        reportUsableFrame()
    }

    override fun onResume() {
        super.onResume()
        updateManager?.apply {
            setListener { TVUpdateActivity.startActivity(this@TVMainActivity) }
            checkUpdates(false)
        }
    }

    companion object {
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, TVMainActivity::class.java).apply { activity.startActivity(this) }
    }
}
