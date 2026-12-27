// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.widget.Toast
import androidx.leanback.app.DetailsSupportFragment
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import androidx.leanback.widget.Action
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.DetailsOverviewLogoPresenter
import androidx.leanback.widget.DetailsOverviewRow
import androidx.leanback.widget.FullWidthDetailsOverviewRowPresenter
import androidx.leanback.widget.FullWidthDetailsOverviewSharedElementHelper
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
import butter.droid.tv.activities.TVMediaDetailActivity
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target
import timber.log.Timber

/** Shared TV details layout and lifecycle-safe catalog loading. */
@Suppress("DEPRECATION")
abstract class TVBaseDetailsFragment : DetailsSupportFragment(), OnActionClickedListener {
    protected lateinit var rows: ArrayObjectAdapter
        private set
    protected lateinit var mediaItem: Media
        private set
    private var heroTarget: Target? = null
    private var generation = 0

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        mediaItem = requireNotNull(arguments?.getParcelable(EXTRA_ITEM))
        if (!LibraryStore.allows(requireContext(), mediaItem)) {
            activity?.finish()
            return
        }
        val selector = ClassPresenterSelector()
        val presenter = FullWidthDetailsOverviewRowPresenter(detailPresenter(), DetailsOverviewLogoPresenter()).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.cinema_surface))
            setActionsBackgroundColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.cinema_background))
            setOnActionClickedListener(this@TVBaseDetailsFragment)
            val helper = FullWidthDetailsOverviewSharedElementHelper()
            helper.setSharedElementEnterTransition(activity, TVMediaDetailActivity.SHARED_ELEMENT_NAME)
            setListener(helper)
            setParticipatingEntranceTransition(false)
        }
        selector.addClassPresenter(DetailsOverviewRow::class.java, presenter)
        selector.addClassPresenter(ListRow::class.java, ListRowPresenter())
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
                    rows.clear()
                    rows.add(createOverview(detail))
                    onDetailLoaded()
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

    private fun createOverview(media: Media): DetailsOverviewRow {
        heroTarget?.let { Picasso.get().cancelRequest(it) }
        val row = DetailsOverviewRow(media)
        val url = media.image?.takeIf { it.isNotBlank() } ?: return row
        val target = object : Target {
            override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) {
                val host = activity ?: return
                if (heroTarget !== this || !isAdded) return
                row.setImageBitmap(host, bitmap)
                rows.notifyArrayItemRangeChanged(0, 1)
            }
            override fun onBitmapFailed(error: Exception, drawable: Drawable?) {
                if (heroTarget === this) activity?.startPostponedEnterTransition()
            }
            override fun onPrepareLoad(drawable: Drawable?) = Unit
        }
        heroTarget = target
        val size = butter.droid.base.utils.ArtworkSize.hero(requireContext())
        Picasso.get().load(url).resize(size.width, size.height).centerCrop().into(target)
        return row
    }

    protected fun addAction(action: Action) {
        (rows.get(0) as? DetailsOverviewRow)?.addAction(action)
        rows.notifyArrayItemRangeChanged(0, 1)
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
    protected abstract fun detailPresenter(): AbstractDetailsDescriptionPresenter
    protected abstract fun onDetailLoaded()

    override fun onDestroyView() {
        generation++
        heroTarget?.let { Picasso.get().cancelRequest(it) }
        heroTarget = null
        super.onDestroyView()
    }

    companion object {
        private const val LIBRARY_ACTION = 0x7301L
        const val EXTRA_ITEM = "item"
        const val EXTRA_HERO_URL = "hero_url"
    }
}
