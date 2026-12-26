// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response

import android.content.Context
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.response.models.DetailsResponse
import butter.droid.base.providers.media.response.models.anime.AnimeDetails
import butter.droid.base.providers.subs.SubsProvider

class AnimeDetailsReponse : DetailsResponse<AnimeDetails>() {
    override fun formatDetailForPopcorn(
        context: Context, responseItem: AnimeDetails, mediaProvider: MediaProvider, subsProvider: SubsProvider?
    ): ArrayList<Media> {
        val item = responseItem
        val media: Media = if (item.getType().equals("show", ignoreCase = true)) Show().apply {
            seasons = item.getNumSeasons()
            runtime = item.getRuntime()
            synopsis = item.getSynopsis()
            title = item.getTitle()
            videoId = item.getId()
            imdbId = "mal-$videoId"
            headerImage = item.getImages()?.getFanart().catalogImage()
            status = when (item.getStatus()?.lowercase()) {
                "finished airing" -> Show.Status.ENDED
                "currently airing" -> Show.Status.CONTINUING
                "not aired yet", "not aird yet" -> Show.Status.NOT_AIRED_YET
                else -> Show.Status.UNKNOWN
            }
            val showTitle = title
            val showId = videoId
            val episodesByNumber = sortedMapOf<Int, Episode>()
            for (entry in item.getEpisodes().orEmpty()) {
                val seasonNumber = entry.getSeason()?.toIntOrNull() ?: continue
                val episodeNumber = entry.getEpisode()?.toIntOrNull() ?: continue
                val episode = Episode().apply {
                    showName = showTitle
                    dateBased = false
                    aired = -1
                    title = entry.getTitle()
                    overview = entry.getOverview()
                    season = seasonNumber
                    episode = episodeNumber
                    videoId = "$showId${season}${episode}"
                    imdbId = "mal-${item.getId()}"
                    image = item.getImages()?.getFanart().catalogImage()
                    fullImage = image
                    headerImage = image
                }
                entry.getTorrents()?.getQualities()?.forEach { (quality, source) ->
                    if (quality != "0") episode.torrents?.put(quality, Media.Torrent(source.getUrl(), source.getFile(), source.getSeeds(), source.getPeers()))
                }
                episodesByNumber[episodeNumber] = episode
            }
            episodes.addAll(episodesByNumber.values)
        } else Movie()
        media.title = item.getTitle()
        media.videoId = item.getId()
        media.imdbId = "mal-${media.videoId}"
        media.year = item.getYear()
        item.getImages()?.getPoster().catalogImage()?.let { media.image = it; media.fullImage = it }
        item.getImages()?.getFanart().catalogImage()?.let { media.headerImage = it }
        media.genre = item.getGenres()?.firstOrNull()
        media.rating = item.getRating()?.getPercentage()?.let { (it / 10.0).toString() }
        return arrayListOf(media)
    }
}
