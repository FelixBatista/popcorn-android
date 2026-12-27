// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.fragments

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.leanback.widget.Action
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

    override fun onDetailLoaded() {
        val host = activity ?: return
        val current = movie
        val profile = LibraryStore.activeProfileId(host)
        watch(current.title.orEmpty(), canPlay = {
            isAdded && activity === host && mediaItem === current && LibraryStore.activeProfileId(host) == profile &&
                LibraryStore.allows(host, current)
        }, request = { success, failure ->
            val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_MOVIE) as? MoviesProvider
            if (provider == null) { failure(); null }
            else provider.getMovieStreams(current, object : MoviesProvider.MovieStreamsCallback {
                override fun onSuccess(streams: Map<String, Media.Torrent>) = ThreadUtils.runOnUiThread { success(streams) }
                override fun onFailure(e: Exception) = ThreadUtils.runOnUiThread { failure() }
            })
        }, onPlay = { choice ->
            if (isAdded && activity === host && LibraryStore.activeProfileId(host) == profile && LibraryStore.allows(host, current)) {
                if (!NetworkUtils.isNetworkConnected(host)) Toast.makeText(host, R.string.network_message, Toast.LENGTH_SHORT).show()
                else {
                    val torrent = choice.torrent
                    val subtitle = PrefUtils.get(host, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
                    val quality = torrent.quality?.takeIf(String::isNotBlank) ?: choice.key
                    TVStreamLoadingActivity.startActivity(host, StreamInfo(current, null, torrent.url, torrent.file, subtitle, quality))
                }
            }
        })
        addLibraryActions()
        addAction(Action(SIMILAR_ACTION, getString(butter.droid.base.R.string.plan3_similar)))
        if (!current.trailer.isNullOrBlank()) addAction(Action(TRAILER_ACTION, getString(R.string.trailer)))
    }

    override fun onActionClicked(action: Action) {
        val host = activity ?: return
        if (!LibraryStore.allows(host, movie) || handleLibraryAction(action)) return
        when (action.id) {
            SIMILAR_ACTION -> TVSearchActivity.startSimilar(host, mediaItem)
            TRAILER_ACTION -> movie.trailer?.let { trailer ->
                if (youtube.isYouTubeUrl(trailer)) youtube.openVideo(host, trailer)
                else TVVideoPlayerActivity.startActivity(host, StreamInfo.forVideo(movie, trailer))
            }
        }
    }

    companion object {
        private const val SIMILAR_ACTION = 9103L
        private const val TRAILER_ACTION = 9104L
        @JvmStatic fun newInstance(media: Media): Fragment = TVMovieDetailsFragment().apply {
            arguments = Bundle().apply { putParcelable(EXTRA_ITEM, media) }
        }
    }
}
