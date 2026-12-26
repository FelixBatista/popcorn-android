// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.content.Context
import butter.droid.base.utils.PrefUtils

object DefaultQuality {
    @JvmStatic fun get(context: Context, availableQualities: List<String>): String {
        val preferred = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "720p")
        return preferred.takeIf { it in availableQualities }
            ?: listOf("720p", "480p", "1080p").firstOrNull { it in availableQualities }
            ?: preferred
    }
}
