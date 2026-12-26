// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Decides whether a source change can reuse the current playback position. */
object ManualSourcePolicy {
    data class Decision(val positionMs: Long, val confirmRestart: Boolean)

    fun decide(from: SourceOption, to: SourceOption, positionMs: Long): Decision {
        val position = positionMs.coerceAtLeast(0)
        if (position == 0L) return Decision(0, false)
        return if (SourceSelectionPolicy.canPreservePosition(from, to)) Decision(position, false)
        else Decision(0, true)
    }

    /** A player can report Playing before the decoder has advanced its clock. */
    fun canCommit(engineConfirmed: Boolean, resumeConfirmed: Boolean, positionMs: Long, requestedMs: Long): Boolean =
        engineConfirmed && resumeConfirmed && positionMs >= requestedMs.coerceAtLeast(0) &&
            positionMs - requestedMs.coerceAtLeast(0) >= 1_000
}
