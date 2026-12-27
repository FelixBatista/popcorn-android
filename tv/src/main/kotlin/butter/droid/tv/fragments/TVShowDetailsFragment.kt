// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.fragments

import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.leanback.widget.Action
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ThreadUtils
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.utils.TVStreamAccess
import javax.inject.Inject

class TVShowDetailsFragment : TVBaseDetailsFragment() {
    @Inject lateinit var providers: ProviderManager
    private val show get() = mediaItem as Show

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

    override fun onDetailLoaded() {
        addLibraryActions()
        addAction(Action(SIMILAR_ACTION, getString(butter.droid.base.R.string.plan3_similar)))
        episodes(show.episodes) { episode -> selectEpisode(episode) }
    }

    private fun selectEpisode(episode: Episode) {
        val host = activity ?: return
        val current = show
        val profile = LibraryStore.activeProfileId(host)
        fun allowed() = isAdded && activity === host && show === current &&
            TVStreamAccess.allowsEpisode(host, current, episode, profile)
        watch(episode.title.orEmpty(), canPlay = ::allowed, request = { success, failure ->
            val provider = providers.getMediaProvider(ProviderManager.PROVIDER_TYPE_SHOW) as? TVProvider
            if (provider == null) { failure(); null }
            else {
                val cached = episode.torrents?.takeIf { it.isNotEmpty() }
                if (cached != null) { success(cached); null }
                else provider.getEpisodeStreams(current, episode, object : TVProvider.EpisodeStreamsCallback {
                    override fun onSuccess(streams: Map<String, Media.Torrent>) = ThreadUtils.runOnUiThread { success(streams) }
                    override fun onFailure(e: Exception) = ThreadUtils.runOnUiThread { failure() }
                })
            }
        }, onPlay = { choice ->
            if (allowed()) {
                val torrent = choice.torrent
                val subtitle = PrefUtils.get(host, Prefs.SUBTITLE_DEFAULT, SubsProvider.SUBTITLE_LANGUAGE_NONE)
                val quality = torrent.quality?.takeIf(String::isNotBlank) ?: choice.key
                TVStreamLoadingActivity.startActivity(host, StreamInfo(episode, current, torrent.url, torrent.file, subtitle, quality), current)
            }
        })
    }

    override fun onActionClicked(action: Action) {
        val host = activity ?: return
        if (!LibraryStore.allows(host, show) || handleLibraryAction(action)) return
        if (action.id == SIMILAR_ACTION) TVSearchActivity.startSimilar(host, mediaItem)
    }

    companion object {
        private const val SIMILAR_ACTION = 9103L
        @JvmStatic fun newInstance(media: Media): Fragment = TVShowDetailsFragment().apply {
            arguments = Bundle().apply { putParcelable(EXTRA_ITEM, media) }
        }
    }
}
