// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response

import android.content.Context
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.response.models.Response
import butter.droid.base.providers.media.response.models.shows.Show as ShowDto
import butter.droid.base.providers.subs.SubsProvider

class TVResponse(items: List<ShowDto>) : Response<ShowDto>(items) {
    override fun formatListForPopcorn(
        context: Context, existingList: ArrayList<Media>, mediaProvider: MediaProvider, subsProvider: SubsProvider?
    ): ArrayList<Media> {
        for (item in responseItems) {
            val show = Show().apply {
                title = item.getTitle()
                videoId = item.getImdbId()
                seasons = item.getNumSeasons()
                tvdbId = item.getTvdbId()
                year = item.getYear()
                item.getImages()?.getPoster().catalogImage()?.let {
                    image = it
                    fullImage = it.replace("w500", "w1280")
                }
                item.getImages()?.getFanart().catalogImage()?.let { headerImage = it.replace("w500", "original") }
            }
            applyTranslation(context, show, item.getLocale()) { show.synopsis = it }
            existingList.add(show)
        }
        return existingList
    }
}
