// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response.models

import android.content.Context
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.subs.SubsProvider

abstract class DetailsResponse<T : ResponseItem> {
    abstract fun formatDetailForPopcorn(
        context: Context, responseItem: T, mediaProvider: MediaProvider, subsProvider: SubsProvider?
    ): ArrayList<Media>
}
