// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.net.ConnectivityManager
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.torrent.DownloadItem
import org.popcorntime.shared.SmartDownloadBudget
import org.popcorntime.shared.SmartDownloadCandidate
import org.popcorntime.shared.SmartDownloadDecision
import org.popcorntime.shared.SmartDownloadPolicy

/** Opt-in scheduling policy. The torrent service remains the owner of the actual files. */
object SmartDownloads {
    const val ENABLED = "plan3_smart_downloads"
    const val ALLOW_METERED = "plan3_smart_downloads_metered"
    const val QUOTA_GIB = "plan3_smart_downloads_quota_gib"

    fun enabled(context: Context) = PrefUtils.get(context, ENABLED, false)

    fun candidate(item: DownloadItem, profile: String) = SmartDownloadCandidate(
        profile, item.mediaKey(), item.editionKey(), item.getSizeBytes().takeIf { it > 0 },
    )

    fun decision(context: Context, item: DownloadItem, profile: String, queue: List<DownloadItem>): SmartDownloadDecision {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val metered = runCatching { connectivity?.isActiveNetworkMetered ?: true }.getOrDefault(true)
        val others = queue.filter { it !== item }
        val automaticBytes = others.filter { it.isAutomatic() && it.getProfileId() == profile }
            .fold(0L) { total, entry ->
                val size = entry.getSizeBytes().coerceAtLeast(0)
                if (Long.MAX_VALUE - total < size) Long.MAX_VALUE else total + size
            }
        val budget = SmartDownloadBudget(
            enabled(context), NetworkUtils.isNetworkConnected(context), metered,
            PrefUtils.get(context, ALLOW_METERED, false),
            StorageUtils.getDownloadDirectory(context).usableSpace,
            automaticBytes, PrefUtils.get(context, QUOTA_GIB, 2).coerceIn(1, 100) * 1024L * 1024 * 1024,
        )
        val existing = others.filter { it.getProfileId() == profile && it.getStatus() != DownloadItem.ERROR }
            .map { candidate(it, profile).key }.toSet()
        return SmartDownloadPolicy.evaluate(candidate(item, profile), budget, existing)
    }
}
