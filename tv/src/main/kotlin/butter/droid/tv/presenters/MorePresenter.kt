// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import android.content.Context
import android.view.ViewGroup
import androidx.leanback.widget.Presenter
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.StringUtils

class MorePresenter(@Suppress("UNUSED_PARAMETER") context: Context) : Presenter() {
    data class MoreItem(val id: Int, val title: String, val icon: Int, val navInfo: MediaProvider.NavInfo?) {
        val displayTitle: String get() = StringUtils.capWords(title.lowercase(LocaleUtils.getCurrent()))
    }
    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder = ViewHolder(MoreCardView(parent.context))
    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val entry = item as MoreItem
        (holder.view as MoreCardView).apply { setTitleText(entry.displayTitle); setImageResource(entry.icon) }
    }
    override fun onUnbindViewHolder(holder: ViewHolder) = Unit
}
