package org.popcorntime.shared

enum class PlaybackPhase { PREPARING, READY, PLAYING, PAUSED, BUFFERING, SEEKING, ENDED, ERROR }

data class PlaybackState(
    val sessionId: Long,
    val phase: PlaybackPhase = PlaybackPhase.PREPARING,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val wantsPlayback: Boolean = true,
    val error: String? = null,
) {
    fun withPosition(position: Long): PlaybackState =
        copy(positionMs = position.coerceAtLeast(0).let { durationMs?.let(it::coerceAtMost) ?: it })
}

/** A negative result means the duration is not known yet. */
object ResumePolicy {
    @kotlin.jvm.JvmStatic
    fun position(requestedMs: Long, durationMs: Long): Long {
        if (requestedMs <= 0) return 0
        if (durationMs <= 1) return -1
        if (requestedMs >= durationMs - 3000) return 0
        return requestedMs
    }
}
