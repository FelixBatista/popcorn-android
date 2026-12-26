// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response

import android.content.Context
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.response.models.Response
import butter.droid.base.providers.media.response.models.anime.Anime
import butter.droid.base.providers.subs.SubsProvider

class AnimeResponse(items: List<Anime>) : Response<Anime>(items) {
    override fun formatListForPopcorn(
        context: Context, existingList: ArrayList<Media>, mediaProvider: MediaProvider, subsProvider: SubsProvider?
    ): ArrayList<Media> {
        for (item in responseItems) {
            val media = when (item.getType()?.lowercase()) {
                "movie" -> Movie()
                "show" -> Show().apply {
                    title = item.getTitle()
                    videoId = item.getId()
                    seasons = item.getNumSeasons()
                    year = item.getYear()
                    image = item.getImages()?.getPoster().catalogImage()
                    headerImage = item.getImages()?.getFanart().catalogImage()
                }
                else -> continue
            }
            existingList.add(media)
        }
        return existingList
    }
}
