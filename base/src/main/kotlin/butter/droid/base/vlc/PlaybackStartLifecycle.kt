// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

/** Determines whether a deferred initial load or explicit play may run on this lifecycle. */
internal object PlaybackStartLifecycle {
    enum class Action { NONE, LOAD, PLAY }

    /** HTTP demuxers may block reads while start-paused is set. Pause after Playing instead. */
    fun usePausedMediaOption(location: String): Boolean =
        !location.startsWith("http://", ignoreCase = true) && !location.startsWith("https://", ignoreCase = true)

    fun action(
        resumed: Boolean, pictureInPicture: Boolean, engineReady: Boolean, mediaReady: Boolean,
        mediaLoaded: Boolean, playRequested: Boolean,
    ): Action = when {
        (!resumed && !pictureInPicture) || !engineReady || !mediaReady -> Action.NONE
        !mediaLoaded -> Action.LOAD
        playRequested -> Action.PLAY
        else -> Action.NONE
    }
}
