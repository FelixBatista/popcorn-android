// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie

class MovieDetailsDescriptionPresenter : AbstractDetailsDescriptionPresenter() {
    override fun onBindDescription(holder: ViewHolder, item: Any) {
        val media = item as? Media
        holder.title.text = media?.title
        holder.subtitle.text = listOfNotNull(media?.year, media?.genre, media?.rating?.let { "★ $it" }).joinToString("  ·  ")
        holder.body.text = (media as? Movie)?.synopsis
    }
}
