// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response

import android.content.Context
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.response.models.Response
import butter.droid.base.providers.media.response.models.movies.Movie as MovieDto
import butter.droid.base.providers.media.response.models.movies.Torrents
import butter.droid.base.providers.subs.SubsProvider
import com.fasterxml.jackson.databind.ObjectMapper
import timber.log.Timber
import java.io.IOException

class MovieResponse(items: List<MovieDto>) : Response<MovieDto>(items) {
    override fun formatListForPopcorn(
        context: Context, existingList: ArrayList<Media>, mediaProvider: MediaProvider, subsProvider: SubsProvider?
    ): ArrayList<Media> {
        val mapper = ObjectMapper()
        for (item in responseItems) {
            val movie = Movie().apply {
                videoId = item.getImdbId()
                imdbId = videoId
                title = item.getTitle()
                year = item.getYear()
                genre = formatGenres(item.getGenres())
                rating = item.getRating()?.getPercentage()?.let { (it / 10.0).toString() }
                trailer = item.getTrailer()
                runtime = item.getRuntime()
                synopsis = item.getSynopsis()
                certification = item.getCertification()
                item.getImages()?.getPoster().catalogImage()?.let {
                    image = it
                    fullImage = it.replace("w500", "w1280")
                }
                item.getImages()?.getFanart().catalogImage()?.let { headerImage = it.replace("w500", "original") }
            }
            item.getTorrents()?.let { node ->
                try {
                    val torrents = mapper.treeToValue(node, Torrents::class.java)
                    for ((language, values) in torrents.getLanguages()) {
                        val sources = HashMap<String, Media.Torrent>()
                        for ((quality, source) in values.getQualities()) {
                            sources[quality] = Media.Torrent(source.getUrl(), source.getFile(), source.getSeeds(), source.getPeers())
                        }
                        movie.torrents?.put(language, sources)
                    }
                } catch (e: IOException) {
                    Timber.w(e, "Invalid movie torrent metadata")
                }
            }
            applyTranslation(context, movie, item.getLocale()) { movie.synopsis = it }
            existingList.add(movie)
        }
        return existingList
    }
}
