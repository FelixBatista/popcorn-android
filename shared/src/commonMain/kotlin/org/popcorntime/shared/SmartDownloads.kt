package org.popcorntime.shared

data class SmartDownloadCandidate(
    val profileId: String,
    val mediaId: String,
    val editionId: String,
    val sizeBytes: Long?,
) {
    val key: Triple<String, String, String> get() = Triple(profileId, mediaId, editionId)
}

data class SmartDownloadBudget(
    val enabled: Boolean,
    val connected: Boolean,
    val metered: Boolean,
    val allowMetered: Boolean,
    val freeBytes: Long,
    val automaticBytes: Long,
    val quotaBytes: Long,
    val reserveBytes: Long = 256L * 1024 * 1024,
)

enum class SmartDownloadDecision { QUEUE, DISABLED, NO_NETWORK, METERED, UNKNOWN_SIZE, DISK, QUOTA, DUPLICATE }

object SmartDownloadPolicy {
    fun evaluate(
        candidate: SmartDownloadCandidate,
        budget: SmartDownloadBudget,
        existing: Set<Triple<String, String, String>>,
    ): SmartDownloadDecision {
        if (!budget.enabled) return SmartDownloadDecision.DISABLED
        if (!budget.connected) return SmartDownloadDecision.NO_NETWORK
        if (budget.metered && !budget.allowMetered) return SmartDownloadDecision.METERED
        if (candidate.key in existing) return SmartDownloadDecision.DUPLICATE
        val size = candidate.sizeBytes?.takeIf { it > 0 } ?: return SmartDownloadDecision.UNKNOWN_SIZE
        if (budget.freeBytes < budget.reserveBytes || size > budget.freeBytes - budget.reserveBytes)
            return SmartDownloadDecision.DISK
        if (budget.automaticBytes > budget.quotaBytes || size > budget.quotaBytes - budget.automaticBytes)
            return SmartDownloadDecision.QUOTA
        return SmartDownloadDecision.QUEUE
    }
}
