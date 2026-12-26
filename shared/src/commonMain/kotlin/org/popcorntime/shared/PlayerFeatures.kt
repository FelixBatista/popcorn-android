// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Language matching for track names reported by a player or a subtitle provider. */
object TrackLanguage {
    private val languages = mapOf(
        "en" to listOf("english", "eng"),
        "pt" to listOf("portuguese", "portugues", "por"),
        "es" to listOf("spanish", "espanol", "spa"),
        "fr" to listOf("french", "francais", "fra", "fre"),
        "de" to listOf("german", "deutsch", "deu", "ger"),
        "it" to listOf("italian", "italiano", "ita"),
        "ja" to listOf("japanese", "jpn"),
        "ko" to listOf("korean", "kor"),
        "zh" to listOf("chinese", "zho", "chi"),
        "ru" to listOf("russian", "rus", "русский"),
    )

    private fun normalize(value: String): String = value.lowercase()
        .replace("ê", "e").replace("é", "e").replace("è", "e")
        .replace("ñ", "n").replace("ç", "c").replace('_', '-')

    private fun containsWord(text: String, word: String): Boolean =
        Regex("(^|[^a-z0-9])" + Regex.escape(word) + "([^a-z0-9]|$)").containsMatchIn(text)

    fun language(name: String?): String? {
        val text = normalize(name.orEmpty())
        val language = languages.entries.firstOrNull { (code, aliases) ->
            containsWord(text, code) || aliases.any { containsWord(text, it) }
        }?.key ?: return null
        if (language != "pt") return language
        return when {
            containsWord(text, "br") || containsWord(text, "brazil") ||
                containsWord(text, "brazilian") || containsWord(text, "brasil") -> "pt-BR"
            containsWord(text, "pt") && text.contains("pt-pt") ||
                containsWord(text, "portugal") || containsWord(text, "european") -> "pt-PT"
            else -> "pt"
        }
    }

    /** Exact regional match first, then the base language, retaining source order for ties. */
    fun preferred(names: List<String?>, preference: String?): Int? {
        val wanted = language(preference) ?: return null
        val parsed = names.map(::language)
        return parsed.indexOf(wanted).takeIf { it >= 0 }
            ?: parsed.indexOf(wanted.substringBefore('-')).takeIf { it >= 0 }
            ?: parsed.indexOfFirst { it?.substringBefore('-') == wanted.substringBefore('-') }.takeIf { it >= 0 }
    }
}

data class EpisodeNumber(val season: Int, val episode: Int)

object EpisodeSequence {
    /** Specials are sequenced within their season and never interrupt a regular season. */
    fun next(current: EpisodeNumber, available: List<EpisodeNumber>): EpisodeNumber? {
        val ordered = available.filter { it.season >= 0 && it.episode > 0 }.distinct()
            .sortedWith(compareBy(EpisodeNumber::season, EpisodeNumber::episode))
        return ordered.firstOrNull {
            (current.season == 0 || it.season > 0) &&
                (it.season > current.season || it.season == current.season && it.episode > current.episode)
        }
    }
}

enum class MarkerKind { INTRO, CREDITS }

data class PlaybackMarker(
    val kind: MarkerKind,
    val startMs: Long,
    val endMs: Long,
    val edition: String,
) {
    fun target(positionMs: Long, durationMs: Long, currentEdition: String, seekable: Boolean): Long? =
        endMs.takeIf {
            seekable && edition.isNotBlank() && edition == currentEdition &&
                startMs >= 0 && endMs > startMs && durationMs > 0 && endMs <= durationMs &&
                positionMs in startMs until endMs
        }
}
