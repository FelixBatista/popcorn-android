// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import org.json.JSONArray
import org.popcorntime.shared.MarkerKind
import org.popcorntime.shared.PlaybackMarker
import java.io.File

/** Optional markers stored beside a local video. The edition must match the video filename. */
object PlaybackMarkers {
    fun read(video: File): List<PlaybackMarker> {
        val sidecar = File(video.parentFile, video.name + ".markers.json")
        if (!sidecar.isFile || sidecar.length() !in 1..65536) return emptyList()
        return try {
            val entries = JSONArray(sidecar.readText(Charsets.UTF_8))
            (0 until entries.length()).mapNotNull { index ->
                val item = entries.optJSONObject(index) ?: return@mapNotNull null
                val kind = runCatching { MarkerKind.valueOf(item.getString("kind").uppercase()) }.getOrNull()
                    ?: return@mapNotNull null
                val edition = item.optString("edition")
                val start = item.optLong("startMs", -1)
                val end = item.optLong("endMs", -1)
                if (edition != video.name || start < 0 || end <= start) null
                else PlaybackMarker(kind, start, end, edition)
            }
        } catch (_: Exception) { emptyList() }
    }
}
