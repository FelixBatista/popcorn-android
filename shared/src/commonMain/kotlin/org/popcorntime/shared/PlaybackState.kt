// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

enum class PlaybackPhase { PREPARING, READY, PLAYING, PAUSED, BUFFERING, SEEKING, ENDED, ERROR }
enum class PlaybackWaitReason { NONE, DATA, NETWORK, STORAGE, ENGINE }

/** Detects an engine clock that stops advancing without a buffering event. */
class PlaybackProgressWatchdog(private val timeoutMs: Long = 5000) {
    enum class Change { STALLED, RECOVERED }
    private var position: Long? = null
    private var lastAdvance = 0L
    var stalled = false
        private set

    fun reset() {
        position = null
        lastAdvance = 0
        stalled = false
    }

    fun sample(nowMs: Long, positionMs: Long, expectingPlayback: Boolean): Change? {
        if (!expectingPlayback) { reset(); return null }
        if (position != positionMs) {
            val recovered = stalled
            position = positionMs
            lastAdvance = nowMs
            stalled = false
            return if (recovered) Change.RECOVERED else null
        }
        if (!stalled && nowMs - lastAdvance >= timeoutMs) {
            stalled = true
            return Change.STALLED
        }
        return null
    }
}

data class PlaybackState(
    val sessionId: Long,
    val phase: PlaybackPhase = PlaybackPhase.PREPARING,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
    val wantsPlayback: Boolean = true,
    val error: String? = null,
    val bufferedPositionMs: Long? = null,
    val seekable: Boolean = false,
    val waitReason: PlaybackWaitReason = PlaybackWaitReason.NONE,
    val seekId: Long = 0,
) {
    fun withPosition(position: Long): PlaybackState =
        copy(positionMs = position.coerceAtLeast(0).let { durationMs?.let(it::coerceAtMost) ?: it })
}

/**
 * Serial, engine-independent transport state. Call from the owner's event loop.
 * Events carry the preparation ID. Seek completions also carry the seek ID.
 */
class PlaybackSession {
    private var generation = 0L
    private var seekGeneration = 0L
    private var target: Long? = null
    var state = PlaybackState(0, wantsPlayback = false)
        private set

    fun prepare(positionMs: Long = 0, autoplay: Boolean = true): Long {
        generation++
        target = null
        state = PlaybackState(generation, positionMs = positionMs.coerceAtLeast(0), wantsPlayback = autoplay)
        return generation
    }

    fun close() {
        generation++
        target = null
        state = PlaybackState(generation, wantsPlayback = false)
    }

    fun intent(play: Boolean): Boolean {
        if (state.wantsPlayback == play) return false
        state = state.copy(wantsPlayback = play, waitReason = if (!play || state.phase == PlaybackPhase.PAUSED)
            PlaybackWaitReason.NONE else state.waitReason, phase = when {
            !play && state.phase !in setOf(PlaybackPhase.ENDED, PlaybackPhase.ERROR) -> PlaybackPhase.PAUSED
            play && state.phase == PlaybackPhase.PAUSED -> PlaybackPhase.READY
            else -> state.phase
        })
        // A pause during preparation, buffering or seeking must survive subsequent engine events.
        return true
    }

    fun event(id: Long, phase: PlaybackPhase, reason: PlaybackWaitReason = PlaybackWaitReason.NONE,
              error: String? = null): Boolean {
        if (id != generation) return false
        val resolved = when {
            phase == PlaybackPhase.PLAYING && !state.wantsPlayback -> PlaybackPhase.PAUSED
            phase == PlaybackPhase.BUFFERING && !state.wantsPlayback -> PlaybackPhase.PAUSED
            target != null && state.wantsPlayback && phase in setOf(PlaybackPhase.PLAYING, PlaybackPhase.PAUSED, PlaybackPhase.READY) ->
                PlaybackPhase.SEEKING
            else -> phase
        }
        if (phase == PlaybackPhase.ERROR || phase == PlaybackPhase.ENDED) target = null
        val next = state.copy(phase = resolved, waitReason = if (resolved == PlaybackPhase.BUFFERING ||
            resolved == PlaybackPhase.PREPARING) reason else PlaybackWaitReason.NONE, error = error,
            wantsPlayback = if (phase == PlaybackPhase.ENDED || phase == PlaybackPhase.ERROR) false else state.wantsPlayback)
        if (next == state) return false
        state = next
        return true
    }

    fun sample(id: Long, position: Long, duration: Long?, buffered: Long?, seekable: Boolean) {
        if (id != generation) return
        val length = duration?.takeIf { it > 0 }
        val boundedBuffer = buffered?.takeIf { it >= 0 }?.let { length?.let(it::coerceAtMost) ?: it }
        state = state.copy(durationMs = length, bufferedPositionMs = boundedBuffer, seekable = seekable)
        if (target == null) state = state.withPosition(position)
    }

    fun seek(position: Long): Long? {
        if (!state.seekable || state.durationMs == null) return null
        target = position.coerceIn(0, state.durationMs!!)
        seekGeneration++
        state = state.copy(phase = PlaybackPhase.SEEKING, seekId = seekGeneration,
            waitReason = PlaybackWaitReason.NONE).withPosition(target!!)
        return seekGeneration
    }

    fun seekTarget(): Long? = target

    /** For engines without a seek-complete callback, accept only a position near the latest target. */
    fun seekComplete(id: Long, seekId: Long, actual: Long, toleranceMs: Long = 1500): Boolean {
        val expected = target ?: return false
        if (id != generation || seekId != state.seekId || kotlin.math.abs(actual - expected) > toleranceMs) return false
        target = null
        state = state.withPosition(actual).copy(phase = if (state.wantsPlayback) PlaybackPhase.READY else PlaybackPhase.PAUSED,
            waitReason = PlaybackWaitReason.NONE)
        return true
    }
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
