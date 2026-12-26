// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.widget.Toolbar
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.fragments.AboutFragment
import butter.droid.utils.ToolbarUtils

class AboutActivity : ButterBaseActivity(), AboutFragment.OnFragmentInteractionListener {
    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_about)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        ToolbarUtils.updateToolbarHeight(this, toolbar)
    }

    companion object {
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, AboutActivity::class.java).apply { activity.startActivity(this) }
    }
}
