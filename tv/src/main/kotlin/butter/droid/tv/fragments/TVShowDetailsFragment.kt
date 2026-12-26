// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.app.AlertDialog
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import androidx.leanback.widget.Action
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import butter.droid.base.utils.StreamRecommendations
import butter.droid.base.utils.LibraryStore
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.presenters.ShowDetailsDescriptionPresenter
import butter.droid.tv.presenters.showdetail.EpisodeCardPresenter
import javax.inject.Inject

class TVShowDetailsFragment : TVBaseDetailsFragment(), EpisodeCardPresenter.Listener {
    @Inject lateinit var providers: ProviderManager
    private val show get() = mediaItem as Show
    private var loadingEpisode = false
    private var request = 0
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TVButterApplication.getAppContext().component.inject(this)
    }

    override fun loadDetails(callback: MediaProvider.Callback) {
        val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW)
        if (provider is TVProvider) provider.getDetailMetadata(arrayListOf(show), 0, callback)
        else if (provider != null) provider.getDetail(arrayListOf(show), 0, callback)
        else callback.onFailure(IllegalStateException("Show provider unavailable"))
    }

    override fun detailPresenter(): AbstractDetailsDescriptionPresenter = ShowDetailsDescriptionPresenter()

    override fun onDetailLoaded() {
        addLibraryActions()
        addAction(Action(SIMILAR_ACTION, getString(butter.droid.base.R.string.plan3_similar)))
        if (show.episodes.isNotEmpty()) addAction(Action(1, getString(R.string.tv_browse_episodes)))
        show.episodes.groupBy { it.season }.toSortedMap(reverseOrder()).forEach { (season, episodes) ->
            val presenter = EpisodeCardPresenter(requireActivity()).apply { setOnClickListener(this@TVShowDetailsFragment) }
            val cards = ArrayObjectAdapter(presenter)
            episodes.sortedBy { it.episode }.forEach(cards::add)
            rows.add(ListRow(HeaderItem(season.toLong(), "Season $season"), cards))
        }
    }

    override fun onActionClicked(action: Action) {
        val host = activity ?: return
        if (!LibraryStore.allows(host, show)) return
        if (handleLibraryAction(action)) return
        if (action.id == SIMILAR_ACTION) {
            activity?.let { TVSearchActivity.startSimilar(it, mediaItem) }
            return
        }
        if (action.id == 1L) setSelectedPosition(1, true)
    }

    override fun onEpisodeClicked(episode: Episode) {
        val host = activity ?: return
        if (!LibraryStore.allows(host, episode)) return
        if (loadingEpisode) return
        if (!episode.torrents.isNullOrEmpty()) {
            showStreams(episode)
            return
        }
        val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW) as? TVProvider ?: return
        loadingEpisode = true
        val token = ++request
        provider.getEpisodeStreams(show, episode, object : TVProvider.EpisodeStreamsCallback {
            override fun onSuccess(streams: Map<String, Media.Torrent>) = ThreadUtils.runOnUiThread {
                if (token != request || !isAdded || view == null || host.isFinishing) return@runOnUiThread
                loadingEpisode = false
                showStreams(episode)
            }
            override fun onFailure(e: Exception) = ThreadUtils.runOnUiThread {
                if (token != request || !isAdded || view == null) return@runOnUiThread
                loadingEpisode = false
                Toast.makeText(host, R.string.no_video_found, Toast.LENGTH_LONG).show()
            }
        })
    }

    private fun showStreams(episode: Episode) {
        val host = activity ?: return
        val choices = StreamRecommendations.order(host, episode.torrents.orEmpty().entries.sortedBy { it.key }, { it.value }) {
            it.value.quality?.takeIf(String::isNotEmpty) ?: it.key
        }
        if (choices.size == 1) {
            select(episode, choices.first())
        } else if (choices.isNotEmpty()) {
            dialog?.dismiss()
            dialog = AlertDialog.Builder(host).setTitle(R.string.choose_quality)
                .setItems(choices.map { it.key }.toTypedArray()) { _, index -> select(episode, choices[index]) }.show()
        } else Toast.makeText(host, R.string.no_video_found, Toast.LENGTH_LONG).show()
    }

    private fun select(episode: Episode, source: Map.Entry<String, Media.Torrent>) {
        val host = activity ?: return
        if (!LibraryStore.allows(host, episode)) return
        val subtitle = PrefUtils.get(host, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
        val info = StreamInfo(episode, show, source.value.url, source.value.file, subtitle, source.key)
        TVStreamLoadingActivity.startActivity(host, info, show)
    }

    override fun onDestroyView() {
        request++
        loadingEpisode = false
        dialog?.dismiss()
        dialog = null
        super.onDestroyView()
    }

    companion object {
        private const val SIMILAR_ACTION = 9103L
        @JvmStatic fun newInstance(media: Media): Fragment = TVShowDetailsFragment().apply {
            arguments = Bundle().apply { putParcelable(EXTRA_ITEM, media) }
        }
    }
}
