// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.content.Context
import butter.droid.base.utils.PrefUtils

object DefaultQuality {
    @JvmStatic fun get(context: Context, availableQualities: List<String>): String {
        val preferred = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "720p")
        return choose(preferred, availableQualities) ?: preferred
    }

    /** Returns the matching available label, or null when no known quality is present. */
    fun choose(preferred: String, availableQualities: List<String>): String? =
        (listOf(preferred, "720p", "480p", "1080p")).firstNotNullOfOrNull { candidate ->
            availableQualities.firstOrNull { it.equals(candidate, ignoreCase = true) }
        }

    fun <T> prioritize(context: Context, items: List<T>, quality: (T) -> String): List<T> =
        prioritize(PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "720p"), items, quality)

    /** Keeps the original order within the preferred and remaining sources. */
    fun <T> prioritize(preferred: String, items: List<T>, quality: (T) -> String): List<T> {
        val selected = choose(preferred, items.map(quality)) ?: return items
        val (matching, remaining) = items.partition { quality(it).equals(selected, ignoreCase = true) }
        return matching + remaining
    }
}
