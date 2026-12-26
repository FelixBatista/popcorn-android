// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class ManualSourcePolicyTest {
    @Test fun unknownTimelineRequiresConfirmationBeforeRestart() {
        val current = SourceOption("a", durationMs = 100_000)
        val alternative = SourceOption("b")
        assertEquals(ManualSourcePolicy.Decision(0, true), ManualSourcePolicy.decide(current, alternative, 42_000))
        assertEquals(ManualSourcePolicy.Decision(0, false), ManualSourcePolicy.decide(current, alternative, 0))
    }

    @Test fun onlyMatchingKnownEditionsAndTimelinesPreservePosition() {
        val current = SourceOption("a", durationMs = 100_000, edition = "theatrical")
        val matching = SourceOption("b", durationMs = 101_000, edition = "theatrical")
        assertEquals(ManualSourcePolicy.Decision(42_000, false), ManualSourcePolicy.decide(current, matching, 42_000))
        assertEquals(ManualSourcePolicy.Decision(0, true),
            ManualSourcePolicy.decide(current, matching.copy(edition = "extended"), 42_000))
        assertEquals(ManualSourcePolicy.Decision(0, true),
            ManualSourcePolicy.decide(current, matching.copy(durationMs = 110_000), 42_000))
    }

    @Test fun rollbackRemainsAvailableUntilPlaybackActuallyAdvances() {
        kotlin.test.assertFalse(ManualSourcePolicy.canCommit(true, false, 50_000, 40_000))
        kotlin.test.assertFalse(ManualSourcePolicy.canCommit(true, true, 0, 0))
        kotlin.test.assertFalse(ManualSourcePolicy.canCommit(false, true, 42_000, 40_000))
        kotlin.test.assertTrue(ManualSourcePolicy.canCommit(true, true, 41_000, 40_000))
        kotlin.test.assertTrue(ManualSourcePolicy.canCommit(true, true, 1_000, 0))
    }
}
