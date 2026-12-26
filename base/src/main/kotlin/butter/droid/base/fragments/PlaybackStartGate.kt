// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

/** Coordinates the stream URL with optional subtitle preparation. Access on the main thread. */
internal class PlaybackStartGate {
    private var location: String? = null
    private var waitingForSubtitles = false

    fun serverReady(value: String?) { location = value?.takeIf { it.isNotEmpty() } }
    fun subtitlesStarted() { waitingForSubtitles = true }
    fun subtitlesFinished() { waitingForSubtitles = false }
    fun getLocation(): String? = location
    fun getReadyLocation(): String? = if (waitingForSubtitles) null else location
}
