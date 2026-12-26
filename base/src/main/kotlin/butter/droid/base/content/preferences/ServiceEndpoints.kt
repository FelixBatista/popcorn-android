// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.content.Context
import android.content.SharedPreferences
import butter.droid.base.BuildConfig
import butter.droid.base.utils.LibraryStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Stores the HTTPS catalog and stream resolver endpoints chosen by the user. */
object ServiceEndpoints {
    private const val STORE = "service_endpoints"
    private const val CATALOG = "catalog"
    private const val STREAMS = "streams"
    private const val ANIME = "anime"
    private const val SUBTITLE_KEY = "subtitle_api_key"

    @JvmStatic fun defaultCatalog() = BuildConfig.CINEMETA_URL
    @JvmStatic fun defaultStreams() = BuildConfig.TORRENTIO_URL
    @JvmStatic fun catalog(context: Context): String = preferences(context).getString(CATALOG, defaultCatalog()) ?: defaultCatalog()
    @JvmStatic fun streams(context: Context): String = preferences(context).getString(STREAMS, defaultStreams()) ?: defaultStreams()
    @JvmStatic fun subtitleKey(context: Context): String = preferences(context).getString(SUBTITLE_KEY, "") ?: ""
    @JvmStatic fun anime(context: Context): String = preferences(context).getString(ANIME, "") ?: ""

    @JvmStatic fun save(context: Context, catalog: String?, streams: String?, anime: String?, subtitleKey: String?) {
        if (LibraryStore.activeProfile(context).child) return
        preferences(context).edit().putString(CATALOG, catalog).putString(STREAMS, streams)
            .putString(ANIME, anime).putString(SUBTITLE_KEY, subtitleKey).apply()
    }

    /** Empty values disable a service. Reject credentials, queries and fragments. */
    @JvmStatic fun normalize(value: String?): String? {
        val input = value?.trim().orEmpty()
        if (input.isEmpty()) return ""
        val url = input.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null) return null
        return url.toString().let { if (it.endsWith('/')) it else "$it/" }
    }

    private fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
}
