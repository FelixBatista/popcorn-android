// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

/** Main-thread transport intent and the operation waiting for a video surface. */
class PlaybackTransportPolicy {
    enum class Operation { PLAY, LOAD, ROUTE }

    var wantsPlayback = true
        private set
    var pending: Operation? = null
        private set
    var commandVersion = 0L
        private set

    fun reset(play: Boolean) {
        wantsPlayback = play
        pending = null
        commandVersion++
    }

    fun play() { wantsPlayback = true; commandVersion++ }
    fun pause() { wantsPlayback = false; commandVersion++ }
    /** A route snapshot cannot override a newer explicit transport command. */
    fun applyRouteIntent(version: Long, play: Boolean) {
        if (version == commandVersion) wantsPlayback = play
    }

    /** A transport command must not replace a pending media load or route change. */
    fun defer(operation: Operation): Boolean {
        if (operation == Operation.PLAY && pending != null) return false
        pending = operation
        return true
    }

    fun clear() { pending = null }
    fun shouldPauseOnPlaying() = !wantsPlayback
}
