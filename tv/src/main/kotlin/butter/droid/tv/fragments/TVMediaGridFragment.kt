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
import butter.droid.base.utils.StringUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.presenters.MediaCardPresenter
import butter.droid.tv.utils.BackgroundUpdater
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
        load()
    }

    private fun load() {
        val target = grid ?: return
        val root = view ?: return
        val filters = MediaProvider.Filters(callback?.getFilters() ?: return).apply { this.page = this@TVMediaGridFragment.page }
        if (loading || !hasMore) return
        val provider = providerManager.currentMediaProvider ?: return
        loading = true
        provider.getList(null, filters, object : MediaProvider.Callback {
            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                val result = MediaCardPresenter.convertMediaToOverview(items.orEmpty())
                ThreadUtils.runOnUiThread {
                    if (view !== root || grid !== target) return@runOnUiThread
                    loading = false
                    hasMore = result.isNotEmpty()
                    if (hasMore) {
                        page++
                        target.addAll(target.size(), result)
                    }
                }
            }

            override fun onFailure(e: Exception?) = ThreadUtils.runOnUiThread {
                if (view !== root || grid !== target) return@runOnUiThread
                loading = false
                hasMore = false
                Toast.makeText(activity ?: return@runOnUiThread, R.string.encountered_error, Toast.LENGTH_SHORT).show()
            }
        })
    }

    override fun onItemClicked(itemViewHolder: Presenter.ViewHolder, item: Any?,
                               rowViewHolder: RowPresenter.ViewHolder, row: Row) {
        val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return
        val card = itemViewHolder.view as? MediaCardPresenter.CustomImageCardView ?: return
        card.customSelectedSwatch?.let { media.color = it.rgb }
        val options = ActivityOptionsCompat.makeSceneTransitionAnimation(
            checkNotNull(activity), card.mainImageView, TVMediaDetailActivity.SHARED_ELEMENT_NAME
        ).toBundle()
        TVMediaDetailActivity.startActivity(checkNotNull(activity), options, media)
    }

    override fun onItemSelected(itemViewHolder: Presenter.ViewHolder?, item: Any?,
                                rowViewHolder: RowPresenter.ViewHolder?, row: Row?) {
        val media = (item as? MediaCardPresenter.MediaCardItem)?.media ?: return
        background?.updateBackgroundAsync(media.headerImage)
        val target = grid ?: return
        val position = target.indexOf(item)
        if (position >= 0 && position >= target.size() - COLUMNS * 3 && !loading && hasMore) load()
    }

    override fun onDestroyView() {
        background?.destroy()
        background = null
        grid = null
        loading = false
        super.onDestroyView()
    }

    override fun onDetach() {
        callback = null
        super.onDetach()
    }

    companion object {
        private const val COLUMNS = 6
        @JvmStatic fun newInstance() = TVMediaGridFragment()
    }
}
