// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

/** Tracks surface readiness and deferred starts for one player lifecycle. Main-thread only. */
class PlaybackSurfaceGate {
    private var generation = 0L
    private var active = false
    private var ready = false
    private var pending = false

    fun begin(): Long {
        generation++
        active = true
        ready = false
        pending = false
        return generation
    }

    fun isCurrent(session: Long) = active && generation == session

    /** Returns true when the caller can start immediately. */
    fun request(session: Long, needsSurface: Boolean): Boolean {
        if (!isCurrent(session)) return false
        pending = needsSurface && !ready
        return !pending
    }

    /**
     * A paused, already loaded player can retain a valid attached holder after
     * LibVLC reports its output destroyed. Resuming must not wait on a new output
     * callback that itself may require play. Initial loads and routes still wait
     * for the normal surface-created callback.
     */
    fun reconcileForPlay(session: Long, mediaLoaded: Boolean, holderValid: Boolean, sameOutputAttached: Boolean): Boolean {
        if (!isCurrent(session) || !mediaLoaded || !holderValid || !sameOutputAttached) return false
        ready = true
        pending = false
        return true
    }

    /** Returns true when a deferred start should be retried. */
    fun surfaceCreated(session: Long): Boolean {
        if (!isCurrent(session)) return false
        ready = true
        return pending.also { pending = false }
    }

    fun surfaceDestroyed(session: Long) {
        if (isCurrent(session)) ready = false
    }

    fun discardRequest(session: Long) {
        if (isCurrent(session)) pending = false
    }

    fun cancel(session: Long) {
        if (!isCurrent(session)) return
        active = false
        ready = false
        pending = false
    }

    companion object {
        private val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "flac", "opus", "oga", "ogg", "wma", "aiff", "alac", "ac3", "dts")

        /** Unknown media waits for a video surface. Audio can start without one. */
        fun needsSurface(location: String?, mimeType: String?): Boolean {
            if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return false
            if (mimeType?.startsWith("video/", ignoreCase = true) == true) return true
            val name = location?.substringBefore('?')?.substringBefore('#')?.substringAfterLast('/') ?: return true
            return name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) !in audioExtensions
        }
    }
}
