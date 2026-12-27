// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.ContextCompat
import androidx.leanback.app.BrowseFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.library.LibraryActivity
import butter.droid.base.utils.LibraryStore
import java.util.concurrent.Executors
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.ThreadUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.BuildConfig
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.activities.TVMediaGridActivity
import butter.droid.tv.activities.TVPreferencesActivity
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.tv.presenters.MediaCardPresenter
import butter.droid.tv.presenters.MorePresenter
import butter.droid.tv.ui.TVFeaturedHeader

/** Leanback home screen for the movie and series catalogs. */
@Suppress("DEPRECATION")
class TVOverviewFragment : BrowseFragment(), OnItemViewClickedListener, OnItemViewSelectedListener {
    private lateinit var providers: ProviderManager
    private lateinit var rows: ArrayObjectAdapter
    private lateinit var movies: ArrayObjectAdapter
    private lateinit var shows: ArrayObjectAdapter
    private var selectedRow = 0
    private var profileId: String? = null
    private var continueRow: ListRow? = null
    private var continueEntries = emptyList<LibraryStore.Entry>()
    private var continueGeneration = 0
    private var featured: TVFeaturedHeader? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val browse = checkNotNull(super.onCreateView(inflater, container, savedInstanceState))
        val header = TVFeaturedHeader(host()) { media ->
            if (isAdded && LibraryStore.allows(host(), media)) {
                TVMediaDetailActivity.startActivity(host(), media)
            }
        }
        featured = header
        val height = minOf(
            (resources.displayMetrics.heightPixels * .32f).toInt(),
            (250 * resources.displayMetrics.density + .5f).toInt(),
        )
        return object : LinearLayout(host()) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val focus = findFocus()
                    val searchFocused = focus != null && focus.id != View.NO_ID &&
                        runCatching { resources.getResourceEntryName(focus.id) }.getOrNull() == "title_orb"
                    if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && searchFocused && header.focusAction()) return true
                    if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && header.hasActionFocus()) {
                        val search = browse.findViewById<View>(resources.getIdentifier("title_orb", "id", host().packageName))
                        if (search?.requestFocus() == true || browse.requestFocus(View.FOCUS_DOWN)) return true
                    }
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(host(), R.color.streaming_background))
            addView(header, LinearLayout.LayoutParams(-1, height))
            browse.setBackgroundColor(ContextCompat.getColor(host(), R.color.streaming_background))
            addView(browse, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        providers = TVButterApplication.getAppContext().component.providerManager()
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        val activity = host()
        profileId = LibraryStore.activeProfileId(activity)
        rows = ArrayObjectAdapter(ListRowPresenter().apply { setShadowEnabled(false) })
        adapter = rows
        badgeDrawable = ContextCompat.getDrawable(activity, R.drawable.header_logo)
        title = getString(R.string.app_name)
        headersState = HEADERS_ENABLED
        isHeadersTransitionOnBackEnabled = true
        brandColor = ContextCompat.getColor(activity, R.color.streaming_background)
        searchAffordanceColor = ContextCompat.getColor(activity, R.color.streaming_accent)
        setOnSearchClickedListener { TVSearchActivity.startActivity(host()) }
        onItemViewClickedListener = this
        onItemViewSelectedListener = this

        movies = ArrayObjectAdapter(MediaCardPresenter(activity)).apply { add(MediaCardPresenter.MediaCardItem(true)) }
        shows = ArrayObjectAdapter(MediaCardPresenter(activity)).apply { add(MediaCardPresenter.MediaCardItem(true)) }
        rows.add(ListRow(HeaderItem(0, getString(R.string.top_movies)), movies))
        rows.add(ListRow(HeaderItem(1, getString(R.string.latest_shows)), shows))
        addNavigationRow(R.string.more_movies, ProviderManager.PROVIDER_TYPE_MOVIE)
        addNavigationRow(R.string.more_shows, ProviderManager.PROVIDER_TYPE_SHOW)
        val more = ArrayObjectAdapter(MorePresenter(activity))
        if (BuildConfig.DEBUG) more.add(MorePresenter.MoreItem(R.id.more_player_tests, getString(R.string.tests), R.drawable.more_player_tests, null))
        more.add(MorePresenter.MoreItem(R.id.more_item_settings, getString(R.string.preferences), R.drawable.ic_settings, null))
        more.add(MorePresenter.MoreItem(R.id.plan3_library_item, getString(R.string.plan3_library), R.drawable.ic_settings, null))
        more.add(MorePresenter.MoreItem(R.id.plan3_devices_item, getString(R.string.plan3_devices), R.drawable.ic_settings, null))
        rows.add(ListRow(HeaderItem(4, getString(R.string.more)), more))

        if (savedInstanceState == null &&
            PrefUtils.get(activity, Prefs.DEFAULT_PROVIDER, ProviderManager.PROVIDER_TYPE_MOVIE) == ProviderManager.PROVIDER_TYPE_SHOW) {
            setSelectedPosition(1, false)
        }

        load(ProviderManager.PROVIDER_TYPE_SHOW, MediaProvider.Filters.Sort.YEAR, shows, 1, R.string.encountered_error)
        load(ProviderManager.PROVIDER_TYPE_MOVIE, MediaProvider.Filters.Sort.TRENDING, movies, 0, R.string.movies_error)
    }

    private fun host() = checkNotNull(activity)

    private fun addNavigationRow(label: Int, type: Int) {
        val items = ArrayObjectAdapter(MorePresenter(host()))
        providers.getMediaProvider(type)?.getNavigation().orEmpty().forEach { info ->
            items.add(MorePresenter.MoreItem(info.id, info.label, info.icon, info))
        }
        rows.add(ListRow(HeaderItem(type.toLong() + 2, getString(label)), items))
    }

    private fun load(type: Int, sort: MediaProvider.Filters.Sort, target: ArrayObjectAdapter, row: Int, error: Int) {
        val root = view
        val filters = MediaProvider.Filters().apply { this.sort = sort; order = MediaProvider.Filters.Order.DESC }
        providers.getMediaProvider(type)?.getList(null, filters, object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                val context = activity?.applicationContext ?: return
                val profile = LibraryStore.activeProfile(context)
                val allowed = items.orEmpty().filter { LibraryStore.allows(context, it, profile) }
                val list = MediaCardPresenter.convertMediaToOverview(allowed)
                ThreadUtils.runOnUiThread {
                    if (view !== root || !isAdded || profile.id != LibraryStore.activeProfileId(context)) return@runOnUiThread
                    target.clear()
                    target.addAll(0, list)
                    if (row == 0 || featured?.visibility == View.GONE) featured?.bind(allowed.firstOrNull())
                }
            }
            override fun onFailure(e: Exception?) = ThreadUtils.runOnUiThread {
                if (view === root && isAdded) Toast.makeText(host(), error, Toast.LENGTH_SHORT).show()
            }
        })
    }

    override fun onItemClicked(itemHolder: Presenter.ViewHolder, item: Any?, rowHolder: RowPresenter.ViewHolder, row: Row) {
        if (profileId != LibraryStore.activeProfileId(host())) return
        if (row === continueRow && item != null) {
            val index = (continueRow?.adapter as? ArrayObjectAdapter)?.indexOf(item) ?: -1
            val entry = continueEntries.getOrNull(index) ?: return
            host().startActivity(Intent(host(), LibraryActivity::class.java)
                .putExtra(LibraryActivity.EXTRA_OPEN_KEY, entry.record.key.storageId))
            return
        }
        when (item) {
            is MediaCardPresenter.MediaCardItem -> {
                val card = itemHolder.view as? MediaCardPresenter.CustomImageCardView ?: return
                val media = item.media ?: return
                if (item.isLoading) return
                if (!LibraryStore.allows(host(), media)) return
                card.customSelectedSwatch?.let { media.color = it.rgb }
                val options = ActivityOptionsCompat.makeSceneTransitionAnimation(
                    host(), card.mainImageView, TVMediaDetailActivity.SHARED_ELEMENT_NAME
                ).toBundle()
                TVMediaDetailActivity.startActivity(host(), options, media)
            }
            is MorePresenter.MoreItem -> openMore(item)
        }
    }

    override fun onItemSelected(itemHolder: Presenter.ViewHolder?, item: Any?, rowHolder: RowPresenter.ViewHolder?, row: Row?) {
        val context = activity ?: return
        if (profileId != LibraryStore.activeProfileId(context)) return
        selectedRow = (row as? ListRow)?.headerItem?.id?.toInt() ?: -1
        when (selectedRow) {
            0, 2 -> providers.setCurrentProviderType(ProviderManager.PROVIDER_TYPE_MOVIE)
            1, 3 -> providers.setCurrentProviderType(ProviderManager.PROVIDER_TYPE_SHOW)
        }
        if (item is MediaCardPresenter.MediaCardItem && !item.isLoading) {
            featured?.bind(item.media)
        }
    }

    private fun openMore(item: MorePresenter.MoreItem) {
        when (item.id) {
            R.id.more_player_tests -> openPlayerTestDialog()
            R.id.more_item_settings -> TVPreferencesActivity.startActivity(host())
            R.id.plan3_library_item -> host().startActivity(Intent(host(), LibraryActivity::class.java))
            R.id.plan3_devices_item -> host().startActivity(Intent().setClassName(host(),
                "butter.droid.base.pairing.PairingActivity").putExtra("tv", true))
            R.id.movie_filter_genres -> Toast.makeText(host(), "Not implemented yet", Toast.LENGTH_LONG).show()
            else -> {
                val type = when (item.id) {
                    R.id.movie_filter_a_to_z, R.id.movie_filter_trending, R.id.movie_filter_release_date,
                    R.id.movie_filter_popular_now, R.id.movie_filter_year, R.id.movie_filter_top_rated -> ProviderManager.PROVIDER_TYPE_MOVIE
                    R.id.tvshow_filter_a_to_z, R.id.tvshow_filter_trending, R.id.tvshow_filter_last_updated,
                    R.id.tvshow_filter_popular_now, R.id.tvshow_filter_year, R.id.tvshow_filter_top_rated -> ProviderManager.PROVIDER_TYPE_SHOW
                    else -> return
                }
                val nav = item.navInfo ?: return
                providers.setCurrentProviderType(type)
                TVMediaGridActivity.startActivity(host(), nav.label, nav.filter, nav.order, null)
            }
        }
    }

    private fun openPlayerTestDialog() {
        val activity = host()
        val labels = resources.getStringArray(R.array.file_types)
        val files = resources.getStringArray(R.array.files)
        AlertDialog.Builder(activity).setTitle("Player Tests")
            .setNegativeButton("Cancel", null)
            .setSingleChoiceItems(labels, -1) { dialog, index ->
                dialog.dismiss()
                val location = files.getOrNull(index) ?: return@setSingleChoiceItems
                if (location == "dialog") {
                    val input = EditText(activity)
                    AlertDialog.Builder(activity).setView(input).setPositiveButton("Start") { _, _ ->
                        val media = Movie().apply { videoId = "dialogtestvideo"; title = "User input test video" }
                        TVVideoPlayerActivity.startActivity(activity, StreamInfo.forVideo(media, input.text.toString().trim()), 0)
                    }.show()
                } else {
                    val media = Movie().apply { videoId = "bigbucksbunny"; title = labels[index] }
                    TVVideoPlayerActivity.startActivity(activity, StreamInfo.forVideo(media, location))
                }
            }.show()
    }

    override fun onDestroyView() {
        featured?.release()
        featured = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        val host = activity ?: return
        val active = LibraryStore.activeProfileId(host)
        if (::movies.isInitialized && ::shows.isInitialized && profileId != active) {
            profileId = active
            ++continueGeneration
            continueRow?.let { rows.remove(it) }
            continueRow = null
            continueEntries = emptyList()
            movies.clear()
            shows.clear()
            featured?.clear()
            load(ProviderManager.PROVIDER_TYPE_SHOW, MediaProvider.Filters.Sort.YEAR, shows, 1, R.string.encountered_error)
            load(ProviderManager.PROVIDER_TYPE_MOVIE, MediaProvider.Filters.Sort.TRENDING, movies, 0, R.string.movies_error)
        }
        refreshContinue(host)
        butter.droid.tv.service.WatchNextPublisher.sync(host)
    }

    private fun refreshContinue(context: android.content.Context) {
        if (!::rows.isInitialized) return
        val request = ++continueGeneration
        val profile = LibraryStore.activeProfileId(context)
        libraryWorker.execute {
            val entries = LibraryStore.entries(context, profile)
                .filter { it.record.continueWatching && !it.record.deleted && it.info?.getMedia() != null }
                .take(20)
            activity?.runOnUiThread {
                if (!isAdded || view == null || request != continueGeneration ||
                    profile != LibraryStore.activeProfileId(context)) return@runOnUiThread
                continueRow?.let { rows.remove(it) }
                continueRow = null
                continueEntries = entries
                if (entries.isNotEmpty()) {
                    val cards = ArrayObjectAdapter(MediaCardPresenter(host()))
                    entries.forEach { entry ->
                        entry.info?.getMedia()?.let { cards.add(MediaCardPresenter.MediaCardItem(it)) }
                    }
                    val row = ListRow(HeaderItem(100, getString(R.string.plan3_continue)), cards)
                    continueRow = row
                    rows.add(0, row)
                }
            }
        }
    }

    private companion object {
        val libraryWorker = Executors.newSingleThreadExecutor()
    }
}
