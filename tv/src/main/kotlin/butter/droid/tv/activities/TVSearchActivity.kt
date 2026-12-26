// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import butter.droid.base.providers.media.DiscoveryFiltersDialog
import butter.droid.base.providers.media.models.Media
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.tv.fragments.TVSearchFragment

class TVSearchActivity : TVBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_search)
        @Suppress("DEPRECATION")
        val fragment = fragmentManager.findFragmentById(R.id.search_fragment) as? TVSearchFragment
        findViewById<Button>(R.id.search_filters).apply {
            visibility = if (intent.hasExtra(EXTRA_SIMILAR)) View.GONE else View.VISIBLE
            setOnClickListener {
                DiscoveryFiltersDialog.show(this@TVSearchActivity, fragment?.currentFilter()
                    ?: org.popcorntime.shared.DiscoveryFilter()) { fragment?.applyFilter(it) }
            }
        }
    }

    companion object {
        const val EXTRA_SIMILAR = "similar"
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, TVSearchActivity::class.java).apply { activity.startActivity(this) }
        @JvmStatic fun startSimilar(activity: Activity, media: Media) {
            activity.startActivity(Intent(activity, TVSearchActivity::class.java).putExtra(EXTRA_SIMILAR, media))
        }
    }
}
