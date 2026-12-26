// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.os.Build
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.PrefUtils
import org.popcorntime.shared.SourceEnvironment
import org.popcorntime.shared.SourceOption
import org.popcorntime.shared.SourceSelectionPolicy

/** Converts the metadata exposed by torrent providers into portable selection signals. */
object StreamRecommendations {
    private val codecs: Set<String>? by lazy {
        runCatching {
            val available = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filterNot { it.isEncoder }.flatMap { it.supportedTypes.toList() }
            buildSet {
                if ("video/avc" in available) add("avc")
                if ("video/hevc" in available) add("hevc")
                if ("video/av01" in available && Build.VERSION.SDK_INT >= 29) add("av1")
                if ("video/x-vnd.on2.vp9" in available) add("vp9")
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun environment(context: Context): SourceEnvironment {
        val display = context.resources.displayMetrics
        val preferred = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "720p")
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val bandwidth = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
                    ?.linkDownstreamBandwidthKbps?.toLong()?.takeIf { it > 0 }
            } else null
        }.getOrNull()
        return SourceEnvironment(
            screenHeight = minOf(display.widthPixels, display.heightPixels).takeIf { it > 0 },
            preferredHeight = SourceSelectionPolicy.height(preferred),
            supportedCodecs = codecs,
            availableKbps = bandwidth,
            freeBytes = StorageUtils.getDownloadDirectory(context).usableSpace.takeIf { it > 0 },
            preferredSubtitle = PrefUtils.get(context, Prefs.SUBTITLE_DEFAULT, ""),
        )
    }

    private fun option(id: String, torrent: Media.Torrent, label: String): SourceOption {
        val metadata = listOf(label, torrent.name, torrent.file, torrent.quality).joinToString(" ")
        return SourceOption(
            id = id,
            height = SourceSelectionPolicy.height(metadata),
            sizeBytes = torrent.sizeBytes.takeIf { it > 0 },
            seeds = torrent.seeds,
            codec = SourceSelectionPolicy.codec(metadata),
        )
    }

    fun <T> order(context: Context, items: List<T>, torrent: (T) -> Media.Torrent, label: (T) -> String): List<T> {
        val environment = environment(context)
        val options = items.mapIndexed { index, item -> option(index.toString().padStart(6, '0'), torrent(item), label(item)) }
        val remaining = options.toMutableList()
        val ordered = mutableListOf<T>()
        while (remaining.isNotEmpty()) {
            val recommendation = SourceSelectionPolicy.recommend(remaining, environment) ?: break
            val index = recommendation.source.id.toInt()
            ordered.add(items[index])
            remaining.remove(recommendation.source)
        }
        remaining.forEach { ordered.add(items[it.id.toInt()]) }
        return ordered
    }

    fun <T> recommended(context: Context, items: List<T>, torrent: (T) -> Media.Torrent, label: (T) -> String): T? {
        val options = items.mapIndexed { index, item -> option(index.toString(), torrent(item), label(item)) }
        val recommendation = SourceSelectionPolicy.recommend(options, environment(context)) ?: return null
        return items[recommendation.source.id.toInt()]
    }

    fun order(context: Context, torrents: List<Media.Torrent>): List<Media.Torrent> =
        order(context, torrents, { it }, { it.quality.orEmpty() })
}
