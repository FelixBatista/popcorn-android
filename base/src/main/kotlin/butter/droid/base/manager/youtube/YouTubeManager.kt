// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.youtube

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import butter.droid.base.R
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import javax.inject.Inject

/** Validates trailer URLs before opening an installed video app or browser. */
class YouTubeManager @Inject constructor() {
    fun isYouTubeUrl(url: String?) = getYouTubeVideoId(url).isNotEmpty()

    fun getYouTubeVideoId(url: String?): String {
        if (url == null) return ""
        val uri = try { URI(url.trim()) } catch (_: URISyntaxException) { return "" }
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") || uri.userInfo != null) return ""
        val host = uri.host?.lowercase(Locale.ROOT) ?: return ""
        val path = uri.path.orEmpty()
        val id = when {
            host == "youtu.be" -> path.removePrefix("/")
            host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "www.youtube-nocookie.com") -> when {
                path == "/watch" -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.substring(2).orEmpty()
                listOf("/embed/", "/shorts/", "/live/", "/v/").any(path::startsWith) -> path.substringAfterLast('/')
                else -> ""
            }
            else -> ""
        }
        return id.takeIf(VIDEO_ID::matches).orEmpty()
    }

    fun openVideo(context: Context, url: String?) {
        val id = getYouTubeVideoId(url)
        if (id.isNotEmpty()) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id")))
                return
            } catch (_: ActivityNotFoundException) {
                // Some TV launchers have no browser or video app.
            }
        }
        Toast.makeText(context, R.string.youtube_open_failed, Toast.LENGTH_LONG).show()
    }

    companion object { private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}") }
}
