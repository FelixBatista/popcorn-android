package org.popcorntime.shared

import kotlin.math.abs

/** Limits resume writes while preserving an immediate checkpoint on pause or exit. */
class PlaybackCheckpointPolicy {
    enum class Action { NONE, SAVE, CLEAR }

    private var lastPosition = -1L
    private var lastTime = 0L
    private var cleared = false

    fun reset() {
        lastPosition = -1L
        lastTime = 0L
        cleared = false
    }

    /** [nowMs] must come from a monotonic clock. */
    fun update(positionMs: Long, durationMs: Long, nowMs: Long, force: Boolean): Action {
        if (durationMs > 1 && positionMs >= durationMs - 3000) {
            lastPosition = -1
            return clear()
        }
        if (positionMs <= 5000) return Action.NONE
        if (!force && lastPosition >= 0 &&
            abs(positionMs - lastPosition) < 5000 && nowMs - lastTime < 5000
        ) return Action.NONE
        cleared = false
        lastPosition = positionMs
        lastTime = nowMs
        return Action.SAVE
    }

    fun clear(): Action {
        if (cleared) return Action.NONE
        cleared = true
        return Action.CLEAR
    }
}
