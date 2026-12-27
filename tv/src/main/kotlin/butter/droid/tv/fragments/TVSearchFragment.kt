// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.fragments

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.app.SearchFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.DiffCallback
import androidx.leanback.widget.Presenter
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
import org.popcorntime.shared.SearchQuery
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
        query = savedInstanceState?.getString("query").orEmpty()
        filter = DiscoveryFilter(savedInstanceState?.getString("genre"), savedInstanceState?.getString("year"),
            savedInstanceState?.getString("certification"))
        @Suppress("DEPRECATION")
        similar = activity?.intent?.getParcelableExtra(TVSearchActivity.EXTRA_SIMILAR)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", query)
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
        val changed = SearchQuery.normalize(query) != SearchQuery.normalize(newQuery)
        query = newQuery
        if (changed) schedule(300)
        return true
    }

    override fun onQueryTextSubmit(query: String): Boolean {
        this.query = query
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
        val currentQuery = SearchQuery.normalize(query)
        val currentFilter = filter
        val selected = similar
        profileId = profile
        val task = Runnable {
            if (token != generation || !isAdded || rows !== target ||
                profile != LibraryStore.activeProfileId(host)) return@Runnable

            val groups = mutableMapOf<Int, ListRow>()
            var status: ListRow? = null
            fun showStatus(row: ListRow) {
                status?.let(target::remove)
                status = row
                target.add(row)
            }
            fun showMessage(message: Int) {
                val items = ArrayObjectAdapter(MessagePresenter()).apply { add(getString(message)) }
                showStatus(ListRow(HeaderItem(0, getString(R.string.search_results)), items))
            }
            fun render(results: List<Media>, finished: Boolean, failed: Boolean = false) {
                val displayed = if (selected == null) results else AndroidCatalogDiscovery.similar(host, selected, profile)
                val byType = displayed.groupBy { it.getProviderType() }
                for (type in groups.keys.toList()) {
                    if (type !in byType) groups.remove(type)?.let(target::remove)
                }
                if (byType.isNotEmpty()) {
                    status?.let(target::remove)
                    status = null
                    for ((type, media) in byType.toSortedMap()) {
                        val cards = MediaCardPresenter.convertMediaToOverview(media)
                        val existing = groups[type]
                        if (existing != null) {
                            (existing.adapter as ArrayObjectAdapter).setItems(cards, CARD_DIFF)
                        } else {
                            val label = when {
                                selected != null -> R.string.plan3_similar
                                type == ProviderManager.PROVIDER_TYPE_MOVIE -> R.string.movie_results
                                else -> R.string.show_results
                            }
                            val adapter = ArrayObjectAdapter(MediaCardPresenter(host)).apply { addAll(0, cards) }
                            val row = ListRow(HeaderItem(type.toLong() + 1, getString(label)), adapter)
                            groups[type] = row
                            val index = groups.keys.count { it < type }
                            target.add(index, row)
                        }
                    }
                } else if (finished) {
                    showMessage(if (failed) R.string.network_message else R.string.no_search_results)
                }
            }

            val local = when {
                selected != null -> AndroidCatalogDiscovery.similar(host, selected, profile)
                currentQuery.isBlank() && currentFilter == DiscoveryFilter() ->
                    AndroidCatalogDiscovery.recommendations(host, profile)
                else -> AndroidCatalogDiscovery.search(host, currentQuery, currentFilter, profile)
            }
            if (local.isEmpty()) {
                val loadingItems = ArrayObjectAdapter(MediaCardPresenter(host)).apply {
                    add(MediaCardPresenter.MediaCardItem(true))
                }
                showStatus(ListRow(HeaderItem(0, getString(R.string.search_results)), loadingItems))
            } else render(local, finished = false)

            fun current() = token == generation && rows === target && isAdded &&
                profile == LibraryStore.activeProfileId(host)
            AndroidCatalogDiscovery.query(host, providerManager, if (selected == null) currentQuery else "",
                currentFilter, profile, onPartial = { results ->
                    if (current()) render(results, finished = false)
                }) { results, failed ->
                if (current()) render(results, finished = true, failed = failed)
            }
        }
        pending = task
        handler.postDelayed(task, delay)
    }

    private class MessagePresenter : Presenter() {
        override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
            val label = TextView(parent.context).apply {
                val density = resources.displayMetrics.density
                setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), (12 * density).toInt())
                setTextColor(ContextCompat.getColor(context, R.color.cinema_secondary))
                textSize = 18f
            }
            return ViewHolder(label)
        }

        override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
            (viewHolder.view as TextView).text = item as String
        }

        override fun onUnbindViewHolder(viewHolder: ViewHolder) {
            (viewHolder.view as TextView).text = ""
        }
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

    companion object {
        private val CARD_DIFF = object : DiffCallback<MediaCardPresenter.MediaCardItem>() {
            override fun areItemsTheSame(a: MediaCardPresenter.MediaCardItem, b: MediaCardPresenter.MediaCardItem): Boolean {
                val first = a.media ?: return false
                val second = b.media ?: return false
                return AndroidCatalogDiscovery.key(first) == AndroidCatalogDiscovery.key(second)
            }

            override fun areContentsTheSame(a: MediaCardPresenter.MediaCardItem, b: MediaCardPresenter.MediaCardItem): Boolean {
                val first = a.media ?: return false
                val second = b.media ?: return false
                return first.title == second.title && first.year == second.year && first.genre == second.genre &&
                    first.headerImage == second.headerImage && first.fullImage == second.fullImage && first.image == second.image
            }
        }
    }
}
