// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import butter.droid.base.providers.media.models.Media

/** Quality groups and health ordering shared by the mobile and TV stream pickers. */
object StreamOptions {
    const val PAGE_SIZE = 7

    data class Choice(val key: String, val torrent: Media.Torrent)
    data class Group(val quality: String, val choices: List<Choice>)

    private val resolutionPattern = Regex(
        """(?i)(?<![a-z0-9])(\d{3,4}p|8k|4k|2k)(?![a-z0-9])"""
    )

    /** Groups resolutions and orders healthy streams first, then by seeders and fewer peers. */
    fun groups(streams: Map<String, Media.Torrent>): List<Group> =
        streams.entries.map { Choice(it.key, it.value) }
            .groupBy { quality(it.key, it.torrent) }
            .map { (quality, choices) ->
                Group(quality, choices.sortedWith(
                    compareByDescending<Choice> { isHealthy(it.torrent) }
                        .thenByDescending { (it.torrent.seeds ?: 0).coerceAtLeast(0) }
                        .thenBy { (it.torrent.peers ?: 0).coerceAtLeast(0) }
                        .thenByDescending { it.torrent.sizeBytes }
                        .thenBy { it.key }
                ))
            }
            .sortedWith(compareByDescending<Group> { it.quality.removeSuffix("p").toIntOrNull() ?: 0 }
                .thenBy { it.quality })

    /** A well-seeded stream with at least as many seeds as peers gets a green indicator. */
    fun isHealthy(torrent: Media.Torrent): Boolean {
        val seeds = torrent.seeds ?: 0
        val peers = (torrent.peers ?: 0).coerceAtLeast(0)
        return seeds >= 5 && seeds >= peers
    }

    internal fun resolution(label: String): String? {
        val match = resolutionPattern.find(label)?.value?.lowercase() ?: return null
        return when (match) {
            "8k" -> "4320p"
            "4k" -> "2160p"
            "2k" -> "1440p"
            else -> match
        }
    }

    private fun quality(key: String, torrent: Media.Torrent): String {
        val label = torrent.quality?.takeIf(String::isNotBlank)?.trim()
        return label?.let(::resolution) ?: resolution(key) ?: "Other"
    }
}
