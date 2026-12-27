package org.popcorntime.shared

import kotlin.math.abs

/** Unknown signals stay null so the UI can explain a recommendation's uncertainty. */
data class SourceOption(
    val id: String,
    val height: Int? = null,
    val sizeBytes: Long? = null,
    val durationMs: Long? = null,
    val bitrateKbps: Long? = null,
    val seeds: Int? = null,
    val codec: String? = null,
    val audioLanguages: Set<String> = emptySet(),
    val subtitleLanguages: Set<String> = emptySet(),
    val edition: String? = null,
    /** Stable provider-independent torrent identity and selected file, when known. */
    val torrentId: String? = null,
    val fileIndex: Int? = null,
    /** Language hints from names or flags. These never count as declared audio tracks. */
    val audioHints: Set<String> = emptySet(),
    val fps: Double? = null,
    val bitDepth: Int? = null,
    val hdr: Boolean? = null,
)

data class SourceEnvironment(
    val screenHeight: Int? = null,
    val preferredHeight: Int? = null,
    val supportedCodecs: Set<String>? = null,
    val availableKbps: Long? = null,
    val maximumKbps: Long? = null,
    val freeBytes: Long? = null,
    val preferredAudio: String? = null,
    val preferredSubtitle: String? = null,
)

data class SourceRecommendation(
    val source: SourceOption,
    val reasons: List<String>,
    val uncertain: Boolean,
)

object SourceSelectionPolicy {
    /** Automatic playback requires a known, individually sufficient seeder count. */
    const val MINIMUM_AUTOMATIC_SEEDERS = 20

    fun seedCount(source: SourceOption): Int = source.seeds?.takeIf { it >= 0 } ?: -1

    fun bitrate(source: SourceOption): Long? {
        source.bitrateKbps?.takeIf { it > 0 }?.let { return it }
        val bytes = source.sizeBytes?.takeIf { it > 0 } ?: return null
        val duration = source.durationMs?.takeIf { it > 0 } ?: return null
        // bytes * 8 / milliseconds gives kilobits per second.
        return (bytes.toDouble() * 8 / duration).toLong().takeIf { it > 0 }
    }

    private fun isEligible(source: SourceOption, environment: SourceEnvironment): Boolean {
        val codec = source.codec?.lowercase()
        val supported = environment.supportedCodecs?.map { it.lowercase() }
        val codecCompatible = codec == null || supported == null || codec in supported
        val fitsDisk = source.sizeBytes == null || environment.freeBytes == null ||
            source.sizeBytes <= environment.freeBytes
        val rate = bitrate(source)
        val withinLimit = rate == null || environment.maximumKbps == null || rate <= environment.maximumKbps
        return codecCompatible && fitsDisk && withinLimit
    }

    /**
     * The same ordering is used for discovery and playback. Counts from different
     * sources are never added. Language only breaks ties between equal counts.
     */
    internal fun seedRanking(
        preferredAudio: String?, originalLanguage: String? = null,
        codecScore: (SourceOption) -> Int = { 0 },
    ): Comparator<SourceOption> {
        val targets = listOfNotNull(LanguageCodes.normalize(preferredAudio), "en",
            LanguageCodes.normalize(originalLanguage)).distinct()
        fun audioScore(source: SourceOption): Int {
            val declared = source.audioLanguages.mapNotNull(LanguageCodes::normalize)
            fun score(languages: Set<String>, base: Int): Int {
                for ((index, target) in targets.withIndex()) {
                    val match = languageMatches(languages, target)
                    if (match > 0) return base - index * 10 + match
                }
                return 0
            }
            if (declared.isNotEmpty()) return score(declared.toSet(), 1000).takeIf { it > 0 } ?: 0
            return score(source.audioHints, 500).takeIf { it > 0 } ?: 1
        }
        return compareByDescending<SourceOption>(::seedCount)
            .thenByDescending(::audioScore)
            .thenByDescending { it.height?.takeIf { height -> height > 0 } ?: 0 }
            .thenByDescending(codecScore)
            .thenBy { it.id }
            .thenBy { it.torrentId.orEmpty() }
            .thenBy { it.fileIndex ?: -1 }
    }

    /** The source list includes low, unknown and technically incompatible entries. */
    fun order(options: List<SourceOption>, environment: SourceEnvironment): List<SourceOption> {
        return options.sortedWith(seedRanking(environment.preferredAudio))
    }

    fun recommend(options: List<SourceOption>, environment: SourceEnvironment): SourceRecommendation? {
        val best = options.asSequence()
            .filter { isEligible(it, environment) && seedCount(it) >= MINIMUM_AUTOMATIC_SEEDERS }
            .minWithOrNull(seedRanking(environment.preferredAudio)) ?: return null
        val reasons = buildList {
            if (best.height != null) add("resolution")
            if (best.codec != null && environment.supportedCodecs != null) add("decoder")
            if (bitrate(best) != null && environment.availableKbps != null) add("connection")
            if (best.seeds != null) add("availability")
            if (languageMatches(best.audioLanguages, environment.preferredAudio) > 0) add("audio")
            if (languageMatches(best.subtitleLanguages, environment.preferredSubtitle) > 0) add("subtitles")
        }
        val uncertain = best.height == null || best.codec == null || environment.supportedCodecs == null ||
            bitrate(best) == null || environment.availableKbps == null || best.seeds == null
        return SourceRecommendation(best, reasons, uncertain)
    }

    private fun languageMatches(languages: Set<String>, preferred: String?): Int {
        val normalized = LanguageCodes.normalize(preferred)?.lowercase() ?: return 0
        val candidates = languages.mapNotNull(LanguageCodes::normalize).map { it.lowercase() }
        if (normalized in candidates) return 2
        return if (candidates.any { it.substringBefore('-') == normalized.substringBefore('-') }) 1 else 0
    }

    /** Only reuse a timestamp when the editions and timelines are known to match. */
    fun canPreservePosition(from: SourceOption, to: SourceOption): Boolean {
        val edition = from.edition?.takeIf { it.isNotBlank() } ?: return false
        if (edition != to.edition) return false
        val first = from.durationMs?.takeIf { it > 0 } ?: return false
        val second = to.durationMs?.takeIf { it > 0 } ?: return false
        return abs(first - second) <= 2_000
    }

    fun height(label: String?): Int? {
        if (label.isNullOrBlank()) return null
        val lower = label.lowercase()
        if (Regex("""(?:^|[^a-z0-9])8k(?:[^a-z0-9]|$)""").containsMatchIn(lower)) return 4320
        if ("4k" in lower || "uhd" in lower) return 2160
        if (Regex("""(?:^|[^a-z0-9])2k(?:[^a-z0-9]|$)""").containsMatchIn(lower)) return 1440
        return Regex("""(?:^|[^0-9])(360|480|576|720|1080|1440|2160|4320)p(?:[^0-9]|$)""")
            .find(lower)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun codec(label: String?): String? {
        val lower = label?.lowercase() ?: return null
        return when {
            "hevc" in lower || "x265" in lower || "h.265" in lower || "h265" in lower -> "hevc"
            "avc" in lower || "x264" in lower || "h.264" in lower || "h264" in lower -> "avc"
            "av1" in lower -> "av1"
            "vp9" in lower -> "vp9"
            else -> null
        }
    }
}

data class DiscoveryRecord(
    val id: String,
    val title: String,
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val year: String = "",
    val certification: String = "",
)

data class DiscoveryFilter(val genre: String? = null, val year: String? = null, val certification: String? = null)

object CatalogDiscovery {
    private const val ACCENTS = "áàâãäåéèêëíìîïóòôõöúùûüçñ"
    private const val ASCII = "aaaaaaeeeeiiiiooooouuuucn"

    fun normalize(text: String): String = buildString {
        for (char in text.lowercase()) {
            // Catalogs may encode accents as combining marks instead of precomposed letters.
            if (char in '\u0300'..'\u036f') continue
            val index = ACCENTS.indexOf(char)
            append(if (index >= 0) ASCII[index] else char)
        }
    }.trim()

    fun search(records: List<DiscoveryRecord>, query: String, filter: DiscoveryFilter = DiscoveryFilter()): List<DiscoveryRecord> {
        val words = SearchQuery.normalize(normalize(query)).split(' ').filter { it.isNotEmpty() }
        return records.asSequence().mapNotNull { record ->
            if (filter.genre != null && record.genres.none { normalize(it) == normalize(filter.genre) }) return@mapNotNull null
            if (filter.year != null && record.year != filter.year) return@mapNotNull null
            if (filter.certification != null && !record.certification.equals(filter.certification, true)) return@mapNotNull null
            val fields = (listOf(record.title) + record.cast + record.directors + record.genres).map(::normalize)
            var score = 0
            for (word in words) {
                val match = fields.minOfOrNull { field ->
                    when {
                        field.startsWith(word) -> 0
                        word in field -> 1
                        field.split(Regex("\\s+")).any { token -> closeMatch(token, word) } -> 2
                        else -> 100
                    }
                } ?: 100
                if (match == 100) return@mapNotNull null
                score += match
            }
            record to score
        }.sortedWith(compareBy<Pair<DiscoveryRecord, Int>> { it.second }
            .thenBy { normalize(it.first.title) }.thenBy { it.first.id })
            .map { it.first }.toList()
    }

    fun recommend(records: List<DiscoveryRecord>, watchedIds: Set<String>): List<DiscoveryRecord> {
        val watched = records.filter { it.id in watchedIds }
        if (watched.isEmpty()) return records.filterNot { it.id in watchedIds }
            .sortedWith(compareBy<DiscoveryRecord> { normalize(it.title) }.thenBy { it.id })
        val genres = watched.flatMap { it.genres }.map(::normalize).groupingBy { it }.eachCount()
        return records.filterNot { it.id in watchedIds }.sortedWith(
            compareByDescending<DiscoveryRecord> { record -> record.genres.sumOf { genres[normalize(it)] ?: 0 } }
                .thenBy { normalize(it.title) }.thenBy { it.id }
        )
    }

    private fun closeMatch(first: String, second: String): Boolean {
        if (second.length < 4 || abs(first.length - second.length) > 1) return false
        var left = 0
        var right = 0
        var edits = 0
        while (left < first.length && right < second.length) {
            if (first[left] == second[right]) { left++; right++; continue }
            if (++edits > 1) return false
            when {
                first.length > second.length -> left++
                second.length > first.length -> right++
                else -> { left++; right++ }
            }
        }
        return edits + (first.length - left) + (second.length - right) <= 1
    }
}
