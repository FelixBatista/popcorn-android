// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity

class TVSearchActivity : TVBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_search)
    }

    companion object {
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, TVSearchActivity::class.java).apply { activity.startActivity(this) }
    }
}
