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
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.LibraryStore
import org.popcorntime.shared.DiscoveryFilter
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
    private var profileId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        similar = arguments?.getParcelable(ARG_SIMILAR)
        query = savedInstanceState?.getString(ARG_QUERY).orEmpty()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(ARG_QUERY, query)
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
        query = value.trim()
        filter = filters
        val token = ++generation
        pending?.let(handler::removeCallbacks)
        val context = context ?: return
        val profile = LibraryStore.activeProfileId(context)
        if (profileId != profile) {
            profileId = profile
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
            AndroidCatalogDiscovery.query(context, providers, if (selected == null) query else "", filter, profile) { results, failed ->
                if (token != generation || !isAdded || view == null || profile != LibraryStore.activeProfileId(context)) return@query
                val displayed = if (selected == null) results else AndroidCatalogDiscovery.similar(context, selected, profile)
                adapter?.setItems(ArrayList(displayed))
                view?.findViewById<View>(R.id.emptyView)?.visibility = if (displayed.isEmpty()) View.VISIBLE else View.GONE
                if (failed && displayed.isEmpty()) Toast.makeText(context, R.string.network_message, Toast.LENGTH_SHORT).show()
            }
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
        if (!isAdded || parentFragmentManager.isStateSaved || profileId != profile ||
            !LibraryStore.allows(context, media, profile)) return
        MediaDetailActivity.openCatalogItem(context, media, profile)
    }

    override fun onDestroyView() {
        generation++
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
