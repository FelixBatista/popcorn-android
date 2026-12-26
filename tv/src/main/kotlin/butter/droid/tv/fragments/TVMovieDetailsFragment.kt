// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import androidx.leanback.widget.Action
import butter.droid.base.ButterApplication
import butter.droid.base.utils.StreamRecommendations
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.manager.youtube.YouTubeManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.tv.presenters.MovieDetailsDescriptionPresenter
import javax.inject.Inject

class TVMovieDetailsFragment : TVBaseDetailsFragment() {
    @Inject lateinit var providers: ProviderManager
    @Inject lateinit var youtube: YouTubeManager
    private val movie get() = mediaItem as Movie

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TVButterApplication.getAppContext().component.inject(this)
    }

    override fun loadDetails(callback: MediaProvider.Callback) {
        providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_MOVIE)?.getDetail(arrayListOf(movie), 0, callback)
            ?: callback.onFailure(IllegalStateException("Movie provider unavailable"))
    }

    override fun detailPresenter(): AbstractDetailsDescriptionPresenter = MovieDetailsDescriptionPresenter()

    override fun onDetailLoaded() {
        addLibraryActions()
        addAction(Action(SIMILAR_ACTION, getString(butter.droid.base.R.string.plan3_similar)))
        val host = activity ?: return
        val language = PrefUtils.get(host, Prefs.LOCALE, ButterApplication.getSystemLanguage())
        val content = PrefUtils.get(host, Prefs.CONTENT_LOCALE, language)
        val locale = LocaleUtils.toLocale(content).language
        val sources = movie.torrents.orEmpty().let { it[locale] ?: it.values.firstOrNull() }.orEmpty()
        val ordered = StreamRecommendations.order(host, sources.entries.sortedBy { it.key }, { it.value }) {
            it.value.quality?.takeIf(String::isNotEmpty) ?: it.key
        }
        ordered.forEachIndexed { index, (quality, torrent) ->
            addAction(WatchAction(index.toLong(), getString(R.string.watch), quality, torrent))
        }
        if (!movie.trailer.isNullOrBlank()) {
            addAction(TrailerAction(sources.size.toLong() + 1, getString(R.string.watch), getString(R.string.trailer)))
        }
    }

    override fun onActionClicked(action: Action) {
        val current = activity ?: return
        if (!LibraryStore.allows(current, movie)) return
        if (handleLibraryAction(action)) return
        if (action.id == SIMILAR_ACTION) {
            activity?.let { TVSearchActivity.startSimilar(it, mediaItem) }
            return
        }
        val host = activity ?: return
        when (action) {
            is WatchAction -> {
                if (!NetworkUtils.isNetworkConnected(host)) {
                    Toast.makeText(host, R.string.network_message, Toast.LENGTH_SHORT).show()
                    return
                }
                val subtitle = PrefUtils.get(host, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
                val info = StreamInfo(movie, null, action.torrent.url, action.torrent.file, subtitle, action.label2.toString())
                TVStreamLoadingActivity.startActivity(host, info)
            }
            is TrailerAction -> {
                val trailer = movie.trailer ?: return
                if (youtube.isYouTubeUrl(trailer)) youtube.openVideo(host, trailer)
                else TVVideoPlayerActivity.startActivity(host, StreamInfo.forVideo(movie, trailer))
            }
        }
    }

    class WatchAction(id: Long, label: CharSequence, quality: CharSequence, val torrent: Media.Torrent) :
        Action(id, label, quality)
    class TrailerAction(id: Long, label: CharSequence, subtitle: CharSequence) : Action(id, label, subtitle)

    companion object {
        private const val SIMILAR_ACTION = 9103L
        @JvmStatic fun newInstance(media: Media): Fragment = TVMovieDetailsFragment().apply {
            arguments = Bundle().apply { putParcelable(EXTRA_ITEM, media) }
        }
    }
}
