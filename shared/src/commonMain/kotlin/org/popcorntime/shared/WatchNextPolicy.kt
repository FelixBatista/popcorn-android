// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Reconciles the active profile with the TV provider's existing programs. */
object WatchNextPolicy {
    data class Candidate(
        val id: String,
        val key: LibraryKey,
        val session: String,
        val positionMs: Long,
        val durationMs: Long?,
        val engagedAt: Long,
        val completed: Boolean,
        val continuing: Boolean,
    )
    data class Row(val id: String, val rowId: Long, val browsable: Boolean)
    data class Remembered(val session: String, val engagedAt: Long, val dismissed: Boolean = false)
    data class Upsert(val candidate: Candidate, val rowId: Long?)
    data class Plan(
        val upserts: List<Upsert> = emptyList(),
        val deletes: List<Long> = emptyList(),
        val retained: Map<String, Remembered> = emptyMap(),
    )

    fun plan(
        enabled: Boolean,
        candidates: List<Candidate>,
        rows: List<Row>?,
        remembered: Map<String, Remembered>,
    ): Plan? {
        // A missing provider snapshot cannot establish whether a program was removed.
        if (rows == null) return null
        val existing = rows.sortedBy { it.rowId }.distinctBy { it.id }.associateBy { it.id }
        val series = mutableSetOf<Pair<String, String>>()
        val selected = if (!enabled) emptyList() else candidates
            .filter(::eligible)
            .sortedByDescending { it.engagedAt }
            .filter { candidate ->
                candidate.key.kind != LibraryKind.EPISODE ||
                    series.add(candidate.key.provider to candidate.key.titleId)
            }
            .distinctBy { it.id }
            .take(20)
        val selectedIds = selected.mapTo(mutableSetOf()) { it.id }
        val deletes = rows.filter { it.id !in selectedIds || existing[it.id]?.rowId != it.rowId }
            .mapTo(mutableListOf()) { it.rowId }
        val upserts = mutableListOf<Upsert>()
        val retained = mutableMapOf<String, Remembered>()
        // Keep dismissals across profile switches. Published rows removed by the app can be
        // published again when their profile becomes active.
        for ((id, previous) in remembered) {
            if (id !in selectedIds && (previous.dismissed || existing[id]?.browsable != true)) {
                retained[id] = previous.copy(dismissed = true)
            }
        }
        for (candidate in selected) {
            val row = existing[candidate.id]
            val previous = remembered[candidate.id]
            val state = Remembered(candidate.session, candidate.engagedAt)
            when {
                row != null && !row.browsable && previous != null && previous.session != candidate.session -> {
                    deletes.add(row.rowId)
                    upserts.add(Upsert(candidate, null))
                }
                row != null && !row.browsable -> retained[candidate.id] = state.copy(dismissed = true)
                row == null && previous != null && previous.session == candidate.session ->
                    retained[candidate.id] = previous.copy(dismissed = true)
                row != null && previous == state -> retained[candidate.id] = state
                else -> upserts.add(Upsert(candidate, row?.rowId))
            }
        }
        return Plan(upserts, deletes, retained)
    }

    private fun eligible(candidate: Candidate): Boolean {
        if (!candidate.continuing || candidate.completed || candidate.positionMs <= 0) return false
        val duration = candidate.durationMs?.takeIf { it > 0 }
        val threshold = when (candidate.key.kind) {
            LibraryKind.MOVIE -> duration?.let { minOf(it * 0.03, 120_000.0) } ?: 120_000.0
            LibraryKind.EPISODE -> 120_000.0
            else -> return false
        }
        if (candidate.positionMs <= threshold) return false
        if (duration != null && duration > 600_000 && duration - candidate.positionMs <= 180_000) return false
        return true
    }
}
