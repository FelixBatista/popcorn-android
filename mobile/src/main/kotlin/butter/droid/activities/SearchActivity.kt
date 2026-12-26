// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.providers.media.MediaProvider
import butter.droid.fragments.MediaListFragment
import butter.droid.utils.ToolbarUtils

/** Hosts catalog search and restores its fragment after configuration changes. */
class SearchActivity : ButterBaseActivity() {
    private var fragment: MediaListFragment? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_search)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        val search = findViewById<SearchView>(R.id.searchview)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setShowCasting(true)
        ToolbarUtils.updateToolbarHeight(this, toolbar)
        if (savedInstanceState == null) {
            fragment = MediaListFragment.newInstance(MediaListFragment.Mode.SEARCH,
                MediaProvider.Filters.Sort.POPULARITY, MediaProvider.Filters.Order.DESC)
            supportFragmentManager.beginTransaction().replace(R.id.fragment, checkNotNull(fragment)).commit()
        } else fragment = supportFragmentManager.findFragmentById(R.id.fragment) as? MediaListFragment

        search.onActionViewExpanded()
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                val current = fragment ?: return false
                current.triggerSearch(query.orEmpty())
                return true
            }
            override fun onQueryTextChange(query: String?): Boolean {
                if (query.isNullOrEmpty()) onQueryTextSubmit(query)
                return false
            }
        })
    }

    @Suppress("DEPRECATION")
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onHomePressed()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_PROVIDER = "extra_provider"
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, SearchActivity::class.java).apply { activity.startActivity(this) }
    }
}
