// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.popcorntime.shared.WatchNextPolicy.Candidate
import org.popcorntime.shared.WatchNextPolicy.Remembered
import org.popcorntime.shared.WatchNextPolicy.Row

class WatchNextPolicyTest {
    private fun movie(id: String = "adult/movie", position: Long = 60_000, session: String = "session") =
        Candidate(id, LibraryKey("catalog", LibraryKind.MOVIE, id), session, position, 1_800_000, 100, false, true)

    private fun episode(id: String, series: String, time: Long) =
        Candidate(id, LibraryKey("catalog", LibraryKind.EPISODE, series, id), "session", 180_000, 1_800_000, time, false, true)

    @Test fun publishesOnlyAfterOptInAndRemovesWhenDisabled() {
        val candidate = movie()
        val initial = WatchNextPolicy.plan(false, listOf(candidate), emptyList(), emptyMap())!!
        assertTrue(initial.upserts.isEmpty())
        val publish = WatchNextPolicy.plan(true, listOf(candidate), emptyList(), emptyMap())!!
        assertEquals(listOf(candidate), publish.upserts.map { it.candidate })
        assertNull(publish.upserts.single().rowId)
        val disable = WatchNextPolicy.plan(false, listOf(candidate), listOf(Row(candidate.id, 7, true)),
            mapOf(candidate.id to Remembered("session", 100)))!!
        assertEquals(listOf(7L), disable.deletes)
        assertTrue(disable.upserts.isEmpty())
    }

    @Test fun updatesProgressOnlyWhenEngagementChangesAndRemovesCompletedTitles() {
        val candidate = movie()
        val rows = listOf(Row(candidate.id, 7, true))
        val remembered = mapOf(candidate.id to Remembered("session", 100))
        val unchanged = WatchNextPolicy.plan(true, listOf(candidate), rows, remembered)!!
        assertTrue(unchanged.upserts.isEmpty())
        assertEquals(remembered, unchanged.retained)
        val changed = WatchNextPolicy.plan(true, listOf(candidate.copy(engagedAt = 101)), rows, remembered)!!
        assertEquals(7L, changed.upserts.single().rowId)
        val complete = WatchNextPolicy.plan(true, listOf(candidate.copy(completed = true)), rows, remembered)!!
        assertEquals(listOf(7L), complete.deletes)
        assertTrue(complete.upserts.isEmpty())
    }

    @Test fun removedByLauncherStaysRemovedUntilANewViewingSession() {
        val candidate = movie()
        val published = mapOf(candidate.id to Remembered("session", 100))
        val removed = WatchNextPolicy.plan(true, listOf(candidate.copy(engagedAt = 200)), emptyList(), published)!!
        assertTrue(removed.upserts.isEmpty())
        assertTrue(removed.retained.getValue(candidate.id).dismissed)
        val switchedAway = WatchNextPolicy.plan(true, emptyList(), emptyList(), removed.retained)!!
        val returned = WatchNextPolicy.plan(true, listOf(candidate), emptyList(), switchedAway.retained)!!
        assertTrue(returned.upserts.isEmpty())
        val replay = WatchNextPolicy.plan(true, listOf(candidate.copy(session = "new")), emptyList(), returned.retained)!!
        assertEquals("new", replay.upserts.single().candidate.session)
    }

    @Test fun hiddenProgramIsNotUpdatedUntilANewSession() {
        val candidate = movie()
        val rows = listOf(Row(candidate.id, 7, false))
        val hidden = WatchNextPolicy.plan(true, listOf(candidate), rows, emptyMap())!!
        assertTrue(hidden.upserts.isEmpty())
        assertTrue(hidden.retained.getValue(candidate.id).dismissed)
        val replay = WatchNextPolicy.plan(true, listOf(candidate.copy(session = "new")), rows, hidden.retained)!!
        assertEquals(listOf(7L), replay.deletes)
        assertNull(replay.upserts.single().rowId)
    }

    @Test fun profileSwitchRemovesOtherProfilesProgramsAndCanRestoreThem() {
        val adult = movie("adult/movie")
        val child = movie("child/movie")
        val switch = WatchNextPolicy.plan(true, listOf(child), listOf(Row(adult.id, 8, true)),
            mapOf(adult.id to Remembered("session", 100)))!!
        assertEquals(listOf(8L), switch.deletes)
        assertEquals(child.id, switch.upserts.single().candidate.id)
        assertFalse(adult.id in switch.retained)
        val returnToAdult = WatchNextPolicy.plan(true, listOf(adult), listOf(Row(child.id, 9, true)),
            mapOf(child.id to Remembered("session", 100)))!!
        assertEquals(listOf(9L), returnToAdult.deletes)
        assertEquals(adult.id, returnToAdult.upserts.single().candidate.id)
    }

    @Test fun unavailableProviderNeverProducesDestructiveOrPublishingActions() {
        assertNull(WatchNextPolicy.plan(false, emptyList(), null, mapOf("old" to Remembered("s", 1))))
        assertNull(WatchNextPolicy.plan(true, listOf(movie()), null, emptyMap()))
    }

    @Test fun filtersThresholdsEndingAndDuplicateSeriesAndLimitsResults() {
        val candidates = listOf(
            movie("too early", 1_000), movie("near end", 1_700_000),
            movie("not continuing").copy(continuing = false),
            episode("old", "series", 10), episode("new", "series", 20),
            episode("early episode", "other", 30).copy(positionMs = 120_000),
        ) + (1..25).map { movie("movie $it").copy(engagedAt = it.toLong()) }
        val plan = WatchNextPolicy.plan(true, candidates, emptyList(), emptyMap())!!
        val ids = plan.upserts.map { it.candidate.id }
        assertEquals(20, ids.size)
        assertTrue("new" in ids)
        assertFalse("old" in ids)
        assertFalse("early episode" in ids)
        assertFalse("too early" in ids)
        assertFalse("near end" in ids)
        assertFalse("not continuing" in ids)
    }

    @Test fun removesDuplicateProviderRowsWithoutTouchingTheRetainedRow() {
        val candidate = movie()
        val rows = listOf(Row(candidate.id, 12, true), Row(candidate.id, 7, true))
        val plan = WatchNextPolicy.plan(true, listOf(candidate), rows, mapOf(candidate.id to Remembered("session", 100)))!!
        assertEquals(listOf(12L), plan.deletes)
        assertTrue(plan.upserts.isEmpty())
    }
}
