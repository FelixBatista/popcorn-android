// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import org.popcorntime.shared.SourceOption
import org.popcorntime.shared.SourceSelectionPolicy

/** The provider exposes quality and torrent metadata, but no verified edition or duration. */
object ManualSources {
    data class Choice(val label: String, val torrent: Media.Torrent, val option: SourceOption)

    fun isStreaming(info: StreamInfo): Boolean {
        val location = info.getVideoLocation().orEmpty()
        return !info.getTorrentUrl().isNullOrBlank() && !location.startsWith("/") &&
            !location.startsWith("file:", true) && !location.startsWith("content:", true)
    }

    fun choices(info: StreamInfo): List<Choice> {
        if (!isStreaming(info)) return emptyList()
        val currentUrl = info.getTorrentUrl()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val currentFile = info.getTorrentFile().orEmpty()
        val media = info.getMedia()
        val sources = when (media) {
            is Movie -> media.torrents.orEmpty().toSortedMap().flatMap { (language, qualities) ->
                qualities.toSortedMap().map { (quality, torrent) -> "$language · $quality" to torrent }
            }
            is Episode -> media.torrents.orEmpty().toSortedMap().map { (quality, torrent) -> quality to torrent }
            else -> emptyList()
        }
        return sources.asSequence()
            .filter { (_, torrent) -> !torrent.url.isNullOrBlank() }
            .distinctBy { (_, torrent) -> torrent.url to torrent.file.orEmpty() }
            .filterNot { (_, torrent) -> torrent.url == currentUrl &&
                (currentFile.isBlank() || torrent.file.orEmpty() == currentFile) }
            .mapIndexed { index, (label, torrent) -> Choice(label, torrent, option(index.toString(), label, torrent)) }
            .toList()
    }

    fun current(info: StreamInfo, duration: Long): SourceOption =
        SourceOption("current", height = SourceSelectionPolicy.height(info.getQuality()),
            durationMs = duration.takeIf { it > 0 })

    private fun option(id: String, label: String, torrent: Media.Torrent): SourceOption {
        val metadata = listOf(label, torrent.name, torrent.file, torrent.quality).joinToString(" ")
        return SourceOption(id, height = SourceSelectionPolicy.height(metadata),
            sizeBytes = torrent.sizeBytes.takeIf { it > 0 }, seeds = torrent.seeds,
            codec = SourceSelectionPolicy.codec(metadata))
    }
}
