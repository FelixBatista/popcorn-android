// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

/** Coordinates the stream URL with optional, time-limited subtitle preparation. */
internal class PlaybackStartGate {
    private var location: String? = null
    private var waitingForSubtitles = false

    fun serverReady(value: String?) { location = value?.takeIf { it.isNotEmpty() } }
    fun subtitlesStarted() { waitingForSubtitles = true }
    fun subtitlesFinished() { waitingForSubtitles = false }
    fun getLocation(): String? = location
    fun getReadyLocation(): String? = if (waitingForSubtitles) null else location
    companion object { const val SUBTITLE_WAIT_MS = 1500L }
}
