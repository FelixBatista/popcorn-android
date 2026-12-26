// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models

/** Base type for the catalog API's response models. */
open class ResponseItem {
    @JvmField var title: String? = null
    private var idValue: String? = null

    open fun getId(): String? = idValue
    open fun setId(id: String?) { idValue = id }
    open fun getTitle(): String? = title
    open fun setTitle(title: String?) { this.title = title }
}
