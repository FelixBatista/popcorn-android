// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.torrent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import butter.droid.base.R

/** Resolves other installed applications that can open a torrent URI. */
class Magnet(private val context: Context, url: String?) {
    private var openIntent: Intent? = null

    constructor(context: Context, info: StreamInfo) : this(context, info.getTorrentUrl())

    init { setUrl(url) }

    @Suppress("DEPRECATION")
    fun setUrl(url: String?) {
        openIntent = null
        if (url.isNullOrEmpty()) return
        val uri = Uri.parse(url)
        val view = Intent(Intent.ACTION_VIEW, uri)
        val intents = context.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != context.packageName && !it.contains("pct.droid") }
            .distinct()
            .map { Intent(Intent.ACTION_VIEW, uri).setPackage(it) }
        if (intents.isNotEmpty()) {
            openIntent = Intent.createChooser(intents.first(), context.getString(R.string.open_with))
                .putExtra(Intent.EXTRA_INITIAL_INTENTS, intents.drop(1).toTypedArray())
        }
    }

    fun open(activity: Activity) { openIntent?.let(activity::startActivity) }
    fun canOpen() = openIntent != null
}
