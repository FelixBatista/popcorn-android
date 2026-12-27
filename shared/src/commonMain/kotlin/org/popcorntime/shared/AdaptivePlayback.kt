// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Measured bandwidth is the raw useful rate in kbit/s, before the safety margin. */
data class AdaptiveProfile(
    val screenHeight: Int? = null,
    val bandwidthKbps: Long? = null,
    val ramMb: Long? = null,
    val freeBytes: Long? = null,
    val supportedCodecs: Set<String>? = null,
    val preferredAudio: String? = null,
    val originalLanguage: String? = null,
    val overrideHeight: Int? = null,
    /** Validated decoder limits by codec, including software limits when measured. */
    val decodeLimits: Map<String, DecodeLimit>? = null,
)

/** Missing values are unknown. Software decoding can be usable within validated limits. */
data class DecodeLimit(
    val maxHeight: Int? = null,
    val maxFps: Double? = null,
    val maxBitDepth: Int? = null,
    val hardwareAccelerated: Boolean? = null,
    val hdrSupported: Boolean? = null,
)

data class AdaptiveDecision(
    val ceiling: Int,
    val height: Int?,
    val source: SourceOption?,
    val ordered: List<SourceOption>,
    val confidence: String,
    val reason: String,
)

/**
 * The initial SDR, 30 fps thresholds from the playback plan. They are product
 * estimates and should be calibrated using startup and playback measurements.
 */
object AdaptivePlayback {
    private const val MIB = 1024L * 1024
    private const val MIN_SEEDERS = 20

    private data class Level(
        val height: Int,
        val rateKbps: Long,
        val ramMb: Long,
        val cacheMiB: Long,
    )

    private val levels = listOf(
        Level(360, 1_000, 1_024, 64),
        Level(480, 2_000, 1_024, 96),
        Level(720, 4_000, 2_048, 128),
        Level(1080, 8_000, 2_048, 256),
        Level(1440, 16_000, 4_096, 384),
        Level(2160, 32_000, 4_096, 512),
        Level(4320, 80_000, 8_192, 1024),
    )

    /** Floor 70% of the measured rate without overflowing for large input. */
    private fun usableKbps(profile: AdaptiveProfile): Long? =
        profile.bandwidthKbps?.takeIf { it >= 0 }?.let { it / 10 * 7 + it % 10 * 7 / 10 }

    /** Zero means the known constraints cannot support even the lowest level. */
    fun ceiling(profile: AdaptiveProfile): Int {
        val screen = profile.screenHeight?.takeIf { it > 0 }
        val rate = usableKbps(profile)
        val ram = profile.ramMb?.takeIf { it >= 0 }
        val free = profile.freeBytes?.takeIf { it >= 0 }
        val cache = free?.let { (it - StorageReserve.MIN_FREE_BYTES).coerceAtLeast(0) }
        if (profile.supportedCodecs?.isEmpty() == true) return 0
        fun decoderAllows(level: Level): Boolean {
            fun allows(codec: String): Boolean {
                val height = decodeLimit(codec, profile)?.maxHeight?.takeIf { it > 0 }
                return if (height != null) level.height <= height else ram == null || level.ramMb <= ram
            }
            val codecs = profile.supportedCodecs
            if (codecs != null) return codecs.any(::allows)
            // Unknown codecs can use the RAM estimate. A validated decoder can also
            // establish support beyond that estimate.
            return (ram == null || level.ramMb <= ram) || profile.decodeLimits?.keys?.any(::allows) == true
        }
        return levels.lastOrNull { level ->
            (screen == null || level.height <= screen) &&
                (rate == null || level.rateKbps <= rate) &&
                decoderAllows(level) &&
                (cache == null || level.cacheMiB * MIB <= cache) &&
                // No recent network measurement means a provisional 720p ceiling.
                (rate != null || level.height <= 720)
        }?.height ?: 0
    }

    private fun levelFor(height: Int?): Level? {
        val valid = height?.takeIf { it > 0 } ?: return null
        return levels.firstOrNull { it.height >= valid } ?: levels.last()
    }

    private fun codecName(value: String?): String? {
        val text = value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            text == "unknown" || text == "und" -> null
            "hevc" in text || "h.265" in text || "h265" in text ||
                "x265" in text || "hvc1" in text || "hev1" in text -> "hevc"
            "avc" in text || "h.264" in text || "h264" in text || "x264" in text -> "avc"
            "av01" in text || "av1" in text -> "av1"
            "vp09" in text || "vp9" in text -> "vp9"
            else -> text
        }
    }

    private fun decodeLimit(codec: String?, profile: AdaptiveProfile): DecodeLimit? {
        val name = codecName(codec) ?: return null
        return profile.decodeLimits?.entries?.filter { codecName(it.key) == name }
            ?.minByOrNull { it.key }?.value
    }

    private fun language(value: String?): String? = LanguageCodes.normalize(value)?.lowercase()

    private fun languageMatch(languages: Set<String>, target: String): Int {
        val normalized = languages.mapNotNull(::language)
        return when {
            target in normalized -> 2
            normalized.any { it.substringBefore('-') == target.substringBefore('-') } -> 1
            else -> 0
        }
    }

    private fun targets(profile: AdaptiveProfile): List<String> =
        listOfNotNull(language(profile.preferredAudio), "en", language(profile.originalLanguage)).distinct()

    private fun languageLabel(value: String): String {
        val name = when (value.substringBefore('-')) {
            "pt" -> "português"
            "en" -> "inglês"
            "es" -> "espanhol"
            "fr" -> "francês"
            "de" -> "alemão"
            "it" -> "italiano"
            "ja" -> "japonês"
            else -> value.substringBefore('-')
        }
        val region = when (value) {
            "pt-br" -> "Brasil"
            "pt-pt" -> "Portugal"
            else -> null
        }
        return if (region == null) name else "$name ($region)"
    }

    private fun availabilityExplanation(
        best: SourceOption, candidates: List<SourceOption>, profile: AdaptiveProfile, limit: Int,
    ): String? {
        val height = best.height?.takeIf { it > 0 } ?: return null
        val languages = targets(profile)
        val targetIndex = languages.indexOfFirst { languageMatch(best.audioLanguages, it) > 0 }
        if (targetIndex < 0 || seedCount(best) < MIN_SEEDERS) return null
        val target = languages[targetIndex]
        val higher = candidates.filter {
            (it.height ?: 0) > height && seedCount(it) in 0 until MIN_SEEDERS &&
                languageMatch(it.audioLanguages, target) > 0
        }.maxWithOrNull(compareBy<SourceOption> { it.height }.thenBy { seedCount(it) }.thenBy { it.id })
        if (higher != null) {
            return "O teto técnico é ${limit}p. Em ${languageLabel(target.substringBefore('-'))}, a versão ${higher.height}p tem " +
                "${seedCount(higher)} seeders e a de ${height}p tem ${seedCount(best)} seeders. " +
                "Escolhemos ${height}p para reduzir o risco de pausas."
        }
        if (targetIndex > 0) {
            val preferred = languages.first()
            return "Nenhuma fonte em ${languageLabel(preferred)} atingiu 20 seeders. " +
                "A versão de ${height}p em ${languageLabel(target)} tem ${seedCount(best)} seeders."
        }
        return null
    }

    private fun audioExplanation(source: SourceOption, profile: AdaptiveProfile): String {
        val declared = source.audioLanguages.mapNotNull(::language)
        if (declared.isNotEmpty()) {
            return if (targets(profile).none { languageMatch(source.audioLanguages, it) > 0 })
                " O áudio anunciado está em outro idioma."
            else ""
        }
        return if (source.audioHints.any { language(it) != null })
            " O idioma do áudio é apenas um indício."
        else " O idioma do áudio é desconhecido."
    }

    private fun codecCompatible(source: SourceOption, profile: AdaptiveProfile): Boolean {
        val supported = profile.supportedCodecs ?: return true
        if (supported.isEmpty()) return false
        val codec = codecName(source.codec) ?: return true
        return supported.mapNotNull(::codecName).contains(codec)
    }

    private fun decoderCompatible(source: SourceOption, profile: AdaptiveProfile): Boolean {
        val limit = decodeLimit(source.codec, profile) ?: return true
        val height = source.height?.takeIf { it > 0 }
        val fps = source.fps?.takeIf { it.isFinite() && it > 0 }
        val depth = source.bitDepth?.takeIf { it > 0 }
        val maxHeight = limit.maxHeight?.takeIf { it > 0 }
        val maxFps = limit.maxFps?.takeIf { it.isFinite() && it > 0 }
        val maxDepth = limit.maxBitDepth?.takeIf { it > 0 }
        return (height == null || maxHeight == null || height <= maxHeight) &&
            (fps == null || maxFps == null || fps <= maxFps) &&
            (depth == null || maxDepth == null || depth <= maxDepth) &&
            (source.hdr != true || limit.hdrSupported != false)
    }

    private fun memoryCompatible(source: SourceOption, profile: AdaptiveProfile): Boolean {
        val height = decodeLimit(source.codec, profile)?.maxHeight?.takeIf { it > 0 }
        if (height != null) return true
        val ram = profile.ramMb?.takeIf { it >= 0 } ?: return true
        val level = levelFor(source.height) ?: return true
        return level.ramMb <= ram
    }

    /** Known files must fit in full above the reserve. Unknown sizes use startup cache. */
    private fun storageCompatible(source: SourceOption, profile: AdaptiveProfile): Boolean {
        val free = profile.freeBytes?.takeIf { it >= 0 } ?: return true
        if (free < StorageReserve.MIN_FREE_BYTES) return false
        val available = free - StorageReserve.MIN_FREE_BYTES
        val startup = (levelFor(source.height)?.cacheMiB ?: levels.first().cacheMiB) * MIB
        val required = maxOf(startup, source.sizeBytes?.takeIf { it > 0 } ?: 0)
        return required <= available
    }

    private fun rateCompatible(source: SourceOption, profile: AdaptiveProfile): Boolean {
        val rate = usableKbps(profile) ?: return true
        val measured = SourceSelectionPolicy.bitrate(source)
        if (measured != null) return measured <= rate
        val reference = levelFor(source.height)?.rateKbps ?: return true
        // Provisional multipliers for formats above the SDR, 30 fps reference.
        // A reliable file bitrate always takes precedence over these estimates.
        val fps = source.fps?.takeIf { it.isFinite() && it > 0 } ?: 30.0
        val frameFactor = maxOf(1.0, fps / 30.0)
        val depthFactor = if ((source.bitDepth ?: 8) > 8) 1.25 else 1.0
        val hdrFactor = if (source.hdr == true) 1.20 else 1.0
        return reference * frameFactor * depthFactor * hdrFactor <= rate.toDouble()
    }

    private fun seedCount(source: SourceOption): Int = source.seeds?.takeIf { it >= 0 } ?: -1

    private fun completeness(source: SourceOption): Int =
        listOf(source.height, source.sizeBytes, source.durationMs, source.bitrateKbps, source.codec)
            .count { it != null } + (if (source.audioLanguages.isNotEmpty()) 1 else 0) +
            (if (source.audioHints.isNotEmpty()) 1 else 0)

    /** A stable representation makes duplicate selection independent of provider order. */
    private fun metadataKey(source: SourceOption): String = listOf(
        source.height.toString(), source.sizeBytes.toString(), source.durationMs.toString(),
        source.bitrateKbps.toString(), source.codec.orEmpty(),
        source.audioLanguages.sorted().joinToString(","), source.subtitleLanguages.sorted().joinToString(","),
        source.edition.orEmpty(), source.audioHints.sorted().joinToString(","),
        source.fps.toString(), source.bitDepth.toString(), source.hdr.toString(),
    ).joinToString("|")

    private data class Identity(val torrent: String?, val file: Int?, val fallback: String?)

    private fun identity(source: SourceOption): Identity {
        val torrent = source.torrentId?.trim()?.takeIf { it.isNotEmpty() }
        val file = source.fileIndex?.takeIf { it >= 0 }
        return if (torrent != null && file != null) Identity(torrent, file, null)
            else Identity(null, null, source.id)
    }

    private fun deduplicate(options: List<SourceOption>): List<SourceOption> =
        options.groupBy(::identity).values.map { copies ->
            copies.minWithOrNull(compareByDescending<SourceOption> { seedCount(it) }
                .thenByDescending { completeness(it) }.thenBy { metadataKey(it) }.thenBy { it.id })!!
        }

    private data class Rank(
        val group: Int,
        val languageIndex: Int,
        val height: Int,
        val seeds: Int,
        val region: Int,
        val codecKnown: Int,
    )

    private fun rank(source: SourceOption, profile: AdaptiveProfile, targets: List<String>): Rank {
        val matches = targets.map { languageMatch(source.audioLanguages, it) }
        val languageIndex = matches.indexOfFirst { it > 0 }
        val region = if (languageIndex >= 0) matches[languageIndex] else 0
        val audioKnown = source.audioLanguages.any { language(it) != null }
        val hintMatches = targets.map { languageMatch(source.audioHints, it) }
        val hintIndex = hintMatches.indexOfFirst { it > 0 }
        val seeds = seedCount(source)
        val group = when {
            seeds >= MIN_SEEDERS && languageIndex >= 0 -> 0
            seeds >= MIN_SEEDERS && !audioKnown -> 1
            seeds > 0 && languageIndex >= 0 -> 2
            seeds > 0 && !audioKnown -> 3
            seeds > 0 -> 4
            seeds < 0 -> 5
            else -> 6
        }
        val audioPriority = when {
            languageIndex >= 0 -> languageIndex
            !audioKnown && hintIndex >= 0 -> hintIndex
            !audioKnown -> targets.size
            else -> targets.size + 1
        }
        val limit = decodeLimit(source.codec, profile)
        val codecKnown = when {
            limit?.hardwareAccelerated == true -> 2
            codecName(source.codec) != null && (profile.supportedCodecs != null || limit != null) -> 1
            else -> 0
        }
        return Rank(group, audioPriority, source.height?.takeIf { it > 0 } ?: 0,
            seeds, region, codecKnown)
    }

    private fun ranking(profile: AdaptiveProfile): Comparator<SourceOption> {
        val targets = targets(profile)
        fun compare(left: SourceOption, right: SourceOption): Int {
            val a = rank(left, profile, targets)
            val b = rank(right, profile, targets)
            val group = a.group.compareTo(b.group)
            if (group != 0) return group
            // Sufficient target-language files are searched by language, then by resolution.
            // Below the threshold the largest positive seeder count is the safest fallback.
            val fields = when (a.group) {
                0 -> listOf(a.languageIndex to b.languageIndex, b.height to a.height,
                    b.seeds to a.seeds, b.region to a.region, b.codecKnown to a.codecKnown)
                1 -> listOf(a.languageIndex to b.languageIndex, b.height to a.height,
                    b.seeds to a.seeds, b.codecKnown to a.codecKnown)
                2, 3, 4 -> listOf(b.seeds to a.seeds, a.languageIndex to b.languageIndex,
                    b.height to a.height, b.region to a.region, b.codecKnown to a.codecKnown)
                else -> listOf(a.languageIndex to b.languageIndex, b.height to a.height,
                    b.region to a.region, b.codecKnown to a.codecKnown)
            }
            for ((x, y) in fields) {
                val result = x.compareTo(y)
                if (result != 0) return result
            }
            val id = left.id.compareTo(right.id)
            if (id != 0) return id
            val torrent = left.torrentId.orEmpty().compareTo(right.torrentId.orEmpty())
            if (torrent != 0) return torrent
            return (left.fileIndex ?: -1).compareTo(right.fileIndex ?: -1)
        }
        return Comparator(::compare)
    }

    fun decide(options: List<SourceOption>, profile: AdaptiveProfile): AdaptiveDecision {
        val limit = ceiling(profile)
        val manual = profile.overrideHeight
        val candidates = deduplicate(options).filter { source ->
            val height = source.height?.takeIf { it > 0 }
            codecCompatible(source, profile) && decoderCompatible(source, profile) &&
                storageCompatible(source, profile) &&
                if (manual != null) {
                    manual > 0 && height == manual
                } else {
                    limit > 0 && (height == null || height <= limit) &&
                        memoryCompatible(source, profile) && rateCompatible(source, profile)
                }
        }
        val ordered = candidates.sortedWith(ranking(profile))
        val best = ordered.firstOrNull()
        if (best == null) {
            val reason = when {
                manual != null -> "A resolução escolhida não está disponível ou não é compatível. Escolha outra opção ou volte ao automático."
                limit == 0 -> "O aparelho, a conexão ou o espaço disponível não permitem iniciar a reprodução."
                else -> "Nenhuma fonte compatível está disponível. Tente outra versão."
            }
            return AdaptiveDecision(limit, null, null, ordered,
                if (manual != null) "manual" else "unknown", reason)
        }

        val seeds = seedCount(best)
        val decoder = decodeLimit(best.codec, profile)
        val confidence = when {
            manual != null -> "manual"
            seeds in 0 until MIN_SEEDERS -> "low"
            seeds < 0 || best.height == null || codecName(best.codec) == null ||
                (profile.screenHeight ?: 0) <= 0 || (profile.bandwidthKbps ?: 0) <= 0 ||
                (profile.ramMb ?: 0) <= 0 || (profile.freeBytes ?: 0) <= 0 || profile.supportedCodecs == null ||
                (decoder?.maxFps != null && best.fps == null) ||
                (decoder?.maxBitDepth != null && best.bitDepth == null) ||
                (decoder?.hdrSupported != null && best.hdr == null) ||
                best.audioLanguages.none { language(it) != null } -> "unknown"
            else -> "high"
        }
        val reason = when {
            manual != null && manual > limit ->
                "Resolução escolhida acima do teto recomendado de ${limit}p. A reprodução pode sofrer pausas."
            manual != null -> "Resolução escolhida manualmente."
            seeds in 0 until MIN_SEEDERS ->
                "Disponibilidade baixa. A versão de ${best.height ?: "resolução desconhecida"}" +
                    (if (best.height != null) "p" else "") + " tem $seeds seeders."
            seeds < 0 -> "A disponibilidade da fonte ainda é desconhecida."
            else -> availabilityExplanation(best, candidates, profile, limit) ?:
                ("O teto técnico é ${limit}p. A versão de ${best.height ?: "resolução desconhecida"}" +
                    (if (best.height != null) "p" else "") + " tem $seeds seeders.")
        }
        return AdaptiveDecision(limit, best.height, best, ordered, confidence,
            reason + audioExplanation(best, profile))
    }
}
