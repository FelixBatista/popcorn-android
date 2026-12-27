// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import butter.droid.base.providers.media.models.Media

/** Quality groups and health ordering shared by the mobile and TV stream pickers. */
object StreamOptions {
    const val PAGE_SIZE = 7

    data class Choice(val key: String, val torrent: Media.Torrent, val automatic: Boolean = false)
    data class Group(val quality: String, val choices: List<Choice>)

    /** Display versions across all resolutions. Unknown counts follow known zero counts. */
    fun <T> bySeeders(items: List<T>, seeds: (T) -> Int?, identity: (T) -> String): List<T> =
        items.sortedWith(compareByDescending<T> { seeds(it)?.takeIf { count -> count >= 0 } ?: -1 }
            .thenBy { identity(it) }).distinctBy(identity)

    private val resolutionPattern = Regex(
        """(?i)(?<![a-z0-9])(\d{3,4}p|8k|4k|2k)(?![a-z0-9])"""
    )

    /** Groups resolutions for filtering and orders each group by seeders. */
    fun groups(streams: Map<String, Media.Torrent>): List<Group> =
        streams.entries.map { Choice(it.key, it.value) }
            .groupBy { quality(it.key, it.torrent) }
            .map { (quality, choices) ->
                Group(quality, choices.sortedWith(
                    compareByDescending<Choice> { it.torrent.seeds?.takeIf { count -> count >= 0 } ?: -1 }
                        .thenBy { it.torrent.peers?.takeIf { count -> count >= 0 } ?: Int.MAX_VALUE }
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

    fun resolution(label: String): String? {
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
