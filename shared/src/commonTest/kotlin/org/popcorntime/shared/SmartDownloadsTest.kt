package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class SmartDownloadsTest {
    private val item = SmartDownloadCandidate("profile", "episode", "edition", 100)
    private val budget = SmartDownloadBudget(true, true, false, false, 1000, 100, 500, 100)

    @Test fun enforcesOptInNetworkDiskAndQuota() {
        fun evaluate(value: SmartDownloadBudget) = SmartDownloadPolicy.evaluate(item, value, emptySet())
        assertEquals(SmartDownloadDecision.QUEUE, evaluate(budget))
        assertEquals(SmartDownloadDecision.DISABLED, evaluate(budget.copy(enabled = false)))
        assertEquals(SmartDownloadDecision.NO_NETWORK, evaluate(budget.copy(connected = false)))
        assertEquals(SmartDownloadDecision.METERED, evaluate(budget.copy(metered = true)))
        assertEquals(SmartDownloadDecision.QUEUE, evaluate(budget.copy(metered = true, allowMetered = true)))
        assertEquals(SmartDownloadDecision.DISK, evaluate(budget.copy(freeBytes = 199)))
        assertEquals(SmartDownloadDecision.QUOTA, evaluate(budget.copy(automaticBytes = 401)))
    }

    @Test fun deduplicatesPerProfileAndRejectsUnknownSizes() {
        assertEquals(SmartDownloadDecision.DUPLICATE, SmartDownloadPolicy.evaluate(item, budget, setOf(item.key)))
        assertEquals(SmartDownloadDecision.QUEUE, SmartDownloadPolicy.evaluate(item, budget, setOf(item.copy(profileId = "other").key)))
        assertEquals(SmartDownloadDecision.UNKNOWN_SIZE, SmartDownloadPolicy.evaluate(item.copy(sizeBytes = null), budget, emptySet()))
    }
}
