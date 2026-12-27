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
    /** Sources that may be selected explicitly, including low or unknown seeder counts. */
    val compatible: List<SourceOption> = emptyList(),
)

/**
 * The initial SDR, 30 fps thresholds from the playback plan. They are product
 * estimates and should be calibrated using startup and playback measurements.
 */
object AdaptivePlayback {
    private const val MIB = 1024L * 1024
    private const val MIN_SEEDERS = SourceSelectionPolicy.MINIMUM_AUTOMATIC_SEEDERS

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

    /** Excludes the provisional network cap when explaining a manual choice. */
    fun warningCeiling(profile: AdaptiveProfile): Int = ceiling(
        profile.copy(bandwidthKbps = profile.bandwidthKbps?.takeIf { it >= 0 } ?: Long.MAX_VALUE)
    )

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

    private fun ranking(profile: AdaptiveProfile): Comparator<SourceOption> {
        val preferred = language(profile.preferredAudio)
        val original = language(profile.originalLanguage)
        fun audioScore(source: SourceOption): Int =
            if (preferred == null) 0 else languageMatch(source.audioLanguages, preferred)
        fun hintScore(source: SourceOption): Int =
            if (preferred == null) 0 else languageMatch(source.audioHints, preferred)
        fun originalScore(source: SourceOption): Int =
            if (original == null) 0 else languageMatch(source.audioLanguages, original)
        fun codecScore(source: SourceOption): Int {
            val limit = decodeLimit(source.codec, profile)
            return when {
                limit?.hardwareAccelerated == true -> 2
                codecName(source.codec) != null && (profile.supportedCodecs != null || limit != null) -> 1
                else -> 0
            }
        }
        return compareByDescending<SourceOption> { it.height ?: 0 }
            .thenByDescending(::audioScore)
            .thenByDescending(::seedCount)
            .thenByDescending(::hintScore)
            .thenByDescending(::originalScore)
            .thenByDescending(::codecScore)
            .thenBy { it.id }.thenBy { it.torrentId.orEmpty() }.thenBy { it.fileIndex ?: -1 }
    }

    /** Leave a recovery attempt for a lower resolution when the first two share one. */
    private fun recoveryOrder(ranked: List<SourceOption>): List<SourceOption> {
        if (ranked.size < 3 || ranked[0].height != ranked[1].height || ranked[1].height != ranked[2].height) {
            return ranked
        }
        val lower = ranked.indexOfFirst { it.height != ranked[0].height }
        if (lower < 0) return ranked
        return ranked.toMutableList().apply { add(2, removeAt(lower)) }
    }

    fun decide(options: List<SourceOption>, profile: AdaptiveProfile): AdaptiveDecision {
        val limit = ceiling(profile)
        val manual = profile.overrideHeight
        val compatible = deduplicate(options).filter { source ->
            codecCompatible(source, profile) && decoderCompatible(source, profile) &&
                storageCompatible(source, profile)
        }
        val viable = compatible.filter { source ->
            val height = source.height?.takeIf { it > 0 }
            if (manual != null) {
                manual > 0 && height == manual
            } else {
                height != null && height <= limit && memoryCompatible(source, profile) && rateCompatible(source, profile)
            }
        }
        val candidates = viable.filter { seedCount(it) >= MIN_SEEDERS }
        val ordered = recoveryOrder(candidates.sortedWith(ranking(profile)))
        // A resolution override still chooses a source automatically. An explicitly
        // selected torrent is handled separately by the caller.
        val best = ordered.firstOrNull()
        if (best == null) {
            val reason = when {
                viable.isNotEmpty() -> "Nenhuma fonte elegível tem pelo menos $MIN_SEEDERS seeders conhecidos. Escolha uma versão manualmente ou tente novamente mais tarde."
                manual != null -> "A resolução escolhida não está disponível ou não é compatível. Escolha outra opção ou volte ao automático."
                else -> "Nenhuma fonte compatível está disponível. Tente outra versão."
            }
            val confidence = when {
                compatible.any { seedCount(it) >= 0 } -> "low"
                else -> "unknown"
            }
            return AdaptiveDecision(limit, null, null, ordered, confidence, reason, compatible)
        }

        val seeds = seedCount(best)
        val decoder = decodeLimit(best.codec, profile)
        val aboveEstimate = best.height?.let { it > limit } == true
        val estimatedMemoryRisk = !memoryCompatible(best, profile)
        val estimatedRateRisk = !rateCompatible(best, profile)
        val warningLimit = warningCeiling(profile)
        val confidence = when {
            manual != null -> "manual"
            aboveEstimate || estimatedMemoryRisk || estimatedRateRisk ||
                best.height == null || codecName(best.codec) == null ||
                (profile.screenHeight ?: 0) <= 0 || (profile.bandwidthKbps ?: 0) <= 0 ||
                (profile.ramMb ?: 0) <= 0 || (profile.freeBytes ?: 0) <= 0 || profile.supportedCodecs == null ||
                (decoder?.maxFps != null && best.fps == null) ||
                (decoder?.maxBitDepth != null && best.bitDepth == null) ||
                (decoder?.hdrSupported != null && best.hdr == null) ||
                best.audioLanguages.none { language(it) != null } -> "unknown"
            else -> "high"
        }
        val reason = when {
            manual != null && warningLimit == 0 ->
                "O aparelho e a conexão podem não sustentar a resolução escolhida. A fonte tem $seeds seeders."
            manual != null && manual > warningLimit ->
                "Resolução escolhida acima do teto recomendado de ${warningLimit}p. A reprodução pode sofrer pausas. A fonte tem $seeds seeders."
            manual != null -> "Resolução escolhida manualmente. A fonte tem $seeds seeders."
            else -> "A versão recomendada tem $seeds seeders."
        }
        val estimateWarning = when {
            aboveEstimate && manual == null && limit > 0 -> " A resolução supera o teto estimado de ${limit}p e a reprodução pode sofrer pausas."
            aboveEstimate && manual == null -> " O aparelho e a conexão ainda não indicam uma resolução recomendada para esta fonte."
            estimatedRateRisk -> " A taxa da fonte pode superar a conexão medida e causar pausas."
            estimatedMemoryRisk -> " A memória estimada pode ser insuficiente para esta resolução."
            else -> ""
        }

        return AdaptiveDecision(limit, best.height, best, ordered, confidence,
            reason + (if (manual != null && (warningLimit == 0 || manual > warningLimit)) "" else estimateWarning) +
                audioExplanation(best, profile), compatible)
    }
}
