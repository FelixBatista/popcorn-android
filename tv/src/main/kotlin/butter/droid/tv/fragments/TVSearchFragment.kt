// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.fragments

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.leanback.app.SearchFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.ObjectAdapter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.AndroidCatalogDiscovery
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.LibraryStore
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.presenters.MediaCardPresenter
import butter.droid.tv.utils.BackgroundUpdater
import org.popcorntime.shared.DiscoveryFilter
import javax.inject.Inject

/** Leanback search keeps only the latest request and preserves partial results. */
@Suppress("DEPRECATION")
class TVSearchFragment : SearchFragment(), SearchFragment.SearchResultProvider {
    @Inject lateinit var providerManager: ProviderManager
    private val handler = Handler(Looper.getMainLooper())
    private var rows: ArrayObjectAdapter? = null
    private var background: BackgroundUpdater? = null
    private var pending: Runnable? = null
    private var generation = 0
    private var query = ""
    private var filter = DiscoveryFilter()
    private var similar: Media? = null
    private var profileId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TVButterApplication.getAppContext().component.inject(this)
        filter = DiscoveryFilter(savedInstanceState?.getString("genre"), savedInstanceState?.getString("year"),
            savedInstanceState?.getString("certification"))
        @Suppress("DEPRECATION")
        similar = activity?.intent?.getParcelableExtra(TVSearchActivity.EXTRA_SIMILAR)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("genre", filter.genre)
        outState.putString("year", filter.year)
        outState.putString("certification", filter.certification)
        super.onSaveInstanceState(outState)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val host = activity ?: return
        background = BackgroundUpdater().also { it.initialise(host, R.color.black) }
        rows = ArrayObjectAdapter(ListRowPresenter().apply { setShadowEnabled(false) })
        setSearchResultProvider(this)
        setOnItemViewClickedListener(OnItemViewClickedListener { _, item, _, _ ->
            val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return@OnItemViewClickedListener
            val profile = profileId ?: return@OnItemViewClickedListener
            if (profile != LibraryStore.activeProfileId(host) || !LibraryStore.allows(host, media, profile)) {
                return@OnItemViewClickedListener
            }
            TVMediaDetailActivity.startActivity(host, media)
        })
        setOnItemViewSelectedListener(OnItemViewSelectedListener { _, item, _, _ ->
            val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return@OnItemViewSelectedListener
            val profile = profileId ?: return@OnItemViewSelectedListener
            if (profile != LibraryStore.activeProfileId(host) || !LibraryStore.allows(host, media, profile)) {
                return@OnItemViewSelectedListener
            }
            background?.updateBackgroundAsync(media.headerImage)
        })
        schedule(0)
    }

    override fun onResume() {
        super.onResume()
        val host = activity ?: return
        if (rows != null && profileId != LibraryStore.activeProfileId(host)) {
            background?.updateBackgroundAsync(null)
            schedule(0)
        }
    }

    override fun getResultsAdapter(): ObjectAdapter? = rows

    override fun onQueryTextChange(newQuery: String): Boolean {
        query = newQuery.trim()
        schedule(300)
        return true
    }

    override fun onQueryTextSubmit(query: String): Boolean {
        this.query = query.trim()
        schedule(0)
        return true
    }

    fun applyFilter(value: DiscoveryFilter) {
        filter = value
        schedule(0)
    }

    fun currentFilter() = filter

    private fun schedule(delay: Long) {
        val token = ++generation
        pending?.let(handler::removeCallbacks)
        rows?.clear()
        val target = rows ?: return
        val host = activity ?: return
        val profile = LibraryStore.activeProfileId(host)
        profileId = profile
        val task = Runnable {
            if (token != generation) return@Runnable
            val loadingItems = ArrayObjectAdapter(MediaCardPresenter(host)).apply { add(MediaCardPresenter.MediaCardItem(true)) }
            val loading = ListRow(HeaderItem(0, getString(R.string.search_results)), loadingItems)
            target.add(loading)
            AndroidCatalogDiscovery.query(host, providerManager, if (similar == null) query else "", filter, profile) { results, _ ->
                if (token != generation || rows !== target || !isAdded || profile != LibraryStore.activeProfileId(host)) return@query
                target.remove(loading)
                val displayed = similar?.let { AndroidCatalogDiscovery.similar(host, it, profile) } ?: results
                if (displayed.isNotEmpty()) {
                    val cards = ArrayObjectAdapter(MediaCardPresenter(host))
                    cards.addAll(0, MediaCardPresenter.convertMediaToOverview(displayed))
                    val title = when {
                        similar != null -> R.string.plan3_similar
                        query.isBlank() -> R.string.plan3_discover
                        else -> R.string.search_results
                    }
                    target.add(ListRow(HeaderItem(1, getString(title)), cards))
                }
            }
        }
        pending = task
        handler.postDelayed(task, delay)
    }

    override fun onDestroyView() {
        generation++
        pending?.let(handler::removeCallbacks)
        pending = null
        background?.destroy()
        background = null
        rows = null
        profileId = null
        super.onDestroyView()
    }
}
