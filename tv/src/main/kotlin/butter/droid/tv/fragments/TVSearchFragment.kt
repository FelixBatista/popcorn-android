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
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.presenters.MediaCardPresenter
import butter.droid.tv.utils.BackgroundUpdater
import javax.inject.Inject

/** Debounced catalog search that discards responses for older queries. */
@Suppress("DEPRECATION")
class TVSearchFragment : SearchFragment(), SearchFragment.SearchResultProvider {
    @Inject lateinit var providerManager: ProviderManager
    private val handler = Handler(Looper.getMainLooper())
    private var rows: ArrayObjectAdapter? = null
    private var background: BackgroundUpdater? = null
    private var pending: Runnable? = null
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TVButterApplication.getAppContext().component.inject(this)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val host = activity ?: return
        background = BackgroundUpdater().also { it.initialise(host, R.color.black) }
        rows = ArrayObjectAdapter(ListRowPresenter().apply { setShadowEnabled(false) })
        setSearchResultProvider(this)
        setOnItemViewClickedListener(OnItemViewClickedListener { _, item, _, _ ->
            val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return@OnItemViewClickedListener
            activity?.let { TVMediaDetailActivity.startActivity(it, media) }
        })
        setOnItemViewSelectedListener(OnItemViewSelectedListener { _, item, _, _ ->
            val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return@OnItemViewSelectedListener
            background?.updateBackgroundAsync(media.headerImage)
        })
    }

    override fun getResultsAdapter(): ObjectAdapter? = rows

    override fun onQueryTextChange(newQuery: String): Boolean {
        schedule(newQuery, if (newQuery.trim().length >= 4) DELAY else null)
        return true
    }

    override fun onQueryTextSubmit(query: String): Boolean {
        schedule(query, if (query.isBlank()) null else 0)
        return true
    }

    private fun schedule(query: String, delay: Long?) {
        generation++
        val token = generation
        pending?.let(handler::removeCallbacks)
        pending = null
        rows?.clear()
        if (delay == null || rows == null) return
        val task = Runnable { if (token == generation) load(query.trim(), token) }
        pending = task
        handler.postDelayed(task, delay)
    }

    private fun load(query: String, token: Int) {
        val target = rows ?: return
        val host = activity ?: return
        val loadingItems = ArrayObjectAdapter(MediaCardPresenter(host)).apply {
            add(MediaCardPresenter.MediaCardItem(true))
        }
        val loading = ListRow(HeaderItem(0, getString(R.string.search_results)), loadingItems)
        target.add(loading)
        val types = listOf(ProviderManager.PROVIDER_TYPE_SHOW, ProviderManager.PROVIDER_TYPE_MOVIE)
            .mapNotNull { type -> providerManager.getMediaProvider(type)?.let { type to it } }
        if (types.isEmpty()) { target.remove(loading); return }
        var remaining = types.size
        val results = mutableMapOf<Int, List<Media>>()
        types.forEach { (type, provider) ->
            val filters = MediaProvider.Filters().apply { keywords = query; page = 1 }
            provider.getList(filters, object : MediaProvider.Callback {
                override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) =
                    finish(type, items.orEmpty())
                override fun onFailure(e: Exception?) = finish(type, emptyList())

                private fun finish(type: Int, items: List<Media>) = ThreadUtils.runOnUiThread {
                    if (generation != token || rows !== target || !isAdded) return@runOnUiThread
                    results[type] = items.toList()
                    remaining--
                    if (remaining == 0) {
                        target.remove(loading)
                        types.forEach { (resultType, _) ->
                            val media = results[resultType].orEmpty()
                            if (media.isNotEmpty()) {
                                val label = if (resultType == ProviderManager.PROVIDER_TYPE_SHOW)
                                    R.string.show_results else R.string.movie_results
                                val cards = ArrayObjectAdapter(MediaCardPresenter(host))
                                cards.addAll(0, MediaCardPresenter.convertMediaToOverview(media))
                                target.add(ListRow(HeaderItem(resultType.toLong(), getString(label)), cards))
                            }
                        }
                    }
                }
            })
        }
    }

    override fun onDestroyView() {
        generation++
        pending?.let(handler::removeCallbacks)
        pending = null
        background?.destroy()
        background = null
        rows = null
        super.onDestroyView()
    }

    companion object { private const val DELAY = 300L }
}
