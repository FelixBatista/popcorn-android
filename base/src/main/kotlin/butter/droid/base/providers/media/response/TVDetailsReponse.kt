// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response

import android.content.Context
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.response.models.DetailsResponse
import butter.droid.base.providers.media.response.models.shows.ShowDetails
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.utils.PrefUtils

class TVDetailsReponse : DetailsResponse<ShowDetails>() {
    override fun formatDetailForPopcorn(
        context: Context, responseItem: ShowDetails, mediaProvider: MediaProvider, subsProvider: SubsProvider?
    ): ArrayList<Media> {
        val item = responseItem
        val show = Show().apply {
            title = item.getTitle()
            videoId = item.getImdbId()
            imdbId = videoId
            tvdbId = item.getTvdbId()
            seasons = item.getNumSeasons()
            year = item.getYear()
            item.getImages()?.getPoster().catalogImage()?.let {
                image = it.replace("/posters/", "/_cache/posters/")
                fullImage = it
            }
            item.getImages()?.getFanart().catalogImage()?.let { headerImage = it.replace("/original/", "/medium/") }
            status = when (item.getStatus()?.lowercase()) {
                "ended" -> Show.Status.ENDED
                "returning series", "in production" -> Show.Status.CONTINUING
                "canceled" -> Show.Status.CANCELED
                else -> Show.Status.UNKNOWN
            }
            country = item.getCountry()
            network = item.getNetwork()
            synopsis = item.getSynopsis()
            runtime = item.getRuntime()
            airDay = item.getAirDay()
            airTime = item.getAirTime()
            rating = item.getRating()?.getPercentage()?.let { (it / 10.0).toString() }
            genre = formatGenres(item.getGenres())
        }
        applyTranslation(context, show, item.getLocale()) { show.synopsis = it }
        for (entry in item.getEpisodes().orEmpty()) {
            val episode = Episode().apply {
                showName = show.title
                dateBased = entry.isDateBased()
                aired = entry.getFirstAired()
                title = entry.getTitle()
                overview = entry.getOverview()
                season = entry.getSeason()
                episode = entry.getEpisode()
                videoId = "${show.videoId}${season}${episode}"
                imdbId = show.imdbId
                image = show.headerImage
                fullImage = show.headerImage
                headerImage = show.headerImage
            }
            entry.getTorrents()?.getQualities()?.forEach { (quality, source) ->
                if (quality != "0") episode.torrents?.put(quality, Media.Torrent(source.getUrl(), source.getFile(), source.getSeeds(), source.getPeers()))
            }
            entry.getLocale()?.let { locale ->
                locale.getTitle()?.takeIf(String::isNotEmpty)?.let {
                    if (PrefUtils.get(context, Prefs.TRANSLATE_EPISODES, true)) episode.title = it
                }
                locale.getOverview()?.takeIf(String::isNotEmpty)?.let {
                    if (PrefUtils.get(context, Prefs.TRANSLATE_SYNOPSIS, true)) episode.overview = it
                }
            }
            show.episodes.add(episode)
        }
        return arrayListOf(show)
    }
}
