// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.palette.graphics.Palette
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.MediaDetailActivity
import butter.droid.activities.StreamLoadingActivity
import butter.droid.activities.VideoPlayerActivity
import butter.droid.adapters.MediaGridAdapter
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.ThreadUtils
import butter.droid.fragments.dialog.LoadingDetailDialogFragment
import com.google.android.material.snackbar.Snackbar
import org.popcorntime.ui.SharedMessageView

/** Catalog, search, and Continue Watching grid. */
class MediaListFragment : Fragment(), LoadingDetailDialogFragment.Callback {
    enum class Mode { NORMAL, SEARCH, RECENT }
    private enum class State { UNINITIALISED, LOADING, SEARCHING, LOADING_PAGE, LOADED, LOADING_DETAIL }

    private lateinit var providerManager: ProviderManager
    private var views: Views? = null
    private var adapter: MediaGridAdapter? = null
    private var layoutManager: GridLayoutManager? = null
    private var columns = 2
    private var loadingThreshold = 6
    private var loadingMessage = R.string.loading_data
    private var state = State.UNINITIALISED
    private var mode = Mode.NORMAL
    private val items = ArrayList<Media>()
    private val recentEntries = ArrayList<PlaybackResumeStore.RecentEntry>()
    private var endReached = false
    private var page = 1
    private var profileId: String? = null
    private var generation = 0
    private var waitingForMore = false
    private val filters = MediaProvider.Filters()

    private class Views(val root: View) {
        val progress: LinearLayout = root.findViewById(R.id.progressOverlay)
        val recycler: RecyclerView = root.findViewById(R.id.recyclerView)
        val empty: SharedMessageView = root.findViewById(R.id.emptyView)
        val progressText: TextView = root.findViewById(R.id.progress_textview)
        val more: Button = root.findViewById(R.id.catalog_load_more)
    }

    /** Each page owns its profile and generation, including callbacks arriving after a reset. */
    private fun loadPage(emptyPages: Int = 0) {
        val host = context?.applicationContext ?: return
        val root = views?.root ?: return
        val profile = LibraryStore.activeProfile(host)
        if (profile.id != profileId) return
        val token = ++generation
        val requestedPage = page
        val requestFilters = MediaProvider.Filters(filters).apply { page = requestedPage }
        val provider = providerManager.currentMediaProvider
        fun currentRequest() = isAdded && !isDetached && views?.root === root && token == generation &&
            profileId == profile.id && LibraryStore.activeProfileId(host) == profile.id &&
            providerManager.currentMediaProvider === provider

        provider.getList(requestFilters, object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, incoming: ArrayList<Media>?) {
                val received = incoming.orEmpty()
                val allowed = received.filter { LibraryStore.allows(host, it, profile) }
                ThreadUtils.runOnUiThread {
                    if (!currentRequest()) return@runOnUiThread
                    val grid = adapter ?: return@runOnUiThread
                    val known = items.mapTo(HashSet(), ::itemKey)
                    val result = allowed.filter { known.add(itemKey(it)) }
                    endReached = received.isEmpty()
                    page = requestedPage + 1
                    if (result.isEmpty() && !endReached) {
                        if (emptyPages < 9) {
                            loadPage(emptyPages + 1)
                            return@runOnUiThread
                        }
                        waitingForMore = true
                    }
                    items.addAll(result)
                    grid.setItems(items)
                    setState(State.LOADED)
                }
            }

            override fun onFailure(error: Exception?) {
                ThreadUtils.runOnUiThread {
                    if (!currentRequest()) return@runOnUiThread
                    val current = views ?: return@runOnUiThread
                    endReached = true
                    adapter?.takeIf { it.isLoading }?.removeLoading()
                    if (error?.message != "Canceled") {
                        Snackbar.make(current.root, R.string.unknown_error, Snackbar.LENGTH_SHORT).show()
                    }
                    setState(State.LOADED)
                }
            }
        })
    }

    private fun itemKey(media: Media): Any = media.videoId?.takeIf(String::isNotBlank)?.let {
        "${media.getProviderType()}:$it"
    } ?: media

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            if (mode == Mode.RECENT) return
            val layout = layoutManager ?: return
            val grid = adapter ?: return
            val count = layout.itemCount - if (grid.isLoading) 1 else 0
            val first = layout.findFirstVisibleItemPosition()
            if (!endReached && !waitingForMore && state !in setOf(State.SEARCHING, State.LOADING_PAGE, State.LOADING) &&
                count - layout.childCount <= first + loadingThreshold) {
                setState(State.LOADING_PAGE)
                loadPage()
            }
        }
    }

    private val itemClick = MediaGridAdapter.OnItemClickListener { view, item, position ->
        val host = context ?: return@OnItemClickListener
        val profile = profileId ?: return@OnItemClickListener
        if (profile != LibraryStore.activeProfileId(host) || !LibraryStore.allows(host, item, profile)) {
            return@OnItemClickListener
        }
        if (mode == Mode.RECENT) {
            recentEntries.getOrNull(position)?.info?.let { info ->
                if (info.getTorrentUrl().isNullOrEmpty() && !info.getVideoLocation().isNullOrEmpty()) {
                    VideoPlayerActivity.startActivity(requireActivity(), info)
                } else StreamLoadingActivity.startActivity(requireActivity(), info)
            }
        } else {
            val image = when (val holder = views?.recycler?.getChildViewHolder(view)) {
                is MediaGridAdapter.ViewHolder -> holder.coverImage
                is MediaGridAdapter.FeaturedHolder -> holder.image
                else -> null
            }
            val bitmap = (image?.drawable as? BitmapDrawable)?.bitmap
            if (bitmap == null) showLoadingDialog(position, item, profile)
            else Palette.Builder(bitmap).generate { palette ->
                if (!isAdded || views == null) return@generate
                val fallback = ContextCompat.getColor(requireContext(), R.color.primary)
                item.color = palette?.getVibrantColor(-1)?.takeUnless { it == -1 }
                    ?: palette?.getMutedColor(fallback) ?: fallback
                showLoadingDialog(position, item, profile)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        providerManager = MobileButterApplication.getAppContext().component.providerManager()
        arguments?.let { args ->
            @Suppress("DEPRECATION")
            (args.getSerializable(EXTRA_SORT) as? MediaProvider.Filters.Sort)?.let { filters.sort = it }
            @Suppress("DEPRECATION")
            (args.getSerializable(EXTRA_ORDER) as? MediaProvider.Filters.Order)?.let { filters.order = it }
            filters.genre = args.getString(EXTRA_GENRE)
            @Suppress("DEPRECATION")
            mode = args.getSerializable(EXTRA_MODE) as? Mode ?: Mode.NORMAL
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val root = inflater.inflate(R.layout.fragment_media, container, false)
        val current = Views(root)
        views = current
        columns = resources.getInteger(R.integer.overview_cols)
        loadingThreshold = columns * 3
        layoutManager = GridLayoutManager(requireContext(), columns).also { current.recycler.layoutManager = it }
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val active = LibraryStore.activeProfileId(requireContext())
        if (profileId != active) resetListing(active)
        views?.more?.setOnClickListener {
            if (!waitingForMore || profileId != LibraryStore.activeProfileId(requireContext())) return@setOnClickListener
            waitingForMore = false
            setState(if (items.isEmpty()) State.LOADING else State.LOADING_PAGE)
            updateUi()
            loadPage()
        }
        val recycler = views?.recycler ?: return
        recycler.addOnScrollListener(scrollListener)
        adapter = MediaGridAdapter(requireContext(), items, columns, showFeatured = mode == Mode.NORMAL).also { grid ->
            grid.setOnItemClickListener(itemClick)
            layoutManager?.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (grid.isHeader(position)) columns else 1
            }
            recycler.adapter = grid
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        when {
            mode == Mode.RECENT -> reloadRecentEntries()
            mode == Mode.SEARCH -> {
                views?.empty?.setText(getString(R.string.no_search_results))
                if (!filters.keywords.isNullOrBlank() && items.isEmpty()) {
                    setState(State.SEARCHING)
                    loadPage()
                } else updateUi()
            }
            waitingForMore -> updateUi()
            adapter?.itemCount == 0 -> {
                setState(State.LOADING)
                loadPage()
            }
            else -> updateUi()
        }
    }

    override fun onResume() {
        super.onResume()
        if (adapter == null) return
        val active = LibraryStore.activeProfileId(requireContext())
        val changed = profileId != active
        if (changed) resetListing(active)
        else adapter?.refreshFeatured()
        if (mode == Mode.RECENT) reloadRecentEntries()
        else if (changed) {
            if (mode == Mode.NORMAL || !filters.keywords.isNullOrBlank()) {
                setState(State.LOADING)
                loadPage()
            } else setState(State.LOADED)
        }
    }

    private fun resetListing(profile: String) {
        generation++
        profileId = profile
        items.clear()
        recentEntries.clear()
        adapter?.clearItems()
        page = 1
        filters.page = 1
        endReached = false
        waitingForMore = false
        state = State.UNINITIALISED
    }

    override fun onDestroyView() {
        generation++
        if (!waitingForMore) state = if (items.isEmpty()) State.UNINITIALISED else State.LOADED
        views?.recycler?.removeOnScrollListener(scrollListener)
        views?.recycler?.adapter = null
        views = null
        adapter = null
        layoutManager = null
        super.onDestroyView()
    }

    private fun reloadRecentEntries() {
        val grid = adapter ?: return
        recentEntries.clear()
        items.clear()
        val providerType = providerManager.currentMediaProviderType
        for (entry in PlaybackResumeStore.getRecentEntries(context)) {
            val media = entry.info.getMedia()
            if (media != null && media.getProviderType() == providerType) {
                recentEntries.add(entry)
                items.add(media)
            }
        }
        endReached = true
        page = 1
        grid.setItems(items)
        views?.empty?.setText(getString(R.string.continue_watching_empty))
        setState(State.LOADED)
        updateUi()
    }

    fun changeGenre(genre: String?) {
        if (mode != Mode.NORMAL || (filters.genre ?: "") == (genre ?: "")) return
        if (adapter == null) return
        resetListing(LibraryStore.activeProfileId(requireContext()))
        filters.genre = genre
        setState(State.LOADING)
        loadPage()
    }

    fun triggerSearch(searchQuery: String) {
        if (mode == Mode.RECENT || !isAdded) return
        if (adapter == null) return
        if (!NetworkUtils.isNetworkConnected(requireContext())) {
            Toast.makeText(context, R.string.network_message, Toast.LENGTH_SHORT).show()
            return
        }
        providerManager.currentMediaProvider.cancel()
        resetListing(LibraryStore.activeProfileId(requireContext()))
        filters.keywords = searchQuery.takeIf(String::isNotEmpty)
        if (searchQuery.isEmpty()) {
            setState(State.LOADED)
            return
        }
        setState(State.SEARCHING)
        loadPage()
    }

    private fun setState(value: State) {
        if (state != value) {
            state = value
            updateUi()
        }
    }

    private fun updateUi() {
        if (!isAdded) return
        val current = views ?: return
        val grid = adapter ?: return
        current.more.visibility = if (waitingForMore) View.VISIBLE else View.GONE
        when (state) {
            State.LOADING_DETAIL -> loadingMessage = R.string.loading_details
            State.SEARCHING -> loadingMessage = R.string.searching
            State.LOADING -> {
                if (grid.isLoading) grid.removeLoading()
                current.recycler.visibility = View.VISIBLE
                current.recycler.animate().alpha(0.5f).setDuration(500).start()
                current.empty.visibility = View.GONE
                current.progress.visibility = View.VISIBLE
            }
            State.LOADED -> {
                if (grid.isLoading) grid.removeLoading()
                current.progress.visibility = View.GONE
                current.recycler.animate().alpha(1f).setDuration(100).start()
                current.recycler.visibility = if (items.isNotEmpty()) View.VISIBLE else View.INVISIBLE
                current.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            }
            State.LOADING_PAGE -> {
                if (!grid.isLoading) grid.addLoading()
                current.empty.visibility = View.GONE
                current.recycler.visibility = View.VISIBLE
            }
            State.UNINITIALISED -> {
                loadingMessage = providerManager.currentMediaProvider.getLoadingMessage().takeIf { it > 0 }
                    ?: R.string.loading_data
            }
        }
        current.progressText.setText(loadingMessage)
    }

    @Suppress("DEPRECATION")
    private fun showLoadingDialog(position: Int, item: Media, profile: String) {
        if (!isAdded || parentFragmentManager.isStateSaved) return
        val host = context ?: return
        if (profile != profileId || profile != LibraryStore.activeProfileId(host) ||
            items.getOrNull(position) !== item || !LibraryStore.allows(host, item, profile)) return
        LoadingDetailDialogFragment.newInstance(position, profile).apply {
            setTargetFragment(this@MediaListFragment, LOADING_DIALOG_FRAGMENT)
            show(parentFragmentManager, DIALOG_LOADING_DETAIL)
        }
    }

    override fun onDetailLoadFailure() {
        ThreadUtils.runOnUiThread {
            views?.let { Snackbar.make(it.root, R.string.unknown_error, Snackbar.LENGTH_SHORT).show() }
        }
    }

    override fun onDetailLoadSuccess(item: Media?) {
        ThreadUtils.runOnUiThread {
            val host = context ?: return@runOnUiThread
            val profile = profileId ?: return@runOnUiThread
            if (isAdded && item != null && profile == LibraryStore.activeProfileId(host) &&
                LibraryStore.allows(host, item, profile)) MediaDetailActivity.startActivity(host, item)
        }
    }

    override fun getCurrentList(): ArrayList<Media> = items

    companion object {
        const val EXTRA_SORT = "extra_sort"
        const val EXTRA_ORDER = "extra_order"
        const val EXTRA_GENRE = "extra_genre"
        const val EXTRA_MODE = "extra_mode"
        const val DIALOG_LOADING_DETAIL = "DIALOG_LOADING_DETAIL"
        const val LOADING_DIALOG_FRAGMENT = 1

        @JvmStatic fun newInstance(mode: Mode, sort: MediaProvider.Filters.Sort, order: MediaProvider.Filters.Order) =
            newInstance(mode, sort, order, null)

        @JvmStatic fun newRecentInstance() = MediaListFragment().apply {
            arguments = Bundle().apply { putSerializable(EXTRA_MODE, Mode.RECENT) }
        }

        @JvmStatic fun newInstance(
            mode: Mode, sort: MediaProvider.Filters.Sort, order: MediaProvider.Filters.Order, genre: String?,
        ) = MediaListFragment().apply {
            arguments = Bundle().apply {
                putSerializable(EXTRA_MODE, mode)
                putSerializable(EXTRA_SORT, sort)
                putSerializable(EXTRA_ORDER, order)
                putString(EXTRA_GENRE, genre)
            }
        }
    }
}
