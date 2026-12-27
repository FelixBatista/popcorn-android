// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

/** Counts are optional in Torrentio descriptions. */
internal object TorrentioMetadata {
    private val seeds = Regex("""(?:👤|\bseed(?:er)?s?\s*:)\s*([\d,]+)""", RegexOption.IGNORE_CASE)
    private val peers = Regex("""(?:👥|\b(?:peers?|leech(?:er)?s?)\s*:)\s*([\d,]+)""", RegexOption.IGNORE_CASE)

    fun seedCount(description: String) = count(seeds, description)
    fun peerCount(description: String) = count(peers, description)
    fun knownSeedCount(description: String): Int? = knownCount(seeds, description)
    fun knownPeerCount(description: String): Int? = knownCount(peers, description)

    private fun count(pattern: Regex, description: String): Int =
        knownCount(pattern, description) ?: 0

    private fun knownCount(pattern: Regex, description: String): Int? =
        pattern.find(description)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
}
