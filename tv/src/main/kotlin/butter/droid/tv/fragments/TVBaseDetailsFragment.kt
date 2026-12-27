// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.fragments

import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.leanback.widget.Action
import butter.droid.base.library.LibraryActions
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.ui.StreamingChoiceDialog
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.ui.TVStreamRequest
import butter.droid.tv.ui.TVStreamingViews
import butter.droid.tv.ui.TVWatchControls
import com.squareup.picasso.Picasso
import timber.log.Timber

/** Full-screen title page. The same actions are reachable using only the D-pad. */
abstract class TVBaseDetailsFragment : Fragment() {
    protected lateinit var mediaItem: Media
        private set
    private lateinit var ui: TVStreamingViews
    private lateinit var art: ImageView
    private lateinit var content: LinearLayout
    private lateinit var selectors: LinearLayout
    private lateinit var watchSlot: LinearLayout
    private lateinit var extras: LinearLayout
    private lateinit var listButton: TextView
    private var listGeneration = 0
    private var controls: TVWatchControls? = null
    private var choiceDialog: Dialog? = null
    private var generation = 0

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mediaItem = requireNotNull(arguments?.getParcelable(EXTRA_ITEM))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        ui = TVStreamingViews(requireContext())
        val root = FrameLayout(requireContext()).apply { setBackgroundColor(ui.color(R.color.streaming_background)) }
        art = ImageView(requireContext()).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            transitionName = TVMediaDetailActivity.SHARED_ELEMENT_NAME
        }
        root.addView(art, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(requireContext()).apply { background = ui.scrim() }, FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(requireContext()).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
        }
        val screenWidth = resources.displayMetrics.widthPixels
        content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(82), 0, ui.dp(40))
        }
        val inner = FrameLayout(requireContext())
        inner.addView(content, FrameLayout.LayoutParams(minOf((screenWidth * .58f).toInt(), ui.dp(680)), -2).apply {
            marginStart = ui.dp(48)
        })
        scroll.addView(inner)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val back = ui.action("‹  " + getString(R.string.streaming_back)) { activity?.onBackPressed() }
        root.addView(back, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.TOP).apply {
            marginStart = ui.dp(48)
            topMargin = ui.dp(20)
        })
        listButton = ui.action(getString(butter.droid.base.R.string.plan3_list)) { toggleList() }.apply {
            isEnabled = false
        }
        root.addView(listButton, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP).apply {
            marginEnd = ui.dp(48)
            topMargin = ui.dp(20)
        })
        ui.loadArt(art, mediaItem)
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val host = requireContext()
        if (!LibraryStore.allows(host, mediaItem)) { activity?.finish(); return }
        renderHeader()
        refreshList()
        val loading = ui.label(getString(R.string.loading), 16f, R.color.streaming_muted)
        ui.addColumnChild(content, loading, 20)
        load()
    }

    private fun load() {
        val token = ++generation
        loadDetails(object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) =
                ThreadUtils.runOnUiThread {
                    if (token != generation || !isAdded || view == null) return@runOnUiThread
                    val detail = items?.firstOrNull()
                    if (detail == null) { showError(); return@runOnUiThread }
                    if (!LibraryStore.allows(requireContext(), detail)) { activity?.finish(); return@runOnUiThread }
                    mediaItem = detail
                    ui.loadArt(art, detail)
                    refreshList()
                    renderDetails()
                }

            override fun onFailure(e: Exception?) = ThreadUtils.runOnUiThread {
                if (token == generation && isAdded && view != null) {
                    Timber.w(e, "Could not load TV details")
                    showError()
                }
            }
        })
    }

    private fun showError() {
        renderHeader()
        ui.addColumnChild(content, ui.action(getString(R.string.streaming_retry)) {
            content.removeAllViews()
            renderHeader()
            ui.addColumnChild(content, ui.label(getString(R.string.loading), 16f, R.color.streaming_muted), 20)
            load()
        }, 20)
    }

    private fun renderHeader() {
        content.removeAllViews()
        val title = mediaItem
        val type = getString(if (title is Movie) R.string.streaming_movie else R.string.streaming_series)
        ui.addColumnChild(content, ui.label(listOf(type, title.year).filter { !it.isNullOrBlank() }
            .joinToString(" · "), 16f, R.color.streaming_accent, true))
        ui.addColumnChild(content, ui.label(title.title.orEmpty(), 40f, bold = true), 8)
        val metadata = listOfNotNull(title.genre?.takeIf(String::isNotBlank),
            when (title) { is Movie -> title.runtime; is Show -> title.runtime; else -> null }?.takeIf(String::isNotBlank))
            .joinToString(" · ")
        if (metadata.isNotBlank()) ui.addColumnChild(content, ui.label(metadata, 16f, R.color.streaming_secondary), 6)
    }

    private fun renderDetails() {
        controls?.dispose()
        controls = null
        renderHeader()
        selectors = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        ui.addColumnChild(content, selectors, 16)
        watchSlot = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        ui.addColumnChild(content, watchSlot, 12)
        val synopsis = when (val item = mediaItem) {
            is Movie -> item.synopsis
            is Show -> item.synopsis
            else -> null
        }?.takeIf(String::isNotBlank)
        if (synopsis != null) {
            ui.addColumnChild(content, ui.label(getString(R.string.streaming_synopsis), 20f, bold = true), 22)
            ui.addColumnChild(content, ui.label(synopsis, 16f, R.color.streaming_muted).apply {
                setLineSpacing(ui.dp(3).toFloat(), 1f)
            }, 6)
        }
        extras = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        ui.addColumnChild(content, extras, 20)
        onDetailLoaded()
    }

    protected fun watch(
        title: String,
        canPlay: () -> Boolean,
        request: TVStreamRequest,
        onPlay: (butter.droid.base.providers.media.StreamOptions.Choice) -> Unit,
    ) {
        controls?.dispose()
        watchSlot.removeAllViews()
        val current = TVWatchControls(requireActivity(), title, canPlay, request, onPlay)
        controls = current
        watchSlot.addView(current.view)
    }

    /** Season and episode selectors stay on the page and use native remote-friendly dialogs. */
    protected fun episodes(items: List<Episode>, onSelected: (Episode) -> Unit) {
        selectors.removeAllViews()
        val ordered = items.sortedWith(compareBy(Episode::season, Episode::episode))
        if (ordered.isEmpty()) {
            ui.addColumnChild(selectors, ui.label(getString(R.string.streaming_no_episodes), 16f, R.color.streaming_muted))
            return
        }
        val seasons = ordered.map { it.season }.distinct()
        var season = seasons.firstOrNull { it > 0 } ?: seasons.first()
        var episode = ordered.first { it.season == season }
        val row = LinearLayout(requireContext())
        val seasonButton = ui.action("") { }
        val episodeButton = ui.action("") { }
        ui.addRowChild(row, seasonButton)
        ui.addRowChild(row, episodeButton)
        selectors.addView(row)
        fun update() {
            seasonButton.text = getString(R.string.streaming_season, season)
            episodeButton.text = getString(R.string.streaming_episode, episode.episode, episode.title.orEmpty())
        }
        seasonButton.setOnClickListener {
            val labels = seasons.map { getString(R.string.streaming_season, it) }
            choiceDialog?.dismiss()
            choiceDialog = StreamingChoiceDialog.show(requireActivity(), getString(R.string.streaming_season_title),
                labels, seasons.indexOf(season)) { index ->
                    season = seasons[index]
                    episode = ordered.first { it.season == season }
                    update()
                    onSelected(episode)
            }
        }
        episodeButton.setOnClickListener {
            val options = ordered.filter { it.season == season }
            val labels = options.map { getString(R.string.streaming_episode, it.episode, it.title.orEmpty()) }
            choiceDialog?.dismiss()
            choiceDialog = StreamingChoiceDialog.show(requireActivity(), getString(R.string.streaming_episode_title),
                labels, options.indexOf(episode)) { index ->
                    episode = options[index]
                    update()
                    onSelected(episode)
            }
        }
        update()
        onSelected(episode)
    }

    protected fun addAction(action: Action) {
        ui.addColumnChild(extras, ui.action(action.label1.toString()) { onActionClicked(action) }, 8)
    }

    protected fun addLibraryActions() = addAction(Action(LIBRARY_ACTION, getString(R.string.plan3_library)))

    private fun refreshList() {
        val host = activity ?: return
        val token = ++listGeneration
        listButton.isEnabled = false
        LibraryActions.watchLater(host, StreamInfo(mediaItem, null, null, null)) { saved ->
            if (!isAdded || view == null || token != listGeneration) return@watchLater
            listButton.text = getString(if (saved == true) R.string.streaming_in_list else butter.droid.base.R.string.plan3_list)
            listButton.isEnabled = saved != null
        }
    }

    private fun toggleList() {
        val host = activity ?: return
        val token = ++listGeneration
        listButton.isEnabled = false
        LibraryActions.watchLater(host, StreamInfo(mediaItem, null, null, null), toggle = true) { saved ->
            if (!isAdded || view == null || token != listGeneration) return@watchLater
            listButton.text = getString(if (saved == true) R.string.streaming_in_list else butter.droid.base.R.string.plan3_list)
            listButton.isEnabled = saved != null
        }
    }

    override fun onResume() {
        super.onResume()
        if (view != null && ::listButton.isInitialized) refreshList()
    }

    protected fun handleLibraryAction(action: Action): Boolean {
        if (action.id != LIBRARY_ACTION) return false
        activity?.let { LibraryActions.show(it, StreamInfo(mediaItem, null, null, null)) }
        return true
    }

    protected abstract fun loadDetails(callback: MediaProvider.Callback)
    protected abstract fun onDetailLoaded()
    protected abstract fun onActionClicked(action: Action)

    override fun onDestroyView() {
        generation++
        listGeneration++
        choiceDialog?.dismiss()
        choiceDialog = null
        controls?.dispose()
        controls = null
        Picasso.get().cancelRequest(art)
        super.onDestroyView()
    }

    companion object {
        private const val LIBRARY_ACTION = 0x7301L
        const val EXTRA_ITEM = "item"
        const val EXTRA_HERO_URL = "hero_url"
    }
}
