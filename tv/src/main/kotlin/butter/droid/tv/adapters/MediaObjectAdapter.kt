// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.adapters

import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.Presenter
import butter.droid.base.providers.media.models.Media

/** Uses Leanback's own storage and change notifications. */
class MediaObjectAdapter(presenter: Presenter) : ArrayObjectAdapter(presenter) {
    var lastPage = -1
    @get:JvmName("getIsUpdating") @set:JvmName("setIsUpdating")
    var isUpdating = false
    val count get() = size()
    fun add(media: Media) = super.add(media)
    fun add(index: Int, media: Media) = super.add(index, media)
}
