// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.ActivityOptionsCompat
import androidx.leanback.app.VerticalGridFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.leanback.widget.VerticalGridPresenter
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.StringUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.presenters.MediaCardPresenter
import butter.droid.tv.utils.BackgroundUpdater
import butter.droid.tv.utils.TVStreamAccess
import javax.inject.Inject

/** Paginated catalog grid for remote-control navigation. */
@Suppress("DEPRECATION")
class TVMediaGridFragment : VerticalGridFragment(), OnItemViewClickedListener, OnItemViewSelectedListener {
    @Inject lateinit var providerManager: ProviderManager
    private var callback: Callback? = null
    private var grid: ArrayObjectAdapter? = null
    private var background: BackgroundUpdater? = null
    private var page = 1
    private var loading = false
    private var hasMore = true
    private var profileId: String? = null
    private var generation = 0
    private var emptyPages = 0
    private var continueItem: MediaCardPresenter.MediaCardItem? = null

    interface Callback { fun getFilters(): MediaProvider.Filters }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        callback = context as? Callback ?: error("Host must provide catalog filters")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val activity = checkNotNull(activity)
        title = StringUtils.capWords(activity.title.toString())
        background = BackgroundUpdater().also { it.initialise(activity, R.color.black) }
        gridPresenter = VerticalGridPresenter().apply { numberOfColumns = COLUMNS }
        grid = ArrayObjectAdapter(MediaCardPresenter(activity))
        adapter = grid
        setOnItemViewClickedListener(this)
        setOnItemViewSelectedListener(this)
        page = 1
        loading = false
        hasMore = true
        profileId = LibraryStore.activeProfileId(activity)
        load()
    }

    override fun onResume() {
        super.onResume()
        val host = activity ?: return
        val target = grid ?: return
        val active = LibraryStore.activeProfileId(host)
        if (profileId == active) return
        profileId = active
        ++generation
        page = 1
        loading = false
        hasMore = true
        emptyPages = 0
        continueItem = null
        target.clear()
        background?.updateBackgroundAsync(null)
        load()
    }

    private fun load() {
        val target = grid ?: return
        val root = view ?: return
        val filters = MediaProvider.Filters(callback?.getFilters() ?: return).apply { this.page = this@TVMediaGridFragment.page }
        if (loading || !hasMore || continueItem != null) return
        val provider = providerManager.currentMediaProvider ?: return
        val app = activity?.applicationContext ?: return
        val profile = profileId?.let { LibraryStore.profile(app, it) } ?: return
        if (profile.id != LibraryStore.activeProfileId(app)) return
        val token = generation
        loading = true
        provider.getList(null, filters, object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                val allowed = TVStreamAccess.catalog(app, items.orEmpty(), profile)
                val result = MediaCardPresenter.convertMediaToOverview(allowed)
                ThreadUtils.runOnUiThread {
                    if (view !== root || grid !== target || token != generation ||
                        profile.id != LibraryStore.activeProfileId(app)) return@runOnUiThread
                    loading = false
                    hasMore = !items.isNullOrEmpty()
                    if (hasMore) {
                        page++
                        if (result.isNotEmpty()) {
                            emptyPages = 0
                            target.addAll(target.size(), result)
                        } else {
                            // Avoid unbounded requests when the catalog has no ratings.
                            emptyPages++
                            if (emptyPages < MAX_AUTO_EMPTY_PAGES) load()
                            else {
                                val more = MediaCardPresenter.MediaCardItem(false, loadMore = true)
                                continueItem = more
                                target.add(more)
                            }
                        }
                    }
                }
            }

            override fun onFailure(e: Exception?) = ThreadUtils.runOnUiThread {
                if (view !== root || grid !== target || token != generation ||
                    profile.id != LibraryStore.activeProfileId(app)) return@runOnUiThread
                loading = false
                hasMore = false
                Toast.makeText(activity ?: return@runOnUiThread, R.string.encountered_error, Toast.LENGTH_SHORT).show()
            }
        })
    }

    override fun onItemClicked(itemViewHolder: Presenter.ViewHolder, item: Any?,
                               rowViewHolder: RowPresenter.ViewHolder, row: Row) {
        val host = activity ?: return
        val profile = profileId ?: return
        if (profile != LibraryStore.activeProfileId(host)) return
        if (item === continueItem && continueItem != null) {
            grid?.remove(item)
            continueItem = null
            emptyPages = 0
            load()
            return
        }
        val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return
        if (!LibraryStore.allows(host, media, profile)) return
        val card = itemViewHolder.view as? MediaCardPresenter.CustomImageCardView ?: return
        card.customSelectedSwatch?.let { media.color = it.rgb }
        val options = ActivityOptionsCompat.makeSceneTransitionAnimation(
            checkNotNull(activity), card.mainImageView, TVMediaDetailActivity.SHARED_ELEMENT_NAME
        ).toBundle()
        TVMediaDetailActivity.startActivity(checkNotNull(activity), options, media)
    }

    override fun onItemSelected(itemViewHolder: Presenter.ViewHolder?, item: Any?,
                                rowViewHolder: RowPresenter.ViewHolder?, row: Row?) {
        val host = activity ?: return
        val profile = profileId ?: return
        val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return
        if (profile != LibraryStore.activeProfileId(host) || !LibraryStore.allows(host, media, profile)) return
        background?.updateBackgroundAsync(media.headerImage)
        val target = grid ?: return
        val position = target.indexOf(item)
        if (position >= 0 && position >= target.size() - COLUMNS * 3 && !loading && hasMore) load()
    }

    override fun onDestroyView() {
        background?.destroy()
        background = null
        grid = null
        profileId = null
        ++generation
        emptyPages = 0
        continueItem = null
        loading = false
        super.onDestroyView()
    }

    override fun onDetach() {
        callback = null
        super.onDetach()
    }

    companion object {
        private const val COLUMNS = 6
        private const val MAX_AUTO_EMPTY_PAGES = 3
        @JvmStatic fun newInstance() = TVMediaGridFragment()
    }
}
