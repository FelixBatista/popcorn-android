// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import butter.droid.base.providers.media.MediaProvider
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.tv.fragments.TVMediaGridFragment

class TVMediaGridActivity : TVBaseActivity(), TVMediaGridFragment.Callback {
    private val filters = MediaProvider.Filters()

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_movie_media_grid)
        val extras = intent.extras ?: return finish()
        filters.sort = extras.getSerializable(EXTRA_SORT) as? MediaProvider.Filters.Sort ?: filters.sort
        filters.order = extras.getSerializable(EXTRA_ORDER) as? MediaProvider.Filters.Order ?: filters.order
        filters.genre = extras.getString(EXTRA_GENRE)
        title = extras.getString(EXTRA_TITLE)
        if (savedInstanceState == null) {
            fragmentManager.beginTransaction().replace(R.id.fragment, TVMediaGridFragment.newInstance()).commit()
        }
    }

    override fun getFilters(): MediaProvider.Filters = filters

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_SORT = "extra_sort"
        const val EXTRA_ORDER = "extra_order"
        const val EXTRA_GENRE = "extra_genre"

        @JvmStatic fun startActivity(activity: Activity, title: String, sort: MediaProvider.Filters.Sort,
                                     order: MediaProvider.Filters.Order, genre: String?): Intent =
            Intent(activity, TVMediaGridActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_GENRE, genre)
                putExtra(EXTRA_ORDER, order)
                putExtra(EXTRA_SORT, sort)
                activity.startActivity(this)
            }
    }
}
