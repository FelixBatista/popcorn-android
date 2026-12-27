// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import butter.droid.base.providers.media.models.Show

class ShowDetailsDescriptionPresenter : AbstractDetailsDescriptionPresenter() {
    override fun onBindDescription(holder: ViewHolder, item: Any) {
        val show = item as? Show
        holder.title.text = show?.title
        holder.subtitle.text = listOfNotNull(show?.year, show?.genre, show?.rating?.let { "★ $it" }).joinToString("  ·  ")
        holder.body.text = show?.synopsis
    }
}
