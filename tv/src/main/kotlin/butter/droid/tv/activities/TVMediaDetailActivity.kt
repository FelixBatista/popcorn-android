// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.utils.LibraryStore
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.base.TVBaseActivity
import butter.droid.tv.fragments.TVMovieDetailsFragment
import butter.droid.tv.fragments.TVShowDetailsFragment
import butter.droid.tv.utils.BackgroundUpdater

class TVMediaDetailActivity : TVBaseActivity() {
    private val background = BackgroundUpdater()
    private var currentMedia: Media? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_media_details)
        val media = intent.getParcelableExtra<Media>(EXTRA_ITEM) ?: return finish()
        if (!LibraryStore.allows(this, media)) return finish()
        currentMedia = media
        background.initialise(this, R.color.black)
        updateBackground(media.headerImage)
        postponeEnterTransition()
        if (savedInstanceState == null) {
            val fragment = if (media is Movie) TVMovieDetailsFragment.newInstance(media)
                else TVShowDetailsFragment.newInstance(media)
            supportFragmentManager.beginTransaction().replace(R.id.fragment, fragment).commit()
            supportFragmentManager.executePendingTransactions()
        }
        startPostponedEnterTransition()
    }

    override fun onResume() {
        super.onResume()
        if (!LibraryStore.allows(this, currentMedia)) finish()
    }

    override fun onDestroy() {
        background.destroy()
        super.onDestroy()
    }

    protected fun updateBackground(image: String?) { background.updateBackground(image) }

    companion object {
        const val EXTRA_ITEM = "item"
        const val SHARED_ELEMENT_NAME = "hero"

        @JvmStatic fun buildIntent(context: Context, item: Media): Intent =
            Intent(context, TVMediaDetailActivity::class.java).putExtra(EXTRA_ITEM, item)

        @JvmStatic fun startActivity(activity: Activity, item: Media): Intent = startActivity(activity, null, item)

        @JvmStatic fun startActivity(activity: Activity, options: Bundle?, item: Media): Intent =
            buildIntent(activity, item).apply { activity.startActivity(this, options) }
    }
}
