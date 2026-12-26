// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

/** Counts are optional in Torrentio descriptions. Unknown counts are reported as zero. */
internal object TorrentioMetadata {
    private val seeds = Regex("""(?:👤|\bseed(?:er)?s?\s*:)\s*([\d,]+)""", RegexOption.IGNORE_CASE)
    private val peers = Regex("""(?:👥|\b(?:peers?|leech(?:er)?s?)\s*:)\s*([\d,]+)""", RegexOption.IGNORE_CASE)

    fun seedCount(description: String) = count(seeds, description)
    fun peerCount(description: String) = count(peers, description)

    private fun count(pattern: Regex, description: String): Int =
        pattern.find(description)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: 0
}
