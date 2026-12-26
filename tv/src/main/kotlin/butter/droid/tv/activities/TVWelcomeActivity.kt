// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity

class TVWelcomeActivity : TVBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_welcome)
    }

    companion object {
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, TVWelcomeActivity::class.java).apply {
                if (activity.intent.action == Intent.ACTION_VIEW) activity.intent.data?.let {
                    setData(it)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(this)
            }
    }
}
