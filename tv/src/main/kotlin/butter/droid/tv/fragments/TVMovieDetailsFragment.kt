// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import androidx.leanback.widget.Action
import butter.droid.base.content.preferences.DefaultQuality
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.manager.youtube.YouTubeManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.MoviesProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.tv.presenters.MovieDetailsDescriptionPresenter
import butter.droid.tv.ui.TVStreamPicker
import javax.inject.Inject

class TVMovieDetailsFragment : TVBaseDetailsFragment() {
    @Inject lateinit var providers: ProviderManager
    @Inject lateinit var youtube: YouTubeManager
    private val movie get() = mediaItem as Movie
    private var streamPicker: TVStreamPicker? = null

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
        val qualities = DefaultQuality.prioritize(host, TVStreamPicker.DEFAULT_QUALITIES) { it }
        val cached = movie.torrents.orEmpty().flatMap { (language, qualities) ->
            qualities.map { (quality, torrent) -> (if (language == "und") quality else "$language · $quality") to torrent }
        }
        val best = butter.droid.base.utils.StreamRecommendations.recommended(host, cached, { it.second }, { it.first }, movie.originalLanguage)
        val height = best?.let { butter.droid.base.providers.media.StreamOptions.resolution(it.first) ?: it.second.quality }
        val autoLabel = if (height != null) getString(butter.droid.base.R.string.adaptive_quality,
            when (height) { "1440p" -> "2K"; "2160p" -> "4K"; "4320p" -> "8K"; else -> height })
            else butter.droid.base.utils.StreamRecommendations.automaticLabel(host)
        addAction(WatchAction(qualities.size.toLong() + 1, getString(butter.droid.base.R.string.adaptive_all_versions), null))
        addAction(WatchAction(100L, autoLabel, "__auto__"))
        qualities.forEachIndexed { index, quality ->
            val label = TVStreamPicker.qualityLabel(host, quality)
            addAction(WatchAction(index.toLong(), getString(R.string.tv_stream_watch_quality, label), quality))
        }
        if (!movie.trailer.isNullOrBlank()) {
            addAction(TrailerAction(qualities.size.toLong() + 2, getString(R.string.watch), getString(R.string.trailer)))
        }
    }

    override fun onActionClicked(action: Action) {
        val host = activity ?: return
        if (!LibraryStore.allows(host, movie)) return
        if (handleLibraryAction(action)) return
        if (action.id == SIMILAR_ACTION) {
            TVSearchActivity.startSimilar(host, mediaItem)
            return
        }
        when (action) {
            is WatchAction -> openQuality(action.quality)
            is TrailerAction -> {
                val trailer = movie.trailer ?: return
                if (youtube.isYouTubeUrl(trailer)) youtube.openVideo(host, trailer)
                else TVVideoPlayerActivity.startActivity(host, StreamInfo.forVideo(movie, trailer))
            }
        }
    }

    private fun openQuality(quality: String?) {
        val host = activity ?: return
        val current = movie
        if (!LibraryStore.allows(host, current)) return
        val profileId = LibraryStore.activeProfileId(host)
        streamPicker?.dismiss()
        val picker = TVStreamPicker(
            host, current.title.orEmpty(),
            onRequest = { target ->
                val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_MOVIE) as? MoviesProvider
                if (provider == null) {
                    target.setError()
                    null
                }
                else provider.getMovieStreams(current, object : MoviesProvider.MovieStreamsCallback {
                    override fun onSuccess(streams: Map<String, Media.Torrent>) = ThreadUtils.runOnUiThread {
                        target.setStreams(streams)
                    }
                    override fun onFailure(e: Exception) = ThreadUtils.runOnUiThread { target.setError() }
                })
            },
            canPlay = {
                isAdded && activity === host && LibraryStore.activeProfileId(host) == profileId &&
                    LibraryStore.allows(host, current)
            },
            originalLanguage = current.originalLanguage,
            onPlay = { choice ->
                if (!isAdded || activity !== host || !LibraryStore.allows(host, current)) {
                    Unit
                } else if (!NetworkUtils.isNetworkConnected(host)) {
                    Toast.makeText(host, R.string.network_message, Toast.LENGTH_SHORT).show()
                } else {
                    val torrent = choice.torrent
                    val subtitle = PrefUtils.get(host, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
                    val qualityLabel = torrent.quality?.takeIf(String::isNotBlank) ?: choice.key
                    val info = StreamInfo(current, null, torrent.url, torrent.file, subtitle, qualityLabel)
                    if (choice.automatic) info.markAutomatic()
                    TVStreamLoadingActivity.startActivity(host, info)
                }
            },
        )
        streamPicker = picker
        if (quality == "__auto__") {
            picker.playAutomatic()
        } else if (quality == null) {
            picker.showAll()
        } else {
            val anchor = view?.findFocus()?.takeIf { it.isAttachedToWindow }
            if (anchor == null || !picker.showAt(quality, anchor)) picker.show(quality)
        }
    }

    override fun onDestroyView() {
        streamPicker?.dismiss()
        streamPicker = null
        super.onDestroyView()
    }

    class WatchAction(id: Long, label: CharSequence, val quality: String?) : Action(id, label)
    class TrailerAction(id: Long, label: CharSequence, subtitle: CharSequence) : Action(id, label, subtitle)

    companion object {
        private const val SIMILAR_ACTION = 9103L
        @JvmStatic fun newInstance(media: Media): Fragment = TVMovieDetailsFragment().apply {
            arguments = Bundle().apply { putParcelable(EXTRA_ITEM, media) }
        }
    }
}
