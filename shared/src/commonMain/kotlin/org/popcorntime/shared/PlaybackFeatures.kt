// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Language preference matching preserves regional variants when available. */
object TrackLanguagePolicy {
    private val names = mapOf(
        "portuguese" to "pt", "português" to "pt", "por" to "pt",
        "english" to "en", "eng" to "en", "spanish" to "es", "spa" to "es",
        "french" to "fr", "fra" to "fr", "fre" to "fr", "german" to "de",
        "deu" to "de", "ger" to "de", "italian" to "it", "ita" to "it",
        "japanese" to "ja", "jpn" to "ja",
    )

    private fun normalized(value: String): String {
        var result = value.lowercase().replace('_', '-').trim()
            .replace("portuguese (brazil)", "pt-br").replace("portuguese (portugal)", "pt-pt")
            .replace("português (brasil)", "pt-br").replace("português (portugal)", "pt-pt")
        for ((name, code) in names) {
            result = Regex("(?<![a-z])" + name + "(?![a-z])").replace(result, code)
        }
        return result
    }

    fun best(preferred: String, tracks: List<Pair<Int, String>>): Int? {
        if (preferred.isBlank() || preferred.equals("off", true)) return null
        val target = normalized(preferred)
        val base = target.substringBefore('-')
        val tokens = Regex("(?<![a-z])([a-z]{2}(?:-[a-z]{2})?)(?![a-z])")
        fun score(name: String): Int {
            val words = tokens.findAll(normalized(name)).map { it.value }.toList()
            return when {
                target in words -> 2
                words.any { it.substringBefore('-') == base } -> 1
                else -> 0
            }
        }
        return tracks.filter { it.first >= 0 }.map { it.first to score(it.second) }
            .filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }
}

object EpisodePlaybackPolicy {
    fun next(episodes: List<Episode>, currentId: String): Episode? {
        val ordered = episodes.filter { it.season > 0 && it.number > 0 }
            .sortedWith(compareBy(Episode::season, Episode::number, Episode::id))
        val current = ordered.indexOfFirst { it.id == currentId }
        return if (current >= 0) ordered.getOrNull(current + 1) else null
    }

    /** Markers belong to a specific edition and must fit the current seekable timeline. */
    fun marker(markers: List<EpisodeMarker>, type: String, edition: String?, position: Long,
               duration: Long?, seekable: Boolean): EpisodeMarker? {
        if (!seekable || edition.isNullOrBlank() || duration == null || duration <= 0) return null
        return markers.firstOrNull {
            it.type == type && it.editionId == edition && it.startMs >= 0 &&
                it.endMs > it.startMs && it.endMs <= duration && position in it.startMs until it.endMs
        }
    }
}
