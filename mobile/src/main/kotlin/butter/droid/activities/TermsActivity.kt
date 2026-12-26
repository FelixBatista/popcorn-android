// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.widget.Toolbar
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.utils.PrefUtils
import butter.droid.utils.ToolbarUtils

class TermsActivity : ButterBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_terms)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        ToolbarUtils.updateToolbarHeight(this, toolbar)
    }

    @Suppress("UNUSED_PARAMETER")
    fun acceptClick(view: View) {
        PrefUtils.save(this, TERMS_ACCEPTED, true)
        val overview = Intent(this, MainActivity::class.java)
        intent.data?.let { overview.setAction(Intent.ACTION_VIEW).setData(it).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        startActivity(overview)
        finish()
    }

    @Suppress("UNUSED_PARAMETER")
    fun leaveClick(view: View) { finish() }

    companion object { const val TERMS_ACCEPTED = "terms_accepted" }
}
