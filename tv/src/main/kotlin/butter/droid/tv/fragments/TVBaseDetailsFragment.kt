// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.os.Bundle
import android.widget.Toast
import androidx.leanback.app.DetailsSupportFragment
import androidx.leanback.widget.Action
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.DetailsOverviewRow
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnActionClickedListener
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.library.LibraryActions
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.base.providers.media.models.Show
import butter.droid.tv.presenters.TVDetailRowPresenter
import timber.log.Timber

/** Shared TV details layout and lifecycle-safe catalog loading. */
@Suppress("DEPRECATION")
abstract class TVBaseDetailsFragment : DetailsSupportFragment(), OnActionClickedListener {
    protected lateinit var rows: ArrayObjectAdapter
        private set
    protected lateinit var mediaItem: Media
        private set
    private var generation = 0

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        mediaItem = requireNotNull(arguments?.getParcelable(EXTRA_ITEM))
        if (!LibraryStore.allows(requireContext(), mediaItem)) {
            activity?.finish()
            return
        }
        val selector = ClassPresenterSelector()
        val presenter = TVDetailRowPresenter(
            listener = this,
            isPrimary = { action ->
                (action is TVMovieDetailsFragment.WatchAction && action.id == 0L) ||
                    (mediaItem is Show && action.id == 1L)
            },
            onPosterReady = { activity?.startPostponedEnterTransition() },
        )
        selector.addClassPresenter(DetailsOverviewRow::class.java, presenter)
        selector.addClassPresenter(ListRow::class.java, ListRowPresenter().apply { setShadowEnabled(false) })
        rows = ArrayObjectAdapter(selector)
        adapter = rows
        rows.add(createOverview(mediaItem))
        val token = ++generation
        loadDetails(object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                val detail = items?.firstOrNull() ?: return
                ThreadUtils.runOnUiThread {
                    if (generation != token || !isAdded || view == null) return@runOnUiThread
                    if (!LibraryStore.allows(requireContext(), detail)) {
                        activity?.finish()
                        return@runOnUiThread
                    }
                    mediaItem = detail
                    rows.replace(0, createOverview(detail))
                    onDetailLoaded()
                    rows.notifyArrayItemRangeChanged(0, 1)
                }
            }

            override fun onFailure(e: Exception?) = ThreadUtils.runOnUiThread {
                if (generation == token && isAdded && activity != null) {
                    Timber.w(e, "Could not load TV details")
                    Toast.makeText(activity, R.string.no_video_found, Toast.LENGTH_LONG).show()
                }
            }
        })
    }

    private fun createOverview(media: Media): DetailsOverviewRow = DetailsOverviewRow(media)

    /** Actions are populated together before the overview row is rebound. */
    protected fun addAction(action: Action) {
        (rows.get(0) as? DetailsOverviewRow)?.addAction(action)
    }

    protected fun addLibraryActions() {
        addAction(Action(LIBRARY_ACTION, getString(R.string.plan3_library)))
    }

    protected fun handleLibraryAction(action: Action): Boolean {
        if (action.id != LIBRARY_ACTION) return false
        activity?.let { LibraryActions.show(it, StreamInfo(mediaItem, null, null, null)) }
        return true
    }

    protected abstract fun loadDetails(callback: MediaProvider.Callback)
    protected abstract fun onDetailLoaded()

    override fun onStart() {
        super.onStart()
        // The default Leanback alignment reserves 167dp for an absent backdrop.
        rowsSupportFragment?.verticalGridView?.let { grid ->
            grid.setItemAlignmentOffset(-(40 * resources.displayMetrics.density).toInt())
        }
    }

    override fun onDestroyView() {
        generation++
        super.onDestroyView()
    }

    companion object {
        private const val LIBRARY_ACTION = 0x7301L
        const val EXTRA_ITEM = "item"
        const val EXTRA_HERO_URL = "hero_url"
    }
}
