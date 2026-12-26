// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.os.Build
import androidx.annotation.RequiresApi

/** Checks access to the TV provider before offering launcher integration. */
object WatchNextSupport {
    fun available(context: Context): Boolean = supported(Build.VERSION.SDK_INT) {
        context.checkCallingOrSelfPermission("com.android.providers.tv.permission.WRITE_EPG_DATA") ==
            PackageManager.PERMISSION_GRANTED && query(context)
    }

    internal fun supported(apiLevel: Int, query: () -> Boolean): Boolean =
        apiLevel >= 26 && runCatching(query).getOrDefault(false)

    @RequiresApi(26)
    private fun query(context: Context): Boolean =
        context.contentResolver.query(TvContract.WatchNextPrograms.CONTENT_URI, arrayOf("_id"), null, null, null)
            ?.use { true } ?: false
}
