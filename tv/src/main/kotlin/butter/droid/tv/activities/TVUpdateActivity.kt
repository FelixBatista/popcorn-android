// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity

class TVUpdateActivity : TVBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_update)
    }

    companion object {
        @JvmStatic fun startActivity(context: Context): Intent =
            Intent(context, TVUpdateActivity::class.java).apply { context.startActivity(this) }
    }
}
