// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.adapters.MediaGridAdapter
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.AndroidCatalogDiscovery
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.LibraryStore
import org.popcorntime.shared.DiscoveryFilter
import org.popcorntime.shared.SearchQuery
import org.popcorntime.ui.SharedMessageView

/** Search spans both catalogs and retains useful local results when a provider fails. */
class SearchResultsFragment : Fragment() {
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var pending: Runnable? = null
    private var adapter: MediaGridAdapter? = null
    private var query = ""
    private var filter = DiscoveryFilter()
    private var similar: Media? = null
    private var detailRequest = 0
    private var profileId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        similar = arguments?.getParcelable(ARG_SIMILAR)
        query = savedInstanceState?.getString(ARG_QUERY).orEmpty()
        filter = DiscoveryFilter(savedInstanceState?.getString("genre"), savedInstanceState?.getString("year"),
            savedInstanceState?.getString("certification"))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(ARG_QUERY, query)
        outState.putString("genre", filter.genre)
        outState.putString("year", filter.year)
        outState.putString("certification", filter.certification)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_media, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val columns = resources.getInteger(R.integer.overview_cols)
        val grid = view.findViewById<RecyclerView>(R.id.recyclerView)
        view.findViewById<SharedMessageView>(R.id.emptyView).setText(getString(R.string.no_search_results))
        grid.layoutManager = GridLayoutManager(requireContext(), columns)
        adapter = MediaGridAdapter(requireContext(), arrayListOf(), columns).also { list ->
            grid.adapter = list
            list.setOnItemClickListener { _, media, _ -> open(media) }
        }
        submit(query, filter, immediate = true)
    }

    fun submit(value: String, filters: DiscoveryFilter, immediate: Boolean = false) {
        val normalized = SearchQuery.normalize(value)
        val context = context ?: return
        val profile = LibraryStore.activeProfileId(context)
        if (!immediate && normalized == query && filters == filter && profile == profileId) return
        query = normalized
        filter = filters
        val token = ++generation
        pending?.let(handler::removeCallbacks)
        if (profileId != profile) {
            profileId = profile
            detailRequest++
            adapter?.clearItems()
            view?.findViewById<View>(R.id.emptyView)?.visibility = View.VISIBLE
        }
        val task = Runnable {
            if (token != generation || !isAdded || view == null || profile != LibraryStore.activeProfileId(context)) return@Runnable
            val selected = similar
            if (selected != null && !LibraryStore.allows(context, selected, profile)) {
                adapter?.clearItems()
                view?.findViewById<View>(R.id.emptyView)?.visibility = View.VISIBLE
                return@Runnable
            }
            val local = if (selected == null) AndroidCatalogDiscovery.search(context, query, filter, profile)
                else AndroidCatalogDiscovery.similar(context, selected, profile)
            adapter?.setItems(ArrayList(local))
            view?.findViewById<View>(R.id.emptyView)?.visibility = if (local.isEmpty()) View.VISIBLE else View.GONE
            val providers = MobileButterApplication.getAppContext().component.providerManager()
            fun display(results: List<Media>, failed: Boolean) {
                if (token != generation || !isAdded || view == null || profile != LibraryStore.activeProfileId(context)) return
                val displayed = if (selected == null) results else AndroidCatalogDiscovery.similar(context, selected, profile)
                adapter?.setItems(ArrayList(displayed))
                view?.findViewById<View>(R.id.emptyView)?.visibility = if (displayed.isEmpty()) View.VISIBLE else View.GONE
                if (failed && displayed.isEmpty()) Toast.makeText(context, R.string.network_message, Toast.LENGTH_SHORT).show()
            }
            AndroidCatalogDiscovery.query(context, providers, if (selected == null) query else "", filter, profile,
                onPartial = { display(it, false) }) { results, failed -> display(results, failed) }
        }
        pending = task
        handler.postDelayed(task, if (immediate) 0 else 300)
    }

    override fun onResume() {
        super.onResume()
        val context = context ?: return
        if (profileId != LibraryStore.activeProfileId(context)) submit(query, filter, immediate = true)
    }

    private fun open(media: Media) {
        val context = context ?: return
        val profile = LibraryStore.activeProfileId(context)
        if (!LibraryStore.allows(context, media, profile)) return
        val providers = MobileButterApplication.getAppContext().component.providerManager()
        val provider = providers.getMediaProvider(media.getProviderType()) ?: return
        val token = ++detailRequest
        val callback = object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                handler.post {
                    val item = items?.firstOrNull() ?: return@post
                    if (token != detailRequest || !isAdded || view == null || profile != LibraryStore.activeProfileId(context)) return@post
                    if (LibraryStore.allows(context, item, profile)) MediaDetailActivity.startActivity(context, item)
                }
            }
            override fun onFailure(e: Exception?) {
                handler.post {
                    if (isAdded && token == detailRequest && profile == LibraryStore.activeProfileId(context)) {
                        Toast.makeText(context, R.string.unknown_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        if (provider is TVProvider) provider.getDetailMetadata(arrayListOf(media), 0, callback)
        else provider.getDetail(arrayListOf(media), 0, callback)
    }

    override fun onDestroyView() {
        generation++
        detailRequest++
        pending?.let(handler::removeCallbacks)
        pending = null
        adapter = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_SIMILAR = "similar"
        private const val ARG_QUERY = "query"
        fun newInstance(media: Media? = null) = SearchResultsFragment().apply {
            arguments = Bundle().apply { putParcelable(ARG_SIMILAR, media) }
        }
    }
}
